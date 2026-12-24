package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import vn.dkdn.citizen.applications.service.FileReconciliationJob;

import static org.junit.jupiter.api.Assertions.*;

class UploadIT extends BackendITSupport {
    private record Fixture(String owner, String other, String manager, String appId, String schemaId, String documentId) {}
    private Fixture fixture() {
        String owner = login(citizen(), "dan01"), other = login(citizen(), "dan02");
        String manager = login(officer(), "canbo01");
        JsonNode schema = publish("P01", Map.of("display", "form", "components",
                List.of(Map.of("type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp"))),
                List.of(doc(typeId(), "REQUIRED", 1, 2,
                        List.of("image/png", "image/jpeg", "application/pdf"))));
        String schemaId = schema.path("id").asText();
        String docId = scalar("SELECT id FROM procedure_documents WHERE schema_id='" + schemaId + "'");
        String appId = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P01", "schemaId", schemaId), null, 201).get("id").asText();
        return new Fixture(owner, other, manager, appId, schemaId, docId);
    }
    private Reply send(Fixture f, String token, byte[] bytes, String name, String mime) {
        return upload(citizen(), f.appId, f.documentId, token, bytes, name, mime);
    }
    private Reply save(Fixture f, Object data, Object files, int version, int status) {
        return checked(citizen(), "PUT", "/applications/" + f.appId + "/draft", f.owner,
                Map.of("data", data, "files", files), "\"" + version + "\"", status);
    }
    private static Map<String,String> link(String doc, String file) { return Map.of("documentId", doc, "fileId", file); }
    private String key(String file) { return scalar("SELECT object_key FROM stored_files WHERE id='" + file + "'"); }

