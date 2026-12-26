package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.Transferable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import vn.dkdn.citizen.CitizenApplication;
import vn.dkdn.officer.OfficerApplication;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = CitizenApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.application.name=citizen-api", "app.upload.max-bytes=104857600",
                "FILES_RECONCILE_INITIAL_DELAY_MS=3600000", "FILES_RECONCILE_DELAY_MS=3600000"})
abstract class BackendITSupport {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String PASSWORD = UUID.randomUUID().toString();
    private static final String DB_PASSWORD = UUID.randomUUID().toString();
    private static final String CITIZEN_DB_PASSWORD = UUID.randomUUID().toString();
    private static final String OFFICER_DB_PASSWORD = UUID.randomUUID().toString();
    private static final String CITIZEN_JWT = jwtKey();
    private static final String OFFICER_JWT = jwtKey();
    private static final String S3_KEY = "integration-" + UUID.randomUUID();
    private static final String S3_SECRET = UUID.randomUUID() + UUID.randomUUID().toString();
    static final String BUCKET = "dkdn-integration";

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("dkdn").withUsername("dkdn").withPassword(DB_PASSWORD);
    static final GenericContainer<?> SEAWEED = new GenericContainer<>("chrislusf/seaweedfs:3.85")
            .withExposedPorts(8333)
            .withCopyToContainer(Transferable.of(s3Config()), "/etc/s3.json")
            .withCommand("server", "-dir=/data", "-ip=127.0.0.1", "-ip.bind=0.0.0.0", "-s3",
                    "-s3.config=/etc/s3.json", "-volume.max=16", "-master.volumeSizeLimitMB=128");
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    static final S3Client S3;
    private static ConfigurableApplicationContext officerContext;

    private static String s3Config() {
        return "{\"identities\":[{\"name\":\"integration\",\"credentials\":[{\"accessKey\":\"" + S3_KEY +
                "\",\"secretKey\":\"" + S3_SECRET +
                "\"}],\"actions\":[\"Admin\",\"Read\",\"Write\",\"List\",\"Tagging\"]}]}";
    }

