package vn.dkdn.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

final class Tokens {
    record Access(String accessToken, long expiresIn) {}

    private static final long LIFETIME = 86400;
    private final String issuer;
    private final String audience;
    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    Tokens(String secret, String audience) {
        this.audience = audience;
        this.issuer = "urn:dkdn:" + audience;
        byte[] bytes = Base64.getDecoder().decode(secret);
        if (bytes.length < 32) throw new IllegalArgumentException("JWT key must contain at least 256 bits");
        var key = new SecretKeySpec(bytes, "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(this::validate);
    }

    private OAuth2TokenValidatorResult validate(Jwt jwt) {
        Instant now = Instant.now();
        try {
            UUID.fromString(jwt.getSubject());
            if (issuer.equals(jwt.getClaimAsString("iss")) && List.of(audience).equals(jwt.getAudience())
                    && jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(now)
                    && (jwt.getNotBefore() == null || !jwt.getNotBefore().isAfter(now))) {
                return OAuth2TokenValidatorResult.success();
            }
        } catch (IllegalArgumentException | NullPointerException malformed) {
            // A missing or malformed subject cannot identify an account.
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    JwtDecoder decoder() {
        return decoder;
    }

    Access issue(UUID user) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience))
                .subject(user.toString()).issuedAt(now).expiresAt(now.plusSeconds(LIFETIME))
                .id(UUID.randomUUID().toString()).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return new Access(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), LIFETIME);
    }
}
