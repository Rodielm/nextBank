#!/bin/bash
# The Keycloak image has no curl or wget: speak HTTP to the management port (9000) with bash alone.
set -e
exec 3<>/dev/tcp/127.0.0.1/9000
printf 'GET /health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
grep -q '"status": "UP"' <&3
