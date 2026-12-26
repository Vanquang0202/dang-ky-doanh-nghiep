package vn.dkdn.officer.applications.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.CallableProcessingInterceptor;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Detail;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Page;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.ActionResult;
import vn.dkdn.officer.applications.service.OfficerApplicationService;
import vn.dkdn.officer.applications.exception.OfficerApplicationErrors.Failure;

@RestController
@RequestMapping("/api/v1/applications")
@PreAuthorize("hasRole('OFFICER')")
public class OfficerApplicationController {
    private final OfficerApplicationService service;

    public OfficerApplicationController(OfficerApplicationService service) { this.service = service; }

    @GetMapping
    public Page list(@AuthenticationPrincipal(expression = "id") UUID actor,
                     @RequestParam(required = false) String queue,
                     @RequestParam(required = false) String status,
                     @RequestParam(required = false) String procedureCode,
                     @RequestParam(required = false) String code,
                     @RequestParam(required = false) String enterpriseName,
                     @RequestParam(required = false) String cursor,
                     @RequestParam(defaultValue = "20") int limit) {
        return service.list(actor, queue, status, procedureCode, code, enterpriseName, cursor, limit);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> detail(@AuthenticationPrincipal(expression = "id") UUID actor,
                                         @PathVariable UUID id) {
        Detail result = service.detail(actor, id);
        return ResponseEntity.ok().eTag(Long.toString(result.application().version())).body(result);
    }

    @PostMapping("/{id}/receive")
    public ResponseEntity<ActionResult> receive(@AuthenticationPrincipal(expression = "id") UUID actor,
                                                @PathVariable UUID id,
                                                @RequestHeader(value = "If-Match", required = false) String match,
                                                @RequestBody(required = false) String body) {
        requireEmptyBody(body);
        ActionResult result = service.receive(actor, id, match);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping("/{id}/review")
    public ResponseEntity<ActionResult> startReview(@AuthenticationPrincipal(expression = "id") UUID actor,
                                                    @PathVariable UUID id,
                                                    @RequestHeader(value = "If-Match", required = false) String match,
                                                    @RequestBody(required = false) String body) {
        requireEmptyBody(body);
        ActionResult result = service.startReview(actor, id, match);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping("/{id}/supplement")
    public ResponseEntity<ActionResult> supplement(@AuthenticationPrincipal(expression = "id") UUID actor,
                                                   @PathVariable UUID id,
                                                   @RequestHeader(value = "If-Match", required = false) String match,
                                                   @RequestBody(required = false) String body) {
        ActionResult result = service.supplement(actor, id, match, body);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<ActionResult> approve(@AuthenticationPrincipal(expression = "id") UUID actor,
            @PathVariable UUID id, @RequestHeader(value = "If-Match", required = false) String match,
            @RequestBody(required = false) String body) {
        ActionResult result = service.decide(actor, id, match, body, true);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<ActionResult> reject(@AuthenticationPrincipal(expression = "id") UUID actor,
            @PathVariable UUID id, @RequestHeader(value = "If-Match", required = false) String match,
            @RequestBody(required = false) String body) {
        ActionResult result = service.decide(actor, id, match, body, false);
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }

    private void requireEmptyBody(String body) {
        if (body != null && !body.isBlank())
            throw new Failure(400, "INVALID_BODY", "Hành động này không nhận request body.");
    }

    @GetMapping("/{id}/submissions/{round}/files/{fileId}/content")
    public ResponseEntity<StreamingResponseBody> download(
            @AuthenticationPrincipal(expression = "id") UUID actor, @PathVariable UUID id,
            @PathVariable int round, @PathVariable UUID fileId, HttpServletRequest request) {
        var opened = service.openFile(actor, id, round, fileId);
        var closed = new AtomicBoolean();
        Runnable close = () -> {
            if (closed.compareAndSet(false, true)) {
                try { opened.stream().close(); } catch (IOException ignored) { /* Kết nối đã kết thúc. */ }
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
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(opened.originalName(), StandardCharsets.UTF_8).build().toString())
                    .contentType(MediaType.parseMediaType(opened.mediaType()))
                    .contentLength(opened.sizeBytes()).body(body);
        } catch (RuntimeException error) {
            close.run();
            throw error;
        }
    }
}
