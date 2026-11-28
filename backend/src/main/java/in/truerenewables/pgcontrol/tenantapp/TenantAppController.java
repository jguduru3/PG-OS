package in.truerenewables.pgcontrol.tenantapp;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.food.FoodService;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.org.FeatureService;
import in.truerenewables.pgcontrol.receipt.DocumentRenderer;
import in.truerenewables.pgcontrol.receipt.HraService;
import in.truerenewables.pgcontrol.receipt.ReceiptService;
import in.truerenewables.pgcontrol.rent.PaymentService;
import in.truerenewables.pgcontrol.request.PhotoStorage;
import in.truerenewables.pgcontrol.request.RequestService;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** The tenant's own app, opened from a WhatsApp link. Every query is pinned to the caller's tenant id. */
@RestController
@RequestMapping("/api/tenant-app")
public class TenantAppController {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final PaymentService payments;
    private final ReceiptService receipts;
    private final HraService hra;
    private final FoodService food;
    private final RequestService requests;
    private final PhotoStorage photos;
    private final FeatureService features;

    public TenantAppController(JdbcClient jdbc, Clock clock, PaymentService payments, ReceiptService receipts, HraService hra,
                               FoodService food, RequestService requests, PhotoStorage photos, FeatureService features) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.payments = payments;
        this.receipts = receipts;
        this.hra = hra;
        this.food = food;
        this.requests = requests;
        this.photos = photos;
        this.features = features;
    }

    public record Me(Long id, String name, String language, String room, String bed, BigDecimal monthlyRent, BigDecimal depositHeld,
                     String status, LocalDate moveOutDate, String pgName, String brandColor, String logoUrl, String pgPhone,
                     String rentStatus, BigDecimal due, Long currentInvoiceId, String birthdayWish, Map<Feature, Boolean> features,
                     String phone, LocalDate moveInDate, boolean mealsEnabled, String upiId) {}

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public Me me() {
        AppPrincipal me = CurrentUser.get();
        LocalDate today = clock.today();
        Map<String, Object> r = jdbc.sql("""
                SELECT t.name, t.language, r.name AS room, b.label AS bed, t.monthly_rent, t.deposit_amount, t.deposit_refunded, t.status,
                       t.phone, t.move_in_date, t.meals_enabled, COALESCE(p.upi_id, o.upi_id) AS upi,
                       t.move_out_date, t.date_of_birth, o.brand_name, o.brand_color, o.logo_url, o.whatsapp_number,
                       i.id AS invoice_id, i.status AS inv_status, (i.amount - i.paid_amount) AS due
                FROM tenants t JOIN organizations o ON o.id = t.org_id JOIN properties p ON p.id = t.property_id
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                LEFT JOIN invoices i ON i.tenant_id = t.id AND i.period = ?
                WHERE t.id = ?""")
                .params(today.withDayOfMonth(1), me.id()).query().singleRow();
        java.sql.Date dob = (java.sql.Date) r.get("date_of_birth");
        String wish = null;
        if (dob != null && dob.toLocalDate().getMonthValue() == today.getMonthValue() && dob.toLocalDate().getDayOfMonth() == today.getDayOfMonth()) {
            wish = Messages.render(Lang.of((String) r.get("language")), Messages.Key.BIRTHDAY,
                    Map.of("name", (String) r.get("name"), "pg", (String) r.get("brand_name")));
        }
        java.sql.Date mo = (java.sql.Date) r.get("move_out_date");
        boolean refunded = Boolean.TRUE.equals(r.get("deposit_refunded"));
        return new Me(me.id(), (String) r.get("name"), (String) r.get("language"), (String) r.get("room"), (String) r.get("bed"),
                (BigDecimal) r.get("monthly_rent"), refunded ? BigDecimal.ZERO : (BigDecimal) r.get("deposit_amount"),
                (String) r.get("status"), mo == null ? null : mo.toLocalDate(), (String) r.get("brand_name"),
                (String) r.get("brand_color"), (String) r.get("logo_url"), (String) r.get("whatsapp_number"),
                r.get("inv_status") == null ? "NO_INVOICE" : (String) r.get("inv_status"), (BigDecimal) r.get("due"),
                r.get("invoice_id") == null ? null : ((Number) r.get("invoice_id")).longValue(), wish, features.all(me.orgId()),
                (String) r.get("phone"), ((java.sql.Date) r.get("move_in_date")).toLocalDate(), Boolean.TRUE.equals(r.get("meals_enabled")),
                (String) r.get("upi"));
    }

    public record MyInvoice(Long id, LocalDate period, BigDecimal amount, BigDecimal paid, LocalDate dueDate, String status, String upiLink) {}

    @GetMapping("/invoices")
    @Transactional(readOnly = true)
    public List<MyInvoice> invoices() {
        AppPrincipal me = CurrentUser.get();
        return jdbc.sql("""
                SELECT i.id, i.period, i.amount, i.paid_amount, i.due_date, i.status, COALESCE(p.upi_id, o.upi_id) AS upi, o.brand_name
                FROM invoices i JOIN properties p ON p.id = i.property_id JOIN organizations o ON o.id = i.org_id
                WHERE i.tenant_id = ? ORDER BY i.period DESC LIMIT 24""")
                .param(me.id())
                .query((rs, n) -> {
                    BigDecimal remaining = rs.getBigDecimal("amount").subtract(rs.getBigDecimal("paid_amount"));
                    String upi = rs.getString("upi");
                    LocalDate period = rs.getDate("period").toLocalDate();
                    String link = upi == null || remaining.signum() <= 0 ? null
                            : DocumentRenderer.upiLink(upi, rs.getString("brand_name"), remaining, "Rent " + YearMonth.from(period));
                    return new MyInvoice(rs.getLong("id"), period, rs.getBigDecimal("amount"), rs.getBigDecimal("paid_amount"),
                            rs.getDate("due_date").toLocalDate(), rs.getString("status"), link);
                }).list();
    }

    public record ClaimRequest(@Size(max = 60) String reference) {}

    @PostMapping("/invoices/{id}/claim")
    public Map<String, Object> claim(@PathVariable Long id, @Valid @RequestBody(required = false) ClaimRequest r) {
        return payments.claim(id, r == null ? null : r.reference());
    }

    @GetMapping("/receipts")
    public List<ReceiptService.ReceiptRow> receipts() {
        AppPrincipal me = CurrentUser.get();
        return receipts.forTenant(me.orgId(), me.id());
    }

    @GetMapping(value = "/receipts/{id}/html", produces = MediaType.TEXT_HTML_VALUE)
    public String receipt(@PathVariable Long id) { return DocumentRenderer.receipt(receipts.load(id)); }

    @GetMapping("/hra")
    public HraService.HraReceipt hra(@RequestParam String fy) { return hra.build(CurrentUser.get().id(), fy); }

    @GetMapping(value = "/hra/html", produces = MediaType.TEXT_HTML_VALUE)
    public String hraHtml(@RequestParam String fy) { return DocumentRenderer.hra(hra.build(CurrentUser.get().id(), fy)); }

    // ---------- food ----------

    private void requireFood() { features.require(CurrentUser.get().orgId(), Feature.FOOD); }

    @GetMapping("/menu")
    public List<FoodService.MenuDay> menu() {
        requireFood();
        return food.menu(CurrentUser.get().propertyIds().iterator().next());
    }

    public record MealChange(@NotNull LocalDate date, @NotNull FoodService.Meal meal, boolean skip) {}

    public record MySkip(LocalDate date, String meal) {}

    @GetMapping("/meals/skips")
    @Transactional(readOnly = true)
    public List<MySkip> skips() {
        requireFood();
        return jdbc.sql("SELECT meal_date, meal FROM meal_skips WHERE tenant_id = ? AND meal_date >= ? ORDER BY meal_date, meal")
                .params(CurrentUser.get().id(), clock.today())
                .query((rs, i) -> new MySkip(rs.getDate(1).toLocalDate(), rs.getString(2))).list();
    }

    @PutMapping("/meals")
    public Map<String, Object> changeMeal(@Valid @RequestBody MealChange c) {
        requireFood();
        AppPrincipal me = CurrentUser.get();
        Boolean meals = jdbc.sql("SELECT meals_enabled FROM tenants WHERE id = ?").param(me.id()).query(Boolean.class).single();
        if (!Boolean.TRUE.equals(meals)) throw ApiException.badRequest("NO_MEALS", "Meals are not part of your plan");
        food.skip(me.id(), c.date(), c.meal(), c.skip());
        return Map.of("date", c.date(), "meal", c.meal(), "eating", !c.skip());
    }

    // ---------- requests ----------

    /** Accepts multipart (with photo) or a plain form post (no photo). */
    @PostMapping(value = "/requests", consumes = {MediaType.MULTIPART_FORM_DATA_VALUE, MediaType.APPLICATION_FORM_URLENCODED_VALUE})
    @ResponseStatus(HttpStatus.CREATED)
    public RequestService.RequestView raise(@RequestParam RequestService.Category category, @RequestParam String description,
                                            @RequestParam(required = false) MultipartFile photo) {
        return requests.raise(category, description, photo);
    }

    @GetMapping("/requests")
    public List<RequestService.RequestView> myRequests() { return requests.forTenant(CurrentUser.get().id()); }

    @GetMapping("/requests/{id}/history")
    public List<RequestService.Event> history(@PathVariable Long id) { return requests.history(id); }

    @GetMapping("/requests/{id}/photo")
    public ResponseEntity<Resource> photo(@PathVariable Long id) {
        String name = requests.photoName(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(PhotoStorage.contentType(name)))
                .body(new FileSystemResource(photos.resolve(name)));
    }
}
