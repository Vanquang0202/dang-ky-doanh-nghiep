package vn.dkdn.citizen;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.SecureRandom;
import java.util.Base64;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class HealthTest {
    @DynamicPropertySource
    static void testKey(DynamicPropertyRegistry registry) {
        byte[] key = new SecureRandom().generateSeed(48);
        registry.add("jwt.secret", () -> Base64.getEncoder().encodeToString(key));
    }

    @Test
    void exposesHealthWithoutConnectionDetails(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void protectsAllOtherEndpoints(@Autowired MockMvc mvc) throws Exception {
        for (String path : new String[]{"/api/v1/me", "/api/v1/applications", "/actuator/env"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
    }
}
