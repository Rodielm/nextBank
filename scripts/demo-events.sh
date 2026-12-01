#!/bin/bash
# nextBank — event-driven failure-recovery demo (Phase 4).
#
# Runs the REAL account, transfer and notification services against the local stack (`make up`) and walks through
# the failure scenarios of the brief, printing PASS/FAIL for each. It starts and stops only the processes it
# launches itself. Every API call carries a REAL access token from the local Keycloak. Prerequisites: `make up`,
# `make build`, and curl, jq, psql, aws, uuidgen on the PATH.
#
#   scripts/demo-events.sh
set -u
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "Missing .env: run 'make up' first"; exit 2; }
export NEXTBANK_DB_PASSWORD="$(grep '^NEXTBANK_DB_PASSWORD' .env | cut -d= -f2)"
export TRANSFER_CLIENT_SECRET="$(grep '^TRANSFER_CLIENT_SECRET' .env | cut -d= -f2)"   # the transfer service authenticates itself with it
export PGPASSWORD="$NEXTBANK_DB_PASSWORD"
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=eu-west-1 AWS_PAGER=""

ACC=http://127.0.0.1:8080; TRF=http://127.0.0.1:8081; MAIL=http://127.0.0.1:8025/api/v1
KC=http://127.0.0.1:8180
SQS_ENDPOINT=http://127.0.0.1:4566
QUEUE=nextbank-notification-events
Q_URL=$SQS_ENDPOINT/000000000000/$QUEUE
DLQ_URL=$SQS_ENDPOINT/000000000000/$QUEUE-dlq
Q_ARN=arn:aws:sqs:eu-west-1:000000000000:$QUEUE
DLQ_ARN=arn:aws:sqs:eu-west-1:000000000000:$QUEUE-dlq
LOG=${TMPDIR:-/tmp}/nextbank-demo; mkdir -p "$LOG"

