package in.truerenewables.pgcontrol.insight;

import in.truerenewables.pgcontrol.common.Money;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Four key numbers compared fairly with the same day last month, where the money
 * goes, unpaid rent by age, property comparison, and plain-language findings.
 */
@Service
public class InsightService {
    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final Clock clock;

    public InsightService(JdbcClient jdbc, AccessGuard guard, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.clock = clock;
    }

    public record Metric(String key, BigDecimal value, BigDecimal lastMonth, BigDecimal change) {}

    public record PropertyRow(Long propertyId, String name, int beds, int occupied, BigDecimal occupancyPct,
                              BigDecimal invoiced, BigDecimal collected, BigDecimal expenses) {}

    public record Insights(LocalDate asOf, List<Metric> keyNumbers, Map<String, BigDecimal> spendingByCategory,
                           Map<String, BigDecimal> unpaidByAge, List<PropertyRow> properties, List<String> findings) {}

    private static final long CACHE_TTL_MS = 60_000;
    private record Cached(Insights value, long expiresAt) {}
    private final java.util.concurrent.ConcurrentHashMap<String, Cached> cache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Insights are month-level trends, so a 60-second cache per (organisation, property
     * scope) is invisible to owners but cuts the heaviest screen's DB work under load.
     */
    @Transactional(readOnly = true)
    public Insights build(Long propertyId) {
        List<Long> scope = guard.scope(propertyId);
        String key = in.truerenewables.pgcontrol.security.CurrentUser.get().orgId() + ":" + new java.util.TreeSet<>(scope);
        long now = System.currentTimeMillis();
        Cached c = cache.get(key);
        if (c != null && c.expiresAt() > now) return c.value();
        Insights fresh = compute(scope);
        if (cache.size() > 10_000) cache.clear();
        cache.put(key, new Cached(fresh, now + CACHE_TTL_MS));
        return fresh;
    }

