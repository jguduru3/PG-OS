package in.truerenewables.pgcontrol.dashboard;

import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.Money;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Owner home: the whole PG in 10 seconds. */
@RestController
@RequestMapping("/api/dashboard")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class DashboardController {
    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final Clock clock;

    public DashboardController(JdbcClient jdbc, AccessGuard guard, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.clock = clock;
    }

    public record RentGlance(BigDecimal invoiced, BigDecimal collected, BigDecimal due, int lateCount) {}

    public record LateTenant(Long tenantId, Long invoiceId, String name, String room, BigDecimal due, int daysLate) {}

    public record NeedsYou(int paymentsToConfirm, List<LateTenant> overdue, int birthdaysToday, int openRequests, int emptyBeds,
                           int movingOutThisWeek, int idsToVerify) {}

    public record Dashboard(LocalDate date, RentGlance rent, NeedsYou needsYou, Messages.WaMessage dailySummary) {}

    @GetMapping
    @Transactional(readOnly = true)
    public Dashboard get(@RequestParam(required = false) Long propertyId) {
        List<Long> scope = guard.scope(propertyId);
        AppPrincipal me = CurrentUser.get();
        LocalDate today = clock.today();
        Map<String, Object> p = new HashMap<>();
        p.put("scope", scope);
        p.put("period", today.withDayOfMonth(1));
        p.put("today", today);
        p.put("week", today.plusDays(7));

        RentGlance rent = jdbc.sql("""
                SELECT COALESCE(SUM(amount), 0), COALESCE(SUM(paid_amount), 0),
                       COUNT(*) FILTER (WHERE status <> 'PAID' AND due_date < :today)
                FROM invoices WHERE property_id IN (:scope) AND period = :period""")
                .params(p).query((rs, i) -> new RentGlance(rs.getBigDecimal(1), rs.getBigDecimal(2),
                        rs.getBigDecimal(1).subtract(rs.getBigDecimal(2)), rs.getInt(3))).single();

        List<LateTenant> overdue = jdbc.sql("""
                SELECT t.id, i.id, t.name, r.name, i.amount - i.paid_amount, :today - i.due_date
                FROM invoices i JOIN tenants t ON t.id = i.tenant_id
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                WHERE i.property_id IN (:scope) AND i.status IN ('UNPAID','PARTIAL') AND i.due_date < :today AND t.status <> 'LEFT'
                ORDER BY i.due_date, t.name LIMIT 10""")
                .params(p).query((rs, i) -> new LateTenant(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getBigDecimal(5), rs.getInt(6))).list();

        Map<String, Object> c = jdbc.sql("""
                SELECT
                  (SELECT count(*) FROM payments pa JOIN invoices i ON i.id = pa.invoice_id
                     WHERE pa.status = 'CLAIMED' AND i.property_id IN (:scope)) AS to_confirm,
                  (SELECT count(*) FROM tenants WHERE property_id IN (:scope) AND status <> 'LEFT'
                     AND EXTRACT(MONTH FROM date_of_birth) = EXTRACT(MONTH FROM CAST(:today AS date))
                     AND EXTRACT(DAY FROM date_of_birth) = EXTRACT(DAY FROM CAST(:today AS date))) AS birthdays,
                  (SELECT count(*) FROM service_requests WHERE property_id IN (:scope) AND status <> 'DONE') AS open_requests,
                  (SELECT count(*) FROM beds b WHERE b.property_id IN (:scope) AND b.active AND NOT EXISTS
                     (SELECT 1 FROM tenants t WHERE t.bed_id = b.id AND t.status IN ('ACTIVE','NOTICE'))) AS empty_beds,
                  (SELECT count(*) FROM tenants WHERE property_id IN (:scope) AND status = 'NOTICE'
                     AND move_out_date BETWEEN :today AND :week) AS moving_out,
                  (SELECT count(*) FROM tenants WHERE property_id IN (:scope) AND status <> 'LEFT' AND NOT id_verified) AS ids""")
                .params(p).query().singleRow();

        NeedsYou needs = new NeedsYou(i(c, "to_confirm"), overdue, i(c, "birthdays"), i(c, "open_requests"), i(c, "empty_beds"),
                i(c, "moving_out"), i(c, "ids"));

        Map<String, Object> org = jdbc.sql("""
                SELECT o.brand_name, o.language, COALESCE(o.whatsapp_number, s.mobile) AS phone
                FROM organizations o JOIN staff s ON s.id = ? WHERE o.id = ?""")
                .params(me.id(), me.orgId()).query().singleRow();
        String text = Messages.render(Lang.of((String) org.get("language")), Messages.Key.DAILY_SUMMARY, Map.of(
                "pg", (String) org.get("brand_name"), "collected", Money.inr(rent.collected()), "due", Money.inr(rent.due()),
                "late", String.valueOf(rent.lateCount()), "empty", String.valueOf(needs.emptyBeds()),
                "requests", String.valueOf(needs.openRequests())));
        return new Dashboard(today, rent, needs, Messages.WaMessage.of((String) org.get("phone"), text));
    }

    private static int i(Map<String, Object> m, String k) { return ((Number) m.get(k)).intValue(); }
}
