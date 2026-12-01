#!/bin/bash
# nextBank — security demo (Phase 6).
#
# Runs the REAL account and transfer services against the REAL local Keycloak and tries to break them: forged and
# tampered tokens, wrong audience, privilege escalation, reading another customer's data, moving money out of an
# account you do not own, and the Authorization Code + PKCE flow. Prints PASS/FAIL for each check.
#
# Prerequisites: `make up`, `make build`, and curl, jq, psql, openssl, uuidgen. Starts and stops only its own processes.
#
#   scripts/demo-security.sh
set -u
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "Missing .env: run 'make up' first"; exit 2; }
env_value() { grep "^$1=" .env | cut -d= -f2; }
export NEXTBANK_DB_PASSWORD="$(env_value NEXTBANK_DB_PASSWORD)" PGPASSWORD="$(env_value NEXTBANK_DB_PASSWORD)"
export TRANSFER_CLIENT_SECRET="$(env_value TRANSFER_CLIENT_SECRET)"
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=eu-west-1
DEMO_PASSWORD="$(env_value NEXTBANK_DEMO_PASSWORD)"

ACC=http://127.0.0.1:8080; TRF=http://127.0.0.1:8081; KC=http://127.0.0.1:8180
REALM=$KC/realms/nextbank/protocol/openid-connect
REDIRECT=http://127.0.0.1:8765/callback
LOG=${TMPDIR:-/tmp}/nextbank-demo-security; mkdir -p "$LOG"

PASS=0; FAIL=0
declare -A PID
ok()   { echo "   PASS  $1"; PASS=$((PASS+1)); }
bad()  { echo "   FAIL  $1"; FAIL=$((FAIL+1)); }
check() { if [ "$2" = "$3" ]; then ok "$1 ($2)"; else bad "$1: expected '$3' but got '$2'"; fi; }
step() { echo; echo "== $*"; }

start() { java -jar "services/$1-service/target/$1-service-0.0.1-SNAPSHOT.jar" --spring.profiles.active=local --server.port="$2" > "$LOG/$1.log" 2>&1 & PID[$1]=$!; }
cleanup() { for s in "${!PID[@]}"; do kill "${PID[$s]}" 2>/dev/null; wait "${PID[$s]}" 2>/dev/null; done; }
trap cleanup EXIT
up() { for _ in $(seq 1 90); do curl -s -m 2 "$1/actuator/health" | grep -q '"UP"' && return 0; sleep 1; done; return 1; }
until_true() { local t=$1; shift; for _ in $(seq 1 "$t"); do "$@" && return 0; sleep 1; done; return 1; }

tok() { scripts/kc-token.sh user "$1"; }
claim() { scripts/kc-token.sh claims "$1" | jq -r "$2"; }
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }       # status code only
body() { curl -s "$@"; }
b64url() { base64 -w0 | tr '+/' '-_' | tr -d '='; }
H() { echo "Authorization: Bearer $1"; }
JSON='Content-Type: application/json'

# ---- API helpers (token passed explicitly so each call shows WHO is acting) --------------------------------------
open_account() { body -X POST $ACC/api/v1/accounts -H "$JSON" -H "$(H "$1")" -d "{\"customerId\":\"$2\",\"currency\":\"EUR\"}" | jq -r '.id // empty'; }
fund() { code -X POST "$ACC/api/v1/accounts/$2/fundings" -H "$JSON" -H "$(H "$1")" -H "Idempotency-Key: $(uuidgen)" -d "{\"amount\":{\"amount\":\"$3\",\"currency\":\"EUR\"}}"; }
balance() { body -H "$(H "$(tok ops)")" "$ACC/api/v1/accounts/$1" | jq -r '.balance.amount'; }
new_transfer() { # token from to amount [extra-json-fields] -> transfer id
  body -X POST $TRF/api/v1/transfers -H "$JSON" -H "$(H "$1")" -H "Idempotency-Key: ${6:-$(uuidgen)}" \
       -d "{\"fromAccountId\":\"$2\",\"toAccountId\":\"$3\",\"amount\":{\"amount\":\"$4\",\"currency\":\"EUR\"}${5:-}}" | jq -r '.id // empty'; }
transfer_field() { body -H "$(H "$(tok ops)")" "$TRF/api/v1/transfers/$1" | jq -r ".$2"; }
is_terminal() { [ "$(transfer_field "$1" status)" != "PENDING" ]; }

step "0. Starting the account and transfer services (profile 'local', real Keycloak)"
curl -s -m 3 "$KC/realms/nextbank/.well-known/openid-configuration" | grep -q issuer || { echo "Keycloak is not running at $KC: run 'make up'"; exit 2; }
start account 8080; start transfer 8081
up $ACC && up $TRF && echo "   both services are UP" || { echo "   a service failed to start; see $LOG"; exit 1; }

