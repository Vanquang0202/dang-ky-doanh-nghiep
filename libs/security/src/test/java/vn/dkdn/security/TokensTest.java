package vn.dkdn.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TokensTest {
    private final byte[] key = new SecureRandom().generateSeed(48);
    private final Tokens tokens = new Tokens(Base64.getEncoder().encodeToString(key), "citizen-api");
    private final UUID user = UUID.randomUUID();

    @Test
    void validToken() {
        var issued = tokens.issue(user);
        assertEquals(user.toString(), tokens.decoder().decode(issued.accessToken()).getSubject());
        assertEquals(86400, issued.expiresIn());
    }

    @Test
    void expiredOrMissingExpiration() {
        reject("urn:dkdn:citizen-api", "citizen-api", Instant.now().minusSeconds(1));
        reject("urn:dkdn:citizen-api", "citizen-api", null);
    }

    @Test
    void wrongIssuerOrAudienceEvenWithSameSigningKey() {
        reject("urn:dkdn:officer-api", "citizen-api", Instant.now().plusSeconds(60));
        reject("urn:dkdn:citizen-api", "officer-api", Instant.now().plusSeconds(60));
    }

    private void reject(String issuer, String audience, Instant expires) {
        var claims = JwtClaimsSet.builder().subject(user.toString()).issuer(issuer)
                .audience(List.of(audience)).issuedAt(Instant.now().minusSeconds(120));
        if (expires != null) claims.expiresAt(expires);
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        var signed = encoder.encode(JwtEncoderParameters.from(header, claims.build()));
        assertThrows(JwtValidationException.class, () -> tokens.decoder().decode(signed.getTokenValue()));
    }
}
