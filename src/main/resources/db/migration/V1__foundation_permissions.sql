-- O bootstrap do PostgreSQL cria o schema e dois papéis separados.
-- Esta migration protege metadados internos; tabelas de negócio começam na etapa 05.

-- PUBLIC não deve receber privilégios implícitos sobre o schema da aplicação.
REVOKE ALL ON SCHEMA stockflow FROM PUBLIC;

-- O Flyway cria seu histórico antes de executar a primeira migration.
-- O papel operacional não tem motivo para ler ou alterar versões/migrations.
REVOKE ALL ON TABLE stockflow.flyway_schema_history FROM PUBLIC, stockflow_app;