ALICE=$(tok alice); BOB=$(tok bob); OPS=$(tok ops)
ALICE_ID=$(claim "$ALICE" .sub); BOB_ID=$(claim "$BOB" .sub)
SERVICE=$(curl -s -X POST $REALM/token -d grant_type=client_credentials -d client_id=transfer-service --data-urlencode "client_secret=$TRANSFER_CLIENT_SECRET" | jq -r .access_token)
A=$(open_account "$OPS" "$ALICE_ID"); B=$(open_account "$OPS" "$BOB_ID"); fund "$OPS" "$A" 100.00 >/dev/null
echo "   alice=$ALICE_ID owns account $A (100.00)   bob=$BOB_ID owns account $B (0.00)"

step "1. Authentication: tokens that must NOT work"
check "no token (account)" "$(code $ACC/api/v1/accounts/$A)" 401
check "no token (transfer)" "$(code $TRF/api/v1/transfers/$(uuidgen))" 401
check "garbage token" "$(code -H "$(H not.a.jwt)" $ACC/api/v1/accounts/$A)" 401
H64=${ALICE%%.*}; REST=${ALICE#*.}; P64=${REST%%.*}; SIG=${REST#*.}
check "tampered signature" "$(code -H "$(H "$H64.$P64.${SIG:0:-6}AAAAAA")" $ACC/api/v1/accounts/$A)" 401
FORGED=$(scripts/kc-token.sh claims "$ALICE" | jq -c '.realm_access.roles=["admin"]' | b64url)
check "payload edited to claim admin (signature no longer matches)" "$(code -H "$(H "$H64.$FORGED.$SIG")" $ACC/api/v1/admin/accounts/$A/freeze -X POST)" 401
NONE_HEADER=$(printf '{"alg":"none","typ":"JWT"}' | b64url)
check "unsigned token (alg none) claiming admin" "$(code -H "$(H "$NONE_HEADER.$FORGED.")" $ACC/api/v1/accounts/$A)" 401
check "token minted for ANOTHER service (service token at the transfer API)" "$(code -H "$(H "$SERVICE")" $TRF/api/v1/transfers/$(uuidgen))" 401
check "response is a problem document that does not say why" \
  "$(body -H "$(H not.a.jwt)" $ACC/api/v1/accounts/$A | jq -r '.type + " | " + .detail')" \
  "urn:nextbank:problem:unauthenticated | A valid bearer access token is required."
check "a genuine token works" "$(code -H "$(H "$ALICE")" $ACC/api/v1/accounts/$A)" 200

step "2. Roles: what each kind of caller may do"
check "alice opens an account for HERSELF" "$(code -X POST $ACC/api/v1/accounts -H "$JSON" -H "$(H "$ALICE")" -d "{\"customerId\":\"$ALICE_ID\",\"currency\":\"EUR\"}")" 201
check "alice cannot open one in BOB's name" "$(code -X POST $ACC/api/v1/accounts -H "$JSON" -H "$(H "$ALICE")" -d "{\"customerId\":\"$BOB_ID\",\"currency\":\"EUR\"}")" 403
check "a customer cannot create money" "$(fund "$ALICE" "$A" 1000000.00)" 403
check "balance is unchanged after that attempt" "$(balance "$A")" 100.00
check "the operator can fund" "$(fund "$OPS" "$A" 0.01)" 201
check "a customer cannot use admin operations" "$(code -X POST -H "$(H "$ALICE")" $ACC/api/v1/admin/accounts/$A/freeze)" 403
check "the operator can freeze" "$(code -X POST -H "$(H "$OPS")" $ACC/api/v1/admin/accounts/$A/freeze)" 200
check "the operator can unfreeze" "$(code -X POST -H "$(H "$OPS")" $ACC/api/v1/admin/accounts/$A/unfreeze)" 200
LEDGER_BODY="{\"transferId\":\"$(uuidgen)\",\"initiatedBy\":\"$ALICE_ID\",\"fromAccountId\":\"$A\",\"toAccountId\":\"$B\",\"amount\":{\"amount\":\"1.00\",\"currency\":\"EUR\"}}"
check "a customer token cannot reach the internal ledger" "$(code -X POST $ACC/internal/v1/ledger/transfers -H "$JSON" -H "$(H "$ALICE")" -d "$LEDGER_BODY")" 403
check "not even the operator can reach the internal ledger" "$(code -X POST $ACC/internal/v1/ledger/transfers -H "$JSON" -H "$(H "$OPS")" -d "$LEDGER_BODY")" 403
check "the service account cannot use the customer API" "$(code -H "$(H "$SERVICE")" $ACC/api/v1/accounts/$A)" 403
check "the service account CAN call the ledger (client credentials)" "$(code -X POST $ACC/internal/v1/ledger/transfers -H "$JSON" -H "$(H "$SERVICE")" -d "$LEDGER_BODY")" 201
check "an operator cannot start a transfer: nobody moves money they do not own" "$(code -X POST $TRF/api/v1/transfers -H "$JSON" -H "$(H "$OPS")" -H "Idempotency-Key: $(uuidgen)" -d "{\"fromAccountId\":\"$A\",\"toAccountId\":\"$B\",\"amount\":{\"amount\":\"1.00\",\"currency\":\"EUR\"}}")" 403

step "3. Object-level authorisation (BOLA): bob versus alice's data"
ALICE=$(tok alice); BOB=$(tok bob); OPS=$(tok ops)   # access tokens last 5 minutes: refresh
MISSING=$(uuidgen)
check "bob reads alice's account: 404" "$(code -H "$(H "$BOB")" $ACC/api/v1/accounts/$A)" 404
check "...and the answer is the same as for an account that does not exist" \
  "$(body -H "$(H "$BOB")" $ACC/api/v1/accounts/$A | jq -r '.type + .title')" \
  "$(body -H "$(H "$BOB")" $ACC/api/v1/accounts/$MISSING | jq -r '.type + .title')"
check "bob reads alice's transaction history: 404" "$(code -H "$(H "$BOB")" $ACC/api/v1/accounts/$A/transactions)" 404
check "alice reads her own history" "$(code -H "$(H "$ALICE")" $ACC/api/v1/accounts/$A/transactions)" 200
T_ALICE=$(new_transfer "$ALICE" "$A" "$B" 1.00)
until_true 30 is_terminal "$T_ALICE"
check "alice's own transfer completes" "$(transfer_field "$T_ALICE" status)" COMPLETED
check "bob reads alice's transfer: 404" "$(code -H "$(H "$BOB")" $TRF/api/v1/transfers/$T_ALICE)" 404
check "the operator may read it" "$(code -H "$(H "$OPS")" $TRF/api/v1/transfers/$T_ALICE)" 200

step "4. Theft through the real chain: bob tries to move money out of alice's account"
ALICE=$(tok alice); BOB=$(tok bob); OPS=$(tok ops)
BEFORE_A=$(balance "$A"); BEFORE_B=$(balance "$B")
T_THEFT=$(new_transfer "$BOB" "$A" "$B" 50.00)
check "the request itself is ACCEPTED (ownership is decided by the ledger, which owns that data)" "$([ -n "$T_THEFT" ] && echo accepted)" accepted
until_true 30 is_terminal "$T_THEFT"
check "the ledger refuses: transfer FAILED" "$(transfer_field "$T_THEFT" status)" FAILED
check "reason" "$(transfer_field "$T_THEFT" failureCode)" NOT_AUTHORIZED
check "alice's balance is untouched" "$(balance "$A")" "$BEFORE_A"
check "bob's balance is untouched" "$(balance "$B")" "$BEFORE_B"
T_FORGE=$(new_transfer "$BOB" "$A" "$B" 50.00 ",\"initiatedBy\":\"$ALICE_ID\"")
until_true 30 is_terminal "$T_FORGE"
check "claiming to be alice in the request body is ignored: recorded initiator is bob" \
  "$(psql -h 127.0.0.1 -U transfer_svc -d transfer_db -Atc "select initiated_by from transfer where id = '$T_FORGE'")" "$BOB_ID"
check "...and it fails too" "$(transfer_field "$T_FORGE" status)" FAILED
KEY=$(uuidgen)
T_A2=$(new_transfer "$ALICE" "$A" "$B" 2.00 "" "$KEY")
T_B2=$(new_transfer "$BOB" "$A" "$B" 2.00 "" "$KEY")
check "bob reusing alice's Idempotency-Key gets his OWN transfer, not hers" "$([ "$T_A2" != "$T_B2" ] && echo different)" different
until_true 30 is_terminal "$T_B2"
check "bob's copy of that request still fails" "$(transfer_field "$T_B2" status)" FAILED
check "money is conserved across all the attacks" "$(psql -h 127.0.0.1 -U account_svc -d account_db -Atc 'select coalesce(sum(balance),0) from account')" 0.00

step "5. Authorization Code flow with PKCE (what the Angular app will use)"
# A FRESH cookie jar per login: with a shared one Keycloak would reuse the SSO session and skip the login form.
login_code() { # code_challenge -> prints the authorization code
  local jar url action
  jar=$(mktemp)
  url="$REALM/auth?client_id=nextbank-web&response_type=code&scope=openid&redirect_uri=$REDIRECT&state=s&code_challenge=$1&code_challenge_method=S256"
  action=$(curl -s -c "$jar" -b "$jar" "$url" | grep -o 'action="[^"]*"' | head -1 | sed 's/^action="//; s/"$//; s/&amp;/\&/g')
  [ -n "$action" ] || { rm -f "$jar"; return 1; }
  curl -s -i -c "$jar" -b "$jar" -X POST "$action" -d username=alice --data-urlencode "password=$DEMO_PASSWORD" \
    | grep -i '^location:' | tr -d '\r' | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p'
  rm -f "$jar"
}
exchange() { curl -s -X POST $REALM/token -d grant_type=authorization_code -d client_id=nextbank-web -d "code=$1" -d "redirect_uri=$REDIRECT" ${2:+-d "code_verifier=$2"}; }
new_verifier() { openssl rand -base64 60 | tr -dc 'A-Za-z0-9' | head -c 64; }
challenge_of() { printf '%s' "$1" | openssl dgst -sha256 -binary | b64url; }

V1=$(new_verifier); CODE1=$(login_code "$(challenge_of "$V1")")
[ -n "$CODE1" ] && ok "login presents a form and redirects back with a one-time authorization code" || bad "no authorization code"
check "exchanging the code WITHOUT the verifier fails (a stolen code is useless)" "$(exchange "$CODE1" | jq -r .error)" invalid_grant

V2=$(new_verifier); CODE2=$(login_code "$(challenge_of "$V2")")
check "exchanging the code with a WRONG verifier fails" "$(exchange "$CODE2" "$(new_verifier)" | jq -r .error)" invalid_grant

V3=$(new_verifier); CODE3=$(login_code "$(challenge_of "$V3")")
PKCE_TOKEN=$(exchange "$CODE3" "$V3" | jq -r .access_token)
[ -n "$PKCE_TOKEN" ] && [ "$PKCE_TOKEN" != null ] && ok "the CORRECT verifier yields an access token" || bad "no token with the correct verifier"
check "that token carries alice's identity" "$(claim "$PKCE_TOKEN" .sub)" "$ALICE_ID"
check "the API accepts it: alice reads her account" "$(code -H "$(H "$PKCE_TOKEN")" $ACC/api/v1/accounts/$A)" 200
check "the same authorization code cannot be used twice" "$(exchange "$CODE3" "$V3" | jq -r .error)" invalid_grant

NOPKCE=$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' "$REALM/auth?client_id=nextbank-web&response_type=code&scope=openid&redirect_uri=$REDIRECT&state=s2")
if echo "$NOPKCE" | grep -qE 'error=|^400'; then ok "an authorization request WITHOUT a code_challenge is refused (PKCE is mandatory)"; else bad "PKCE not enforced: $NOPKCE"; fi
check "the SPA client cannot use the password grant" "$(curl -s -X POST $REALM/token -d grant_type=password -d client_id=nextbank-web -d username=alice --data-urlencode "password=$DEMO_PASSWORD" | jq -r .error)" unauthorized_client

step "6. Audit trail and log hygiene"
DENIED_LINES=$(grep -c 'audit outcome=DENIED' "$LOG/account.log" "$LOG/transfer.log" | awk -F: '{s+=$2} END {print s}')
[ "$DENIED_LINES" -ge 5 ] && ok "$DENIED_LINES denied attempts were recorded in the audit log" || bad "audit log has only $DENIED_LINES denied entries"
grep -q "subject=$BOB_ID" "$LOG/account.log" "$LOG/transfer.log" && ok "denials name the acting subject" || bad "no denial names bob"
LEAKS=$(grep -c -E 'eyJ[A-Za-z0-9_-]{10,}' "$LOG/account.log" "$LOG/transfer.log" | awk -F: '{s+=$2} END {print s}')
check "no access token appears in any log line" "$LEAKS" 0
check "the demo password never appears in a log" "$(grep -c -F "$DEMO_PASSWORD" "$LOG/account.log" "$LOG/transfer.log" | awk -F: '{s+=$2} END {print s}')" 0

step "7. Secrets hygiene of the repository"
check ".env is not tracked" "$(git ls-files --error-unmatch .env >/dev/null 2>&1 && echo tracked || echo untracked)" untracked
check "the demo password is in no tracked file" "$(git grep -c -F "$DEMO_PASSWORD" 2>/dev/null | wc -l | tr -d ' ')" 0
check "the client secret is in no tracked file" "$(git grep -c -F "$TRANSFER_CLIENT_SECRET" 2>/dev/null | wc -l | tr -d ' ')" 0
check "no private key is tracked" "$(git grep -c 'BEGIN .*PRIVATE KEY' -- . ':!scripts/demo-security.sh' 2>/dev/null | wc -l | tr -d ' ')" 0

echo; echo "=========== RESULT: $PASS passed, $FAIL failed ==========="
[ "$FAIL" = 0 ]
