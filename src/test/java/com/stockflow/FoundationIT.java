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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.TimeUnit;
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
    void browserUiHasIsolatedCookieSessionAndOriginGuard() throws Exception {
        var entry=get("/");
        assertThat(entry.statusCode()).isEqualTo(302);
        assertThat(entry.headers().firstValue("Location")).contains("/ui/index.html");
        var html=get("/ui/index.html");
        assertThat(html.statusCode()).isEqualTo(200);
        assertThat(html.body()).contains("StockFlow", "/ui/app.js");
        assertThat(html.headers().firstValue("Content-Security-Policy").orElseThrow()).contains("default-src 'none'", "frame-ancestors 'none'");
        assertThat(html.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(get("/ui/app.js").statusCode()).isEqualTo(200);

        UUID tenant=UUID.randomUUID();
        String email="ui-"+tenant+"@example.com", password="browser-session-test-password";
        identities.provision(tenant,"Browser UI","America/Recife",email,password,"ui-test");
        var body=Map.of("companyId",tenant.toString(),"email",email,"password",password);
        String origin="http://localhost:"+port;
        // Sites externos e submissões de formulário não podem usar o cookie da UI.
        assertThat(browserSession("login",body,null,false,origin).statusCode()).isEqualTo(403);
        assertThat(browserSession("login",body,null,true,"https://example.org").statusCode()).isEqualTo(403);
        // O caminho alternativo codificado nunca pode escapar da guarda de origem.
        var encoded=HttpRequest.newBuilder(URI.create(origin+"/ui/sess%69on/login"))
                .header("Origin","https://example.org").header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        var blocked=HttpClient.newHttpClient().send(encoded,HttpResponse.BodyHandlers.ofString());
        assertThat(blocked.statusCode()).isIn(400,401,403,404);
        assertThat(blocked.headers().firstValue("Set-Cookie")).isEmpty();
        var login=browserSession("login",body,null,true,origin);
        assertThat(login.statusCode()).isEqualTo(200);
        String set=login.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(set).contains("stockflow_ui_refresh=", "Path=/ui/session", "HttpOnly", "Secure", "SameSite=Strict");
        assertThat(login.body()).doesNotContain("refreshToken");
        String token=json.readTree(login.body()).path("accessToken").asText();
        assertThat(call("GET","/me",token,null,200).path("companyId").asText()).isEqualTo(tenant.toString());
        String cookie=set.split(";",2)[0];
        var cookieOnly=HttpRequest.newBuilder(URI.create(origin+"/api/v1/products")).header("Cookie",cookie).GET().build();
        assertThat(HttpClient.newHttpClient().send(cookieOnly,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);

        var refreshed=browserSession("refresh",null,cookie,true,origin);
        assertThat(refreshed.statusCode()).isEqualTo(200);
        String rotated=refreshed.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
        assertThat(rotated).isNotEqualTo(cookie);
        var replay=browserSession("refresh",null,cookie,true,origin);
        assertThat(replay.statusCode()).isEqualTo(401);
        assertThat(browserSession("refresh",null,rotated,true,origin).statusCode()).isEqualTo(401);
        var logout=browserSession("logout",null,rotated,true,origin);
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(logout.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
    }

    private HttpResponse<String> browserSession(String action,Object body,String cookie,boolean marker,String origin) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/ui/session/"+action))
                .header("Origin",origin);
        if(marker)builder.header("X-StockFlow-UI","1");
        if(cookie!=null)builder.header("Cookie",cookie);
        if(body!=null)builder.header("Content-Type","application/json");
        return HttpClient.newHttpClient().send(builder.POST(body==null?HttpRequest.BodyPublishers.noBody():
                HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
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
        call("GET","/alerts",ta,null,200);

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

    private String owner(UUID tenant,String label) throws Exception {
        String email="stock-"+tenant+"@example.com",password="inventory-test-password";
        identities.provision(tenant,label,"America/Recife",email,password,"stock-test");
        return login(tenant,email,password,200).path("accessToken").asText();
    }
    private String member(UUID tenant,String owner,String role) throws Exception {
        String email=role.toLowerCase()+"-"+tenant+"@example.com",password="inventory-test-password";
        var invitation=call("POST","/memberships",owner,Map.of("email",email,"role",role),201);
        call("POST","/auth/invitations/accept",null,Map.of("inviteToken",invitation.path("inviteToken").asText(),"password",password),204);
        return login(tenant,email,password,200).path("accessToken").asText();
    }
    private String defaultLocation(String token) throws Exception {
        var locations=call("GET","/locations",token,null,200);
        assertThat(locations.path("totalElements").asLong()).isEqualTo(1);
        assertThat(locations.path("items").get(0).path("name").asText()).isEqualTo("Principal");
        return locations.path("items").get(0).path("id").asText();
    }
    private JsonNode stockProduct(String token,String sku,String tracking,boolean managed,boolean fractional) throws Exception {
        return call("POST","/products",token,Map.of("name","Produto "+sku,"stockManaged",managed,"trackingMode",tracking,
                "initialVariant",Map.of("sku",sku,"baseUnit",fractional?"m":"un","fractionalAllowed",fractional)),201);
    }
    private static String variantId(JsonNode product) {return product.path("variants").get(0).path("id").asText();}
    private Map<String,Object> move(String type,String variant,String location,String qty) {
        return new HashMap<>(Map.of("type",type,"variantId",variant,"locationId",location,"quantity",qty,"reason","Teste de estoque"));
    }
    private Map<String,Object> with(Map<String,Object> body,String field,Object value) {
        var copy=new HashMap<>(body);copy.put(field,value);return copy;
    }
    private JsonNode record(String token,Map<String,Object> body,int status) throws Exception {
        return keyed("POST","/movements",token,UUID.randomUUID().toString(),body,status);
    }
    private JsonNode keyed(String method,String path,String token,String key,Object body,int expected) throws Exception {
        var response=send(method,path,token,key,body);
        assertThat(response.statusCode()).as(method+" "+path+" status").isEqualTo(expected);
        return response.body().isBlank()?null:json.readTree(response.body());
    }
    private HttpResponse<String> send(String method,String path,String token,String key,Object body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1"+path)).timeout(Duration.ofSeconds(30));
        if(token!=null)builder.header("Authorization","Bearer "+token);
        if(key!=null)builder.header("Idempotency-Key",key);
        if(body!=null)builder.header("Content-Type","application/json");
        return HttpClient.newHttpClient().send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private String balance(String token,String variant,String location) throws Exception {
        var positions=call("GET","/inventory?variantId="+variant+"&locationId="+location,token,null,200);
        assertThat(positions.path("totalElements").asLong()).isEqualTo(1);
        return positions.path("items").get(0).path("quantity").asText();
    }

    @Test
    void exactStockTransferReversalAndCatalogGuards() throws Exception {
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        String ta=owner(a,"Tecidos"),tb=owner(b,"Outra loja"),loc=defaultLocation(ta),other=defaultLocation(tb);
        String dst=call("POST","/locations",ta,Map.of("name","Depósito"),201).path("id").asText();
        call("POST","/locations",ta,Map.of("name","principal"),409);
        var product=stockProduct(ta,"TEC-01","NONE",true,true);String v=variantId(product),pid=product.path("id").asText();
        var initial=move("IN",v,loc,"10.500");String key=UUID.randomUUID().toString();
        keyed("POST","/movements",ta,null,initial,400);
        var first=keyed("POST","/movements",ta,key,initial,201);
        var replay=keyed("POST","/movements",ta,key,with(initial,"quantity","10.5"),201);
        assertThat(replay).isEqualTo(first);
        keyed("POST","/movements",ta,key,with(initial,"quantity","11"),409);
        assertThat(balance(ta,v,loc)).isEqualTo("10.5");
        keyed("POST","/movements",tb,key,initial,404);
        record(ta,move("OUT",v,other,"1"),404);
        record(ta,move("OUT",v,loc,"11"),409);
        record(ta,with(initial,"quantity",5),400);
        record(ta,with(initial,"quantity","0.0000001"),422);
        record(ta,with(initial,"tenantId",b.toString()),400);
        var transfer=record(ta,with(move("TRANSFER",v,loc,"2.5"),"destinationLocationId",dst),201);
        assertThat(balance(ta,v,loc)).isEqualTo("8");assertThat(balance(ta,v,dst)).isEqualTo("2.5");
        assertThat(transfer.path("lines").size()).isEqualTo(2);
        // Reversão parcial da transferência precisa das duas pernas iguais; retry não duplica.
        String sourcePos=transfer.path("lines").get(0).path("positionId").asText(),destPos=transfer.path("lines").get(1).path("positionId").asText();
        String revPath="/movements/"+transfer.path("id").asText()+"/reversals";
        var revBody=Map.of("reason","Corrigir transferência","lines",List.of(Map.of("positionId",sourcePos,"quantity","1"),Map.of("positionId",destPos,"quantity","1.0")));
        keyed("POST",revPath,ta,UUID.randomUUID().toString(),Map.of("reason","Inválido","lines",List.of(Map.of("positionId",sourcePos,"quantity","1"))),422);
        String revKey=UUID.randomUUID().toString();
        var reversal=keyed("POST",revPath,ta,revKey,revBody,201);
        assertThat(keyed("POST",revPath,ta,revKey,revBody,201)).isEqualTo(reversal);
        assertThat(balance(ta,v,loc)).isEqualTo("9");assertThat(balance(ta,v,dst)).isEqualTo("1.5");
        keyed("POST",revPath,ta,UUID.randomUUID().toString(),Map.of("reason","Excedente","lines",List.of(Map.of("positionId",sourcePos,"quantity","2"),Map.of("positionId",destPos,"quantity","2"))),409);
        assertThat(balance(ta,v,dst)).isEqualTo("1.5");
        // Arquivamento e mudanças que reinterpretem histórico são bloqueados.
        call("PATCH","/products/"+pid,ta,Map.of("stockManaged",false),409);
        call("PATCH","/products/"+pid,ta,Map.of("active",false),409);
        call("PATCH","/variants/"+v,ta,Map.of("sku","NOVO"),409);
        call("PATCH","/variants/"+v,ta,Map.of("baseUnit","cm"),409);
        call("PATCH","/locations/"+dst,ta,Map.of("active",false),409);
        String minimum="/variants/"+v+"/minimum-stock/"+loc;
        assertThat(call("GET",minimum,ta,null,200).path("minimumQuantity").asText()).isEqualTo("0");
        assertThat(call("PUT",minimum,ta,Map.of("minimumQuantity","2.500"),200).path("minimumQuantity").asText()).isEqualTo("2.5");
        call("GET",minimum,tb,null,404);
        record(ta,with(move("ADJUST",v,loc,"0.5"),"adjustmentDirection","INCREASE"),201);
        assertThat(balance(ta,v,loc)).isEqualTo("9.5");
        assertThat(call("GET","/movements",ta,null,200).path("totalElements").asLong()).isEqualTo(4);
        call("GET","/movements/"+first.path("id").asText(),tb,null,404);
        assertThat(call("GET","/inventory",tb,null,200).path("totalElements").asLong()).isZero();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user,'stockflow.movement_lines','UPDATE')",Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user,'stockflow.movements','DELETE')",Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user,'stockflow.idempotency_records','DELETE')",Boolean.class)).isFalse();
    }

    private String lot(String token,String variant,String code,LocalDate expires) throws Exception {
        var body=new HashMap<String,Object>(Map.of("variantId",variant,"lotCode",code));if(expires!=null)body.put("expiresOn",expires.toString());
        return call("POST","/batches",token,body,201).path("id").asText();
    }
    @Test
    void expiryFefoAndManualOnlyTracking() throws Exception {
        var a=UUID.randomUUID();String ta=owner(a,"Mercado"),loc=defaultLocation(ta);
        LocalDate today=LocalDate.now(ZoneId.of("America/Recife"));
        String v=variantId(stockProduct(ta,"LEITE","EXPIRY",true,false));
        call("POST","/batches",ta,Map.of("variantId",v,"lotCode","SEM-DATA"),422);
        String late=lot(ta,v,"LATE",today.plusDays(8)),early=lot(ta,v,"EARLY",today.plusDays(2)),expired=lot(ta,v,"EXPIRED",today.minusDays(1));
        call("POST","/batches",ta,Map.of("variantId",v,"lotCode","early","expiresOn",today.plusDays(2).toString()),409);
        record(ta,move("IN",v,loc,"1"),422);
        record(ta,with(move("IN",v,loc,"1.5"),"batchId",early),422);
        record(ta,with(move("IN",v,loc,"5"),"batchId",late),201);
        record(ta,with(move("IN",v,loc,"3"),"batchId",early),201);
        record(ta,with(move("IN",v,loc,"1"),"batchId",expired),409);
        var expiredAdjustment=with(with(move("ADJUST",v,loc,"4"),"batchId",expired),"adjustmentDirection","INCREASE");
        record(ta,expiredAdjustment,201);
        record(ta,with(move("OUT",v,loc,"1"),"batchId",expired),409);
        var fefo=record(ta,move("OUT",v,loc,"5"),201);
        assertThat(fefo.path("lines").size()).isEqualTo(2);
        assertThat(fefo.path("lines").get(0).path("delta").asText()).isEqualTo("-3");
        assertThat(fefo.path("lines").get(0).path("allocation").asText()).isEqualTo("FEFO_ASSUMED");
        var earlyPosition=call("GET","/inventory?batchId="+early,ta,null,200).path("items").get(0);
        assertThat(fefo.path("lines").get(0).path("positionId").asText()).isEqualTo(earlyPosition.path("id").asText());
        assertThat(earlyPosition.path("quantity").asText()).isEqualTo("0");
        // Saldo físico vencido não completa saída automática; tentativa inteira volta ao estado anterior.
        record(ta,move("OUT",v,loc,"4"),409);
        assertThat(call("GET","/inventory?batchId="+late,ta,null,200).path("items").get(0).path("quantity").asText()).isEqualTo("3");
        assertThat(call("GET","/inventory?batchId="+expired,ta,null,200).path("items").get(0).path("quantity").asText()).isEqualTo("4");
        record(ta,with(move("DISCARD",v,loc,"4"),"batchId",expired),201);
        String other=variantId(stockProduct(ta,"OUTRO","LOT",true,false));
        record(ta,with(move("IN",other,loc,"1"),"batchId",late),422);
        record(ta,move("OUT",other,loc,"1"),422);
        String manual=variantId(stockProduct(ta,"MANUAL","EXPIRY",false,false)),manualLot=lot(ta,manual,"MANUAL-1",today.plusDays(1));
        record(ta,with(move("IN",manual,loc,"1"),"batchId",manualLot),409);
        assertThat(call("GET","/inventory?variantId="+manual,ta,null,200).path("totalElements").asLong()).isZero();
    }

    @Test
    void concurrentOperationsAndRoleRules() throws Exception {
        var a=UUID.randomUUID();String ta=owner(a,"Concorrência"),loc=defaultLocation(ta);
        String op=member(a,ta,"OPERATOR"),viewer=member(a,ta,"VIEWER");
        String v=variantId(stockProduct(ta,"CONC","NONE",true,false));
        record(viewer,move("IN",v,loc,"10"),403);
        record(op,with(move("ADJUST",v,loc,"10"),"adjustmentDirection","INCREASE"),403);
        record(op,move("DISCARD",v,loc,"1"),403);
        record(op,move("IN",v,loc,"10"),201);
        assertThat(balance(viewer,v,loc)).isEqualTo("10");
        // Duas vendas simultâneas disputam o mesmo saldo, cada uma com uma chave diferente.
        var sale=move("OUT",v,loc,"7");
        var one=concurrent(op,UUID.randomUUID().toString(),sale);
        var two=concurrent(op,UUID.randomUUID().toString(),sale);
        assertThat(List.of(one.get(30,TimeUnit.SECONDS).statusCode(),two.get(30,TimeUnit.SECONDS).statusCode())).containsExactlyInAnyOrder(201,409);
        assertThat(balance(ta,v,loc)).isEqualTo("3");
        // Duas requisições simultâneas com a mesma chave criam apenas um movimento.
        String key=UUID.randomUUID().toString();var retry=move("OUT",v,loc,"2");
        var three=concurrent(op,key,retry);var four=concurrent(op,key,retry);
        var x=three.get(30,TimeUnit.SECONDS);var y=four.get(30,TimeUnit.SECONDS);
        assertThat(x.statusCode()).isEqualTo(201);assertThat(y.statusCode()).isEqualTo(201);
        assertThat(json.readTree(x.body())).isEqualTo(json.readTree(y.body()));
        assertThat(balance(ta,v,loc)).isEqualTo("1");
        assertThat(call("GET","/movements",viewer,null,200).path("totalElements").asLong()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stockflow.stock_positions WHERE tenant_id=?",Long.class,a)).isEqualTo(1);
    }
    private CompletableFuture<HttpResponse<String>> concurrent(String token,String key,Object body) {
        return CompletableFuture.supplyAsync(()->{try{return send("POST","/movements",token,key,body);}catch(Exception e){throw new java.util.concurrent.CompletionException(e);}});
    }

    private Map<String,Object> observation(String variant,String loc,String lot,String qty) {
        return new HashMap<>(Map.of("variantId",variant,"locationId",loc,"batchId",lot,"observedQuantity",qty));
    }
    private JsonNode inspect(String token,Map<String,Object> input,int status) throws Exception {
        return keyed("POST","/inspections",token,UUID.randomUUID().toString(),input,status);
    }
    private JsonNode onlyAlert(String token) throws Exception {
        var alerts=call("GET","/alerts",token,null,200);
        assertThat(alerts.path("totalElements").asLong()).isEqualTo(1);
        return alerts.path("items").get(0);
    }
    private void scanAt(UUID tenant,java.time.Instant when) {
        new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(status->{
            inventoryRepository.lockTenant(tenant,true).orElseThrow();
            expirationRepository.reconcile(tenant,null,when);
        });
    }
    @Autowired private org.springframework.transaction.PlatformTransactionManager txManager;
    @Autowired private com.stockflow.inventory.application.InventoryRepository inventoryRepository;
    @Autowired private com.stockflow.expiration.application.ExpirationRepository expirationRepository;
    @Autowired private com.stockflow.expiration.infrastructure.scheduling.ExpirationScheduler expirationScheduler;

    @Test
    void manualExpirationInspectionIdempotencyAndEpisodes() throws Exception {
        UUID tenant=UUID.randomUUID(),other=UUID.randomUUID();
        String token=owner(tenant,"Bebidas"),foreign=owner(other,"Outra empresa"),loc=defaultLocation(token);
        String op=member(tenant,token,"OPERATOR"),viewer=member(tenant,token,"VIEWER");
        var product=stockProduct(token,"MAN-VAL","EXPIRY",false,false);
        String v=variantId(product),pid=product.path("id").asText();
        LocalDate today=LocalDate.now(ZoneId.of("America/Recife"));
        String b=lot(token,v,"A",today.plusDays(10));
        assertThat(call("GET","/alerts",token,null,200).path("totalElements").asLong()).isZero();
        var body=observation(v,loc,b,"5");
        keyed("POST","/inspections",op,null,body,400);
        inspect(viewer,body,403);inspect(foreign,body,404);
        inspect(op,with(body,"observedQuantity",5),400);
        inspect(op,with(body,"observedQuantity","1.5"),422);
        inspect(op,with(body,"tenantId",other.toString()),400);
        String key=UUID.randomUUID().toString();
        var first=keyed("POST","/inspections",op,key,body,201);
        assertThat(keyed("POST","/inspections",op,key,with(body,"observedQuantity","5.000"),201)).isEqualTo(first);
        keyed("POST","/inspections",op,key,with(body,"observedQuantity","6"),409);
        assertThat(call("GET","/inspections",viewer,null,200).path("totalElements").asLong()).isEqualTo(1);
        call("GET","/inspections/"+first.path("id").asText(),foreign,null,404);
        assertThat(call("GET","/inventory",token,null,200).path("totalElements").asLong()).isZero();
        var alert=onlyAlert(viewer);String alertId=alert.path("id").asText();
        assertThat(alert.path("recordedQuantity").isNull()).isTrue();assertThat(alert.path("observedQuantity").asText()).isEqualTo("5");
        assertThat(alert.path("severity").asText()).isEqualTo("ATTENTION");
        assertThat(alert.path("episode").asLong()).isEqualTo(1);
        call("POST","/alerts/"+alertId+"/acknowledgement",viewer,null,403);
        call("POST","/alerts/"+alertId+"/acknowledgement",foreign,null,404);
        var ack=call("POST","/alerts/"+alertId+"/acknowledgement",op,null,200);
        assertThat(ack.path("state").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(call("POST","/alerts/"+alertId+"/acknowledgement",op,null,200)).isEqualTo(ack);
        expirationScheduler.scan();assertThat(onlyAlert(token)).isEqualTo(ack);

        // Avança data civil no fuso Recife: exatos dois dias e, depois, vencido.
        var later=today.plusDays(8).atStartOfDay(ZoneId.of("America/Recife")).toInstant();
        scanAt(tenant,later);var escalated=onlyAlert(token);
        assertThat(escalated.path("id").asText()).isEqualTo(alertId);
        assertThat(escalated.path("severity").asText()).isEqualTo("URGENT");
        assertThat(escalated.path("state").asText()).isEqualTo("OPEN");assertThat(escalated.path("stale").asBoolean()).isTrue();
        scanAt(tenant,today.plusDays(10).atStartOfDay(ZoneId.of("America/Recife")).toInstant());
        assertThat(onlyAlert(token).path("severity").asText()).isEqualTo("CRITICAL");
        var localMidnight=today.plusDays(11).atStartOfDay(ZoneId.of("America/Recife")).toInstant();
        // Já é o dia seguinte em UTC, mas a validade segue o calendário civil da empresa.
        scanAt(tenant,localMidnight.minusSeconds(1));
        assertThat(onlyAlert(token).path("severity").asText()).isEqualTo("CRITICAL");
        scanAt(tenant,localMidnight);
        assertThat(onlyAlert(token).path("severity").asText()).isEqualTo("EXPIRED");

        call("PATCH","/products/"+pid,token,Map.of("active",false),409);
        call("PATCH","/products/"+pid,token,Map.of("stockManaged",true),409);
        call("PATCH","/variants/"+v,token,Map.of("fractionalAllowed",true),409);
        inspect(op,with(body,"observedQuantity","0"),201);
        assertThat(call("GET","/alerts",token,null,200).path("totalElements").asLong()).isZero();
        assertThat(call("GET","/alerts?state=RESOLVED",token,null,200).path("totalElements").asLong()).isEqualTo(1);
        call("POST","/alerts/"+alertId+"/acknowledgement",op,null,409);
        inspect(op,body,201);var reopened=onlyAlert(token);
        assertThat(reopened.path("episode").asLong()).isEqualTo(2);
        assertThat(reopened.path("id").asText()).isNotEqualTo(alertId);
        assertThat(call("GET","/alerts",foreign,null,200).path("totalElements").asLong()).isZero();
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user,'stockflow.inspections','UPDATE')",Boolean.class)).isFalse();
    }

    @Test
    void managedExpirationDivergencePolicyAndMinimumStock() throws Exception {
        UUID tenant=UUID.randomUUID();String token=owner(tenant,"Varejo"),loc=defaultLocation(token),op=member(tenant,token,"OPERATOR");
        var product=stockProduct(token,"VAL-SALDO","EXPIRY",true,true);
        String v=variantId(product),pid=product.path("id").asText();
        LocalDate today=LocalDate.now(ZoneId.of("America/Recife"));
        String b=lot(token,v,"L1",today.plusDays(20));
        var base=call("GET","/products/"+pid+"/expiration-policy",token,null,200);
        assertThat(base.path("preventiveDays").asInt()).isEqualTo(30);
        var policy=Map.of("preventiveDays",40,"attentionDays",25,"urgentDays",21,"criticalDays",1,"staleDays",5);
        call("PUT","/products/"+pid+"/expiration-policy",op,policy,403);
        call("PUT","/products/"+pid+"/expiration-policy",token,with(new HashMap<String,Object>(policy),"criticalDays",21),422);
        call("PUT","/products/"+pid+"/expiration-policy",token,policy,200);
        record(token,with(move("IN",v,loc,"5"),"batchId",b),201);
        var alert=onlyAlert(token);assertThat(alert.path("severity").asText()).isEqualTo("URGENT");
        assertThat(alert.path("recordedQuantity").asText()).isEqualTo("5");
        var obs=observation(v,loc,b,"2.5");inspect(op,obs,201);
        assertThat(balance(token,v,loc)).isEqualTo("5");
        record(token,with(move("OUT",v,loc,"5"),"batchId",b),201);
        alert=onlyAlert(token);
        assertThat(alert.path("recordedQuantity").asText()).isEqualTo("0");
        assertThat(alert.path("observedQuantity").asText()).isEqualTo("2.5");
        inspect(op,with(obs,"observedQuantity","0"),201);
        assertThat(call("GET","/alerts",token,null,200).path("totalElements").asLong()).isZero();
        // Mínimo é avaliado na soma contábil por variante/local; não depende da observação.
        String min="/variants/"+v+"/minimum-stock/"+loc;
        call("PUT",min,token,Map.of("minimumQuantity","3"),200);
        alert=onlyAlert(token);assertThat(alert.path("type").asText()).isEqualTo("LOW_STOCK");
        assertThat(alert.path("recordedQuantity").asText()).isEqualTo("0");
        record(token,with(move("IN",v,loc,"3"),"batchId",b),201);
        alert=onlyAlert(token);assertThat(alert.path("type").asText()).isEqualTo("EXPIRATION");
        inspect(op,with(obs,"observedQuantity","0"),201);
        assertThat(onlyAlert(token).path("recordedQuantity").asText()).isEqualTo("3");
        record(token,with(move("OUT",v,loc,"1"),"batchId",b),201);
        assertThat(call("GET","/alerts",token,null,200).path("totalElements").asLong()).isEqualTo(2);
        call("PATCH","/company",token,Map.of("stockAlertEnabled",false),200);
        assertThat(onlyAlert(token).path("type").asText()).isEqualTo("EXPIRATION");
        call("PATCH","/company",token,Map.of("stockAlertEnabled",true),200);
        assertThat(call("GET","/alerts",token,null,200).path("totalElements").asLong()).isEqualTo(2);
    }

    @Test
    void exportsReportsWithPhotosAndTenantBoundaries() throws Exception {
        UUID tenant=UUID.randomUUID(),other=UUID.randomUUID();
        String token=owner(tenant,"Comércio Relatório"),foreign=owner(other,"Empresa Estranha"),loc=defaultLocation(token);
        String op=member(tenant,token,"OPERATOR"),viewer=member(tenant,token,"VIEWER");
        LocalDate today=LocalDate.now(ZoneId.of("America/Recife"));
        String cat=call("POST","/categories",token,Map.of("name","Laticínios"),201).path("id").asText();
        String foreignCat=call("POST","/categories",foreign,Map.of("name","Privado"),201).path("id").asText();
        var product=call("POST","/products",token,Map.of("name","Queijo São João","categoryId",cat,"stockManaged",false,"trackingMode","EXPIRY",
                "initialVariant",Map.of("sku","PDF-01","baseUnit","un","fractionalAllowed",false)),201);
        String v=variantId(product),pid=product.path("id").asText();
        String b=lot(token,v,"LOTE-PDF",today.plusDays(1)),outside=lot(token,v,"FORA-DO-PERIODO",today.plusDays(20)),empty=lot(token,v,"SEM-EVIDENCIA",today.plusDays(1));
        inspect(op,observation(v,loc,b,"5"),201);inspect(op,observation(v,loc,outside,"2"),201);
        var png=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(40,20,BufferedImage.TYPE_INT_RGB),"png",png);
        upload("/products/"+pid+"/image",token,png.toByteArray(),204);
        String query="?from="+today+"&to="+today.plusDays(1);
        String path="/reports/expirations"+query+"&locationId="+loc+"&categoryId="+cat;
        assertThat(get("/api/v1/reports/expirations"+query).statusCode()).isEqualTo(401);
        download(path,op,403);download(path,foreign,404);
        download("/reports/expirations"+query+"&categoryId="+foreignCat,token,404);
        download("/reports/expirations",token,422);
        download("/reports/expirations?from="+today+"&to="+today.plusDays(367),token,422);
        download("/reports/expirations"+query+"&tenantId="+other,token,400);
        var attachment=download(path,viewer,200);
        assertThat(attachment.headers().firstValue("Content-Type").orElse("")).contains("application/pdf");
        assertThat(attachment.headers().firstValue("Content-Disposition").orElse("")).contains("attachment","stockflow-validade");
        assertThat(attachment.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        try(var pdf=org.apache.pdfbox.Loader.loadPDF(attachment.body())){
            String text=new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertThat(text).contains("Comércio Relatório","Queijo São João","LOTE-PDF","Crítico","Observação")
                    .doesNotContain("FORA-DO-PERIODO","SEM-EVIDENCIA","Empresa Estranha");
            boolean hasPhoto=false;
            for(var key:pdf.getPage(0).getResources().getXObjectNames())
                if(pdf.getPage(0).getResources().getXObject(key) instanceof org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject)hasPhoto=true;
            assertThat(hasPhoto).isTrue();
        }
        String csv=new String(download(path+"&format=csv",viewer,200).body(),StandardCharsets.UTF_8);
        assertThat(csv).contains("\"LOTE-PDF\"","\"\""+","+"\"5\"").doesNotContain("FORA-DO-PERIODO","SEM-EVIDENCIA");
        String emptyCsv=new String(download("/reports/expirations"+query+"&format=csv",foreign,200).body(),StandardCharsets.UTF_8);
        assertThat(emptyCsv.lines().count()).isEqualTo(1);

        // As consultas históricas e correntes usam a mesma fronteira tenant e datas inclusivas.
        String managed=variantId(stockProduct(token,"REL-SALDO","NONE",true,true));
        record(token,move("IN",managed,loc,"10"),201);
        var discarded=record(token,move("DISCARD",managed,loc,"4"),201);
        String movement=discarded.path("id").asText(),position=discarded.path("lines").get(0).path("positionId").asText();
        keyed("POST","/movements/"+movement+"/reversals",token,UUID.randomUUID().toString(),
                Map.of("reason","Correção de descarte","lines",List.of(Map.of("positionId",position,"quantity","1"))),201);
        String hist="?from="+today+"&to="+today+"&format=csv";
        String inventory=new String(download("/reports/inventory?format=csv",viewer,200).body(),StandardCharsets.UTF_8);
        assertThat(inventory).contains("REL-SALDO","\"7\"").doesNotContain("PDF-01");
        String movements=new String(download("/reports/movements"+hist,viewer,200).body(),StandardCharsets.UTF_8);
        assertThat(movements).contains("IN","DISCARD","REVERSAL","\"-4\"");
        String losses=new String(download("/reports/losses"+hist,viewer,200).body(),StandardCharsets.UTF_8);
        assertThat(losses).contains("DISCARD","REVERSAL","\"4\"","\"-1\"").doesNotContain("\"IN\"");
        String inspections=new String(download("/reports/inspections"+hist,viewer,200).body(),StandardCharsets.UTF_8);
        assertThat(inspections).contains("LOTE-PDF","FORA-DO-PERIODO","Sem saldo gerenciado");
        for(String route:List.of("/reports/inventory","/reports/movements?from="+today+"&to="+today,
                "/reports/losses?from="+today+"&to="+today,"/reports/inspections?from="+today+"&to="+today)){
            try(var pdf=org.apache.pdfbox.Loader.loadPDF(download(route,token,200).body())){
                assertThat(pdf.getNumberOfPages()).isPositive();
                assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(pdf)).contains("Comércio Relatório");
            }
        }
        // Fixture em volume: a API deve falhar explicitamente e não truncar o histórico.
        jdbc.update("""
            INSERT INTO inspections(id,tenant_id,variant_id,location_id,batch_id,observed_quantity,observed_at,observed_by_user_id,stock_managed,notes)
            SELECT gen_random_uuid(),?,?,?, ?,0,now(),(SELECT user_id FROM memberships WHERE tenant_id=? AND role='OWNER' LIMIT 1),false,'fixture'
            FROM generate_series(1,1000)
            """,tenant,UUID.fromString(v),UUID.fromString(loc),UUID.fromString(b),tenant);
        var excessive=download("/reports/inspections"+hist,viewer,422);
        assertThat(json.readTree(excessive.body()).path("code").asText()).isEqualTo("REPORT_LIMIT");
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

    // Chamadas externas nunca usam JWT de um funcionário como identidade da integração.
    private HttpResponse<String> integrationRequest(String method,String path,String apiKey,String jwt,String retry,Object body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1"+path)).timeout(Duration.ofSeconds(30));
        if(apiKey!=null)builder.header("X-API-Key",apiKey);
        if(jwt!=null)builder.header("Authorization","Bearer "+jwt);
        if(retry!=null)builder.header("Idempotency-Key",retry);
        if(body!=null)builder.header("Content-Type","application/json");
        return HttpClient.newHttpClient().send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private JsonNode external(String method,String path,String apiKey,String retry,Object body,int expected) throws Exception {
        var response=integrationRequest(method,path,apiKey,null,retry,body);
        assertThat(response.statusCode()).as(method+" "+path+" status: "+response.body()).isEqualTo(expected);
        return response.body().isBlank()?null:json.readTree(response.body());
    }
    private Map<String,Object> keyInput(List<String> scopes){
        return Map.of("label","PDV de teste","scopes",scopes,"expiresAt",java.time.Instant.now().plus(Duration.ofDays(30)).toString());
    }
    private Map<String,Object> sale(String externalId,String eventType,String location,String original,List<Map<String,Object>> items){
        var body=new HashMap<String,Object>(Map.of("externalEventId",externalId,"eventType",eventType,"locationId",location,"items",items));
        if(original!=null)body.put("originalExternalEventId",original);
        return body;
    }
    private Map<String,Object> saleItem(String sku,String qty,String batch){
        var item=new HashMap<String,Object>(Map.of("sku",sku,"quantity",qty));if(batch!=null)item.put("batchId",batch);return item;
    }
    @Test
    void authenticatesScopedIntegrationsAndProcessesAtomicSalesWithDurableRetries() throws Exception {
        var tenant=UUID.randomUUID();var other=UUID.randomUUID();
        String token=owner(tenant,"Mercado PDV"),foreign=owner(other,"Outro PDV"),loc=defaultLocation(token),otherLoc=defaultLocation(foreign);
        String operator=member(tenant,token,"OPERATOR");
        List<String> scopes=List.of("catalog:read","stock:read","stock:write","batch:read","alerts:read","sales:write");
        call("POST","/api-keys",operator,keyInput(scopes),403);
        call("POST","/api-keys",token,keyInput(List.of("sales:write","sales:write")),422);
        var issued=call("POST","/api-keys",token,keyInput(scopes),201);
        String key=issued.path("secret").asText(),id=issued.path("metadata").path("id").asText();
        assertThat(key).startsWith("sfk_");
        assertThat(call("GET","/api-keys/"+id,token,null,200).toString()).doesNotContain(key,"secret");
        assertThat(call("GET","/api-keys",token,null,200).toString()).doesNotContain(key,"secret");
        call("GET","/api-keys/"+id,foreign,null,404);
        String digest=jdbc.queryForObject("SELECT secret_hash FROM api_key_credentials WHERE api_key_id=?",String.class,UUID.fromString(id));
        assertThat(digest).matches("[0-9a-f]{64}").isNotEqualTo(key);
        var otherKey=call("POST","/api-keys",foreign,keyInput(scopes),201).path("secret").asText();
        var catalogOnly=call("POST","/api-keys",token,keyInput(List.of("catalog:read")),201).path("secret").asText();
        external("GET","/products",catalogOnly,null,null,200);
        external("GET","/inventory",catalogOnly,null,null,403);
        external("GET","/api-keys",key,null,null,403);
        external("GET","/me",key,null,null,403);
        external("GET","/reports/inventory",key,null,null,403);
        assertThat(integrationRequest("GET","/products",key,token,null,null).statusCode()).isEqualTo(401);
        external("GET","/products","sfk_invalid",null,null,401);
        String fake=key.substring(0,key.length()-2)+(key.charAt(key.length()-2)=='A'?"B":"A")+key.substring(key.length()-1);
        external("GET","/products",fake,null,null,401);

        // Produtos comuns e perecíveis: mesma lógica de movimento já usada por funcionários.
        String a=variantId(stockProduct(token,"A-PLAIN","NONE",true,true));
        String b=variantId(stockProduct(token,"Z-EXP","EXPIRY",true,false));
        LocalDate today=LocalDate.now(ZoneId.of("America/Recife"));
        String early=lot(token,b,"EARLY",today.plusDays(2)),late=lot(token,b,"LATE",today.plusDays(5));
        String entryRetry=UUID.randomUUID().toString();
        var entry=move("IN",a,loc,"10.5");
        var entryResult=external("POST","/movements",key,entryRetry,entry,201);
        assertThat(external("POST","/movements",key,entryRetry,entry,201)).isEqualTo(entryResult);
        external("POST","/movements",key,UUID.randomUUID().toString(),move("DISCARD",a,loc,"1"),403);
        record(token,with(move("IN",b,loc,"2"),"batchId",early),201);
        record(token,with(move("IN",b,loc,"5"),"batchId",late),201);
        external("GET","/batches/"+early,key,null,null,200);
        external("GET","/batches/"+early,otherKey,null,null,404);
        external("GET","/alerts",key,null,null,200);
        external("GET","/inventory?locationId="+otherLoc,key,null,null,404);

        var fail=sale("failed-sale","SALE",loc,null,List.of(saleItem("A-PLAIN","1",null),saleItem("Z-EXP","100",null)));
        String failedRetry=UUID.randomUUID().toString();
        external("POST","/integrations/sales",key,failedRetry,fail,409);
        assertThat(balance(token,a,loc)).isEqualTo("10.5");
        external("GET","/integrations/sales?externalEventId=failed-sale",key,null,null,404);
        var body=sale("sale-1","SALE",loc,null,List.of(saleItem("A-PLAIN","2.5",null),saleItem("Z-EXP","3",null)));
        String retry=UUID.randomUUID().toString();
        external("POST","/integrations/sales",catalogOnly,retry,body,403);
        keyed("POST","/integrations/sales",token,retry,body,403);
        var result=external("POST","/integrations/sales",key,retry,body,201);
        assertThat(result.path("movementIds").size()).isEqualTo(2);
        assertThat(balance(token,a,loc)).isEqualTo("8");
        assertThat(call("GET","/inventory?batchId="+early,token,null,200).path("items").get(0).path("quantity").asText()).isEqualTo("0");
        assertThat(call("GET","/inventory?batchId="+late,token,null,200).path("items").get(0).path("quantity").asText()).isEqualTo("4");
        String movement=result.path("movementIds").get(0).asText();
        assertThat(jdbc.queryForObject("SELECT actor_type FROM movements WHERE id=?",String.class,UUID.fromString(movement))).isEqualTo("INTEGRATION");
        assertThat(jdbc.queryForObject("SELECT actor_id FROM movements WHERE id=?",UUID.class,UUID.fromString(movement))).isEqualTo(UUID.fromString(id));
        assertThat(external("POST","/integrations/sales",key,retry,body,201)).isEqualTo(result);
        String alias=UUID.randomUUID().toString();
        var reordered=sale("sale-1","SALE",loc,null,List.of(saleItem("Z-EXP","3.0",null),saleItem("a-plain","2.5000",null)));
        assertThat(external("POST","/integrations/sales",key,alias,reordered,201)).isEqualTo(result);
        external("POST","/integrations/sales",key,alias,sale("sale-2","SALE",loc,null,List.of(saleItem("A-PLAIN","1",null))),409);
        external("GET","/integrations/sales?externalEventId=sale-1",otherKey,null,null,404);
        String secondSalesKey=call("POST","/api-keys",token,keyInput(List.of("sales:write")),201).path("secret").asText();
        external("GET","/integrations/sales?externalEventId=sale-1",secondSalesKey,null,null,404);
        external("POST","/integrations/sales",secondSalesKey,UUID.randomUUID().toString(),sale("foreign-return","RETURN",loc,"sale-1",List.of(saleItem("A-PLAIN","1",null))),404);
        external("POST","/integrations/sales",key,UUID.randomUUID().toString(),sale("numeric","SALE",loc,null,List.of(Map.of("sku","A-PLAIN","quantity",1))),400);
        assertThat(call("GET","/integrations/sales?externalEventId=sale-1&integrationId="+id,token,null,200)).isEqualTo(result);

        // Rotação invalida o segredo antigo, mas preserva eventos e idempotência da integração lógica.
        var rotated=call("POST","/api-keys/"+id+"/rotation",token,Map.of("expiresAt",java.time.Instant.now().plus(Duration.ofDays(30)).toString()),200);
        String next=rotated.path("secret").asText();
        assertThat(next).isNotEqualTo(key);assertThat(rotated.path("metadata").path("id").asText()).isEqualTo(id);
        external("GET","/products",key,null,null,401);
        assertThat(external("POST","/integrations/sales",next,UUID.randomUUID().toString(),body,201)).isEqualTo(result);
        assertThat(external("POST","/movements",next,entryRetry,entry,201)).isEqualTo(entryResult);
        external("POST","/integrations/sales",next,UUID.randomUUID().toString(),sale("excess","RETURN",loc,"sale-1",List.of(saleItem("A-PLAIN","3",null))),409);
        external("POST","/integrations/sales",next,UUID.randomUUID().toString(),sale("partial-cancel","CANCELLATION",loc,"sale-1",List.of(saleItem("A-PLAIN","1",null))),409);
        external("POST","/integrations/sales",next,UUID.randomUUID().toString(),sale("return","RETURN",loc,"sale-1",List.of(saleItem("A-PLAIN","1",null),saleItem("Z-EXP","1",early))),201);
        assertThat(balance(token,a,loc)).isEqualTo("9");
        var cancel=sale("cancel","CANCELLATION",loc,"sale-1",List.of(saleItem("A-PLAIN","1.5",null),saleItem("Z-EXP","2",null)));
        external("POST","/integrations/sales",next,UUID.randomUUID().toString(),cancel,201);
        assertThat(balance(token,a,loc)).isEqualTo("10.5");
        external("POST","/integrations/sales",next,UUID.randomUUID().toString(),sale("double-return","RETURN",loc,"sale-1",List.of(saleItem("Z-EXP","1",null))),409);

        // Dois retries concorrentes com IDs distintos para o mesmo evento não duplicam a baixa.
        var race=sale("race","SALE",loc,null,List.of(saleItem("A-PLAIN","1",null)));
        var f1=CompletableFuture.supplyAsync(()->{try{return external("POST","/integrations/sales",next,UUID.randomUUID().toString(),race,201);}catch(Exception e){throw new java.util.concurrent.CompletionException(e);}});
        var f2=CompletableFuture.supplyAsync(()->{try{return external("POST","/integrations/sales",next,UUID.randomUUID().toString(),race,201);}catch(Exception e){throw new java.util.concurrent.CompletionException(e);}});
        assertThat(f1.get(30,TimeUnit.SECONDS)).isEqualTo(f2.get(30,TimeUnit.SECONDS));
        assertThat(balance(token,a,loc)).isEqualTo("9.5");
        assertThat(call("GET","/audit-events",token,null,200).toString()).contains("INTEGRATION","EXTERNAL_EVENT_ACCEPTED").doesNotContain(next);
        call("DELETE","/api-keys/"+id,token,null,204);
        external("GET","/products",next,null,null,401);
        assertThat(call("GET","/integrations/sales?externalEventId=sale-1&integrationId="+id,token,null,200)).isEqualTo(result);
        call("POST","/api-keys/"+id+"/rotation",token,Map.of("expiresAt",java.time.Instant.now().plus(Duration.ofDays(30)).toString()),409);
        assertThat(jdbc.queryForObject("SELECT has_table_privilege(current_user,'stockflow.external_events','UPDATE')",Boolean.class)).isFalse();
    }

    private HttpResponse<String> get(String path) throws Exception {
        // Cliente HTTP real, sem seguir redirecionamentos para login.
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
