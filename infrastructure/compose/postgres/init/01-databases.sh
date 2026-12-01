#!/bin/bash
# One database and one owning role per service (database-per-service).
# Idempotent: runs on first initialization of the data volume (docker-entrypoint-initdb.d) and again on every
# `make up` (so a database added later, such as risk, also appears on an existing volume).
set -euo pipefail

for svc in customer account transfer notification statement risk; do
  psql -v ON_ERROR_STOP=1 -v svc="$svc" -v pw="${NEXTBANK_DB_PASSWORD}" --username "$POSTGRES_USER" --dbname postgres <<-'SQL'
    SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'svc' || '_svc', :'pw')
     WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'svc' || '_svc') \gexec
    SELECT format('CREATE DATABASE %I OWNER %I', :'svc' || '_db', :'svc' || '_svc')
     WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'svc' || '_db') \gexec
    SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC', :'svc' || '_db') \gexec
SQL
done
