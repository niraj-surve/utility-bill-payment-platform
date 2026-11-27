package com.billpay.identity.internal;

import com.billpay.audit.Audit;
import com.billpay.identity.Role;
import com.billpay.identity.UserAdmin;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultUserAdmin implements UserAdmin {

    private final JdbcClient jdbc;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final Audit audit;

    DefaultUserAdmin(JdbcClient jdbc, PasswordPolicy passwordPolicy, PasswordEncoder passwordEncoder, Audit audit) {
        this.jdbc = jdbc;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Override
    public List<UserView> search(String emailContains, Role role, int limit) {
        return jdbc.sql("""
                SELECT u.id, u.email, u.role, u.status, bu.biller_id, u.created_at
                FROM identity.app_user u LEFT JOIN identity.biller_user bu ON bu.user_id = u.id
                WHERE (CAST(:email AS text) IS NULL OR lower(u.email) LIKE '%' || lower(:email) || '%')
                  AND (CAST(:role AS text) IS NULL OR u.role = :role)
                ORDER BY u.created_at DESC LIMIT :limit
                """)
                .param("email", emailContains).param("role", role == null ? null : role.name()).param("limit", Math.clamp(limit, 1, 200))
                .query((rs, n) -> new UserView(rs.getObject("id", UUID.class), rs.getString("email"), Role.valueOf(rs.getString("role")),
                        rs.getString("status"), rs.getObject("biller_id", UUID.class), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    @Override
    @Transactional
    public UserView create(String email, Role role, UUID billerId, String initialPassword, String actorId, String ip) {
        if (role == Role.CUSTOMER) {
            throw ApiException.invalidField("role", "Customers register themselves on the portal.");
        }
        if (role == Role.BILLER_USER && billerId == null) {
            throw ApiException.invalidField("biller_id", "A biller user must belong to one biller.");
        }
        passwordPolicy.check(initialPassword);
        UUID id = Ids.newId();
        String normalised = email.strip().toLowerCase(Locale.ROOT);
        try {
            jdbc.sql("INSERT INTO identity.app_user (id, email, password_hash, role) VALUES (:id, :email, :hash, :role)")
                    .param("id", id).param("email", normalised).param("hash", passwordEncoder.encode(initialPassword))
                    .param("role", role.name()).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.EMAIL_ALREADY_REGISTERED, "An account with this email already exists.");
        }
        if (role == Role.BILLER_USER) {
            jdbc.sql("INSERT INTO identity.biller_user (id, user_id, biller_id) VALUES (:id, :user, :biller)")
                    .param("id", Ids.newId()).param("user", id).param("biller", billerId).update();
        }
        audit.record(new Audit.Actor(actorId, "SUPERVISOR", ip), "USER_CREATED", "USER", id.toString(),
                billerId == null ? Map.of("role", role.name()) : Map.of("role", role.name(), "biller_id", billerId.toString()));
        return search(normalised, null, 1).getFirst();
    }

    @Override
    @Transactional
    public UserView setStatus(UUID userId, String status, String actorId, String ip) {
        if (!List.of("ACTIVE", "LOCKED", "DEACTIVATED").contains(status)) {
            throw ApiException.invalidField("status", "Use ACTIVE, LOCKED or DEACTIVATED.");
        }
        Map<String, Object> before = jdbc.sql("SELECT email, status FROM identity.app_user WHERE id = :id").param("id", userId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such user."));
        if ("DEACTIVATED".equals(before.get("status"))) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "A deactivated account cannot be changed.");
        }
        if ("DEACTIVATED".equals(status)) {
            jdbc.sql("""
                    UPDATE identity.app_user SET status = 'DEACTIVATED', phone = NULL, email = :anonymised,
                           updated_at = now(), version = version + 1 WHERE id = :id
                    """).param("id", userId).param("anonymised", "deactivated+" + fingerprint((String) before.get("email")) + "@invalid").update();
        } else {
            jdbc.sql("UPDATE identity.app_user SET status = :s, updated_at = now(), version = version + 1 WHERE id = :id")
                    .param("s", status).param("id", userId).update();
        }
        if (!"ACTIVE".equals(status)) {
            // End every session now: no new access tokens from existing refresh tokens.
            jdbc.sql("UPDATE identity.refresh_token SET revoked_at = now() WHERE user_id = :id AND revoked_at IS NULL")
                    .param("id", userId).update();
        }
        audit.record(new Audit.Actor(actorId, "SUPERVISOR", ip), "USER_STATUS_CHANGED", "USER", userId.toString(),
                Map.of("before", before.get("status"), "after", status));
        return jdbc.sql("""
                SELECT u.id, u.email, u.role, u.status, bu.biller_id, u.created_at FROM identity.app_user u
                LEFT JOIN identity.biller_user bu ON bu.user_id = u.id WHERE u.id = :id
                """).param("id", userId)
                .query((rs, n) -> new UserView(rs.getObject("id", UUID.class), rs.getString("email"), Role.valueOf(rs.getString("role")),
                        rs.getString("status"), rs.getObject("biller_id", UUID.class), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .single();
    }

    private static String fingerprint(String email) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(email.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 24);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
