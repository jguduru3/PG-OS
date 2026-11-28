package in.truerenewables.pgcontrol.audit;

import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Writes to the append-only audit_log in the caller's transaction, so an action
 * and its log entry commit or roll back together. UPDATE/DELETE are blocked by a
 * database trigger.
 */
@Service
public class AuditService {
    private final JdbcClient jdbc;

    public AuditService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void log(String action, String entity, Long entityId, Map<String, ?> details) {
        AppPrincipal p = CurrentUser.get();
        log(p.orgId(), p.actorType(), p.id(), action, entity, entityId, details);
    }

    public void log(long orgId, String actorType, Long actorId, String action, String entity, Long entityId, Map<String, ?> details) {
        String json = details == null ? null : toJson(details);
        jdbc.sql("INSERT INTO audit_log (org_id, actor_type, actor_id, action, entity, entity_id, details) VALUES (?,?,?,?,?,?,?)")
                .params(orgId, actorType, actorId, action, entity, entityId, json)
                .update();
    }

    /** Flat JSON object; values are written as strings, numbers or booleans. */
    static String toJson(Map<String, ?> m) {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, ?> e : m.entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append('"').append(escape(e.getKey())).append("\":");
            Object v = e.getValue();
            if (v == null) b.append("null");
            else if (v instanceof Number || v instanceof Boolean) b.append(v);
            else b.append('"').append(escape(String.valueOf(v))).append('"');
        }
        return b.append('}').toString();
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.toString();
    }
}