    private Insights compute(List<Long> scope) {
        LocalDate today = clock.today();
        LocalDate sameDayLastMonth = today.minusMonths(1);
        LocalDate thisPeriod = today.withDayOfMonth(1);
        LocalDate lastPeriod = sameDayLastMonth.withDayOfMonth(1);

        BigDecimal collNow = collectionRate(scope, thisPeriod, today);
        BigDecimal collPrev = collectionRate(scope, lastPeriod, sameDayLastMonth);
        BigDecimal occNow = occupancy(scope, today);
        BigDecimal occPrev = occupancy(scope, sameDayLastMonth);
        BigDecimal profitNow = profit(scope, thisPeriod, today);
        BigDecimal profitPrev = profit(scope, lastPeriod, sameDayLastMonth);
        BigDecimal dtcNow = daysToCollect(scope, thisPeriod);
        BigDecimal dtcPrev = daysToCollect(scope, lastPeriod);

        List<Metric> keys = List.of(
                metric("collectionRatePct", collNow, collPrev),
                metric("occupancyPct", occNow, occPrev),
                metric("profit", profitNow, profitPrev),
                metric("avgDaysToCollect", dtcNow, dtcPrev));

        Map<String, BigDecimal> spending = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT category, SUM(amount) FROM (
                    SELECT category, amount FROM expenses WHERE property_id IN (:scope) AND spent_on BETWEEN :from AND :to
                    UNION ALL
                    SELECT 'FOOD_PURCHASES', amount FROM food_purchases WHERE property_id IN (:scope) AND purchase_date BETWEEN :from AND :to
                ) x GROUP BY category ORDER BY 2 DESC""")
                .param("scope", scope).param("from", thisPeriod).param("to", today)
                .query(rs -> { spending.put(rs.getString(1), rs.getBigDecimal(2)); });

        Map<String, BigDecimal> aging = new LinkedHashMap<>();
        for (String k : List.of("0-7", "8-15", "16-30", "30+")) aging.put(k, BigDecimal.ZERO);
        jdbc.sql("""
                SELECT CASE WHEN :today - due_date <= 7 THEN '0-7' WHEN :today - due_date <= 15 THEN '8-15'
                            WHEN :today - due_date <= 30 THEN '16-30' ELSE '30+' END AS bucket,
                       SUM(amount - paid_amount)
                FROM invoices WHERE property_id IN (:scope) AND status <> 'PAID' AND due_date <= :today
                GROUP BY 1""")
                .param("scope", scope).param("today", today)
                .query(rs -> { aging.put(rs.getString(1), rs.getBigDecimal(2)); });

        List<PropertyRow> props = jdbc.sql("""
                SELECT p.id, p.name,
                  (SELECT count(*) FROM beds b WHERE b.property_id = p.id AND b.active) AS beds,
                  (SELECT count(*) FROM tenants t WHERE t.property_id = p.id AND t.status IN ('ACTIVE','NOTICE') AND t.bed_id IS NOT NULL) AS occupied,
                  (SELECT COALESCE(SUM(amount), 0) FROM invoices i WHERE i.property_id = p.id AND i.period = :period) AS invoiced,
                  (SELECT COALESCE(SUM(paid_amount), 0) FROM invoices i WHERE i.property_id = p.id AND i.period = :period) AS collected,
                  (SELECT COALESCE(SUM(amount), 0) FROM expenses e WHERE e.property_id = p.id AND e.spent_on BETWEEN :period AND :today) AS expenses
                FROM properties p WHERE p.id IN (:scope) ORDER BY p.name""")
                .param("scope", scope).param("period", thisPeriod).param("today", today)
                .query((rs, i) -> {
                    int beds = rs.getInt("beds"), occ = rs.getInt("occupied");
                    return new PropertyRow(rs.getLong("id"), rs.getString("name"), beds, occ, pct(occ, beds),
                            rs.getBigDecimal("invoiced"), rs.getBigDecimal("collected"), rs.getBigDecimal("expenses"));
                }).list();

        return new Insights(today, keys, spending, aging, props, findings(scope, collNow, collPrev, aging, dtcNow, dtcPrev));
    }

    public record MonthPoint(String month, BigDecimal expected, BigDecimal collected, BigDecimal expenses) {}

    @Transactional(readOnly = true)
    public List<MonthPoint> series(Long propertyId, int months) {
        List<Long> scope = guard.scope(propertyId);
        LocalDate first = clock.today().withDayOfMonth(1).minusMonths(months - 1L);
        return jdbc.sql("""
                WITH m AS (SELECT generate_series(CAST(:first AS date), CAST(:last AS date), interval '1 month')::date AS period)
                SELECT to_char(m.period, 'YYYY-MM') AS month,
                  (SELECT COALESCE(SUM(amount), 0) FROM invoices i WHERE i.property_id IN (:scope) AND i.period = m.period) AS expected,
                  (SELECT COALESCE(SUM(paid_amount), 0) FROM invoices i WHERE i.property_id IN (:scope) AND i.period = m.period) AS collected,
                  (SELECT COALESCE(SUM(amount), 0) FROM expenses e WHERE e.property_id IN (:scope)
                      AND e.spent_on >= m.period AND e.spent_on < m.period + interval '1 month') AS expenses
                FROM m ORDER BY m.period""")
                .param("scope", scope).param("first", first).param("last", clock.today().withDayOfMonth(1))
                .query((rs, i) -> new MonthPoint(rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4)))
                .list();
    }

    private List<String> findings(List<Long> scope, BigDecimal collNow, BigDecimal collPrev, Map<String, BigDecimal> aging,
                                  BigDecimal dtcNow, BigDecimal dtcPrev) {
        List<String> out = new ArrayList<>();
        Map<String, Object> empty = jdbc.sql("""
                SELECT count(*) AS n, COALESCE(SUM(b.monthly_rent), 0) AS rent FROM beds b
                WHERE b.property_id IN (:scope) AND b.active
                  AND NOT EXISTS (SELECT 1 FROM tenants t WHERE t.bed_id = b.id AND t.status IN ('ACTIVE','NOTICE'))""")
                .param("scope", scope).query().singleRow();
        long n = ((Number) empty.get("n")).longValue();
        if (n > 0) {
            out.add(n + " empty bed" + (n == 1 ? " is" : "s are") + " costing about " + Money.inr((BigDecimal) empty.get("rent")) + " a month.");
        }
        if (collPrev.signum() > 0 && collNow.compareTo(collPrev.subtract(BigDecimal.TEN)) < 0) {
            out.add("Collection is behind last month: " + collNow.setScale(0, RoundingMode.HALF_UP) + "% vs "
                    + collPrev.setScale(0, RoundingMode.HALF_UP) + "% by the same day.");
        }
        BigDecimal old = aging.get("30+");
        if (old != null && old.signum() > 0) out.add(Money.inr(old) + " of rent is more than 30 days late.");
        if (dtcPrev.signum() > 0 && dtcNow.compareTo(dtcPrev.add(BigDecimal.valueOf(2))) > 0) {
            out.add("Tenants are taking longer to pay: " + dtcNow + " days on average vs " + dtcPrev + " last month.");
        }
        if (out.isEmpty()) out.add("Everything looks on track.");
        return out;
    }

    /** % of the month's invoiced rent collected by asOf (payments confirmed on or before that day). */
    private BigDecimal collectionRate(List<Long> scope, LocalDate period, LocalDate asOf) {
        Map<String, Object> r = jdbc.sql("""
                SELECT (SELECT COALESCE(SUM(amount), 0) FROM invoices WHERE property_id IN (:scope) AND period = :period) AS invoiced,
                       (SELECT COALESCE(SUM(p.amount), 0) FROM payments p JOIN invoices i ON i.id = p.invoice_id
                         WHERE i.property_id IN (:scope) AND i.period = :period AND p.status = 'CONFIRMED'
                           AND p.confirmed_at < CAST(:asOf AS date) + 1) AS collected""")
                .param("scope", scope).param("period", period).param("asOf", asOf).query().singleRow();
        BigDecimal inv = (BigDecimal) r.get("invoiced");
        return inv.signum() == 0 ? BigDecimal.ZERO : ((BigDecimal) r.get("collected")).multiply(BigDecimal.valueOf(100)).divide(inv, 1, RoundingMode.HALF_UP);
    }

    private BigDecimal occupancy(List<Long> scope, LocalDate d) {
        Map<String, Object> r = jdbc.sql("""
                SELECT (SELECT count(*) FROM beds WHERE property_id IN (:scope) AND active) AS beds,
                       (SELECT count(DISTINCT bed_id) FROM tenants WHERE property_id IN (:scope) AND bed_id IS NOT NULL
                          AND move_in_date <= :d AND (move_out_date IS NULL OR move_out_date >= :d)) AS occupied""")
                .param("scope", scope).param("d", d).query().singleRow();
        return pct(((Number) r.get("occupied")).longValue(), ((Number) r.get("beds")).longValue());
    }

    private BigDecimal profit(List<Long> scope, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT (SELECT COALESCE(SUM(p.amount), 0) FROM payments p JOIN invoices i ON i.id = p.invoice_id
                          WHERE i.property_id IN (:scope) AND p.status = 'CONFIRMED'
                            AND p.confirmed_at >= CAST(:from AS date) AND p.confirmed_at < CAST(:to AS date) + 1)
                     - (SELECT COALESCE(SUM(amount), 0) FROM expenses WHERE property_id IN (:scope) AND spent_on BETWEEN :from AND :to)
                     - (SELECT COALESCE(SUM(amount), 0) FROM food_purchases WHERE property_id IN (:scope) AND purchase_date BETWEEN :from AND :to)""")
                .param("scope", scope).param("from", from).param("to", to).query(BigDecimal.class).single();
    }

    private BigDecimal daysToCollect(List<Long> scope, LocalDate period) {
        BigDecimal v = jdbc.sql("""
                SELECT COALESCE(AVG(GREATEST(0, CAST(paid_at AT TIME ZONE 'Asia/Kolkata' AS date) - period)), 0)
                FROM invoices WHERE property_id IN (:scope) AND period = :period AND status = 'PAID' AND paid_at IS NOT NULL""")
                .param("scope", scope).param("period", period).query(BigDecimal.class).single();
        return v.setScale(1, RoundingMode.HALF_UP);
    }

    private static Metric metric(String key, BigDecimal now, BigDecimal prev) {
        return new Metric(key, now, prev, now.subtract(prev));
    }

    private static BigDecimal pct(long part, long whole) {
        return whole == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(whole), 1, RoundingMode.HALF_UP);
    }
}
