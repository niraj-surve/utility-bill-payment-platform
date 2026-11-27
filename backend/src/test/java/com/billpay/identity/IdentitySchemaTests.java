package com.billpay.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billpay.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Checks that the V1 migration ran and that the database itself enforces the identity rules. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional // each test's rows are rolled back afterwards
class IdentitySchemaTests {

    @Autowired
    JdbcClient jdbc;

    @Test
    void newUserGetsDefaults() {
        UUID id = insertUser("asha@example.com", "CUSTOMER");

        var row = jdbc.sql("SELECT status, locale, version FROM identity.app_user WHERE id = :id")
                .param("id", id)
                .query()
                .singleRow();

        assertThat(row).containsEntry("status", "ACTIVE")
                .containsEntry("locale", "en-IN")
                .containsEntry("version", 0L);
    }

    @Test
    void emailIsUniqueIgnoringCase() {
        insertUser("ravi@example.com", "CUSTOMER");

        assertThatThrownBy(() -> insertUser("Ravi@Example.com", "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unknownRoleIsRejected() {
        assertThatThrownBy(() -> insertUser("x@example.com", "ADMIN"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void refreshTokenMustBelongToARealUser() {
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO identity.refresh_token (id, user_id, family_id, token_hash, expires_at)
                        VALUES (:id, :userId, :familyId, 'hash', now() + interval '7 days')
                        """)
                .param("id", UUID.randomUUID())
                .param("userId", UUID.randomUUID())
                .param("familyId", UUID.randomUUID())
                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID insertUser(String email, String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO identity.app_user (id, email, password_hash, role)
                VALUES (:id, :email, 'not-a-real-hash', :role)
                """)
                .param("id", id)
                .param("email", email)
                .param("role", role)
                .update();
        return id;
    }
}
