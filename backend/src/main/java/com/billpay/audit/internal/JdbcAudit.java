package com.billpay.audit.internal;

import com.billpay.audit.Audit;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class JdbcAudit implements Audit {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    JdbcAudit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Actor actor, String action, String entityType, String entityId, Map<String, Object> detail) {
        jdbc.sql("""
                INSERT INTO audit.audit_event (actor_id, actor_role, action, entity_type, entity_id, detail, ip)
                VALUES (:actor, :role, :action, :type, :id, CAST(:detail AS jsonb), :ip)
                """)
                .param("actor", actor.id()).param("role", actor.role()).param("action", action)
                .param("type", entityType).param("id", entityId).param("detail", JSON.writeValueAsString(detail))
                .param("ip", actor.ip())
                .update();
    }
}
