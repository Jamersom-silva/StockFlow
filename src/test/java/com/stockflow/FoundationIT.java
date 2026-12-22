package com.stockflow;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Map;
import java.util.HashMap;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.UUID;
import com.stockflow.identity.application.IdentityService;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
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
        registry.add("stockflow.security.key-file", () -> KEY_FILE);
        registry.add("stockflow.catalog.image-directory", () -> Path.of(KEY_FILE).getParent().resolve("images").toString());
        registry.add("stockflow.security.initialize-key", () -> true);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "stockflow_app");
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", () -> "stockflow_migrator");
        registry.add("spring.flyway.password", () -> MIGRATION_PASSWORD);
    }

    private static final String KEY_FILE = keyFile();
    private static String keyFile() {
        try { return Files.createTempDirectory("stockflow-it-").resolve("private.pk8").toString(); }
        catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired private IdentityService identities;
    @Autowired private ObjectMapper json;

    @Test
    void respondsWithMinimalHealthAndBlocksBusinessEndpoints() throws Exception {
        // O health real precisa indicar UP sem expor detalhes de conexão.
        var health = get("/actuator/health");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"UP\"")
                .doesNotContain("components", "details");

        assertThat(get("/api/v1/products").statusCode()).isEqualTo(401);
        assertThat(get("/v3/api-docs").statusCode()).isEqualTo(401);
        assertThat(get("/actuator/env").statusCode()).isEqualTo(401);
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

    @Test
    void enforcesTenantBoundaryRolesAndRefreshReplayRevocation() throws Exception {
        // Cria duas empresas independentes e um funcionário por convite, sem cadastro público.
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        String ownerA = "a-" + a + "@example.com";
        String ownerB = "b-" + b + "@example.com";
        String worker = "worker-" + a + "@example.com";
        String password = "test-only-long-password";
        identities.provision(a, "Loja A", "America/Recife", ownerA, password, "test-a");
        identities.provision(b, "Loja B", "America/Recife", ownerB, password, "test-b");
        var sessionA = login(a, ownerA, password, 200);
        var sessionB = login(b, ownerB, password, 200);
        login(b, ownerA, password, 401);
        String tokenA = sessionA.path("accessToken").asText();
        String tokenB = sessionB.path("accessToken").asText();
        var meA = call("GET", "/me", tokenA, null, 200);
        var meB = call("GET", "/me", tokenB, null, 200);
        assertThat(meA.path("companyId").asText()).isEqualTo(a.toString());
        assertThat(meB.path("companyId").asText()).isEqualTo(b.toString());
        assertThat(call("GET", "/company", tokenA, null, 200).path("name").asText()).isEqualTo("Loja A");
        call("PATCH", "/memberships/"+meB.path("userId").asText(), tokenA, Map.of("role","VIEWER"), 404);
        call("PATCH", "/memberships/"+meA.path("userId").asText(), tokenA, Map.of("role","VIEWER"), 409);
        call("PATCH", "/company", tokenA, Map.of("companyId", b.toString()), 400);
        var invite = call("POST", "/memberships", tokenA, Map.of("email",worker,"role","OPERATOR"), 201);
        var acceptance = Map.of("inviteToken",invite.path("inviteToken").asText(),"password",password);
        call("POST", "/auth/invitations/accept", null, acceptance, 204);
        call("POST", "/auth/invitations/accept", null, acceptance, 401);
        var sessionWorker = login(a, worker, password, 200);
        var tokenWorker = sessionWorker.path("accessToken").asText();
        var meWorker = call("GET", "/me", tokenWorker, null, 200);
        call("GET", "/memberships", tokenWorker, null, 403);
        call("PATCH", "/company", tokenWorker, Map.of("name","No"), 403);
        assertThat(call("GET", "/memberships", tokenA, null, 200).toString()).contains(worker).doesNotContain(ownerB);
        // Reutilização do refresh rotacionado revoga inclusive o novo token.
        var refresh = Map.of("refreshToken",sessionWorker.path("refreshToken").asText());
        var next = call("POST", "/auth/refresh", null, refresh, 200);
        call("POST", "/auth/refresh", null, refresh, 401);
        call("POST", "/auth/refresh", null, Map.of("refreshToken",next.path("refreshToken").asText()), 401);
        var logout = login(a, worker, password, 200);
        var logoutBody = Map.of("refreshToken",logout.path("refreshToken").asText());
        call("POST", "/auth/logout", null, logoutBody, 204);
        call("POST", "/auth/refresh", null, logoutBody, 401);
        // Desativar e reativar não ressuscita tokens anteriores.
        var workerPath = "/memberships/"+meWorker.path("userId").asText();
        call("PATCH", workerPath, tokenA, Map.of("active",false), 200);
        call("GET", "/me", tokenWorker, null, 401);
        call("PATCH", workerPath, tokenA, Map.of("active",true), 200);
        call("GET", "/me", tokenWorker, null, 401);
        assertThat(call("GET", "/audit-events", tokenA, null, 200).toString()).contains("REFRESH_REPLAY").doesNotContain(password, tokenA, b.toString());
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user, 'stockflow.audit_events', 'UPDATE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user, 'stockflow.audit_events', 'DELETE')", Boolean.class)).isFalse();
    }

    @Test
    void catalogPreservesTenantIsolationAndBusinessRules() throws Exception {
        // Duas lojas independentes: códigos iguais são aceitos entre empresas, não dentro da mesma.
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        String password="catalog-test-password";
        String ownerA="catalog-a-"+a+"@example.com",ownerB="catalog-b-"+b+"@example.com";
        identities.provision(a,"Loja de Tecidos","America/Recife",ownerA,password,"catalog-a");
        identities.provision(b,"Loja de Bebidas","America/Recife",ownerB,password,"catalog-b");
        String ta=login(a,ownerA,password,200).path("accessToken").asText();
        String tb=login(b,ownerB,password,200).path("accessToken").asText();
        String cat=call("POST","/categories",ta,Map.of("name","Tecidos"),201).path("id").asText();
        call("POST","/categories",ta,Map.of("name"," tecidos "),409);
        String other=call("POST","/categories",tb,Map.of("name","Bebidas"),201).path("id").asText();
        var supplier=call("POST","/suppliers",ta,Map.of("name","Fornecedor A","contact","contato@example.com"),201);
        var clearContact=new HashMap<String,Object>();clearContact.put("contact",null);
        assertThat(call("PATCH","/suppliers/"+supplier.path("id").asText(),ta,clearContact,200).path("contact").isNull()).isTrue();
        assertThat(call("GET","/suppliers",tb,null,200).path("totalElements").asLong()).isZero();

        var variant=Map.of("sku","TEC-01","barcode","000123","baseUnit","m","fractionalAllowed",true,"attributes",Map.of("cor","azul"));
        var body=new HashMap<String,Object>(Map.of("name","Tecido azul","categoryId",cat,"stockManaged",true,"trackingMode","NONE","initialVariant",variant));
        var first=call("POST","/products",ta,body,201);String product=first.path("id").asText();
        String vid=first.path("variants").get(0).path("id").asText();
        assertThat(first.path("variants").get(0).path("fractionalAllowed").asBoolean()).isTrue();
        call("POST","/products",ta,body,409);
        assertThat(call("GET","/products",ta,null,200).path("totalElements").asLong()).isEqualTo(1);
        body.put("categoryId",cat);call("POST","/products",tb,body,404);
        body.put("categoryId",other);body.put("trackingMode","EXPIRY");body.put("stockManaged",false);
        var second=call("POST","/products",tb,body,201);
        String secondId=second.path("id").asText();
        assertThat(second.path("trackingMode").asText()).isEqualTo("EXPIRY");
        call("GET","/products/"+product,tb,null,404);
        call("GET","/variants/"+vid,tb,null,404);
        call("PATCH","/products/"+product,tb,Map.of("name","invasor"),404);
        call("PATCH","/products/"+product,ta,Map.of("categoryId",other),404);
        call("PATCH","/products/"+product,ta,Map.of("tenantId",b.toString()),400);
        call("PATCH","/categories/"+cat,ta,Map.of("active",false),409);
        call("PATCH","/variants/"+vid,ta,Map.of("active",false),409);
        // FK composta bloqueia inclusive referência direta incorreta no banco.
        assertThatThrownBy(()->jdbc.update("UPDATE products SET category_id=? WHERE id=?",UUID.fromString(other),UUID.fromString(product)))
                .isInstanceOf(DataIntegrityViolationException.class);
        var third=call("POST","/products/"+product+"/variants",ta,Map.of("sku","TEC-02","barcode","000123","baseUnit","un","fractionalAllowed",false),201);
        assertThat(call("GET","/products?barcode=000123",ta,null,200).path("totalElements").asLong()).isEqualTo(1);
        assertThat(call("GET","/products?sku=tec-02&size=1",ta,null,200).path("items").get(0).path("id").asText()).isEqualTo(product);
        assertThat(call("GET","/products",ta,null,200).toString()).doesNotContain(secondId);
        call("PATCH","/variants/"+vid,ta,Map.of("active",false),200);
        var clearBarcode=new HashMap<String,Object>();clearBarcode.put("barcode",null);
        assertThat(call("PATCH","/variants/"+third.path("id").asText(),ta,clearBarcode,200).path("barcode").isNull()).isTrue();
        // Operador lê, mas não cadastra nem altera produtos.
        String operator="catalog-op-"+a+"@example.com";
        var invite=call("POST","/memberships",ta,Map.of("email",operator,"role","OPERATOR"),201);
        call("POST","/auth/invitations/accept",null,Map.of("inviteToken",invite.path("inviteToken").asText(),"password",password),204);
        String op=login(a,operator,password,200).path("accessToken").asText();
        call("GET","/products/"+product,op,null,200);
        call("POST","/products",op,body,403);
        call("GET","/inventory",ta,null,403);

        // Envio/replace/download/delete real: arquivo privado, nome original ignorado e autorização por tenant.
        String imagePath="/products/"+product+"/image";
        var png=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB),"png",png);
        upload(imagePath,ta,"not an image".getBytes(StandardCharsets.UTF_8),415);
        upload(imagePath,op,png.toByteArray(),403);
        upload(imagePath,tb,png.toByteArray(),404);
        upload(imagePath,ta,png.toByteArray(),204);
        assertThat(call("GET","/products/"+product,ta,null,200).path("imageAvailable").asBoolean()).isTrue();
        var photo=download(imagePath,op,200);
        assertThat(photo.headers().firstValue("Content-Type").orElse("")).contains("image/png");
        assertThat(ImageIO.read(new java.io.ByteArrayInputStream(photo.body())).getWidth()).isEqualTo(4);
        download(imagePath,tb,404);
        upload(imagePath,ta,png.toByteArray(),204);
        Path dir=Path.of(KEY_FILE).getParent().resolve("images").resolve(a.toString());
        try(var files=Files.list(dir)){assertThat(files.count()).isEqualTo(1);}
        call("DELETE",imagePath,ta,null,204);
        download(imagePath,ta,404);
        try(var files=Files.list(dir)){assertThat(files.count()).isZero();}
        assertThat(call("GET","/products/"+product,ta,null,200).path("imageAvailable").asBoolean()).isFalse();
        // Foto e alterações estão na trilha do próprio tenant.
        assertThat(call("GET","/audit-events?action=PRODUCT_IMAGE_UPDATED",ta,null,200).path("totalElements").asLong()).isEqualTo(2);
        assertThat(call("GET","/audit-events?action=PRODUCT_IMAGE_UPDATED",tb,null,200).path("totalElements").asLong()).isZero();
    }

    private void upload(String path,String token,byte[] bytes,int expected) throws Exception {
        String boundary="stockflow-"+UUID.randomUUID();
        var body=new ByteArrayOutputStream();
        body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"../../untrusted.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);body.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1"+path))
                .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+token)
                .header("Content-Type","multipart/form-data; boundary="+boundary)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("PUT "+path).isEqualTo(expected);
    }

    private HttpResponse<byte[]> download(String path,String token,int expected) throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1"+path))
                .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+token).GET().build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as("GET "+path).isEqualTo(expected);return response;
    }

    private JsonNode login(UUID company, String email, String password, int expected) throws Exception {
        return call("POST", "/auth/login", null, Map.of("companyId",company.toString(),"email",email,"password",password), expected);
    }

    private JsonNode call(String method, String path, String token, Object body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1"+path))
                .timeout(Duration.ofSeconds(20));
        if(token!=null) builder.header("Authorization","Bearer "+token);
        if(body!=null) builder.header("Content-Type","application/json");
        var request = builder.method(method, body==null ? HttpRequest.BodyPublishers.noBody() :
                HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        var response = HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method+" "+path).isEqualTo(status);
        return response.body().isBlank() ? null : json.readTree(response.body());
    }

    private HttpResponse<String> get(String path) throws Exception {
        // Cliente HTTP real, sem seguir redirecionamentos para login.
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