PASS=0; FAIL=0
declare -A PID
sqs() { aws --endpoint-url $SQS_ENDPOINT sqs "$@"; }
db()  { psql -h 127.0.0.1 -U "$1" -d "$2" -Atc "$3"; }
ok()   { echo "   PASS  $1"; PASS=$((PASS+1)); }
bad()  { echo "   FAIL  $1"; FAIL=$((FAIL+1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($2)"; else bad "$1: expected '$3' but got '$2'"; fi; }
step() { echo; echo "== $*"; }

start() { # name jar port
  java -jar "services/$1-service/target/$1-service-0.0.1-SNAPSHOT.jar" --spring.profiles.active=local \
       --server.port="$3" > "$LOG/$1.log" 2>&1 &
  PID[$1]=$!
}
stop() { [ -n "${PID[$1]:-}" ] && kill "${PID[$1]}" 2>/dev/null && wait "${PID[$1]}" 2>/dev/null; PID[$1]=""; }
cleanup() { for s in "${!PID[@]}"; do stop "$s"; done; }
trap cleanup EXIT
up() { for _ in $(seq 1 90); do curl -s -m 2 "$1/actuator/health" | grep -q '"UP"' && return 0; sleep 1; done; return 1; }

until_true() { # timeout-seconds, then a command that must succeed
  local t=$1; shift; for _ in $(seq 1 "$t"); do "$@" && return 0; sleep 1; done; return 1
}
mail_count() { curl -s "$MAIL/messages?limit=500" | jq --arg a "$1@customers.nextbank.test" '[.messages[] | select(.To[0].Address == $a)] | length'; }
mails_are() { [ "$(mail_count "$1")" = "$2" ]; }
dlq_depth() { sqs get-queue-attributes --queue-url "$DLQ_URL" --attribute-names ApproximateNumberOfMessages --query Attributes.ApproximateNumberOfMessages --output text; }
owners_known() { [ "$(db notification_svc notification_db "select count(*) from account_owner where account_id in ('$1','$2')")" = 2 ]; }
unpublished() { db "$1" "$2" "select count(*) from outbox_event where published_at is null"; }
tok() { scripts/kc-token.sh user "$1"; }                       # a fresh access token (they last 5 minutes)
sub() { scripts/kc-token.sh claims "$(tok "$1")" | jq -r .sub; } # the customer id of a Keycloak user = its token subject
bearer() { echo "Authorization: Bearer $(tok "$1")"; }
status_of() { curl -s -H "$(bearer ops)" "$TRF/api/v1/transfers/$1" | jq -r .status; }
is_status() { [ "$(status_of "$1")" = "$2" ]; }
dlq_has() { [ "$(dlq_depth)" -ge "$1" ]; }
dlq_is() { [ "$(dlq_depth)" = "$1" ]; }
new_account() { curl -s -X POST $ACC/api/v1/accounts -H 'Content-Type: application/json' -H "$(bearer ops)" \
                  -d "{\"customerId\":\"$1\",\"currency\":\"EUR\"}" | jq -r .id; }
fund() { curl -s -o /dev/null -X POST "$ACC/api/v1/accounts/$1/fundings" -H 'Content-Type: application/json' -H "$(bearer ops)" \
           -H "Idempotency-Key: $(uuidgen)" -d "{\"amount\":{\"amount\":\"$2\",\"currency\":\"EUR\"}}"; }
transfer() { curl -s -X POST $TRF/api/v1/transfers -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
               -H "$(bearer "${5:-alice}")" -H "X-Correlation-Id: ${4:-demo}" \
               -d "{\"fromAccountId\":\"$1\",\"toAccountId\":\"$2\",\"amount\":{\"amount\":\"$3\",\"currency\":\"EUR\"}}" | jq -r .id; }
envelope() { # type data-json
  jq -nc --arg id "$(uuidgen)" --arg t "$1" --argjson d "$2" \
     '{eventId:$id,eventType:$t,eventVersion:1,source:"demo",occurredAt:"2026-11-30T12:00:00Z",data:$d}'; }

START=$(date -u +%Y-%m-%dT%H:%M:%SZ)   # everything this run publishes is newer than this
curl -s -m 3 "$KC/realms/nextbank/.well-known/openid-configuration" | grep -q issuer || { echo "Keycloak is not running at $KC: run 'make up'"; exit 2; }
step "0. Starting the three services (profile 'local')"
sqs purge-queue --queue-url "$DLQ_URL" >/dev/null 2>&1; sqs purge-queue --queue-url "$Q_URL" >/dev/null 2>&1
curl -s -X DELETE "$MAIL/messages" >/dev/null
start account account 8080; start transfer transfer 8081; start notification notification 8082
for s in "account $ACC" "transfer $TRF" "notification http://127.0.0.1:8082"; do
  set -- $s; up "$2" && echo "   $1-service is UP" || { echo "   $1-service FAILED to start; see $LOG/$1.log"; exit 1; }
done

PAYER=$(sub alice); PAYEE=$(sub bob)   # real Keycloak identities: alice pays, bob receives
A=$(new_account "$PAYER"); B=$(new_account "$PAYEE"); fund "$A" 100.00
step "1. Happy path: account events build the owner projection, a transfer is emailed to both parties"
until_true 30 owners_known "$A" "$B" && ok "AccountOpened events reached the notification service" || bad "projection not built"
T1=$(transfer "$A" "$B" 30.00 demo-happy)
until_true 30 is_status "$T1" COMPLETED && ok "transfer COMPLETED" || bad "transfer not completed ($(status_of "$T1"))"
until_true 30 mails_are "$PAYER" 1 && until_true 30 mails_are "$PAYEE" 1 && ok "payer and payee were each emailed once" \
  || bad "emails: payer=$(mail_count "$PAYER") payee=$(mail_count "$PAYEE")"

step "2. A refused transfer notifies the payer only"
T2=$(transfer "$A" "$B" 500.00 demo-refused)
until_true 30 is_status "$T2" FAILED && ok "transfer FAILED (insufficient funds)" || bad "not failed"
until_true 30 mails_are "$PAYER" 2 && ok "payer received the failure email" || bad "payer emails=$(mail_count "$PAYER")"
check "payee got nothing new" "$(mail_count "$PAYEE")" 1

step "3. Duplicate delivery: the same event is injected 5 more times (at-least-once broker)"
EVENT=$(db transfer_svc transfer_db "select payload from outbox_event where aggregate_id='$T1' and event_type='TransferCompleted'")
for _ in 1 2 3 4 5; do sqs send-message --queue-url "$Q_URL" --message-body "$EVENT" >/dev/null; done
sleep 8
check "payer still has exactly 2 emails" "$(mail_count "$PAYER")" 2
check "payee still has exactly 1 email" "$(mail_count "$PAYEE")" 1

step "4. Poison message -> DLQ, and it does not block healthy traffic"
sqs send-message --queue-url "$Q_URL" --message-body '{"this is": not valid json' >/dev/null
T3=$(transfer "$A" "$B" 5.00 demo-after-poison)
until_true 30 mails_are "$PAYEE" 2 && ok "healthy traffic kept flowing past the poison message" || bad "traffic blocked"
until_true 150 dlq_has 1 && ok "poison message parked in the DLQ after the redelivery attempts" || bad "DLQ is empty"
sqs purge-queue --queue-url "$DLQ_URL" >/dev/null; sleep 1

step "5. DLQ recovery: an out-of-order event is dead-lettered, the cause is fixed, the DLQ is redriven"
U1=$(uuidgen); U2=$(uuidgen); C1=$(uuidgen); C2=$(uuidgen)
sqs send-message --queue-url "$Q_URL" --message-body "$(envelope TransferCompleted \
  "{\"transferId\":\"$(uuidgen)\",\"fromAccountId\":\"$U1\",\"toAccountId\":\"$U2\",\"amount\":{\"amount\":\"12.00\",\"currency\":\"EUR\"},\"ledgerTransactionId\":\"$(uuidgen)\"}")" >/dev/null
until_true 150 dlq_has 1 && ok "event for unknown accounts was dead-lettered (owners never arrived in time)" || bad "not dead-lettered"
check "nobody was emailed meanwhile" "$(mail_count "$C1")$(mail_count "$C2")" "00"
echo "   ...fixing the cause: the missing AccountOpened events arrive"
sqs send-message --queue-url "$Q_URL" --message-body "$(envelope AccountOpened "{\"accountId\":\"$U1\",\"customerId\":\"$C1\",\"currency\":\"EUR\"}")" >/dev/null
sqs send-message --queue-url "$Q_URL" --message-body "$(envelope AccountOpened "{\"accountId\":\"$U2\",\"customerId\":\"$C2\",\"currency\":\"EUR\"}")" >/dev/null
until_true 30 owners_known "$U1" "$U2" && ok "owner projection now complete"
echo "   ...redriving the DLQ back to the main queue"
sqs start-message-move-task --source-arn "$DLQ_ARN" --destination-arn "$Q_ARN" >/dev/null
until_true 60 mails_are "$C1" 1 && until_true 60 mails_are "$C2" 1 && ok "the dead-lettered event was processed after redrive: both customers emailed" \
  || bad "redrive did not recover (c1=$(mail_count "$C1") c2=$(mail_count "$C2"))"
until_true 30 dlq_is 0 && ok "DLQ is empty again" || bad "DLQ still holds messages"

step "6. Consumer crash: the notification service is stopped while a transfer happens"
stop notification
T4=$(transfer "$A" "$B" 1.00 demo-consumer-down)
until_true 30 is_status "$T4" COMPLETED && ok "transfer COMPLETED with the consumer down (producers are unaffected)" || bad "transfer stuck"
BEFORE=$(mail_count "$PAYEE"); sleep 4
check "no email while the consumer is down" "$(mail_count "$PAYEE")" "$BEFORE"
start notification notification 8082; up http://127.0.0.1:8082 && ok "notification service restarted"
until_true 60 mails_are "$PAYEE" $((BEFORE+1)) && ok "the queued event was delivered after restart (nothing lost)" || bad "event lost"

step "7. Broker outage: the AWS emulator is stopped; business keeps working, events wait in the outboxes"
docker compose stop aws >/dev/null 2>&1
C3=$(sub carol); C4=$(sub dave)
N1=$(new_account "$C3"); N2=$(new_account "$C4"); fund "$N1" 50.00
[ -n "$N1" ] && ok "accounts can still be opened while the broker is DOWN" || bad "account creation failed"
T5=$(transfer "$N1" "$N2" 20.00 demo-broker-down carol)
until_true 30 is_status "$T5" COMPLETED && ok "transfers still complete while the broker is DOWN" || bad "transfer blocked by broker outage"
sleep 3
echo "   unpublished events waiting: account_outbox=$(unpublished account_svc account_db) transfer_outbox=$(unpublished transfer_svc transfer_db)"
[ "$(unpublished account_svc account_db)" -ge 2 ] && [ "$(unpublished transfer_svc transfer_db)" -ge 1 ] && ok "events accumulated durably in both outboxes" || bad "events were lost or not stored"
echo "   ...restarting the broker and re-creating the topology"
docker compose start aws >/dev/null 2>&1
until_true 60 bash -c "curl -s -m 2 -o /dev/null $SQS_ENDPOINT/" && ./infrastructure/aws-local/init.sh >/dev/null && ok "broker is back, topology re-applied"
until_true 150 mails_are "$C3" 1 && until_true 60 mails_are "$C4" 1 && ok "all accumulated events were flushed and delivered (including out-of-order arrival)" \
  || bad "not delivered (c3=$(mail_count "$C3") c4=$(mail_count "$C4"))"
check "account outbox drained" "$(unpublished account_svc account_db)" 0
check "transfer outbox drained" "$(unpublished transfer_svc transfer_db)" 0

step "8. Lost fan-out: SNS accepts messages for a topic with NO subscribers and silently drops them"
echo "   ...removing every subscription (simulates a topic whose subscription is missing or was deleted)"
for sub in $(aws --endpoint-url $SQS_ENDPOINT sns list-subscriptions --query 'Subscriptions[].SubscriptionArn' --output text); do
  aws --endpoint-url $SQS_ENDPOINT sns unsubscribe --subscription-arn "$sub" >/dev/null; done
C5=$(sub erin); C6=$(sub frank)
M1=$(new_account "$C5"); M2=$(new_account "$C6"); fund "$M1" 40.00
T6=$(transfer "$M1" "$M2" 15.00 demo-lost-fanout erin)
until_true 30 is_status "$T6" COMPLETED && ok "transfer COMPLETED"
until_true 60 bash -c "[ \"\$(psql -h 127.0.0.1 -U transfer_svc -d transfer_db -Atc \"select count(*) from outbox_event where published_at is null\")\" = 0 ]" \
  && ok "outbox considers every event PUBLISHED (the broker accepted them)" || bad "outbox not drained"
sleep 4
check "...yet nobody was emailed: the events were dropped by the broker" "$(mail_count "$C5")$(mail_count "$C6")" "00"
echo "   ...restoring the subscriptions, then REPLAYING the outboxes from the start of this run"
./infrastructure/aws-local/init.sh >/dev/null
PAYER_BEFORE=$(mail_count "$PAYER"); PAYEE_BEFORE=$(mail_count "$PAYEE")
for d in "account_svc account_db" "transfer_svc transfer_db"; do
  set -- $d; db "$1" "$2" "update outbox_event set published_at = null, lock_token = null, locked_until = null, next_attempt_at = now() where created_at >= '$START'" >/dev/null
done
until_true 90 mails_are "$C5" 1 && until_true 60 mails_are "$C6" 1 && ok "replay recovered the lost events: both customers emailed exactly once" \
  || bad "replay did not recover (c5=$(mail_count "$C5") c6=$(mail_count "$C6"))"
sleep 5
check "replaying already-delivered events changed nothing for the payer" "$(mail_count "$PAYER")" "$PAYER_BEFORE"
check "replaying already-delivered events changed nothing for the payee" "$(mail_count "$PAYEE")" "$PAYEE_BEFORE"

step "9. Correlation: the trace id of the HTTP request travels with the transfer into its event and the logs"
check "TransferCompleted event carries the originating correlation id" \
  "$(db transfer_svc transfer_db "select correlation_id from outbox_event where aggregate_id='$T1' and event_type='TransferCompleted'")" demo-happy
[ "$(grep -c 'demo-happy' "$LOG/transfer.log")" -ge 1 ] && ok "the asynchronous worker logged under that id" || bad "no log line carries the id"

echo; echo "=========== RESULT: $PASS passed, $FAIL failed ==========="
[ "$FAIL" = 0 ]
