#!/bin/bash
# nextBank — browser end-to-end test of the Angular app (Playwright + Chromium).
#
# Starts the REAL account, transfer, customer and risk services, then drives the app through a real browser: Keycloak
# login (Authorization Code + PKCE), registering a profile, an operator funding an account, transfers (plain and
# risk-reviewed), a refusal, and the screens a customer must not reach.
#
# Prerequisites: `make up`, `make build`, and `npm ci` + `npx playwright install chromium` in frontend/.
#
#   scripts/e2e-frontend.sh
#   SCREENSHOTS=1 scripts/e2e-frontend.sh   # also refreshes the pictures in assets/screenshots used by the README
set -u
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "Missing .env: run 'make up' first"; exit 2; }
env_value() { grep "^$1=" .env | cut -d= -f2; }
export NEXTBANK_DB_PASSWORD="$(env_value NEXTBANK_DB_PASSWORD)"
export TRANSFER_CLIENT_SECRET="$(env_value TRANSFER_CLIENT_SECRET)" RISK_CLIENT_SECRET="$(env_value RISK_CLIENT_SECRET)"
export NEXTBANK_DEMO_PASSWORD="$(env_value NEXTBANK_DEMO_PASSWORD)"
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=eu-west-1
LOG=${TMPDIR:-/tmp}/nextbank-e2e; mkdir -p "$LOG"

declare -A PID
start() { java -jar "services/$1-service/target/$1-service-0.0.1-SNAPSHOT.jar" --spring.profiles.active=local --server.port="$2" > "$LOG/$1.log" 2>&1 & PID[$1]=$!; }
cleanup() { for s in "${!PID[@]}"; do kill "${PID[$s]}" 2>/dev/null; wait "${PID[$s]}" 2>/dev/null; done; }
trap cleanup EXIT
up() { for _ in $(seq 1 90); do curl -s -m 2 "$1/actuator/health" | grep -q '"UP"' && return 0; sleep 1; done; return 1; }

curl -s -m 3 http://127.0.0.1:8180/realms/nextbank/.well-known/openid-configuration | grep -q issuer || { echo "Keycloak is not running: run 'make up'"; exit 2; }
start account 8080; start transfer 8081; start customer 8083; start risk 8084
for p in 8080 8081 8083 8084; do up "http://127.0.0.1:$p" || { echo "service on :$p failed to start; see $LOG"; exit 1; }; done
echo "services are UP; running the browser test"
cd frontend && npx playwright test
