#!/bin/bash
# Prints an access token from the LOCAL Keycloak (make up). Development helper only.
#
#   scripts/kc-token.sh user alice          # a customer   (also: bob, ops = admin)
#   scripts/kc-token.sh service             # the transfer-service service account (client credentials)
#   scripts/kc-token.sh claims <token>      # decode the claims of a token (no signature check)
set -eu
cd "$(dirname "$0")/.."
KC=${KEYCLOAK_URL:-http://127.0.0.1:8180}
REALM=$KC/realms/nextbank/protocol/openid-connect/token
env_value() { grep "^$1=" .env | cut -d= -f2; }

case "${1:-}" in
  user)
    curl -s -X POST "$REALM" -d grant_type=password -d client_id=nextbank-demo-cli \
         -d "username=$2" --data-urlencode "password=$(env_value NEXTBANK_DEMO_PASSWORD)" | jq -r '.access_token // empty'
    ;;
  service)
    curl -s -X POST "$REALM" -d grant_type=client_credentials -d client_id=transfer-service \
         --data-urlencode "client_secret=$(env_value TRANSFER_CLIENT_SECRET)" | jq -r '.access_token // empty'
    ;;
  claims)
    echo "$2" | cut -d. -f2 | tr '_-' '/+' | awk '{ while (length($0) % 4) $0 = $0 "="; print }' | base64 -d 2>/dev/null | jq .
    ;;
  *)
    sed -n '2,7p' "$0"; exit 2
    ;;
esac
