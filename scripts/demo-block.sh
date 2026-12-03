#!/bin/bash
# nextBank — customer block demo (ADR-0015).
#
# Runs the REAL account, transfer, customer and risk services against the REAL local Keycloak, PostgreSQL and the
# SNS/SQS emulator, and shows that an operator's block reaches the ledger through events: a blocked customer cannot
# send money (plain or risk-reviewed) or open accounts, can still receive money, and is restored by an unblock.
# Prints PASS/FAIL for each check.
#
# Prerequisites: `make up`, `make build`, and curl, jq, psql, uuidgen. Starts and stops only its own processes.
#
#   scripts/demo-block.sh
set -u
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "Missing .env: run 'make up' first"; exit 2; }
env_value() { grep "^$1=" .env | cut -d= -f2; }
export NEXTBANK_DB_PASSWORD="$(env_value NEXTBANK_DB_PASSWORD)" PGPASSWORD="$(env_value NEXTBANK_DB_PASSWORD)"
export TRANSFER_CLIENT_SECRET="$(env_value TRANSFER_CLIENT_SECRET)" RISK_CLIENT_SECRET="$(env_value RISK_CLIENT_SECRET)"
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=eu-west-1

ACC=http://127.0.0.1:8080; TRF=http://127.0.0.1:8081; CUS=http://127.0.0.1:8083; RSK=http://127.0.0.1:8084; KC=http://127.0.0.1:8180
LOG=${TMPDIR:-/tmp}/nextbank-demo-block; mkdir -p "$LOG"

