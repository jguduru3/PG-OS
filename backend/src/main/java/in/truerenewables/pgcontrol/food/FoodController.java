package in.truerenewables.pgcontrol.food;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/food")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER','COOK')")
public class FoodController {
    private final FoodService food;
    private final AccessGuard guard;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Clock clock;

    public FoodController(FoodService food, AccessGuard guard, JdbcClient jdbc, AuditService audit, Clock clock) {
        this.food = food;
        this.guard = guard;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    public record MenuRequest(@Size(max = 300) String breakfast, @Size(max = 300) String lunch, @Size(max = 300) String dinner) {}
    public record PurchaseRequest(@NotNull Long propertyId, @NotBlank @Size(max = 200) String item,
                                  @NotNull @DecimalMin("0.01") @DecimalMax("1000000") BigDecimal amount, LocalDate date) {}

    private void check(Long propertyId) {
        guard.requireFeature(Feature.FOOD);
        guard.requireProperty(propertyId);
    }

    @GetMapping("/plates")
    public FoodService.Plates plates(@RequestParam Long propertyId, @RequestParam(required = false) LocalDate date) {
        check(propertyId);
        return food.plates(propertyId, date == null ? clock.today() : date);
    }

    @GetMapping("/menu")
    public List<FoodService.MenuDay> menu(@RequestParam Long propertyId) {
        check(propertyId);
        return food.menu(propertyId);
    }

    @PutMapping("/menu/{propertyId}/{dayOfWeek}")
    @Transactional
    public List<FoodService.MenuDay> setMenu(@PathVariable Long propertyId, @PathVariable int dayOfWeek, @Valid @RequestBody MenuRequest r) {
        check(propertyId);
        food.setMenu(propertyId, new FoodService.MenuDay(dayOfWeek, r.breakfast(), r.lunch(), r.dinner()));
        audit.log("MENU_UPDATED", "property", propertyId, Map.of("day", dayOfWeek));
        return food.menu(propertyId);
    }

    @PostMapping("/purchases")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Long> purchase(@Valid @RequestBody PurchaseRequest r) {
        check(r.propertyId());
        AppPrincipal me = guard.requireProperty(r.propertyId());
        LocalDate d = r.date() == null ? clock.today() : r.date();
        if (d.isAfter(clock.today())) throw in.truerenewables.pgcontrol.common.ApiException.badRequest("BAD_DATE", "Date cannot be in the future");
        Long id = jdbc.sql("INSERT INTO food_purchases (property_id, purchase_date, item, amount, recorded_by) VALUES (?, ?, ?, ?, ?) RETURNING id")
                .params(r.propertyId(), d, r.item().trim(), r.amount(), me.id()).query(Long.class).single();
        audit.log("FOOD_PURCHASE_ADDED", "food_purchase", id, Map.of("amount", r.amount()));
        return Map.of("id", id);
    }

    public record PurchaseRow(Long id, LocalDate date, String item, BigDecimal amount, String recordedBy) {}

    @GetMapping("/purchases")
    public List<PurchaseRow> purchases(@RequestParam Long propertyId, @RequestParam(required = false) YearMonth month) {
        check(propertyId);
        YearMonth m = month == null ? YearMonth.from(clock.today()) : month;
        return jdbc.sql("""
                SELECT f.id, f.purchase_date, f.item, f.amount, s.name FROM food_purchases f JOIN staff s ON s.id = f.recorded_by
                WHERE f.property_id = ? AND f.purchase_date BETWEEN ? AND ? ORDER BY f.purchase_date DESC, f.id DESC LIMIT 1000""")
                .params(propertyId, m.atDay(1), m.atEndOfMonth())
                .query((rs, i) -> new PurchaseRow(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getString(3), rs.getBigDecimal(4), rs.getString(5)))
                .list();
    }

    @GetMapping("/cost-per-plate")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public FoodService.Cost cost(@RequestParam Long propertyId, @RequestParam(required = false) YearMonth month) {
        check(propertyId);
        return food.costPerPlate(propertyId, month == null ? YearMonth.from(clock.today()) : month);
    }
}
