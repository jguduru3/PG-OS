package in.truerenewables.pgcontrol.security;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves the live principal for a token, so deactivating staff, changing roles,
 * or moving a tenant out takes effect within the cache window (30 s) instead of
 * waiting for the JWT to expire.
 */
@Component
public class PrincipalLoader {
    private static final long TTL_MS = 30_000;

    private final JdbcClient jdbc;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(Optional<AppPrincipal> principal, long expiresAt) {}

    public PrincipalLoader(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Optional<AppPrincipal> load(JwtService.Subject s) {
        String key = s.type() + ":" + s.id();
        long now = System.currentTimeMillis();
        Cached c = cache.get(key);
        if (c != null && c.expiresAt() > now) return c.principal();
        Optional<AppPrincipal> p = JwtService.TYPE_STAFF.equals(s.type()) ? loadStaff(s) : loadTenant(s);
        if (cache.size() > 50_000) cache.clear();
        cache.put(key, new Cached(p, now + TTL_MS));
        return p;
    }

    public void evict(String type, long id) { cache.remove(type + ":" + id); }

    private Optional<AppPrincipal> loadStaff(JwtService.Subject s) {
        Optional<Map<String, Object>> row = jdbc.sql("SELECT id, org_id, role, name FROM staff WHERE id = ? AND org_id = ? AND active AND pin_hash IS NOT NULL")
                .params(s.id(), s.orgId()).query().listOfRows().stream().findFirst();
        if (row.isEmpty()) return Optional.empty();
        Map<String, Object> r = row.get();
        AppPrincipal.Role role = AppPrincipal.Role.valueOf((String) r.get("role"));
        List<Long> props = role == AppPrincipal.Role.OWNER
                ? jdbc.sql("SELECT id FROM properties WHERE org_id = ? AND active").param(s.orgId()).query(Long.class).list()
                : jdbc.sql("SELECT sp.property_id FROM staff_properties sp JOIN properties p ON p.id = sp.property_id WHERE sp.staff_id = ? AND p.active")
                    .param(s.id()).query(Long.class).list();
        return Optional.of(new AppPrincipal(s.id(), s.orgId(), role, Set.copyOf(new HashSet<>(props)), (String) r.get("name")));
    }

    private Optional<AppPrincipal> loadTenant(JwtService.Subject s) {
        return jdbc.sql("SELECT id, property_id, name FROM tenants WHERE id = ? AND org_id = ? AND status <> 'LEFT'")
                .params(s.id(), s.orgId()).query((rs, i) -> new AppPrincipal(
                        rs.getLong("id"), s.orgId(), AppPrincipal.Role.TENANT,
                        Set.of(rs.getLong("property_id")), rs.getString("name")))
                .optional();
    }
}