PASS=0; FAIL=0
declare -A PID
ok()   { echo "   PASS  $1"; PASS=$((PASS+1)); }
bad()  { echo "   FAIL  $1"; FAIL=$((FAIL+1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($2)"; else bad "$1: expected '$3' but got '$2'"; fi; }
step() { echo; echo "== $*"; }

start() { local name=$1 port=$2; shift 2
  java -jar "services/$name-service/target/$name-service-0.0.1-SNAPSHOT.jar" --spring.profiles.active=local --server.port="$port" "$@" > "$LOG/$name.log" 2>&1 &
  PID[$name]=$!; }
cleanup() { for s in "${!PID[@]}"; do kill "${PID[$s]}" 2>/dev/null; wait "${PID[$s]}" 2>/dev/null; done; }
trap cleanup EXIT
up() { for _ in $(seq 1 90); do curl -s -m 2 "$1/actuator/health" | grep -q '"UP"' && return 0; sleep 1; done; return 1; }
until_true() { local t=$1; shift; for _ in $(seq 1 "$t"); do "$@" && return 0; sleep 1; done; return 1; }

tok() { scripts/kc-token.sh user "$1"; }
claim() { scripts/kc-token.sh claims "$1" | jq -r "$2"; }
body() { curl -s "$@"; }
H() { echo "Authorization: Bearer $1"; }
JSON='Content-Type: application/json'
db() { psql -h 127.0.0.1 -U "$1_svc" -d "$1_db" -Atc "$2"; }

open_account() { body -X POST $ACC/api/v1/accounts -H "$JSON" -H "$(H "$1")" -d "{\"customerId\":\"$2\",\"currency\":\"EUR\"}"; }
fund() { curl -s -o /dev/null -X POST "$ACC/api/v1/accounts/$2/fundings" -H "$JSON" -H "$(H "$1")" -H "Idempotency-Key: $(uuidgen)" -d "{\"amount\":{\"amount\":\"$3\",\"currency\":\"EUR\"}}"; }
acct() { body -H "$(H "$(tok ops)")" "$ACC/api/v1/accounts/$1" | jq -r ".$2"; }
new_transfer() { body -X POST $TRF/api/v1/transfers -H "$JSON" -H "$(H "$1")" -H "Idempotency-Key: $(uuidgen)" \
       -d "{\"fromAccountId\":\"$2\",\"toAccountId\":\"$3\",\"amount\":{\"amount\":\"$4\",\"currency\":\"EUR\"}}" | jq -r '.id // empty'; }
tf() { body -H "$(H "$(tok ops)")" "$TRF/api/v1/transfers/$1" | jq -r ".$2"; }
finished() { [ "$(tf "$1" status)" != "PENDING" ]; }
settle() { until_true 60 finished "$1" || echo "   (transfer $1 did not finish in time)"; }
blocked_in_account() { [ "$(db account "select coalesce((select blocked from customer_block where customer_id = '$ALICE_ID'), false)")" = "$1" ]; }
set_block() { curl -s -o /dev/null -w '%{http_code}' -X POST "$CUS/api/v1/admin/customers/$ALICE_ID/$1" -H "$(H "$OPS")"; }

step "0. Starting account, transfer, customer and risk (profile 'local', real Keycloak, PostgreSQL and SNS/SQS)"
curl -s -m 3 "$KC/realms/nextbank/.well-known/openid-configuration" | grep -q issuer || { echo "Keycloak is not running at $KC: run 'make up'"; exit 2; }
start account 8080; start customer 8083; start risk 8084; start transfer 8081
up $ACC && up $CUS && up $RSK && up $TRF && echo "   all four are UP" || { echo "   a service failed to start; see $LOG"; exit 1; }

OPS=$(tok ops); ALICE=$(tok alice); BOB=$(tok bob)
ALICE_ID=$(claim "$ALICE" .sub); BOB_ID=$(claim "$BOB" .sub)
body -X PUT $CUS/api/v1/customers/me -H "$JSON" -H "$(H "$ALICE")" -d '{"fullName":"Alice Example","email":"alice@example.test"}' >/dev/null
set_block unblock >/dev/null                      # start from a known state if an earlier run was interrupted
until_true 30 blocked_in_account f || echo "   (could not reset the block)"
A=$(open_account "$OPS" "$ALICE_ID" | jq -r .id); B=$(open_account "$OPS" "$BOB_ID" | jq -r .id)
fund "$OPS" "$A" 5000.00; fund "$OPS" "$B" 100.00
echo "   alice: $A (5000.00)   bob: $B (100.00)"

step "1. Before the block alice sends money normally"
T=$(new_transfer "$ALICE" "$A" "$B" 50.00); settle "$T"
check "plain transfer COMPLETED" "$(tf "$T" status)" COMPLETED

step "2. An operator blocks alice; the event reaches the account service"
check "the operator's block call" "$(set_block block)" 200
until_true 30 blocked_in_account t && ok "account-service now has alice as blocked" || bad "the block event never arrived"

step "3. A blocked customer cannot send money or open accounts"
BEFORE=$(acct "$A" balance.amount)
T=$(new_transfer "$ALICE" "$A" "$B" 50.00); settle "$T"
check "plain transfer FAILED" "$(tf "$T" status)" FAILED
check "reason is CUSTOMER_BLOCKED" "$(tf "$T" failureCode)" CUSTOMER_BLOCKED
T=$(new_transfer "$ALICE" "$A" "$B" 1500.00); settle "$T"
check "risk-reviewed transfer FAILED" "$(tf "$T" status)" FAILED
check "reason is CUSTOMER_BLOCKED" "$(tf "$T" failureCode)" CUSTOMER_BLOCKED
check "no hold was created for it" "$(db account "select count(*) from fund_hold where transfer_id = '$T'")" 0
check "nothing is reserved" "$(acct "$A" reserved.amount)" 0.00
check "alice's balance did not move" "$(acct "$A" balance.amount)" "$BEFORE"
check "opening an account is refused" "$(open_account "$ALICE" "$ALICE_ID" | jq -r .type)" "urn:nextbank:problem:customer-blocked"

step "4. A blocked customer still receives money and can read"
T=$(new_transfer "$BOB" "$B" "$A" 20.00); settle "$T"
check "bob -> alice COMPLETED" "$(tf "$T" status)" COMPLETED
check "alice was credited" "$(acct "$A" balance.amount)" "$(awk -v b="$BEFORE" 'BEGIN{printf "%.2f", b + 20}')"
check "alice can still read her account" "$(body -o /dev/null -w '%{http_code}' -H "$(H "$ALICE")" "$ACC/api/v1/accounts/$A")" 200

step "5. The operator unblocks alice and she can send again"
check "the operator's unblock call" "$(set_block unblock)" 200
until_true 30 blocked_in_account f && ok "account-service now has alice as not blocked" || bad "the unblock event never arrived"
T=$(new_transfer "$ALICE" "$A" "$B" 30.00); settle "$T"
check "plain transfer COMPLETED again" "$(tf "$T" status)" COMPLETED

step "6. Invariants"
check "the ledger sums to zero" "$(db account "select coalesce(sum(amount),0) from ledger_entry")" 0.00
check "no customer is overdrawn" "$(db account "select count(*) from account where kind = 'CUSTOMER' and balance < 0")" 0
check "no transfer is stuck PENDING" "$(db transfer "select count(*) from transfer where status = 'PENDING'")" 0

echo; echo "Result: $PASS passed, $FAIL failed   (logs: $LOG)"
[ "$FAIL" -eq 0 ]