    @Test
    void uploadValidPngPdfJpegChecksDatabaseAndActualS3AndRejectsInvalidFiles() {
        Fixture f = fixture(); byte[] png = image("png"), jpg = image("jpg"), pdf = pdf();
        assertEquals(401, send(f, null, png, "proof.png", "image/png").status());
        assertEquals(404, send(f, f.other, png, "proof.png", "image/png").status());
        assertEquals(422, upload(citizen(), f.appId, UUID.randomUUID().toString(), f.owner,
                png, "proof.png", "image/png").status());
        assertEquals(400, send(f, f.owner, new byte[0], "proof.png", "image/png").status());
        assertEquals(415, send(f, f.owner, "not a PNG".getBytes(), "proof.png", "image/png").status());
        assertEquals(415, send(f, f.owner, "%PDF-1.4\n%%EOF".getBytes(), "fake.pdf", "application/pdf").status());
        assertEquals(413, send(f, f.owner, new byte[4097], "large.png", "image/png").status());
        assertEquals(400, send(f, f.owner, png, "../proof.png", "image/png").status());
        assertEquals("0", scalar("SELECT count(*) FROM stored_files WHERE app_id='" + f.appId + "'"));
        for (var sample : List.of(new Sample("proof-0.png", "image/png", png),
                new Sample("proof-1.png", "image/png", png),
                new Sample("proof.pdf", "application/pdf", pdf),
                new Sample("proof.jpg", "image/jpeg", jpg))) {
            Reply response = send(f, f.owner, sample.bytes, sample.name, sample.mime);
            assertEquals(201, response.status(), response.body().toString());
            assertEquals("READY", response.get("state").asText());
            assertEquals(sample.name, response.get("originalName").asText());
            assertEquals(sample.mime, response.get("mediaType").asText());
            assertEquals(sample.bytes.length, response.get("sizeBytes").asLong());
            assertEquals(sha(sample.bytes), response.get("sha256").asText());
            String fileId = response.get("fileId").asText(), key = key(fileId);
            assertTrue(key.startsWith("applications/" + f.appId + "/"));
            assertEquals("1", scalar("SELECT count(*) FROM stored_files WHERE id='" + fileId + "' AND app_id='" +
                    f.appId + "' AND state='READY' AND media_type='" + sample.mime + "' AND size_bytes=" +
                    sample.bytes.length + " AND sha256='" + sha(sample.bytes) + "'"));
            S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key).build());
            assertArrayEquals(sample.bytes, object(key));
        }
        assertEquals("0", scalar("SELECT count(*) FROM draft_attachments WHERE app_id='" + f.appId + "'"));
        assertEquals("0", scalar("SELECT version FROM applications WHERE id='" + f.appId + "'"));
    }

    @Test
    void downloadDraftLinksLogicalDeleteAndConcurrentLinkDeleteStayConsistent() {
        Fixture f = fixture(); byte[] png = image("png");
        Reply first = send(f, f.owner, png, "first.png", "image/png");
        Reply second = send(f, f.owner, png, "second.png", "image/png");
        String one = first.get("fileId").asText(), two = second.get("fileId").asText();
        String root = "/applications/" + f.appId + "/files";
        assertEquals(2, checked(citizen(), "GET", root, f.owner, null, null, 200).get("items").size());
        checked(citizen(), "GET", root, f.other, null, null, 404);
        checked(citizen(), "GET", root + "/" + one, f.other, null, null, 404);
        checked(citizen(), "GET", root + "/" + one + "/content", f.other, null, null, 404);
        checked(citizen(), "GET", root + "/" + one + "/content", null, null, null, 401);
        checked(citizen(), "GET", root + "/" + UUID.randomUUID() + "/content", f.owner, null, null, 404);
        assertEquals(sha(png), checked(citizen(), "GET", root + "/" + one, f.owner, null, null, 200).get("sha256").asText());
        Reply downloaded = checked(citizen(), "GET", root + "/" + one + "/content", f.owner, null, null, 200);
        assertEquals("image/png", downloaded.header("Content-Type"));
        assertEquals(png.length, Long.parseLong(downloaded.header("Content-Length")));
        assertTrue(downloaded.header("Content-Disposition").contains("attachment"));
        assertArrayEquals(png, downloaded.bytes());
        checked(citizen(), "DELETE", root + "/" + one, f.other, null, null, 404);

        save(f, Map.of(), List.of(), 0, 200);
        Reply linked = save(f, Map.of(), List.of(link(f.documentId, two)), 1, 200);
        assertEquals(2, linked.get("version").asInt());
        assertEquals(two, linked.get("files").get(0).path("fileId").asText());
        assertEquals(linked.get("files"), checked(citizen(), "GET", "/applications/" + f.appId,
                f.owner, null, null, 200).get("files"));
        assertEquals("1", scalar("SELECT count(*) FROM draft_attachments WHERE app_id='" + f.appId + "'"));
        save(f, Map.of(), List.of(link(f.documentId, two)), 1, 412);
        checked(citizen(), "PUT", "/applications/" + f.appId + "/draft", f.other,
                Map.of("data", Map.of(), "files", List.of(link(f.documentId, two))), "\"2\"", 404);
        save(f, Map.of(), List.of(link(f.schemaId, one)), 2, 422);
        save(f, Map.of(), List.of(link(f.documentId, two), link(f.documentId, two)), 2, 422);
        String third = send(f, f.owner, png, "third.png", "image/png").get("fileId").asText();
        save(f, Map.of(), List.of(link(f.documentId, one), link(f.documentId, two), link(f.documentId, third)), 2, 422);
        String otherApp = checked(citizen(), "POST", "/applications", f.owner,
                Map.of("procedureCode", "P01", "schemaId", f.schemaId), null, 201).get("id").asText();
        String foreignFile = upload(citizen(), otherApp, f.documentId, f.owner, png,
                "foreign.png", "image/png").get("fileId").asText();
        save(f, Map.of(), List.of(link(f.documentId, foreignFile)), 2, 422);
        for (String state : List.of("PENDING", "FAILED")) {
            execute("UPDATE stored_files SET state='" + state + "' WHERE id='" + one + "'");
            save(f, Map.of(), List.of(link(f.documentId, one)), 2, 422);
        }
        execute("UPDATE stored_files SET state='READY',media_type='application/octet-stream' WHERE id='" + one + "'");
        save(f, Map.of(), List.of(link(f.documentId, one)), 2, 422);
        execute("UPDATE stored_files SET media_type='image/png',size_bytes=4097 WHERE id='" + one + "'");
        save(f, Map.of(), List.of(link(f.documentId, one)), 2, 422);
        execute("UPDATE stored_files SET size_bytes=" + png.length + " WHERE id='" + one + "'");

        execute("CREATE SEQUENCE attach_probe_it");
        execute("GRANT USAGE ON SEQUENCE attach_probe_it TO citizen_api");
        execute("CREATE FUNCTION fail_attach_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.file_id='" + one +
                "' THEN PERFORM nextval('attach_probe_it'); RAISE EXCEPTION 'attach failure'; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_attach_it BEFORE INSERT ON draft_attachments FOR EACH ROW EXECUTE FUNCTION fail_attach_it()");
        try {
            assertTrue(save(f, Map.of("enterpriseName", "Không được lưu"),
                    List.of(link(f.documentId, two), link(f.documentId, one)), 2, 500).status() >= 500);
            assertEquals("1", scalar("SELECT last_value FROM attach_probe_it"));
            assertEquals("2", scalar("SELECT version FROM applications WHERE id='" + f.appId + "'"));
            assertEquals("{}", scalar("SELECT draft_data::text FROM applications WHERE id='" + f.appId + "'"));
            assertEquals(two, scalar("SELECT file_id FROM draft_attachments WHERE app_id='" + f.appId + "'"));
        } finally {
            execute("DROP TRIGGER fail_attach_it ON draft_attachments");
            execute("DROP FUNCTION fail_attach_it()"); execute("DROP SEQUENCE attach_probe_it");
        }
        assertEquals(one, save(f, Map.of(), List.of(link(f.documentId, one)), 2, 200)
                .get("files").get(0).path("fileId").asText());
        assertEquals(0, save(f, Map.of(), List.of(), 3, 200).get("files").size());
        S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key(one)).build());
        save(f, Map.of(), List.of(link(f.documentId, two)), 4, 200);
        checked(citizen(), "DELETE", root + "/" + two, f.owner, null, null, 409);
        checked(citizen(), "DELETE", root + "/" + one, f.owner, null, null, 204);
        checked(citizen(), "DELETE", root + "/" + one, f.owner, null, null, 204);
        assertEquals("FAILED|true|true|true", scalar("SELECT state||'|'||(purge_at IS NOT NULL)||'|'||" +
                "(deleted_at IS NULL)||'|'||(next_attempt_at IS NULL) FROM stored_files WHERE id='" + one + "'"));
        S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key(one)).build());
        checked(citizen(), "GET", root + "/" + one, f.owner, null, null, 404);
        checked(citizen(), "GET", root + "/" + one + "/content", f.owner, null, null, 404);
        save(f, Map.of(), List.of(link(f.documentId, one)), 5, 422);

        String raceFile = send(f, f.owner, png, "race.png", "image/png").get("fileId").asText();
        var linkRace = CompletableFuture.supplyAsync(() -> request(citizen(), "PUT", "/applications/" + f.appId + "/draft",
                f.owner, Map.of("data", Map.of(), "files", List.of(link(f.documentId, two), link(f.documentId, raceFile))), "\"5\""));
        var deleteRace = CompletableFuture.supplyAsync(() -> request(citizen(), "DELETE", root + "/" + raceFile,
                f.owner, null, null));
        Reply linkResult = linkRace.join(), deleteResult = deleteRace.join();
        assertTrue((linkResult.status() == 200 && deleteResult.status() == 409) ||
                (linkResult.status() == 422 && deleteResult.status() == 204));
        assertEquals(linkResult.status() == 200 ? "1" : "0", scalar("SELECT count(*) FROM draft_attachments WHERE file_id='" + raceFile + "'"));
    }

    @Test
    void reconciliationAndStorageFailuresUseRealSeaweedAndPostgres() {
        Fixture f = fixture(); byte[] png = image("png");
        String attached = send(f, f.owner, png, "attached.png", "image/png").get("fileId").asText();
        String key = key(attached);
        String match = pending(f, png, 1, -1, png);
        String missing = pending(f, png, 3, -1, null);
        String corrupt = pending(f, png, 3, -1, "wrong bytes".getBytes());
        String held = pending(f, png, 1, 120, png);
        String retry = pending(f, png, 1, -1, null);
        assertEquals(png.length + "|" + sha(png), scalar("SELECT size_bytes||'|'||sha256 FROM stored_files WHERE id='" + match + "'"));
        assertEquals("t", scalar("SELECT next_attempt_at<=clock_timestamp() AND lease_until<clock_timestamp() " +
                "FROM stored_files WHERE id='" + match + "'"));
        checked(citizen(), "GET", "/applications/" + f.appId + "/files/" + match + "/content",
                f.owner, null, null, 409);
        var job = citizenContext.getBean(FileReconciliationJob.class);
        CompletableFuture.allOf(CompletableFuture.runAsync(job::reconcile),
                CompletableFuture.runAsync(job::reconcile)).join();
        assertEquals("2", scalar("SELECT attempts FROM stored_files WHERE id='" + match + "'"));
        assertEquals("READY", scalar("SELECT state FROM stored_files WHERE id='" + match + "'"));
        assertEquals("FAILED", scalar("SELECT state FROM stored_files WHERE id='" + missing + "'"));
        assertEquals("FAILED", scalar("SELECT state FROM stored_files WHERE id='" + corrupt + "'"));
        assertEquals("0", scalar("SELECT version FROM stored_files WHERE id='" + held + "'"));
        assertEquals("PENDING", scalar("SELECT state FROM stored_files WHERE id='" + retry + "'"));
        assertEquals("t", scalar("SELECT next_attempt_at > clock_timestamp() FROM stored_files WHERE id='" + retry + "'"));

        execute("CREATE FUNCTION fail_reconcile_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.state='READY' AND OLD.state='PENDING' THEN RAISE EXCEPTION 'reconcile failure'; END IF; " +
                "RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_reconcile_it BEFORE UPDATE ON stored_files FOR EACH ROW EXECUTE FUNCTION fail_reconcile_it()");
        String dbRetry = pending(f, png, 1, -1, png);
        try { job.reconcile();
            assertEquals("PENDING", scalar("SELECT state FROM stored_files WHERE id='" + dbRetry + "'"));
            assertEquals("1", scalar("SELECT version FROM stored_files WHERE id='" + dbRetry + "'"));
        } finally {
            execute("DROP TRIGGER fail_reconcile_it ON stored_files"); execute("DROP FUNCTION fail_reconcile_it()");
        }
        execute("UPDATE stored_files SET lease_until=clock_timestamp()-interval '1 second'," +
                "next_attempt_at=clock_timestamp()-interval '1 second' WHERE id='" + dbRetry + "'");
        job.reconcile();
        assertEquals("READY", scalar("SELECT state FROM stored_files WHERE id='" + dbRetry + "'"));
        S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key).build());

        execute("CREATE FUNCTION fail_ready_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.state='READY' THEN RAISE EXCEPTION 'ready failure'; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_ready_it BEFORE UPDATE ON stored_files FOR EACH ROW EXECUTE FUNCTION fail_ready_it()");
        try {
            int before = Integer.parseInt(scalar("SELECT count(*) FROM stored_files WHERE app_id='" + f.appId + "'"));
            assertEquals(503, send(f, f.owner, png, "db-fail.png", "image/png").status());
            assertEquals(before + 1, Integer.parseInt(scalar("SELECT count(*) FROM stored_files WHERE app_id='" + f.appId + "'")));
            String failed = scalar("SELECT id FROM stored_files WHERE app_id='" + f.appId + "' ORDER BY created_at DESC,id DESC LIMIT 1");
            assertEquals("FAILED", scalar("SELECT state FROM stored_files WHERE id='" + failed + "'"));
            assertThrows(Exception.class, () -> S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key(failed)).build()));
        } finally {
            execute("DROP TRIGGER fail_ready_it ON stored_files"); execute("DROP FUNCTION fail_ready_it()");
        }
        execute("CREATE FUNCTION fail_file_insert_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "RAISE EXCEPTION 'insert failure'; END $$");
        execute("CREATE TRIGGER fail_file_insert_it BEFORE INSERT ON stored_files FOR EACH ROW EXECUTE FUNCTION fail_file_insert_it()");
        try {
            String before = scalar("SELECT count(*) FROM stored_files WHERE app_id='" + f.appId + "'");
            int objects = S3.listObjectsV2(ListObjectsV2Request.builder().bucket(BUCKET).build()).keyCount();
            assertEquals(503, send(f, f.owner, png, "insert-fail.png", "image/png").status());
            assertEquals(before, scalar("SELECT count(*) FROM stored_files WHERE app_id='" + f.appId + "'"));
            assertEquals(objects, S3.listObjectsV2(ListObjectsV2Request.builder().bucket(BUCKET).build()).keyCount());
        } finally {
            execute("DROP TRIGGER fail_file_insert_it ON stored_files"); execute("DROP FUNCTION fail_file_insert_it()");
        }

        int mappedPort = SEAWEED.getMappedPort(8333);
        String endpoint = s3Endpoint();
        assertEquals(endpoint, citizenContext.getEnvironment().getProperty("app.s3.endpoint"));
        var docker = DockerClientFactory.instance().client();
        boolean paused = false;
        try {
            docker.pauseContainerCmd(SEAWEED.getContainerId()).exec();
            paused = true;
            assertEquals(503, checked(citizen(), "GET", "/applications/" + f.appId + "/files/" +
                    attached + "/content", f.owner, null, null, 503).status());
            assertEquals(503, send(f, f.owner, png, "s3-down.png", "image/png").status());
            assertEquals("PENDING", scalar("SELECT state FROM stored_files WHERE app_id='" + f.appId +
                    "' ORDER BY created_at DESC,id DESC LIMIT 1"));
        } finally {
            if (paused) docker.unpauseContainerCmd(SEAWEED.getContainerId()).exec();
            assertEquals(mappedPort, SEAWEED.getMappedPort(8333), "SeaweedFS phải giữ mapped port sau giả lập lỗi.");
            assertEquals(endpoint, s3Endpoint(), "Endpoint của S3 client phải giữ nguyên.");
            for (int attempt = 0; ; attempt++) {
                try { S3.headBucket(b -> b.bucket(BUCKET)); break; }
                catch (RuntimeException error) {
                    if (attempt == 29) throw error;
                    try { Thread.sleep(1000); } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt(); throw new AssertionError(interrupted);
                    }
                }
            }
        }
    }

    @Test
    void pinnedDocumentsDeleteFailuresConcurrentDeleteAndHistoricalFilesAreProtected() {
        Fixture f = fixture(); byte[] png = image("png");
        JsonNode clone = checked(officer(), "POST", "/procedures/P01/schemas", f.manager,
                Map.of("cloneFromId", f.schemaId), null, 201).body();
        JsonNode saved = checked(officer(), "PUT", "/schemas/" + clone.path("id").asText(), f.manager,
                Map.of("schemaJson", Map.of("display", "form", "components", List.of(Map.of(
                        "type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp"))),
                        "documents", List.of(), "sourceRef", "TEST"), tag(clone), 200).body();
        checked(officer(), "POST", "/schemas/" + clone.path("id").asText() + "/publish", f.manager,
                Map.of("expectedPublishedId", f.schemaId), tag(saved), 200);
        Reply pinned = send(f, f.owner, png, "pinned.png", "image/png");
        assertEquals(201, pinned.status());
        String pinnedId = pinned.get("fileId").asText(), route = "/applications/" + f.appId + "/files/" + pinnedId;
        execute("CREATE FUNCTION fail_delete_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.state='FAILED' AND NEW.purge_at IS NOT NULL AND OLD.id='" + pinnedId +
                "' THEN RAISE EXCEPTION 'delete failure'; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_delete_it BEFORE UPDATE ON stored_files FOR EACH ROW EXECUTE FUNCTION fail_delete_it()");
        try {
            checked(citizen(), "DELETE", route, f.owner, null, null, 503);
            assertEquals("READY", scalar("SELECT state FROM stored_files WHERE id='" + pinnedId + "'"));
        } finally {
            execute("DROP TRIGGER fail_delete_it ON stored_files"); execute("DROP FUNCTION fail_delete_it()");
        }
        var left = CompletableFuture.supplyAsync(() -> request(citizen(), "DELETE", route, f.owner, null, null));
        var right = CompletableFuture.supplyAsync(() -> request(citizen(), "DELETE", route, f.owner, null, null));
        assertEquals(List.of(204, 204), List.of(left.join().status(), right.join().status()));
        assertEquals("2", scalar("SELECT version FROM stored_files WHERE id='" + pinnedId + "'"));
        S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key(pinnedId)).build());
        citizenContext.getBean(FileReconciliationJob.class).reconcile();
        S3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key(pinnedId)).build());
        assertEquals("t", scalar("SELECT deleted_at IS NULL AND next_attempt_at IS NULL FROM stored_files WHERE id='" + pinnedId + "'"));

        String historical = send(f, f.owner, png, "historical.png", "image/png").get("fileId").asText();
        String submission = UUID.randomUUID().toString();
        transaction("INSERT INTO application_submissions(id,app_id,round_no,data,submitted_by) " +
                        "SELECT '" + submission + "','" + f.appId + "',1,'{}'::jsonb,owner_id FROM applications WHERE id='" + f.appId + "'",
                "INSERT INTO attachments(submission_id,app_id,schema_id,document_id,file_id) VALUES ('" +
                        submission + "','" + f.appId + "','" + f.schemaId + "','" + f.documentId + "','" + historical + "')");
        checked(citizen(), "DELETE", "/applications/" + f.appId + "/files/" + historical,
                f.owner, null, null, 409);
        execute("UPDATE applications SET status='SUBMITTED',draft_data=NULL WHERE id='" + f.appId + "'");
        assertEquals(409, send(f, f.owner, png, "late.png", "image/png").status());
        checked(citizen(), "DELETE", "/applications/" + f.appId + "/files/" + historical,
                f.owner, null, null, 409);
    }

    private String pending(Fixture f, byte[] expected, int attempts, int leaseSeconds, byte[] stored) {
        String key = "applications/" + f.appId + "/reconcile-" + UUID.randomUUID();
        if (stored != null) {
            citizenContext.getBean(S3Client.class).putObject(
                    PutObjectRequest.builder().bucket(BUCKET).key(key).build(), RequestBody.fromBytes(stored));
            byte[] persisted = object(key);
            assertEquals(stored.length, persisted.length, "Kích thước object của fixture phải giữ nguyên.");
            assertEquals(sha(stored), sha(persisted), "SHA-256 object của fixture phải giữ nguyên.");
        }
        return scalar("INSERT INTO stored_files(app_id,object_key,original_name,media_type,size_bytes,sha256," +
                "state,attempts,next_attempt_at,lease_until) VALUES ('" + f.appId + "','" + key +
                "','reconcile.png','image/png'," + expected.length + ",'" + sha(expected) +
                "','PENDING'," + attempts + ",clock_timestamp()-interval '1 second',clock_timestamp()+interval '" +
                leaseSeconds + " seconds') RETURNING id");
    }
    private record Sample(String name, String mime, byte[] bytes) {}
}
