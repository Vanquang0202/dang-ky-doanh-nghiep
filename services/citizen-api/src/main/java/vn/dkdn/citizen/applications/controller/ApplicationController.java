package vn.dkdn.citizen.applications.controller;

import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.dkdn.citizen.applications.dto.Applications.*;
import vn.dkdn.citizen.applications.service.ApplicationService;

@RestController
@RequestMapping("/api/v1/applications")
@PreAuthorize("hasRole('CITIZEN')")
public class ApplicationController {
    private final ApplicationService service;

    public ApplicationController(ApplicationService service) { this.service = service; }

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

    @PutMapping("/{id}/draft")
    public ResponseEntity<Detail> save(@AuthenticationPrincipal(expression = "id") UUID owner,
                                       @PathVariable UUID id,
                                       @RequestHeader(value = "If-Match", required = false) String match,
                                       @RequestBody(required = false) String body) {
        return response(service.save(owner, id, match, body));
    }

    private ResponseEntity<Detail> response(Detail detail) {
        return ResponseEntity.ok().eTag(Long.toString(detail.version())).body(detail);
    }
}
