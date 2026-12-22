#!/bin/sh
set -eu

# O entrypoint oficial executa esta inicialização apenas em um volume de dados novo.
# Os valores são repassados por variáveis psql e escapados com format('%L'), não interpolados como SQL.
: "${STOCKFLOW_DB_PASSWORD:?Missing runtime password}"
: "${STOCKFLOW_MIGRATION_PASSWORD:?Missing migration password}"

psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set=ON_ERROR_STOP=1 \
  --set=app_password="$STOCKFLOW_DB_PASSWORD" \
  --set=migration_password="$STOCKFLOW_MIGRATION_PASSWORD" <<'SQL'
-- Papéis com privilégio mínimo; somente o migrator é dono do schema.
SELECT format('CREATE ROLE stockflow_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD %L', :'app_password') \gexec
SELECT format('CREATE ROLE stockflow_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD %L', :'migration_password') \gexec

REVOKE CONNECT ON DATABASE stockflow FROM PUBLIC;
GRANT CONNECT ON DATABASE stockflow TO stockflow_app, stockflow_migrator;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA stockflow AUTHORIZATION stockflow_migrator;
REVOKE ALL ON SCHEMA stockflow FROM PUBLIC;
GRANT USAGE ON SCHEMA stockflow TO stockflow_app;

-- Novas tabelas de negócio recebem apenas DML. Histórico do Flyway e auditoria têm regras mais estritas nas migrations.
ALTER DEFAULT PRIVILEGES FOR ROLE stockflow_migrator IN SCHEMA stockflow
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stockflow_app;
ALTER DEFAULT PRIVILEGES FOR ROLE stockflow_migrator IN SCHEMA stockflow
    GRANT USAGE, SELECT ON SEQUENCES TO stockflow_app;
SQL
