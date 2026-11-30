#!/bin/bash
# One database and one owning role per service (database-per-service).
# Runs only on first initialization of the data volume.
set -euo pipefail

for svc in customer account transfer notification statement; do
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
    CREATE ROLE ${svc}_svc LOGIN PASSWORD '${NEXTBANK_DB_PASSWORD}';
    CREATE DATABASE ${svc}_db OWNER ${svc}_svc;
    REVOKE ALL ON DATABASE ${svc}_db FROM PUBLIC;
SQL
done