    static {
        POSTGRES.start();
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), "dkdn", DB_PASSWORD)
                .locations("filesystem:" + Path.of("..", "..", "db", "migration").toAbsolutePath().normalize())
                .placeholders(Map.of("citizenpassword", CITIZEN_DB_PASSWORD,
                        "officerpassword", OFFICER_DB_PASSWORD)).load().migrate();
        SEAWEED.start();
        S3 = S3Client.builder().endpointOverride(URI.create(s3Endpoint())).region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(S3_KEY, S3_SECRET)))
                .forcePathStyle(true).build();
        for (int attempt = 0; ; attempt++) {
            try { S3.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build()); break; }
            catch (RuntimeException error) {
                if (attempt == 29) throw error;
                try { Thread.sleep(1000); } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted);
                }
            }
        }
    }

    @LocalServerPort int citizenPort;
    @Autowired ApplicationContext citizenContext;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        props.add("spring.datasource.username", () -> "citizen_api");
        props.add("spring.datasource.password", () -> CITIZEN_DB_PASSWORD);
        props.add("spring.flyway.enabled", () -> false);
        props.add("jwt.secret", () -> CITIZEN_JWT);
        props.add("app.s3.endpoint", BackendITSupport::s3Endpoint);
        props.add("app.s3.bucket", () -> BUCKET);
        props.add("app.s3.region", () -> "us-east-1");
        props.add("app.s3.access-key", () -> S3_KEY);
        props.add("app.s3.secret-key", () -> S3_SECRET);
    }

    @BeforeEach
    void freshData() throws Exception {
        // Failsafe chạy tuần tự: mỗi test có DB và bucket sạch trong container của riêng module này.
        for (var object : S3.listObjectsV2(ListObjectsV2Request.builder().bucket(BUCKET).build()).contents())
            S3.deleteObject(DeleteObjectRequest.builder().bucket(BUCKET).key(object.key()).build());
        execute("TRUNCATE users, roles, procedures CASCADE");
        execute("DELETE FROM document_types WHERE code IN ('DOC_TEST','DOC_COND')");
        execute("INSERT INTO roles(code) VALUES ('CITIZEN'),('OFFICER'),('FORM_MANAGER')");
        execute("INSERT INTO procedures(code,name) VALUES ('P01','P01 test'),('P02','P02 test')," +
                "('P03','P03 test'),('P04','P04 test'),('P05','P05 test')");
        execute("INSERT INTO document_types(code,name) VALUES ('DOC_TEST','Giấy tờ test')");
        user("dan01", "CITIZEN"); user("dan02", "CITIZEN");
        user("canbo01", "OFFICER", "FORM_MANAGER"); user("canbo02", "OFFICER");
    }

    static String s3Endpoint() { return "http://" + SEAWEED.getHost() + ":" + SEAWEED.getMappedPort(8333); }
    private static String jwtKey() {
        byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
    String citizen() { return "http://127.0.0.1:" + citizenPort + "/api/v1"; }
    static synchronized String officer() {
        if (officerContext == null) {
            officerContext = new SpringApplicationBuilder(OfficerApplication.class).run(
                    "--spring.application.name=officer-api", "--server.port=0",
                    "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                    "--spring.datasource.username=officer_api", "--spring.datasource.password=" + OFFICER_DB_PASSWORD,
                    "--spring.flyway.enabled=false",
                    "--jwt.secret=" + OFFICER_JWT, "--S3_ENDPOINT=" + s3Endpoint(),
                    "--S3_BUCKET=" + BUCKET, "--S3_ACCESS_KEY=" + S3_KEY, "--S3_SECRET_KEY=" + S3_SECRET);
        }
        return "http://127.0.0.1:" + ((WebServerApplicationContext) officerContext).getWebServer().getPort() + "/api/v1";
    }

    static void execute(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "dkdn", DB_PASSWORD);
                var statement = connection.createStatement()) { statement.execute(sql); }
        catch (Exception error) { throw new AssertionError(sql, error); }
    }
    static String scalar(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "dkdn", DB_PASSWORD);
                var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            return result.next() ? result.getString(1) : null;
        } catch (Exception error) { throw new AssertionError(sql, error); }
    }
    static void transaction(String... statements) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "dkdn", DB_PASSWORD);
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            for (String sql : statements) statement.execute(sql);
            connection.commit();
        } catch (Exception error) { throw new AssertionError("Transaction fixture failed", error); }
    }
    static void user(String login, String... roles) {
        String hash = new BCryptPasswordEncoder(12).encode(PASSWORD);
        execute("INSERT INTO users(login,full_name,email,password_hash) VALUES ('" + login + "','" + login +
                "','" + login + "@example.invalid','" + hash + "')");
        for (String role : roles) execute("INSERT INTO user_roles SELECT u.id,r.id FROM users u,roles r WHERE " +
                "u.login='" + login + "' AND r.code='" + role + "'");
    }

    record Reply(int status, JsonNode body, byte[] bytes, java.net.http.HttpHeaders headers) {
        String etag() { return headers.firstValue("ETag").orElse(null); }
        String header(String name) { return headers.firstValue(name).orElse(null); }
        String code() { return body.path("code").asText(); }
        JsonNode get(String name) { return body.path(name); }
    }
    static Reply request(String base, String method, String path, String token, Object body, String match) {
        try {
            byte[] bytes = body == null ? new byte[0] : body instanceof String s ? s.getBytes(StandardCharsets.UTF_8)
                    : JSON.writeValueAsBytes(body);
            return requestBytes(base, method, path, token, bytes, body == null ? null : "application/json", match);
        } catch (Exception error) { throw new AssertionError(method + " " + path, error); }
    }
    static Reply requestBytes(String base, String method, String path, String token, byte[] body,
            String contentType, String match) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
                    .method(method, body.length == 0 && (method.equals("GET") || method.equals("DELETE"))
                            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
            if (token != null) builder.header("Authorization", "Bearer " + token);
            if (match != null) builder.header("If-Match", match);
            if (contentType != null) builder.header("Content-Type", contentType);
            HttpResponse<byte[]> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            JsonNode json;
            try { json = JSON.readTree(response.body()); }
            catch (Exception ignored) { json = com.fasterxml.jackson.databind.node.NullNode.getInstance(); }
            return new Reply(response.statusCode(), json, response.body(), response.headers());
        } catch (Exception error) { throw new AssertionError(method + " " + base + path, error); }
    }
    static Reply checked(String base, String method, String path, String token, Object body, String match, int status) {
        Reply response = request(base, method, path, token, body, match);
        assertEquals(status, response.status(), method + " " + path + " " + response.body());
        return response;
    }
    String login(String base, String name) {
        return checked(base, "POST", "/auth/login", null,
                Map.of("login", name, "password", PASSWORD), null, 200).get("accessToken").asText();
    }
    static String tag(JsonNode node) { return "\"" + node.path("version").asLong() + "\""; }
    static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception error) { throw new AssertionError(error); }
    }
    static String citizenWithOfficerIssuer() {
        String subject = scalar("SELECT id FROM users WHERE login='dan01'");
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long now = Instant.now().getEpochSecond();
        String claims = "{\"sub\":\"" + subject + "\",\"iss\":\"urn:dkdn:officer-api\"," +
                "\"aud\":[\"officer-api\"],\"iat\":" + now + ",\"exp\":" + (now + 900) + "}";
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(claims.getBytes(StandardCharsets.UTF_8));
        String signing = header + "." + payload;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(OFFICER_JWT), "HmacSHA256"));
            return signing + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(signing.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) { throw new AssertionError(error); }
    }
    static JsonNode json(String value) {
        try { return JSON.readTree(value); } catch (Exception error) { throw new AssertionError(error); }
    }
    static Map<String,Object> doc(String typeId, String mode, int min, int max, List<String> formats) {
        Map<String,Object> doc = new LinkedHashMap<>();
        doc.put("typeId", typeId); doc.put("label", "Giấy tờ test"); doc.put("mode", mode);
        doc.put("conditionJson", null); doc.put("minFiles", min); doc.put("maxFiles", max);
        doc.put("maxFileSize", 4096); doc.put("allowedFormats", formats); doc.put("sourceRef", "TEST");
        return doc;
    }
    String typeId() { return scalar("SELECT id FROM document_types WHERE code='DOC_TEST'"); }
    JsonNode publish(String procedure, Object schema, List<?> documents) {
        String manager = login(officer(), "canbo01");
        JsonNode draft = checked(officer(), "POST", "/procedures/" + procedure + "/schemas", manager,
                Map.of(), null, 201).body();
        JsonNode saved = checked(officer(), "PUT", "/schemas/" + draft.path("id").asText(), manager,
                Map.of("schemaJson", schema, "documents", documents, "sourceRef", "TEST"), tag(draft), 200).body();
        Map<String,Object> payload = new LinkedHashMap<>(); payload.put("expectedPublishedId", null);
        return checked(officer(), "POST", "/schemas/" + draft.path("id").asText() + "/publish", manager,
                payload, tag(saved), 200).body();
    }
    static Reply upload(String base, String appId, String docId, String token, byte[] bytes, String name, String mime) {
        try {
            String boundary = "dkdn-" + UUID.randomUUID();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"documentId\"\r\n\r\n" + docId + "\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name +
                    "\"\r\nContent-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes); out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return requestBytes(base, "POST", "/applications/" + appId + "/files", token,
                    out.toByteArray(), "multipart/form-data; boundary=" + boundary, null);
        } catch (Exception error) { throw new AssertionError(error); }
    }
    static byte[] object(String key) {
        try (var stream = S3.getObject(GetObjectRequest.builder().bucket(BUCKET).key(key).build())) {
            return stream.readAllBytes();
        } catch (Exception error) { throw new AssertionError(error); }
    }
    static byte[] image(String format) {
        try {
            var image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, 0x123456); image.setRGB(1, 1, 0xABCDEF);
            var out = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(image, format, out));
            return out.toByteArray();
        } catch (Exception error) { throw new AssertionError(error); }
    }
    static byte[] pdf() {
        try (var document = new PDDocument(); var out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage()); document.save(out); return out.toByteArray();
        } catch (Exception error) { throw new AssertionError(error); }
    }
}
