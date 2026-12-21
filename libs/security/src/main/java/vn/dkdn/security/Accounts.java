package vn.dkdn.security;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

final class Accounts {
    record Profile(UUID id, String login, String fullName, String email, String phone, List<String> roles) {}
    record Credentials(UUID id, String hash) {}

    private final JdbcClient db;

    Accounts(JdbcClient db) {
        this.db = db;
    }

    Optional<Credentials> credentials(String login) {
        return db.sql("SELECT id, password_hash AS hash FROM users WHERE lower(login) = lower(?) AND active")
                .param(login).query(Credentials.class).optional();
    }

    Optional<Profile> active(UUID id) {
        return db.sql("""
                SELECT u.id, u.login, u.full_name, u.email, u.phone, string_agg(r.code, ',' ORDER BY r.code) AS roles
                FROM users u JOIN user_roles ur ON u.id = ur.user_id JOIN roles r ON ur.role_id = r.id
                WHERE u.id = ? AND u.active GROUP BY u.id
                """).param(id).query((rs, row) -> new Profile(id, rs.getString("login"), rs.getString("full_name"),
                        rs.getString("email"), rs.getString("phone"), List.of(rs.getString("roles").split(","))))
                .optional();
    }
}
