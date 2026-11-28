package in.truerenewables.pgcontrol.rent;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.Money;
import in.truerenewables.pgcontrol.common.PageResult;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.rent.RentRepositories.InvoiceRepository;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.CurrentUser;
import in.truerenewables.pgcontrol.tenant.Tenant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

@Service
public class InvoiceService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InvoiceService.class);
    /** Rent is due on this day of the month. */
    public static final int DUE_DAY = 5;
    private static final long GENERATION_LOCK_KEY = 0x5047_494E_56L; // "PGINV"

    private final InvoiceRepository repo;
    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final Clock clock;

    public InvoiceService(InvoiceRepository repo, JdbcClient jdbc, AccessGuard guard, Clock clock) {
        this.repo = repo;
        this.jdbc = jdbc;
        this.guard = guard;
        this.clock = clock;
    }

    public Invoice createForTenant(Tenant t, LocalDate period, BigDecimal amount, LocalDate due) {
        Invoice i = new Invoice();
        i.setOrgId(t.getOrgId());
        i.setPropertyId(t.getPropertyId());
        i.setTenantId(t.getId());
        i.setPeriod(period);
        i.setAmount(Money.of(amount));
        i.setDueDate(due);
        i.setStatus(amount.signum() == 0 ? Invoice.Status.PAID : Invoice.Status.UNPAID);
        return repo.save(i);
    }

    /**
     * Creates this month's invoices for every live tenant. Idempotent (unique
     * tenant+period) and guarded by a Postgres advisory lock, so it is safe to run
     * daily and on several app instances at once.
     */
    @Transactional
    public int generate(YearMonth month) {
        Boolean locked = jdbc.sql("SELECT pg_try_advisory_xact_lock(?)").param(GENERATION_LOCK_KEY).query(Boolean.class).single();
        if (!Boolean.TRUE.equals(locked)) {
            log.info("Invoice generation already running elsewhere; skipping");
            return 0;
        }
        LocalDate period = month.atDay(1);
        int created = jdbc.sql("""
                INSERT INTO invoices (org_id, property_id, tenant_id, period, amount, due_date, status)
                SELECT t.org_id, t.property_id, t.id, :period, t.monthly_rent, :due,
                       CASE WHEN t.monthly_rent = 0 THEN 'PAID' ELSE 'UNPAID' END
                FROM tenants t
                WHERE t.status IN ('ACTIVE','NOTICE')
                  AND t.move_in_date < :period
                  AND (t.move_out_date IS NULL OR t.move_out_date >= :period)
                ON CONFLICT (tenant_id, period) DO NOTHING""")
                .param("period", period)
                .param("due", month.atDay(Math.min(DUE_DAY, month.lengthOfMonth())))
                .update();
        log.info("Generated {} invoices for {}", created, month);
        return created;
    }

    public record InvoiceRow(Long id, Long tenantId, String tenantName, String phone, String room, String bed,
                             LocalDate period, BigDecimal amount, BigDecimal paidAmount, LocalDate dueDate,
                             Invoice.Status status, long daysLate) {}

    @Transactional(readOnly = true)
    public PageResult<InvoiceRow> list(Long propertyId, YearMonth month, Invoice.Status status, int page, int size) {
        List<Long> scope = guard.scope(propertyId);
        int s = PageResult.clampSize(size);
        Map<String, Object> p = new HashMap<>();
        p.put("scope", scope);
        p.put("period", (month == null ? YearMonth.from(clock.today()) : month).atDay(1));
        p.put("status", status == null ? null : status.name());
        p.put("today", clock.today());
        p.put("limit", s);
        p.put("offset", (long) Math.max(page, 0) * s);
        String where = " WHERE i.property_id IN (:scope) AND i.period = :period AND (CAST(:status AS varchar) IS NULL OR i.status = :status)";
        List<InvoiceRow> rows = jdbc.sql("""
                SELECT i.id, i.tenant_id, t.name, t.phone, r.name AS room, b.label AS bed, i.period, i.amount, i.paid_amount,
                       i.due_date, i.status, GREATEST(0, :today - i.due_date) AS days_late
                FROM invoices i JOIN tenants t ON t.id = i.tenant_id
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id""" + where
                        + " ORDER BY (i.status = 'PAID'), i.due_date, t.name LIMIT :limit OFFSET :offset")
                .params(p)
                .query((rs, i) -> new InvoiceRow(rs.getLong("id"), rs.getLong("tenant_id"), rs.getString("name"), rs.getString("phone"),
                        rs.getString("room"), rs.getString("bed"), rs.getDate("period").toLocalDate(), rs.getBigDecimal("amount"),
                        rs.getBigDecimal("paid_amount"), rs.getDate("due_date").toLocalDate(),
                        Invoice.Status.valueOf(rs.getString("status")),
                        Invoice.Status.PAID.name().equals(rs.getString("status")) ? 0 : rs.getLong("days_late")))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM invoices i" + where).params(p).query(Long.class).single();
        return new PageResult<>(rows, page, s, total);
    }

    /** One WhatsApp reminder per tenant with anything outstanding, in the tenant's language. */
    @Transactional(readOnly = true)
    public List<Messages.WaMessage> reminders(Long propertyId, Long invoiceId) {
        List<Long> scope = guard.scope(propertyId);
        long org = CurrentUser.get().orgId();
        Map<String, Object> p = new HashMap<>();
        p.put("scope", scope);
        p.put("org", org);
        p.put("invoice", invoiceId == null ? -1L : invoiceId);
        p.put("all", invoiceId == null);
        p.put("today", clock.today());
        return jdbc.sql("""
                SELECT t.name, t.phone, t.language, o.brand_name, COALESCE(pr.upi_id, o.upi_id) AS upi,
                       SUM(i.amount - i.paid_amount) AS due, MAX(i.period) AS latest
                FROM invoices i
                JOIN tenants t ON t.id = i.tenant_id
                JOIN properties pr ON pr.id = i.property_id
                JOIN organizations o ON o.id = i.org_id
                WHERE i.org_id = :org AND i.property_id IN (:scope) AND i.status IN ('UNPAID','PARTIAL')
                  AND t.status <> 'LEFT'
                  AND ((:all AND i.due_date <= :today) OR i.id = :invoice)
                GROUP BY t.id, t.name, t.phone, t.language, o.brand_name, pr.upi_id, o.upi_id
                ORDER BY t.name LIMIT 1000""")
                .params(p)
                .query((rs, i) -> {
                    Lang lang = Lang.of(rs.getString("language"));
                    String text = Messages.render(lang, Messages.Key.RENT_REMINDER, Map.of(
                            "name", rs.getString("name"),
                            "amount", Money.inr(rs.getBigDecimal("due")),
                            "month", Messages.month(YearMonth.from(rs.getDate("latest").toLocalDate()), lang),
                            "upi", Objects.toString(rs.getString("upi"), ""),
                            "pg", rs.getString("brand_name")));
                    return Messages.WaMessage.of(rs.getString("phone"), text);
                })
                .list();
    }

    public Invoice load(Long id) {
        Invoice i = repo.findById(id).filter(x -> x.getOrgId().equals(CurrentUser.get().orgId()))
                .orElseThrow(() -> ApiException.notFound("Invoice"));
        guard.requireProperty(i.getPropertyId());
        return i;
    }
}
