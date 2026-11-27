package com.billpay.identity.internal;

import com.billpay.identity.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for identity.app_user (ADR-004: JdbcClient, named parameters, no JPA). */
@Repository
class UserRepository {

    private static final String COLUMNS =
            "id, email, phone, password_hash, role, status, locale, version, created_at";

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UserAccount user) {
        jdbc.sql("""
                INSERT INTO identity.app_user (id, email, phone, password_hash, role, status, locale)
                VALUES (:id, :email, :phone, :passwordHash, :role, :status, :locale)
                """)
                .param("id", user.id())
                .param("email", user.email())
                .param("phone", user.phone())
                .param("passwordHash", user.passwordHash())
                .param("role", user.role().name())
                .param("status", user.status().name())
                .param("locale", user.locale())
                .update();
    }

    /** Case-insensitive, and served by the unique index on lower(email). */
    Optional<UserAccount> findByEmail(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.app_user WHERE lower(email) = lower(:email)")
                .param("email", email)
                .query(UserRepository::map)
                .optional();
    }

    Optional<UserAccount> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.app_user WHERE id = :id")
                .param("id", id)
                .query(UserRepository::map)
                .optional();
    }

    private static UserAccount map(ResultSet rs, int rowNum) throws SQLException {
        return new UserAccount(
                rs.getObject("id", UUID.class),
                rs.getString("email"),
                rs.getString("phone"),
                rs.getString("password_hash"),
                Role.valueOf(rs.getString("role")),
                UserAccount.Status.valueOf(rs.getString("status")),
                rs.getString("locale"),
                rs.getLong("version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
