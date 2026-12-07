#!/bin/sh
set -eu

psql --username "${POSTGRES_USER:-postgres}" --dbname "$POSTGRES_DB" --set=ON_ERROR_STOP=1 <<'SQL'
\getenv database POSTGRES_DB
\getenv app_password DB_PASSWORD
\getenv migrator_password DB_MIGRATION_PASSWORD

BEGIN;
CREATE ROLE uniclass_app LOGIN PASSWORD :'app_password';
CREATE ROLE uniclass_migrator LOGIN PASSWORD :'migrator_password';
REVOKE CONNECT, TEMPORARY ON DATABASE :"database" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"database" TO uniclass_app, uniclass_migrator;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO uniclass_app;
GRANT USAGE, CREATE ON SCHEMA public TO uniclass_migrator;
COMMIT;
SQL
