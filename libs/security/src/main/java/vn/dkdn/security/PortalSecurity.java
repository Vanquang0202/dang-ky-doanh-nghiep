package vn.dkdn.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class PortalSecurity {
    private final String role;
    private final Tokens tokens;

    public PortalSecurity(@Value("${spring.application.name}") String api, @Value("${jwt.secret}") String secret) {
        role = switch (api) {
            case "citizen-api" -> "CITIZEN";
            case "officer-api" -> "OFFICER";
            default -> throw new IllegalArgumentException("Unexpected portal");
        };
        tokens = new Tokens(secret, api);
    }

    @Bean
    Accounts accounts(JdbcClient jdbc) {
        return new Accounts(jdbc);
    }

    @Bean
    AuthController authController(Accounts accounts) {
        return new AuthController(accounts, tokens, role);
    }

    @Bean
    SecurityFilterChain apiChain(HttpSecurity http, Accounts accounts) throws Exception {
        AuthenticationEntryPoint unauthorized = (req, res, ex) -> {
            res.setHeader("WWW-Authenticate", "Bearer");
            error(res, 401, "UNAUTHORIZED");
        };
        AccessDeniedHandler forbidden = (req, res, ex) -> error(res, 403, "FORBIDDEN");
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable()).logout(l -> l.disable())
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                        .anyRequest().hasRole(role))
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden)
                        .jwt(j -> j.decoder(tokens.decoder()).jwtAuthenticationConverter(jwt -> {
                            var user = accounts.active(UUID.fromString(jwt.getSubject()))
                                    .orElseThrow(() -> new InvalidBearerTokenException("Inactive account"));
                            var authorities = user.roles().stream()
                                    .map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
                            return UsernamePasswordAuthenticationToken.authenticated(user, null, authorities);
                        })))
                .build();
    }

    private static void error(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}
