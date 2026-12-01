#!/bin/bash
# nextBank — run the whole thing locally: the five services and the web app, in one terminal.
#
# Prerequisites: `make up` (infrastructure) and `make build` (service jars). Ctrl-C stops everything this script started.
#
#   scripts/run-local.sh          # then open http://127.0.0.1:4200
set -u
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "Missing .env: run 'make up' first"; exit 2; }
env_value() { grep "^$1=" .env | cut -d= -f2; }
export NEXTBANK_DB_PASSWORD="$(env_value NEXTBANK_DB_PASSWORD)"
export TRANSFER_CLIENT_SECRET="$(env_value TRANSFER_CLIENT_SECRET)" RISK_CLIENT_SECRET="$(env_value RISK_CLIENT_SECRET)"
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=eu-west-1
LOG=${TMPDIR:-/tmp}/nextbank-run; mkdir -p "$LOG"

curl -s -m 3 http://127.0.0.1:8180/realms/nextbank/.well-known/openid-configuration | grep -q issuer \
  || { echo "The sign-in service (Keycloak) is not running: run 'make up' first"; exit 2; }
for s in account transfer customer risk notification; do
  [ -f "services/$s-service/target/$s-service-0.0.1-SNAPSHOT.jar" ] || { echo "Missing the $s service jar: run 'make build' first"; exit 2; }
done
[ -d frontend/node_modules ] || (cd frontend && npm ci) || exit 1

declare -A PID
cleanup() { trap - EXIT INT TERM; echo; echo "Stopping..."; for s in "${!PID[@]}"; do kill "${PID[$s]}" 2>/dev/null; done; wait 2>/dev/null; }
trap cleanup EXIT INT TERM
start() { java -jar "services/$1-service/target/$1-service-0.0.1-SNAPSHOT.jar" --spring.profiles.active=local --server.port="$2" > "$LOG/$1.log" 2>&1 & PID[$1]=$!; }
up() { for _ in $(seq 1 90); do curl -s -m 2 "$1/actuator/health" | grep -q '"UP"' && return 0; sleep 1; done; return 1; }

start account 8080; start transfer 8081; start notification 8082; start customer 8083; start risk 8084
for entry in account:8080 transfer:8081 notification:8082 customer:8083 risk:8084; do
  name=${entry%%:*}; port=${entry##*:}
  up "http://127.0.0.1:$port" && echo "  $name service is up (:$port)" || { echo "  $name failed to start; see $LOG/$name.log"; exit 1; }
done
echo
echo "Everything is running.  Web app: http://127.0.0.1:4200   Emails: http://127.0.0.1:8025   (logs: $LOG)"
echo "Sign in as alice, bob (customers) or ops (operator); the password is NEXTBANK_DEMO_PASSWORD in .env. Ctrl-C to stop."
echo
cd frontend && npm start
