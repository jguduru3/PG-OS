package in.truerenewables.pgcontrol.audit;

import in.truerenewables.pgcontrol.common.PageResult;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/audit")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class AuditController {
    private final JdbcClient jdbc;

    public AuditController(JdbcClient jdbc) { this.jdbc = jdbc; }

    public record Entry(long id, String actorType, Long actorId, String actorName, String action, String entity, Long entityId, String details, Instant at) {}

    @GetMapping
    public PageResult<Entry> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        long org = CurrentUser.get().orgId();
        int s = PageResult.clampSize(size);
        List<Entry> items = jdbc.sql("""
                SELECT a.id, a.actor_type, a.actor_id,
                       CASE WHEN a.actor_type = 'STAFF' THEN s.name WHEN a.actor_type = 'TENANT' THEN t.name ELSE 'Support' END,
                       a.action, a.entity, a.entity_id, a.details, a.at
                FROM audit_log a
                LEFT JOIN staff s ON a.actor_type = 'STAFF' AND s.id = a.actor_id
                LEFT JOIN tenants t ON a.actor_type = 'TENANT' AND t.id = a.actor_id
                WHERE a.org_id = ? ORDER BY a.at DESC, a.id DESC LIMIT ? OFFSET ?""")
                .params(org, s, (long) Math.max(page, 0) * s)
                .query((rs, i) -> new Entry(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), (Long) rs.getObject(7), rs.getString(8), rs.getTimestamp(9).toInstant()))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM audit_log WHERE org_id = ?").param(org).query(Long.class).single();
        return new PageResult<>(items, page, s, total);
    }
}
