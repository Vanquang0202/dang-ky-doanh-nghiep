package vn.dkdn.officer.forms.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.dkdn.officer.forms.dto.Forms.*;
import vn.dkdn.officer.forms.service.FormService;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasRole('FORM_MANAGER')")
public class FormController {
    private final FormService service;

    public FormController(FormService service) {
        this.service = service;
    }

    @GetMapping("/procedures")
    public Page<CatalogItem> procedures() {
        return new Page<>(service.procedures(), null);
    }

    @GetMapping("/document-types")
    public Page<CatalogItem> types() {
        return new Page<>(service.types(), null);
    }

    @GetMapping("/procedures/{code}/schemas")
    public RevisionPage revisions(@PathVariable String code, @RequestParam(required = false) Integer cursor,
                                    @RequestParam(defaultValue = "20") int limit) {
        return service.revisions(code, cursor, limit);
    }

    @GetMapping("/schemas/{id}")
    public ResponseEntity<Detail> detail(@PathVariable UUID id) {
        return response(service.get(id));
    }

    @PostMapping("/procedures/{code}/schemas")
    public ResponseEntity<Detail> create(@PathVariable String code, @AuthenticationPrincipal(expression = "id") UUID user,
                                         @RequestBody(required = false) String body) {
        Detail result = service.create(code, user, body);
        return ResponseEntity.created(URI.create("/api/v1/schemas/" + result.id()))
                .eTag(Long.toString(result.version())).body(result);
    }

    @PostMapping("/schemas/{id}/publish")
    public ResponseEntity<Detail> publish(@PathVariable UUID id, @AuthenticationPrincipal(expression = "id") UUID user,
            @RequestHeader(value = "If-Match", required = false) String match,
            @RequestBody(required = false) String body) {
        return response(service.publish(id, user, match, body));
    }

    @PutMapping("/schemas/{id}")
    public ResponseEntity<Detail> save(@PathVariable UUID id, @RequestHeader(value = "If-Match", required = false) String match,
                                       @RequestBody(required = false) String body) {
        return response(service.save(id, match, body));
    }

    private ResponseEntity<Detail> response(Detail result) {
        return ResponseEntity.ok().eTag(Long.toString(result.version())).body(result);
    }
}
