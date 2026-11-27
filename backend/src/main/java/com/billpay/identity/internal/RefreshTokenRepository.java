package com.billpay.identity.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for identity.refresh_token. Only token hashes are stored, never tokens. */
@Repository
class RefreshTokenRepository {

    record StoredToken(UUID id, UUID userId, UUID familyId, Instant expiresAt, Instant usedAt, Instant revokedAt) {
    }

    private final JdbcClient jdbc;

    RefreshTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID userId, UUID familyId, String tokenHash, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO identity.refresh_token (id, user_id, family_id, token_hash, expires_at)
                VALUES (:id, :userId, :familyId, :tokenHash, :expiresAt)
                """)
                .param("id", id)
                .param("userId", userId)
                .param("familyId", familyId)
                .param("tokenHash", tokenHash)
                .param("expiresAt", utc(expiresAt))
                .update();
    }

    /**
     * FOR UPDATE locks the row until the transaction ends, so two requests using the same token
     * at the same moment are handled one after the other: the second sees it as already used.
     */
    Optional<StoredToken> findByHashForUpdate(String tokenHash) {
        return jdbc.sql("""
                SELECT id, user_id, family_id, expires_at, used_at, revoked_at
                FROM identity.refresh_token WHERE token_hash = :tokenHash FOR UPDATE
                """)
                .param("tokenHash", tokenHash)
                .query(RefreshTokenRepository::map)
                .optional();
    }

    void markUsed(UUID id, Instant now) {
        jdbc.sql("UPDATE identity.refresh_token SET used_at = :now WHERE id = :id")
                .param("id", id).param("now", utc(now)).update();
    }

    /** Revokes every token in the family that is not revoked yet. */
    void revokeFamily(UUID familyId, Instant now) {
        jdbc.sql("UPDATE identity.refresh_token SET revoked_at = :now WHERE family_id = :familyId AND revoked_at IS NULL")
                .param("familyId", familyId).param("now", utc(now)).update();
    }

    private static StoredToken map(ResultSet rs, int rowNum) throws SQLException {
        return new StoredToken(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("family_id", UUID.class),
                instant(rs, "expires_at"),
                instant(rs, "used_at"),
                instant(rs, "revoked_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
