package vn.dkdn.citizen.applications;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;
import vn.dkdn.citizen.applications.controller.ApplicationController;
import vn.dkdn.citizen.applications.service.ApplicationService;
import vn.dkdn.citizen.applications.service.FileService;
import vn.dkdn.citizen.applications.service.UploadService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApplicationDownloadTest {
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID FILE = UUID.randomUUID();

    private final FileService files = mock(FileService.class);
    private final ApplicationController controller = new ApplicationController(
            mock(ApplicationService.class), mock(UploadService.class), files);

    @Test void downloadStreamsBytesAndClosesOnceAfterCompletion() throws Exception {
        var stream = new TrackingStream(new byte[]{1, 2, 3, 4});
        when(files.open(OWNER, APP, FILE)).thenReturn(opened(stream));
        var request = new MockHttpServletRequest();

        var response = controller.download(OWNER, APP, FILE, request);
        assertEquals(200, response.getStatusCode().value());
        assertEquals(MediaType.APPLICATION_PDF, response.getHeaders().getContentType());
        assertEquals(4, response.getHeaders().getContentLength());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertTrue(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).contains("attachment"));
        assertEquals(0, stream.closes);

        var output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        assertArrayEquals(new byte[]{1, 2, 3, 4}, output.toByteArray());
        assertEquals(1, stream.closes);
        interceptor(request).afterCompletion(new ServletWebRequest(request), () -> null);
        assertEquals(1, stream.closes);
        verify(files).open(OWNER, APP, FILE);
    }

    @Test void timeoutBeforeCallbackClosesStreamOnlyOnce() throws Exception {
        var stream = new TrackingStream(new byte[]{1, 2, 3, 4});
        when(files.open(OWNER, APP, FILE)).thenReturn(opened(stream));
        var request = new MockHttpServletRequest();
        controller.download(OWNER, APP, FILE, request);
        assertEquals(0, stream.closes);

        var callback = interceptor(request);
        var webRequest = new ServletWebRequest(request);
        callback.handleTimeout(webRequest, () -> null);
        assertEquals(1, stream.closes);
        callback.handleError(webRequest, () -> null, new IOException("client disconnected"));
        callback.afterCompletion(webRequest, () -> null);
        assertEquals(1, stream.closes);
    }

    @Test void errorBeforeCallbackClosesStream() throws Exception {
        var stream = new TrackingStream(new byte[]{1, 2, 3, 4});
        when(files.open(OWNER, APP, FILE)).thenReturn(opened(stream));
        var request = new MockHttpServletRequest();
        controller.download(OWNER, APP, FILE, request);

        interceptor(request).handleError(new ServletWebRequest(request), () -> null,
                new IOException("async error"));
        assertEquals(1, stream.closes);
    }

    @Test void s3ReadFailureDuringCallbackClosesStream() {
        var stream = new FailingStream();
        when(files.open(OWNER, APP, FILE)).thenReturn(opened(stream));
        var response = controller.download(OWNER, APP, FILE, new MockHttpServletRequest());

        assertThrows(IOException.class, () -> response.getBody().writeTo(new ByteArrayOutputStream()));
        assertEquals(1, stream.closes);
    }

    @Test void clientDisconnectDuringCallbackClosesStream() {
        var stream = new TrackingStream(new byte[]{1, 2, 3, 4});
        when(files.open(OWNER, APP, FILE)).thenReturn(opened(stream));
        var response = controller.download(OWNER, APP, FILE, new MockHttpServletRequest());
        OutputStream disconnected = new OutputStream() {
            @Override public void write(int value) throws IOException { throw new IOException("client disconnected"); }
        };

        assertThrows(IOException.class, () -> response.getBody().writeTo(disconnected));
        assertEquals(1, stream.closes);
    }

    private FileService.Opened opened(InputStream stream) {
        return new FileService.Opened(new FileService.Metadata(FILE, "READY", "proof.pdf",
                "application/pdf", 4, "a".repeat(64), Instant.parse("2026-12-29T00:00:00Z")), stream);
    }

    private org.springframework.web.context.request.async.CallableProcessingInterceptor interceptor(
            MockHttpServletRequest request) {
        var callback = WebAsyncUtils.getAsyncManager(request).getCallableInterceptor(FILE);
        assertNotNull(callback);
        return callback;
    }

    private static class TrackingStream extends ByteArrayInputStream {
        int closes;
        TrackingStream(byte[] data) { super(data); }
        @Override public void close() throws IOException { closes++; super.close(); }
    }

    private static class FailingStream extends InputStream {
        int closes;
        @Override public int read() throws IOException { throw new IOException("S3 read failed"); }
        @Override public void close() { closes++; }
    }
}
