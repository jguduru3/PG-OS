package in.truerenewables.pgcontrol.food;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.config.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.*;

@Service
public class FoodService {
    public enum Meal {
        BREAKFAST(LocalTime.of(7, 0)), LUNCH(LocalTime.of(11, 0)), DINNER(LocalTime.of(17, 0));
        /** Same-day skips must be in before this time so the cook can plan. */
        public final LocalTime cutoff;
        Meal(LocalTime cutoff) { this.cutoff = cutoff; }
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    public FoodService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Plates(Long propertyId, LocalDate date, int eaters, int breakfast, int lunch, int dinner) {}

    private static final String EATERS = """
            FROM tenants t WHERE t.property_id = :pid AND t.status <> 'LEFT' AND t.meals_enabled
              AND t.move_in_date <= :d AND (t.move_out_date IS NULL OR t.move_out_date >= :d)""";

    @Transactional(readOnly = true)
    public Plates plates(Long propertyId, LocalDate date) {
        Map<String, Object> p = Map.of("pid", propertyId, "d", date);
        int eaters = jdbc.sql("SELECT count(*) " + EATERS).params(p).query(Integer.class).single();
        Map<String, Integer> skips = new HashMap<>();
        jdbc.sql("SELECT s.meal, count(*) FROM meal_skips s WHERE s.meal_date = :d AND s.tenant_id IN (SELECT t.id " + EATERS + ") GROUP BY s.meal")
                .params(p).query(rs -> { skips.put(rs.getString(1), rs.getInt(2)); });
        return new Plates(propertyId, date, eaters,
                eaters - skips.getOrDefault("BREAKFAST", 0),
                eaters - skips.getOrDefault("LUNCH", 0),
                eaters - skips.getOrDefault("DINNER", 0));
    }

    /** Tenant marks "not eating". Idempotent; respects the same-day cut-off. */
    @Transactional
    public void skip(long tenantId, LocalDate date, Meal meal, boolean skip) {
        LocalDate today = clock.today();
        if (date.isBefore(today) || date.isAfter(today.plusDays(14))) {
            throw ApiException.badRequest("BAD_DATE", "You can change meals for today and the next 14 days");
        }
        if (date.equals(today) && !clock.now().toLocalTime().isBefore(meal.cutoff)) {
            throw ApiException.badRequest("TOO_LATE", "It's too late to change today's " + meal.name().toLowerCase());
        }
        if (skip) {
            jdbc.sql("INSERT INTO meal_skips (tenant_id, meal_date, meal) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                    .params(tenantId, date, meal.name()).update();
        } else {
            jdbc.sql("DELETE FROM meal_skips WHERE tenant_id = ? AND meal_date = ? AND meal = ?")
                    .params(tenantId, date, meal.name()).update();
        }
    }

    public record MenuDay(int dayOfWeek, String breakfast, String lunch, String dinner) {}

    @Transactional(readOnly = true)
    public List<MenuDay> menu(Long propertyId) {
        Map<Integer, MenuDay> byDay = new TreeMap<>();
        for (int d = 1; d <= 7; d++) byDay.put(d, new MenuDay(d, null, null, null));
        jdbc.sql("SELECT day_of_week, breakfast, lunch, dinner FROM menus WHERE property_id = ?").param(propertyId)
                .query(rs -> { byDay.put(rs.getInt(1), new MenuDay(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4))); });
        return List.copyOf(byDay.values());
    }

    @Transactional
    public void setMenu(Long propertyId, MenuDay d) {
        if (d.dayOfWeek() < 1 || d.dayOfWeek() > 7) throw ApiException.badRequest("BAD_DAY", "Day must be 1 (Monday) to 7 (Sunday)");
        jdbc.sql("""
                INSERT INTO menus (property_id, day_of_week, breakfast, lunch, dinner) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (property_id, day_of_week) DO UPDATE SET breakfast = EXCLUDED.breakfast, lunch = EXCLUDED.lunch, dinner = EXCLUDED.dinner""")
                .params(propertyId, d.dayOfWeek(), d.breakfast(), d.lunch(), d.dinner()).update();
    }

    public record Cost(Long propertyId, YearMonth month, BigDecimal purchases, long platesServed, BigDecimal costPerPlate) {}

    /** Food purchases divided by plates served (days elapsed in the month, minus skips). */
    @Transactional(readOnly = true)
    public Cost costPerPlate(Long propertyId, YearMonth month) {
        LocalDate from = month.atDay(1);
        LocalDate today = clock.today();
        LocalDate to = month.atEndOfMonth().isAfter(today) ? today : month.atEndOfMonth();
        if (to.isBefore(from)) return new Cost(propertyId, month, BigDecimal.ZERO, 0, BigDecimal.ZERO);
        BigDecimal purchases = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM food_purchases WHERE property_id = ? AND purchase_date BETWEEN ? AND ?")
                .params(propertyId, from, to).query(BigDecimal.class).single();
        long plates = jdbc.sql("""
                WITH days AS (SELECT generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day')::date AS d),
                eaters AS (
                    SELECT days.d, count(t.id) AS n FROM days
                    LEFT JOIN tenants t ON t.property_id = :pid AND t.meals_enabled AND t.move_in_date <= days.d
                         AND (t.move_out_date IS NULL OR t.move_out_date >= days.d) AND t.status <> 'LEFT'
                    GROUP BY days.d),
                skips AS (
                    SELECT count(*) AS n FROM meal_skips s JOIN tenants t ON t.id = s.tenant_id
                    WHERE t.property_id = :pid AND s.meal_date BETWEEN :from AND :to)
                SELECT COALESCE((SELECT SUM(n) * 3 FROM eaters), 0) - (SELECT n FROM skips)""")
                .param("from", from).param("to", to).param("pid", propertyId)
                .query(Long.class).single();
        BigDecimal cpp = plates <= 0 ? BigDecimal.ZERO : purchases.divide(BigDecimal.valueOf(plates), 2, RoundingMode.HALF_UP);
        return new Cost(propertyId, month, purchases, Math.max(plates, 0), cpp);
    }
}
