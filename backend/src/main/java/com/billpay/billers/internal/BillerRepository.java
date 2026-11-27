package com.billpay.billers.internal;

import com.billpay.billers.BillerCategory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for billers.biller. */
@Repository
class BillerRepository {

    /** One row of billers.biller, without the fee policy (not shown to customers). */
    record Biller(UUID id, String code, String name, BillerCategory category, Status status) {

        enum Status { ACTIVE, DISABLED }
    }

    private final JdbcClient jdbc;

    BillerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** All billers, optionally of one category, sorted by name. */
    List<Biller> findAll(BillerCategory category) {
        return jdbc.sql("""
                SELECT id, code, name, category, status FROM billers.biller
                WHERE (CAST(:category AS text) IS NULL OR category = :category)
                ORDER BY name
                """)
                .param("category", category == null ? null : category.name())
                .query(BillerRepository::map)
                .list();
    }

    Optional<Biller> findById(UUID id) {
        return jdbc.sql("SELECT id, code, name, category, status FROM billers.biller WHERE id = :id")
                .param("id", id)
                .query(BillerRepository::map)
                .optional();
    }

    private static Biller map(ResultSet rs, int rowNum) throws SQLException {
        return new Biller(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                BillerCategory.valueOf(rs.getString("category")),
                Biller.Status.valueOf(rs.getString("status")));
    }
}
