package in.truerenewables.pgcontrol.org;

import in.truerenewables.pgcontrol.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class FeatureService {
    private static final long TTL_MS = 30_000;
    private final JdbcClient jdbc;
    private final Map<Long, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(Map<Feature, Boolean> flags, long expiresAt) {}

    public FeatureService(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Map<Feature, Boolean> all(long orgId) {
        Cached c = cache.get(orgId);
        if (c != null && c.expiresAt() > System.currentTimeMillis()) return c.flags();
        Map<Feature, Boolean> flags = new EnumMap<>(Feature.class);
        for (Feature f : Feature.values()) flags.put(f, f.defaultEnabled);
        jdbc.sql("SELECT feature, enabled FROM org_features WHERE org_id = ?").param(orgId)
                .query((rs, i) -> {
                    try { flags.put(Feature.valueOf(rs.getString(1)), rs.getBoolean(2)); } catch (IllegalArgumentException ignored) { }
                    return null;
                }).list();
        cache.put(orgId, new Cached(flags, System.currentTimeMillis() + TTL_MS));
        return flags;
    }

    public boolean isEnabled(long orgId, Feature f) { return all(orgId).get(f); }

    public void require(long orgId, Feature f) {
        if (!isEnabled(orgId, f)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FEATURE_DISABLED",
                    "The " + f.name().toLowerCase().replace('_', ' ') + " add-on is switched off");
        }
    }

    public void set(long orgId, Feature f, boolean enabled) {
        jdbc.sql("INSERT INTO org_features (org_id, feature, enabled) VALUES (?, ?, ?) " +
                        "ON CONFLICT (org_id, feature) DO UPDATE SET enabled = EXCLUDED.enabled")
                .params(orgId, f.name(), enabled).update();
        cache.remove(orgId);
    }
}
