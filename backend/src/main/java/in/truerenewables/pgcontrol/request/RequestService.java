package in.truerenewables.pgcontrol.request;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.PageResult;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.*;

/** Tenant requests: OPEN -> IN_PROGRESS -> DONE, with a visible history. */
@Service
public class RequestService {
    public enum Category { WATER, ELECTRICITY, WIFI, CLEANING, FOOD, OTHER }
    public enum Status { OPEN, IN_PROGRESS, DONE }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final PhotoStorage photos;

    public RequestService(JdbcClient jdbc, AccessGuard guard, AuditService audit, PhotoStorage photos) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.photos = photos;
    }

    public record RequestView(Long id, Long propertyId, Long tenantId, String tenantName, String room, Category category,
                              String description, boolean hasPhoto, Status status, Instant createdAt, Instant updatedAt) {}

    private static final String SELECT = """
            SELECT q.*, t.name AS tenant_name, r.name AS room FROM service_requests q
            JOIN tenants t ON t.id = q.tenant_id LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id\s""";

    private static RequestView map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new RequestView(rs.getLong("id"), rs.getLong("property_id"), rs.getLong("tenant_id"), rs.getString("tenant_name"),
                rs.getString("room"), Category.valueOf(rs.getString("category")), rs.getString("description"),
                rs.getString("photo_path") != null, Status.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    /** Called from the tenant app. */
    @Transactional
    public RequestView raise(Category category, String description, MultipartFile photo) {
        AppPrincipal me = CurrentUser.get();
        if (description == null || description.isBlank() || description.length() > 1000) {
            throw ApiException.badRequest("BAD_DESCRIPTION", "Describe the problem in up to 1000 characters");
        }
        Integer open = jdbc.sql("SELECT count(*) FROM service_requests WHERE tenant_id = ? AND status <> 'DONE'")
                .param(me.id()).query(Integer.class).single();
        if (open >= 10) throw ApiException.conflict("TOO_MANY_OPEN", "You already have 10 open requests");
        String photoName = photos.save(photo);
        Long propertyId = me.propertyIds().iterator().next();
        Long id = jdbc.sql("""
                INSERT INTO service_requests (org_id, property_id, tenant_id, category, description, photo_path)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(me.orgId(), propertyId, me.id(), category.name(), description.trim(), photoName)
                .query(Long.class).single();
        jdbc.sql("INSERT INTO request_events (request_id, status, actor_type, actor_id) VALUES (?, 'OPEN', 'TENANT', ?)")
                .params(id, me.id()).update();
        audit.log("REQUEST_RAISED", "service_request", id, Map.of("category", category));
        return get(id);
    }

    @Transactional
    public RequestView move(Long id, Status to) {
        AppPrincipal me = CurrentUser.get();
        RequestView cur = get(id);
        guard.requireProperty(cur.propertyId());
        boolean ok = (cur.status() == Status.OPEN && to == Status.IN_PROGRESS)
                || (cur.status() == Status.IN_PROGRESS && to == Status.DONE)
                || (cur.status() == Status.OPEN && to == Status.DONE)
                || (cur.status() == Status.DONE && to == Status.OPEN);   // reopen
        if (!ok) throw ApiException.conflict("BAD_TRANSITION", "Cannot move a request from " + cur.status() + " to " + to);
        int n = jdbc.sql("UPDATE service_requests SET status = ?, updated_at = now() WHERE id = ? AND status = ?")
                .params(to.name(), id, cur.status().name()).update();
        if (n == 0) throw ApiException.conflict("CONCURRENT_UPDATE", "Someone else updated this request. Refresh and retry.");
        jdbc.sql("INSERT INTO request_events (request_id, status, actor_type, actor_id) VALUES (?, ?, 'STAFF', ?)")
                .params(id, to.name(), me.id()).update();
        audit.log("REQUEST_" + to.name(), "service_request", id, null);
        return get(id);
    }

    @Transactional(readOnly = true)
    public RequestView get(Long id) {
        AppPrincipal me = CurrentUser.get();
        RequestView v = jdbc.sql(SELECT + "WHERE q.id = ? AND q.org_id = ?").params(id, me.orgId())
                .query(RequestService::map).optional().orElseThrow(() -> ApiException.notFound("Request"));
        boolean allowed = me.isTenant() ? v.tenantId().equals(me.id()) : me.propertyIds().contains(v.propertyId());
        if (!allowed) throw ApiException.notFound("Request");
        return v;
    }

    @Transactional(readOnly = true)
    public PageResult<RequestView> list(Long propertyId, Status status, int page, int size) {
        List<Long> scope = guard.scope(propertyId);
        int s = PageResult.clampSize(size);
        Map<String, Object> p = new HashMap<>();
        p.put("scope", scope);
        p.put("limit", s);
        p.put("offset", (long) Math.max(page, 0) * s);
        // Built per case (no "IS NULL OR" trick) so the planner can use idx_requests_property_status.
        String where = "WHERE q.property_id IN (:scope) ";
        if (status != null) {
            where += "AND q.status = :st ";
            p.put("st", status.name());
        }
        List<RequestView> rows = jdbc.sql(SELECT + where + "ORDER BY (q.status = 'DONE'), q.created_at DESC LIMIT :limit OFFSET :offset")
                .params(p).query(RequestService::map).list();
        long total = jdbc.sql("SELECT count(*) FROM service_requests q " + where).params(p).query(Long.class).single();
        return new PageResult<>(rows, page, s, total);
    }

    @Transactional(readOnly = true)
    public List<RequestView> forTenant(long tenantId) {
        return jdbc.sql(SELECT + "WHERE q.tenant_id = ? ORDER BY q.created_at DESC LIMIT 100").param(tenantId)
                .query(RequestService::map).list();
    }

    public record Event(Status status, String actorType, Instant at) {}

    @Transactional(readOnly = true)
    public List<Event> history(Long id) {
        get(id); // access check
        return jdbc.sql("SELECT status, actor_type, at FROM request_events WHERE request_id = ? ORDER BY at, id").param(id)
                .query((rs, i) -> new Event(Status.valueOf(rs.getString(1)), rs.getString(2), rs.getTimestamp(3).toInstant())).list();
    }

    @Transactional(readOnly = true)
    public String photoName(Long id) {
        get(id);
        String name = jdbc.sql("SELECT photo_path FROM service_requests WHERE id = ? AND photo_path IS NOT NULL").param(id)
                .query(String.class).list().stream().findFirst().orElse(null);
        if (name == null) throw ApiException.notFound("Photo");
        return name;
    }

    @Transactional(readOnly = true)
    public Messages.WaMessage reply(Long id) {
        RequestView v = get(id);
        Map<String, Object> t = jdbc.sql("SELECT phone, language FROM tenants WHERE id = ?").param(v.tenantId()).query().singleRow();
        String text = Messages.render(Lang.of((String) t.get("language")), Messages.Key.REQUEST_REPLY,
                Map.of("name", v.tenantName(), "category", v.category().name().toLowerCase()));
        return Messages.WaMessage.of((String) t.get("phone"), text);
    }
}
