#!/bin/bash
# nextBank — saga demo (Phase 5, ADR-0013).
#
# Runs the REAL account, transfer and risk services against the REAL local Keycloak and PostgreSQL and shows what
# a risk-reviewed transfer (>= 1000.00 EUR) does when things go right and wrong: reserve -> assess -> settle, the
# compensation (release) on every refusal, risk down while the money is held, a transfer-service crash in the middle
# of a saga, a hold that expires, and the velocity rule. Prints PASS/FAIL for each check.
#
# Prerequisites: `make up`, `make build`, and curl, jq, psql, uuidgen. Starts and stops only its own processes.
# It empties the RISK service's local decision history first (local demo data only), so that earlier runs cannot
# trip the velocity and daily limits.
#
#   scripts/demo-saga.sh
set -u
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "Missing .env: run 'make up' first"; exit 2; }
env_value() { grep "^$1=" .env | cut -d= -f2; }
export NEXTBANK_DB_PASSWORD="$(env_value NEXTBANK_DB_PASSWORD)" PGPASSWORD="$(env_value NEXTBANK_DB_PASSWORD)"
export TRANSFER_CLIENT_SECRET="$(env_value TRANSFER_CLIENT_SECRET)" RISK_CLIENT_SECRET="$(env_value RISK_CLIENT_SECRET)"
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=eu-west-1

ACC=http://127.0.0.1:8080; TRF=http://127.0.0.1:8081; RSK=http://127.0.0.1:8084; KC=http://127.0.0.1:8180
LOG=${TMPDIR:-/tmp}/nextbank-demo-saga; mkdir -p "$LOG"

