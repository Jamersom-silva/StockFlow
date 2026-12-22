package com.stockflow;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integração real: inicia PostgreSQL descartável, executa o bootstrap usado pelo Compose,
 * migra o schema, sobe o Spring Boot e verifica as fronteiras de segurança.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "stockflow.docs.enabled=false")
class FoundationIT {

    // Credenciais descartáveis de teste; não são defaults nem segredos reais.
    private static final String APP_PASSWORD = "integration-runtime-test";
    private static final String MIGRATION_PASSWORD = "integration-migration-test";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("stockflow")
            .withUsername("bootstrap")
            .withPassword("integration-bootstrap-test")
            .withEnv("STOCKFLOW_DB_PASSWORD", APP_PASSWORD)
            .withEnv("STOCKFLOW_MIGRATION_PASSWORD", MIGRATION_PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("docker/postgres/init.sh").toAbsolutePath(), 0755),
                    "/docker-entrypoint-initdb.d/10-stockflow.sh");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        // O banco isolado substitui as configurações de ambiente durante o teste.
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "stockflow_app");
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", () -> "stockflow_migrator");
        registry.add("spring.flyway.password", () -> MIGRATION_PASSWORD);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void respondsWithMinimalHealthAndBlocksBusinessEndpoints() throws Exception {
        // O health real precisa indicar UP sem expor detalhes de conexão.
        var health = get("/actuator/health");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"UP\"")
                .doesNotContain("components", "details");

        assertThat(get("/api/v1/products").statusCode()).isEqualTo(403);
        assertThat(get("/v3/api-docs").statusCode()).isEqualTo(403);
        assertThat(get("/actuator/env").statusCode()).isEqualTo(403);
    }

    @Test
    void migrationHasRunAndRuntimeRoleCannotModifySchemaOrHistory() throws Exception {
        // A conexão operacional funciona, mas não pertence ao schema e não é superusuária.
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("stockflow_app");
        assertThat(jdbc.queryForObject(
                "SELECT has_schema_privilege(current_user, 'stockflow', 'CREATE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'stockflow.flyway_schema_history', 'SELECT')",
                Boolean.class)).isFalse();

        // Apenas o papel de migrations pode consultar o histórico protegido.
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                "stockflow_migrator", MIGRATION_PASSWORD);
             var statement = connection.prepareStatement(
                     "SELECT success FROM stockflow.flyway_schema_history WHERE version = '1'");
             var result = statement.executeQuery()) {
            assertThat(result.next()).isTrue();
            assertThat(result.getBoolean("success")).isTrue();
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        // Cliente HTTP real, sem seguir redirecionamentos para login.
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
