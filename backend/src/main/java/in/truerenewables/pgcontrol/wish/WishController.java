package in.truerenewables.pgcontrol.wish;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/**
 * Birthday and festival wishes, signed by the PG, in each tenant's language.
 * The festival calendar is platform data shared by all PGs, maintained through
 * Flyway migrations (see V2__reference_data.sql) so no tenant org can edit it.
 */
@RestController
@RequestMapping("/api/wishes")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class WishController {
    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final Clock clock;
    private final AuditService audit;

    public WishController(JdbcClient jdbc, AccessGuard guard, Clock clock, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.clock = clock;
        this.audit = audit;
    }

    public record Wish(String type, Long tenantId, String tenantName, String occasion, Messages.WaMessage whatsapp) {}

    public record Today(LocalDate date, List<Wish> birthdays, List<String> festivals, List<Wish> festivalWishes) {}

    @GetMapping("/today")
    @Transactional(readOnly = true)
    public Today today(@RequestParam(required = false) Long propertyId) {
        guard.requireFeature(Feature.WISHES);
        List<Long> scope = guard.scope(propertyId);
        AppPrincipal me = CurrentUser.get();
        LocalDate d = clock.today();
        String brand = jdbc.sql("SELECT brand_name FROM organizations WHERE id = ?").param(me.orgId()).query(String.class).single();

        List<Wish> birthdays = jdbc.sql("""
                SELECT id, name, phone, language FROM tenants
                WHERE property_id IN (:scope) AND status <> 'LEFT'
                  AND EXTRACT(MONTH FROM date_of_birth) = :m AND EXTRACT(DAY FROM date_of_birth) = :d
                ORDER BY name""")
                .param("scope", scope).param("m", d.getMonthValue()).param("d", d.getDayOfMonth())
                .query((rs, i) -> {
                    String text = Messages.render(Lang.of(rs.getString("language")), Messages.Key.BIRTHDAY,
                            Map.of("name", rs.getString("name"), "pg", brand));
                    return new Wish("BIRTHDAY", rs.getLong("id"), rs.getString("name"), "Birthday", Messages.WaMessage.of(rs.getString("phone"), text));
                }).list();

        List<String> festivals = jdbc.sql("""
                SELECT f.name FROM festivals f
                LEFT JOIN org_festivals o ON o.code = f.code AND o.org_id = ?
                WHERE f.on_date = ? AND COALESCE(o.enabled, TRUE)""")
                .params(me.orgId(), d).query(String.class).list();

        List<Wish> festivalWishes = new ArrayList<>();
        if (!festivals.isEmpty()) {
            String festival = festivals.get(0);
            festivalWishes = jdbc.sql("""
                    SELECT id, name, phone, language FROM tenants WHERE property_id IN (:scope) AND status <> 'LEFT' ORDER BY name LIMIT 2000""")
                    .param("scope", scope)
                    .query((rs, i) -> {
                        String text = Messages.render(Lang.of(rs.getString("language")), Messages.Key.FESTIVAL,
                                Map.of("name", rs.getString("name"), "festival", festival, "pg", brand));
                        return new Wish("FESTIVAL", rs.getLong("id"), rs.getString("name"), festival, Messages.WaMessage.of(rs.getString("phone"), text));
                    }).list();
        }
        return new Today(d, birthdays, festivals, festivalWishes);
    }

    public record FestivalSetting(String code, String name, LocalDate nextDate, boolean enabled) {}

    @GetMapping("/festivals")
    @Transactional(readOnly = true)
    public List<FestivalSetting> festivals() {
        long org = CurrentUser.get().orgId();
        return jdbc.sql("""
                SELECT f.code, MIN(f.name) AS name, MIN(f.on_date) FILTER (WHERE f.on_date >= ?) AS next_date, COALESCE(BOOL_AND(o.enabled), TRUE) AS enabled
                FROM festivals f LEFT JOIN org_festivals o ON o.code = f.code AND o.org_id = ?
                GROUP BY f.code ORDER BY 3 NULLS LAST""")
                .params(clock.today(), org)
                .query((rs, i) -> new FestivalSetting(rs.getString(1), rs.getString(2),
                        rs.getDate(3) == null ? null : rs.getDate(3).toLocalDate(), rs.getBoolean(4)))
                .list();
    }

    @PutMapping("/festivals/{code}")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    @Transactional
    public void toggle(@PathVariable String code, @RequestParam boolean enabled) {
        long org = CurrentUser.get().orgId();
        Integer known = jdbc.sql("SELECT count(*) FROM festivals WHERE code = ?").param(code).query(Integer.class).single();
        if (known == 0) throw ApiException.notFound("Festival");
        jdbc.sql("INSERT INTO org_festivals (org_id, code, enabled) VALUES (?, ?, ?) ON CONFLICT (org_id, code) DO UPDATE SET enabled = EXCLUDED.enabled")
                .params(org, code, enabled).update();
        audit.log("FESTIVAL_TOGGLED", "organization", org, Map.of("code", code, "enabled", enabled));
    }
}
