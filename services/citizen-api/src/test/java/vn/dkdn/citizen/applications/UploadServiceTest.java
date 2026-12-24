package vn.dkdn.citizen.applications;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.UploadRepository;
import vn.dkdn.citizen.applications.repository.UploadRepository.Reservation;
import vn.dkdn.citizen.applications.repository.UploadRepository.Rule;
import vn.dkdn.citizen.applications.service.UploadService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UploadServiceTest {
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID DOCUMENT = UUID.randomUUID();
    private static final UUID FILE = UUID.randomUUID();
    private static final String KEY = "applications/" + APP + "/" + FILE;
    private UploadRepository repo;
    private S3Client s3;
    private UploadService service;
    private byte[] pdf;

    @BeforeEach void setup() throws Exception {
        repo = mock(UploadRepository.class);
        s3 = mock(S3Client.class);
        service = new UploadService(repo, s3, "test-bucket", 1_000_000);
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(output);
            pdf = output.toByteArray();
        }
        when(repo.rule(OWNER, APP, DOCUMENT)).thenReturn(new Rule(100_000, List.of("application/pdf")));
        when(repo.reserve(eq(OWNER), eq(APP), eq(DOCUMENT), eq("proof.pdf"),
                eq("application/pdf"), anyLong(), anyString())).thenReturn(new Reservation(FILE, KEY));
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(invocation -> object(pdf));
    }

    @Test void uploadsValidPdfAndMarksReadyAfterVerifyingS3() throws Exception {
        var result = service.upload(OWNER, APP, DOCUMENT, file("proof.pdf", pdf));
        assertEquals(FILE, result.fileId());
        assertEquals("READY", result.state());
        assertEquals("application/pdf", result.mediaType());
        assertEquals(pdf.length, result.sizeBytes());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf)), result.sha256());
        var order = inOrder(repo, s3);
        order.verify(repo).reserve(eq(OWNER), eq(APP), eq(DOCUMENT), eq("proof.pdf"),
                eq("application/pdf"), eq((long) pdf.length), eq(result.sha256()));
        order.verify(s3).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        order.verify(s3).getObject(any(GetObjectRequest.class));
        order.verify(repo).ready(APP, FILE);
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test void rejectsEmptyAndOversizedFileBeforeMetadataReservation() {
        assertError(400, "EMPTY_FILE", file("proof.pdf", new byte[0]));
        when(repo.rule(OWNER, APP, DOCUMENT)).thenReturn(new Rule(pdf.length - 1L, List.of("application/pdf")));
        assertError(413, "FILE_TOO_LARGE", file("proof.pdf", pdf));
        verify(repo, never()).reserve(any(), any(), any(), anyString(), anyString(), anyLong(), anyString());
        verifyNoInteractions(s3);
    }

    @Test void rejectsExtensionMismatchAndInvalidRealContent() {
        assertError(415, "FORMAT_NOT_ALLOWED", file("proof.jpg", pdf));
        assertError(415, "INVALID_FORMAT", file("proof.pdf", "%PDF-1.4\ninvalid".getBytes()));
        verify(repo, never()).reserve(any(), any(), any(), anyString(), anyString(), anyLong(), anyString());
        verifyNoInteractions(s3);
    }

    @Test void keepsPendingWhenS3PutFails() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(new IllegalStateException("S3 unavailable"));
        assertError(503, "STORAGE_UNAVAILABLE", file("proof.pdf", pdf));
        verify(repo, never()).ready(any(), any());
        verify(repo, never()).prepareCompensation(any(), any());
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test void keepsPendingWhenS3VerificationFails() {
        byte[] changed = pdf.clone();
        changed[changed.length - 1] ^= 1;
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(invocation -> object(changed));
        assertError(503, "STORAGE_UNAVAILABLE", file("proof.pdf", pdf));
        verify(repo, never()).ready(any(), any());
        verify(repo, never()).prepareCompensation(any(), any());
    }

    @Test void keepsPendingWhenS3ReadFailsDuringVerification() {
        when(s3.getObject(any(GetObjectRequest.class)))
                .thenThrow(new IllegalStateException("S3 read unavailable"));
        assertError(503, "STORAGE_UNAVAILABLE", file("proof.pdf", pdf));
        verify(repo, never()).ready(any(), any());
        verify(repo, never()).prepareCompensation(any(), any());
    }

    @Test void compensatesWhenDbCannotConfirmReadyAfterS3Upload() {
        doThrow(new IllegalStateException("DB unavailable")).when(repo).ready(APP, FILE);
        when(repo.state(APP, FILE)).thenReturn("PENDING");
        when(repo.prepareCompensation(APP, FILE)).thenReturn(true);
        when(repo.completePurge(FILE, 1)).thenReturn(true);
        assertError(503, "FILE_CONFIRM_FAILED", file("proof.pdf", pdf));
        var order = inOrder(repo, s3);
        order.verify(s3).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        order.verify(s3).getObject(any(GetObjectRequest.class));
        order.verify(repo).ready(APP, FILE);
        order.verify(repo).state(APP, FILE);
        order.verify(repo).prepareCompensation(APP, FILE);
        order.verify(s3).deleteObject(any(DeleteObjectRequest.class));
        order.verify(repo).completePurge(FILE, 1);
    }

    @Test void doesNotDeleteObjectWhenReadyCommittedDespiteDbError() {
        doThrow(new IllegalStateException("response lost")).when(repo).ready(APP, FILE);
        when(repo.state(APP, FILE)).thenReturn("READY");
        assertEquals("READY", service.upload(OWNER, APP, DOCUMENT, file("proof.pdf", pdf)).state());
        verify(repo, never()).prepareCompensation(any(), any());
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    private static MockMultipartFile file(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/pdf", content);
    }

    private static ResponseInputStream<GetObjectResponse> object(byte[] content) {
        return new ResponseInputStream<>(GetObjectResponse.builder().build(), new ByteArrayInputStream(content));
    }

    private void assertError(int status, String code, MockMultipartFile file) {
        ApplicationException error = assertThrows(ApplicationException.class,
                () -> service.upload(OWNER, APP, DOCUMENT, file));
        assertEquals(status, error.status());
        assertEquals(code, error.code());
    }
}
