package vn.dkdn.citizen.applications.controller;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.CallableProcessingInterceptor;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import vn.dkdn.citizen.applications.dto.ApplicationDto.*;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.HistoryEntry;
import vn.dkdn.citizen.applications.repository.ApplicationRepository;
import vn.dkdn.citizen.applications.service.ApplicationService;
import vn.dkdn.citizen.applications.service.UploadService;
import vn.dkdn.citizen.applications.service.UploadService.Uploaded;
import vn.dkdn.citizen.applications.service.FileService;
import vn.dkdn.citizen.applications.service.FileService.Metadata;

@RestController
@RequestMapping("/api/v1/applications")
@PreAuthorize("hasRole('CITIZEN')")
public class ApplicationController {
    private static final Logger log = LoggerFactory.getLogger(ApplicationController.class);
    private final ApplicationService service;
    private final UploadService uploads;
    private final FileService files;

    public ApplicationController(ApplicationService service, UploadService uploads, FileService files) {
        this.service = service;
        this.uploads = uploads;
        this.files = files;
    }

    @PostMapping
    public ResponseEntity<Detail> create(@AuthenticationPrincipal(expression = "id") UUID owner,
                                         @RequestBody(required = false) String body) {
        Detail detail = service.create(owner, body);
        return ResponseEntity.created(URI.create("/api/v1/applications/" + detail.id()))
                .eTag(Long.toString(detail.version())).body(detail);
    }

    @GetMapping
    public Page list(@AuthenticationPrincipal(expression = "id") UUID owner,
                     @RequestParam(required = false) String status,
                     @RequestParam(required = false) String cursor,
                     @RequestParam(defaultValue = "20") int limit) {
        return service.list(owner, status, cursor, limit);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> detail(@AuthenticationPrincipal(expression = "id") UUID owner,
                                         @PathVariable UUID id) {
        return response(service.detail(owner, id));
    }

    @GetMapping("/{id}/history")
    public List<HistoryEntry> history(
            @AuthenticationPrincipal(expression = "id") UUID owner, @PathVariable UUID id) {
        return service.history(owner, id);
    }

    @GetMapping("/{id}/result")
    public ApplicationRepository.Result result(
            @AuthenticationPrincipal(expression = "id") UUID owner, @PathVariable UUID id) {
        return service.result(owner, id);
    }

    @PutMapping("/{id}/draft")
    public ResponseEntity<Detail> save(@AuthenticationPrincipal(expression = "id") UUID owner,
                                       @PathVariable UUID id,
                                       @RequestHeader(value = "If-Match", required = false) String match,
                                       @RequestBody(required = false) String body) {
        return response(service.save(owner, id, match, body));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<SubmitResult> submit(@AuthenticationPrincipal(expression = "id") UUID owner,
                                               @PathVariable UUID id,
                                               @RequestHeader(value = "If-Match", required = false) String match,
                                               @RequestBody(required = false) String body) {
        SubmitResult result = service.submit(owner, id, match, body);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping("/{id}/resubmit")
    public ResponseEntity<SubmitResult> resubmit(@AuthenticationPrincipal(expression = "id") UUID owner,
                                                 @PathVariable UUID id,
                                                 @RequestHeader(value = "If-Match", required = false) String match,
                                                 @RequestBody(required = false) String body) {
        SubmitResult result = service.resubmit(owner, id, match, body);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping(path = "/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Uploaded> upload(@AuthenticationPrincipal(expression = "id") UUID owner,
                                            @PathVariable UUID id,
                                            @RequestParam("documentId") UUID documentId,
                                            @RequestPart("file") MultipartFile file) {
        return ResponseEntity.status(201).body(uploads.upload(owner, id, documentId, file));
    }

    @GetMapping("/{id}/files")
    public Map<String, ?> files(@AuthenticationPrincipal(expression = "id") UUID owner,
                                @PathVariable UUID id) {
        return Map.of("items", files.list(owner, id));
    }

    @GetMapping("/{id}/files/{fileId}")
    public Metadata file(@AuthenticationPrincipal(expression = "id") UUID owner,
                         @PathVariable UUID id, @PathVariable UUID fileId) {
        return files.detail(owner, id, fileId);
    }

    @DeleteMapping("/{id}/files/{fileId}")
    public ResponseEntity<Void> deleteFile(@AuthenticationPrincipal(expression = "id") UUID owner,
                                           @PathVariable UUID id, @PathVariable UUID fileId) {
        files.delete(owner, id, fileId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/files/{fileId}/content")
    public ResponseEntity<StreamingResponseBody> download(@AuthenticationPrincipal(expression = "id") UUID owner,
                                                           @PathVariable UUID id, @PathVariable UUID fileId,
                                                           HttpServletRequest request) {
        var opened = files.open(owner, id, fileId);
        var closed = new AtomicBoolean();
        Runnable close = () -> {
            if (closed.compareAndSet(false, true)) {
                try { opened.stream().close(); }
                catch (IOException error) {
                    log.warn("Không đóng được S3 stream khi tải file {}: {}", fileId,
                            error.getClass().getSimpleName());
                }
            }
        };
        try {
            WebAsyncUtils.getAsyncManager(request).registerCallableInterceptor(fileId,
                new CallableProcessingInterceptor() {
                    @Override public <T> Object handleTimeout(NativeWebRequest webRequest, Callable<T> task) {
                        close.run();
                        return RESULT_NONE;
                    }
                    @Override public <T> Object handleError(NativeWebRequest webRequest, Callable<T> task,
                                                            Throwable error) {
                        close.run();
                        return RESULT_NONE;
                    }
                    @Override public <T> void afterCompletion(NativeWebRequest webRequest, Callable<T> task) {
                        close.run();
                    }
                });
            StreamingResponseBody body = output -> {
                try {
                    opened.stream().transferTo(output);
                } finally { close.run(); }
            };
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(opened.metadata().originalName(), StandardCharsets.UTF_8).build().toString())
                    .contentType(MediaType.parseMediaType(opened.metadata().mediaType()))
                    .contentLength(opened.metadata().sizeBytes()).body(body);
        } catch (RuntimeException error) {
            close.run();
            throw error;
        }
    }

    private ResponseEntity<Detail> response(Detail detail) {
        return ResponseEntity.ok().eTag(Long.toString(detail.version())).body(detail);
    }
}
