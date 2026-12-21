package vn.dkdn.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
final class AuthController {
    record Login(String login, String password) {}

    private final Accounts accounts;
    private final Tokens tokens;
    private final String role;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);
    private final String dummy = bcrypt.encode(UUID.randomUUID().toString());
    private final Cache<String, Integer> attempts = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterWrite(Duration.ofMinutes(1)).build();

    AuthController(Accounts accounts, Tokens tokens, String role) {
        this.accounts = accounts;
        this.tokens = tokens;
        this.role = role;
    }

    @PostMapping("/auth/login")
    ResponseEntity<?> login(@RequestBody Login request) {
        if (request.login() == null || request.login().isBlank() || request.login().length() > 100
                || request.password() == null || request.password().isEmpty()
                || request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            return unauthorized();
        }
        String login = request.login().strip().toLowerCase(Locale.ROOT);
        if (attempts.asMap().merge(login, 1, Integer::sum) > 10) {
            return ResponseEntity.status(429).header("Retry-After", "60").body(Map.of("code", "TOO_MANY_ATTEMPTS"));
        }
        var credentials = accounts.credentials(login);
        if (!bcrypt.matches(request.password(), credentials.map(Accounts.Credentials::hash).orElse(dummy))
                || credentials.isEmpty()) return unauthorized();
        var id = credentials.get().id();
        if (accounts.active(id).filter(user -> user.roles().contains(role)).isEmpty()) return unauthorized();
        attempts.invalidate(login);
        return ResponseEntity.ok(tokens.issue(id));
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(401).body(Map.of("code", "UNAUTHORIZED"));
    }

    @GetMapping("/me")
    Accounts.Profile me(@AuthenticationPrincipal Accounts.Profile user) {
        return user;
    }
}
