package in.truerenewables.pgcontrol.expense;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.PageResult;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** Every expense with who spent it and for which property. Expenses are append-only. */
@RestController
@RequestMapping("/api/expenses")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class ExpenseController {
    public enum Category { LEASE, FOOD, SALARY, ELECTRICITY, WATER, INTERNET, MAINTENANCE, CLEANING, OTHER }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final Clock clock;

    public ExpenseController(JdbcClient jdbc, AccessGuard guard, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.clock = clock;
    }

    public record ExpenseRequest(@NotNull Long propertyId, @NotNull Category category, @Size(max = 300) String details,
                                 @NotNull @DecimalMin("0.01") @DecimalMax("10000000") BigDecimal amount, LocalDate spentOn) {}

    public record ExpenseRow(Long id, Long propertyId, Category category, String details, BigDecimal amount, LocalDate spentOn,
                             Long recordedBy, String recordedByName, Instant createdAt) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Long> add(@Valid @RequestBody ExpenseRequest r) {
        AppPrincipal me = guard.requireProperty(r.propertyId());
        LocalDate on = r.spentOn() == null ? clock.today() : r.spentOn();
        if (on.isAfter(clock.today())) throw ApiException.badRequest("BAD_DATE", "Expense date cannot be in the future");
        if (on.isBefore(clock.today().minusYears(2))) throw ApiException.badRequest("BAD_DATE", "Expense date is too old");
        Long id = jdbc.sql("""
                INSERT INTO expenses (org_id, property_id, category, details, amount, spent_on, recorded_by)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(me.orgId(), r.propertyId(), r.category().name(), r.details(), r.amount(), on, me.id())
                .query(Long.class).single();
        audit.log("EXPENSE_ADDED", "expense", id, Map.of("category", r.category(), "amount", r.amount()));
        return Map.of("id", id);
    }

    @GetMapping
    @Transactional(readOnly = true)
    public PageResult<ExpenseRow> list(@RequestParam(required = false) Long propertyId, @RequestParam(required = false) YearMonth month,
                                       @RequestParam(required = false) Category category,
                                       @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        List<Long> scope = guard.scope(propertyId);
        YearMonth m = month == null ? YearMonth.from(clock.today()) : month;
        int s = PageResult.clampSize(size);
        Map<String, Object> p = new HashMap<>();
        p.put("scope", scope);
        p.put("from", m.atDay(1));
        p.put("to", m.atEndOfMonth());
        p.put("cat", category == null ? null : category.name());
        p.put("limit", s);
        p.put("offset", (long) Math.max(page, 0) * s);
        String where = " WHERE e.property_id IN (:scope) AND e.spent_on BETWEEN :from AND :to AND (CAST(:cat AS varchar) IS NULL OR e.category = :cat)";
        List<ExpenseRow> rows = jdbc.sql("SELECT e.*, s.name AS staff_name FROM expenses e JOIN staff s ON s.id = e.recorded_by" + where
                        + " ORDER BY e.spent_on DESC, e.id DESC LIMIT :limit OFFSET :offset")
                .params(p)
                .query((rs, i) -> new ExpenseRow(rs.getLong("id"), rs.getLong("property_id"), Category.valueOf(rs.getString("category")),
                        rs.getString("details"), rs.getBigDecimal("amount"), rs.getDate("spent_on").toLocalDate(),
                        rs.getLong("recorded_by"), rs.getString("staff_name"), rs.getTimestamp("created_at").toInstant()))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM expenses e" + where).params(p).query(Long.class).single();
        return new PageResult<>(rows, page, s, total);
    }

    @GetMapping("/by-category")
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> byCategory(@RequestParam(required = false) Long propertyId, @RequestParam(required = false) YearMonth month) {
        List<Long> scope = guard.scope(propertyId);
        YearMonth m = month == null ? YearMonth.from(clock.today()) : month;
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT category, SUM(amount) FROM expenses
                WHERE property_id IN (:scope) AND spent_on BETWEEN :from AND :to GROUP BY category ORDER BY 2 DESC""")
                .param("scope", scope).param("from", m.atDay(1)).param("to", m.atEndOfMonth())
                .query(rs -> { out.put(rs.getString(1), rs.getBigDecimal(2)); });
        return out;
    }
}
