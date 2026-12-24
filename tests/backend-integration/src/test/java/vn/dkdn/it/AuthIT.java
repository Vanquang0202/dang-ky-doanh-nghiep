package vn.dkdn.it;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuthIT extends BackendITSupport {
    @Test
    void citizenAndOfficerLoginRejectBadCredentialsAndCrossPortalTokens() {
        String[] bases = {citizen(), officer()};
        String[] names = {"dan01", "canbo02"};
        String[] roles = {"CITIZEN", "OFFICER"};
        for (int i = 0; i < bases.length; i++) {
            String base = bases[i], other = bases[1 - i];
            assertEquals("UNAUTHORIZED", checked(base, "GET", "/me", null, null, null, 401).code());
            assertEquals("UNAUTHORIZED", checked(base, "GET", "/applications", null, null, null, 401).code());
            assertEquals("UNAUTHORIZED", checked(base, "POST", "/auth/login", null,
                    Map.of("login", "account-does-not-exist", "password", PASSWORD), null, 401).code());
            assertEquals("UNAUTHORIZED", checked(base, "POST", "/auth/login", null,
                    Map.of("login", names[i], "password", UUID.randomUUID().toString()), null, 401).code());
            var login = checked(base, "POST", "/auth/login", null,
                    Map.of("login", names[i], "password", PASSWORD), null, 200).body();
            assertEquals(900, login.path("expiresIn").asInt());
            String token = login.path("accessToken").asText();
            var profile = checked(base, "GET", "/me", token, null, null, 200).body();
            assertEquals(names[i], profile.path("login").asText());
            assertEquals(List.of(roles[i]), JSON.convertValue(profile.path("roles"), List.class));
            assertFalse(java.util.regex.Pattern.compile("password|hash|token", 2).matcher(profile.toString()).find());
            assertEquals("UNAUTHORIZED", checked(other, "GET", "/me", token, null, null, 401).code());
            assertEquals("UNAUTHORIZED", checked(other, "POST", "/auth/login", null,
                    Map.of("login", names[i], "password", PASSWORD), null, 401).code());
            String[] jwt = token.split("\\.");
            jwt[2] = (jwt[2].charAt(0) == 'A' ? "B" : "A") + jwt[2].substring(1);
            assertEquals("UNAUTHORIZED", checked(base, "GET", "/me", String.join(".", jwt), null, null, 401).code());
        }
    }

    @Test
    void formManagerPermissionIsDistinctFromOfficerRole() {
        String manager = login(officer(), "canbo01");
        String regular = login(officer(), "canbo02");
        checked(officer(), "GET", "/me/permissions/form-manager", manager, null, null, 204);
        assertEquals("FORBIDDEN", checked(officer(), "GET", "/me/permissions/form-manager",
                regular, null, null, 403).code());
    }

    @Test
    void disablingAccountRevokesIssuedTokenAndRestoringReenablesIt() {
        String token = login(citizen(), "dan02");
        assertEquals("t", scalar("SELECT active FROM users WHERE login='dan02' AND email='dan02@example.invalid'"));
        try {
            execute("UPDATE users SET active=false WHERE login='dan02'");
            assertEquals("UNAUTHORIZED", checked(citizen(), "POST", "/auth/login", null,
                    Map.of("login", "dan02", "password", PASSWORD), null, 401).code());
            assertEquals("UNAUTHORIZED", checked(citizen(), "GET", "/me", token, null, null, 401).code());
        } finally {
            execute("UPDATE users SET active=true WHERE login='dan02'");
        }
        checked(citizen(), "GET", "/me", token, null, null, 200);
    }
}