PASS=0; FAIL=0
declare -A PID
ok()   { echo "   PASS  $1"; PASS=$((PASS+1)); }
bad()  { echo "   FAIL  $1"; FAIL=$((FAIL+1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($2)"; else bad "$1: expected '$3' but got '$2'"; fi; }
step() { echo; echo "== $*"; }

start() { local name=$1 port=$2; shift 2
  java -jar "services/$name-service/target/$name-service-0.0.1-SNAPSHOT.jar" --spring.profiles.active=local --server.port="$port" "$@" > "$LOG/$name.log" 2>&1 &
  PID[$name]=$!; }
stop() { kill "${PID[$1]}" 2>/dev/null; wait "${PID[$1]}" 2>/dev/null; unset "PID[$1]"; }
crash() { kill -9 "${PID[$1]}" 2>/dev/null; wait "${PID[$1]}" 2>/dev/null; unset "PID[$1]"; }
cleanup() { for s in "${!PID[@]}"; do kill "${PID[$s]}" 2>/dev/null; wait "${PID[$s]}" 2>/dev/null; done; }
trap cleanup EXIT
up() { for _ in $(seq 1 90); do curl -s -m 2 "$1/actuator/health" | grep -q '"UP"' && return 0; sleep 1; done; return 1; }
until_true() { local t=$1; shift; for _ in $(seq 1 "$t"); do "$@" && return 0; sleep 1; done; return 1; }

tok() { scripts/kc-token.sh user "$1"; }
claim() { scripts/kc-token.sh claims "$1" | jq -r "$2"; }
body() { curl -s "$@"; }
H() { echo "Authorization: Bearer $1"; }
JSON='Content-Type: application/json'
db() { psql -h 127.0.0.1 -U "$1_svc" -d "$1_db" -Atc "$2"; }        # db account|transfer|risk "SQL"

open_account() { body -X POST $ACC/api/v1/accounts -H "$JSON" -H "$(H "$1")" -d "{\"customerId\":\"$2\",\"currency\":\"EUR\"}" | jq -r '.id // empty'; }
fund() { curl -s -o /dev/null -X POST "$ACC/api/v1/accounts/$2/fundings" -H "$JSON" -H "$(H "$1")" -H "Idempotency-Key: $(uuidgen)" -d "{\"amount\":{\"amount\":\"$3\",\"currency\":\"EUR\"}}"; }
acct() { body -H "$(H "$(tok ops)")" "$ACC/api/v1/accounts/$1" | jq -r ".$2"; }                  # acct ID balance.amount | reserved.amount | available.amount
new_transfer() { # token from to amount -> transfer id
  body -X POST $TRF/api/v1/transfers -H "$JSON" -H "$(H "$1")" -H "Idempotency-Key: $(uuidgen)" \
       -d "{\"fromAccountId\":\"$2\",\"toAccountId\":\"$3\",\"amount\":{\"amount\":\"$4\",\"currency\":\"EUR\"}}" | jq -r '.id // empty'; }
tf() { body -H "$(H "$(tok ops)")" "$TRF/api/v1/transfers/$1" | jq -r ".$2"; }                     # tf ID status | failureCode | stage
done_() { [ "$(tf "$1" status)" != "PENDING" ]; }
at_stage() { [ "$(tf "$1" stage)" = "$2" ]; }
settle() { until_true 90 done_ "$1" || echo "   (transfer $1 did not finish in time)"; }
hold() { db account "select $2 from fund_hold where transfer_id = '$1'"; }                      # hold ID status | count(*)
hold_is() { [ "$(hold "$1" status)" = "$2" ]; }
risk_row() { db risk "select $2 from risk_assessment where transfer_id = '$1'"; }

step "0. Starting account, transfer and risk services (profile 'local', real Keycloak and PostgreSQL)"
curl -s -m 3 "$KC/realms/nextbank/.well-known/openid-configuration" | grep -q issuer || { echo "Keycloak is not running at $KC: run 'make up'"; exit 2; }
start account 8080 --nextbank.account.hold.janitor.interval=2s
start risk 8084
start transfer 8081
up $ACC && up $RSK && up $TRF && echo "   account, risk and transfer are UP" || { echo "   a service failed to start; see $LOG"; exit 1; }
db risk "truncate risk_assessment" >/dev/null 2>&1 || { echo "   cannot reach risk_db: run 'make up' (it creates the database)"; exit 2; }

OPS=$(tok ops); ALICE=$(tok alice); BOB=$(tok bob); ERIN=$(tok erin)
ALICE_ID=$(claim "$ALICE" .sub); BOB_ID=$(claim "$BOB" .sub); ERIN_ID=$(claim "$ERIN" .sub)
A=$(open_account "$OPS" "$ALICE_ID"); B=$(open_account "$OPS" "$BOB_ID")
fund "$OPS" "$A" 30000.00; fund "$OPS" "$B" 1500.00
echo "   alice: account $A (30000.00)   bob: account $B (1500.00)   [saga threshold: 1000.00 EUR, limits: 10000.00 per transfer]"

step "1. Happy path: 1500.00 is reserved, assessed by risk and settled"
T=$(new_transfer "$ALICE" "$A" "$B" 1500.00); settle "$T"
check "transfer COMPLETED" "$(tf "$T" status)" COMPLETED
check "alice was debited" "$(acct "$A" balance.amount)" 28500.00
check "bob was credited" "$(acct "$B" balance.amount)" 3000.00
check "the hold ended SETTLED" "$(hold "$T" status)" SETTLED
check "nothing is left reserved" "$(acct "$A" reserved.amount)" 0.00
check "exactly one journal transaction moved the money" "$(db account "select count(*) from journal_transaction where reference = '$T'")" 1
check "risk approved it" "$(risk_row "$T" decision)" APPROVED

step "2. Below the threshold the plain path is used: no hold, no risk call"
T=$(new_transfer "$ALICE" "$A" "$B" 100.00); settle "$T"
check "plain transfer COMPLETED" "$(tf "$T" status)" COMPLETED
check "no fund hold was created" "$(hold "$T" 'count(*)')" 0
check "risk was not consulted" "$(db risk "select count(*) from risk_assessment where transfer_id = '$T'")" 0

step "3. Risk refuses (10000.01 > the 10000.00 limit): the money is released and the transfer fails"
BEFORE=$(acct "$A" balance.amount)
T=$(new_transfer "$ALICE" "$A" "$B" 10000.01); settle "$T"
check "transfer FAILED" "$(tf "$T" status)" FAILED
check "reason is RISK_REJECTED" "$(tf "$T" failureCode)" RISK_REJECTED
check "risk gave the specific reason" "$(risk_row "$T" reason_code)" AMOUNT_LIMIT_EXCEEDED
check "the hold was RELEASED" "$(hold "$T" status)" RELEASED
check "alice's balance is untouched" "$(acct "$A" balance.amount)" "$BEFORE"
check "nothing is left reserved" "$(acct "$A" reserved.amount)" 0.00
check "no ledger entries were written for it" "$(db account "select count(*) from journal_transaction where reference = '$T'")" 0

step "4. Not enough money: refused at the reservation, risk is never asked, nothing to release"
T=$(new_transfer "$BOB" "$B" "$A" 5000.00); settle "$T"
check "reason is INSUFFICIENT_FUNDS" "$(tf "$T" failureCode)" INSUFFICIENT_FUNDS
check "no hold was created" "$(hold "$T" 'count(*)')" 0
check "risk was never asked" "$(db risk "select count(*) from risk_assessment where transfer_id = '$T'")" 0

step "5. Moving money out of someone else's account is still refused by the ledger"
T=$(new_transfer "$ALICE" "$B" "$A" 1500.00); settle "$T"
check "reason is NOT_AUTHORIZED" "$(tf "$T" failureCode)" NOT_AUTHORIZED
check "bob's money was never held" "$(hold "$T" 'count(*)')" 0

step "6. Risk goes down while the money is held: it waits, the money stays unspendable"
C=$(open_account "$OPS" "$ALICE_ID"); fund "$OPS" "$C" 3500.00
stop risk
T6=$(new_transfer "$ALICE" "$C" "$B" 3000.00)
until_true 30 at_stage "$T6" ASSESS && ok "the transfer is waiting at stage ASSESS" || bad "the transfer never reached ASSESS (stage: $(tf "$T6" stage))"
check "it is still PENDING (risk down delays, never fails)" "$(tf "$T6" status)" PENDING
check "3000.00 is reserved" "$(acct "$C" reserved.amount)" 3000.00
check "only 500.00 is available" "$(acct "$C" available.amount)" 500.00
T=$(new_transfer "$ALICE" "$C" "$B" 600.00); settle "$T"
check "a plain transfer of 600.00 cannot spend the held money" "$(tf "$T" failureCode)" INSUFFICIENT_FUNDS
T=$(new_transfer "$ALICE" "$C" "$B" 400.00); settle "$T"
check "a plain transfer of 400.00 (within what is available) goes through" "$(tf "$T" status)" COMPLETED

step "7. The transfer service is killed (SIGKILL) in the middle of the saga, then restarted"
crash transfer
start transfer 8081; up $TRF || { echo "   transfer failed to restart"; exit 1; }
check "after the crash the transfer is still at ASSESS" "$(tf "$T6" stage)" ASSESS
check "its hold was not duplicated" "$(hold "$T6" 'count(*)')" 1
start risk 8084; up $RSK
settle "$T6"
check "once risk is back the transfer COMPLETED" "$(tf "$T6" status)" COMPLETED
check "the money moved exactly once" "$(db account "select count(*) from journal_transaction where reference = '$T6'")" 1
check "the reservation was made exactly once" "$(hold "$T6" status)" SETTLED
check "account C: 3500 - 400 - 3000" "$(acct "$C" balance.amount)" 100.00
check "nothing is left reserved on C" "$(acct "$C" reserved.amount)" 0.00

step "8. The hold expires while risk is down: the janitor gives the money back, the late approval cannot settle it"
D=$(open_account "$OPS" "$ALICE_ID"); fund "$OPS" "$D" 5000.00
stop risk
T8=$(new_transfer "$ALICE" "$D" "$B" 2000.00)
until_true 30 at_stage "$T8" ASSESS && ok "waiting at ASSESS with 2000.00 held" || bad "never reached ASSESS"
check "2000.00 is reserved" "$(acct "$D" reserved.amount)" 2000.00
db account "update fund_hold set expires_at = now() - interval '1 second' where transfer_id = '$T8'" >/dev/null
until_true 30 hold_is "$T8" RELEASED && ok "the janitor released the expired hold" || bad "the hold was not released"
check "the money is spendable again" "$(acct "$D" available.amount)" 5000.00
start risk 8084; up $RSK
settle "$T8"
check "the transfer FAILED" "$(tf "$T8" status)" FAILED
check "reason is HOLD_EXPIRED" "$(tf "$T8" failureCode)" HOLD_EXPIRED
check "no money moved" "$(acct "$D" balance.amount)" 5000.00
check "no journal transaction exists for it" "$(db account "select count(*) from journal_transaction where reference = '$T8'")" 0

step "9. Velocity: the sixth approved transfer inside the window is refused"
E=$(open_account "$OPS" "$ERIN_ID"); fund "$OPS" "$E" 9000.00
OK=0; for i in 1 2 3 4 5; do T=$(new_transfer "$ERIN" "$E" "$B" 1000.00); settle "$T"; [ "$(tf "$T" status)" = COMPLETED ] && OK=$((OK+1)); done
check "five transfers of 1000.00 completed" "$OK" 5
T=$(new_transfer "$ERIN" "$E" "$B" 1000.00); settle "$T"
check "the sixth FAILED" "$(tf "$T" status)" FAILED
check "reason is RISK_REJECTED" "$(tf "$T" failureCode)" RISK_REJECTED
check "risk says why" "$(risk_row "$T" reason_code)" VELOCITY_LIMIT_EXCEEDED
check "erin's money was given back" "$(acct "$E" balance.amount)" 4000.00

step "10. Whole-system invariants"
check "the ledger sums to zero" "$(db account "select coalesce(sum(amount),0) from ledger_entry")" 0.00
check "every account's reserved = the sum of its HELD holds" \
  "$(db account "select count(*) from account a where a.reserved <> coalesce((select sum(h.amount) from fund_hold h where h.account_id = a.id and h.status = 'HELD'), 0)")" 0
check "no hold is still HELD" "$(db account "select count(*) from fund_hold where status = 'HELD'")" 0
check "no transfer is stuck PENDING" "$(db transfer "select count(*) from transfer where status = 'PENDING'")" 0
check "no customer is overdrawn" "$(db account "select count(*) from account where kind = 'CUSTOMER' and balance < 0")" 0

echo; echo "Result: $PASS passed, $FAIL failed   (logs: $LOG)"
[ "$FAIL" -eq 0 ]
