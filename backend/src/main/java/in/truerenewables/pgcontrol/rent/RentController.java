package in.truerenewables.pgcontrol.rent;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.PageResult;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.receipt.*;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class RentController {
    private final InvoiceService invoices;
    private final PaymentService payments;
    private final ReceiptService receipts;
    private final HraService hra;
    private final JdbcClient jdbc;
    private final AccessGuard guard;

    public RentController(InvoiceService invoices, PaymentService payments, ReceiptService receipts, HraService hra,
                          JdbcClient jdbc, AccessGuard guard) {
        this.invoices = invoices;
        this.payments = payments;
        this.receipts = receipts;
        this.hra = hra;
        this.jdbc = jdbc;
        this.guard = guard;
    }

    public record MarkPaidRequest(@DecimalMin(value = "0.01") BigDecimal amount, Payment.Method method, @Size(max = 60) String reference) {}
    public record RejectRequest(@Size(max = 200) String reason) {}

    @GetMapping("/invoices")
    public PageResult<InvoiceService.InvoiceRow> list(@RequestParam(required = false) Long propertyId,
                                                      @RequestParam(required = false) YearMonth month,
                                                      @RequestParam(required = false) Invoice.Status status,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "50") int size) {
        return invoices.list(propertyId, month, status, page, size);
    }

    /** Manual run of the monthly generation (also runs nightly). Idempotent. */
    @PostMapping("/invoices/generate")
    @PreAuthorize("hasRole('OWNER')")
    public Map<String, Object> generate(@RequestParam YearMonth month) {
        return Map.of("month", month.toString(), "created", invoices.generate(month));
    }

    @PostMapping("/invoices/{id}/mark-paid")
    public PaymentService.PaymentResult markPaid(@PathVariable Long id, @Valid @RequestBody(required = false) MarkPaidRequest r) {
        MarkPaidRequest req = r == null ? new MarkPaidRequest(null, null, null) : r;
        return payments.markPaid(id, req.amount(), req.method(), req.reference());
    }

    @GetMapping("/invoices/{id}/remind")
    public Messages.WaMessage remind(@PathVariable Long id) {
        Invoice inv = invoices.load(id);
        List<Messages.WaMessage> list = invoices.reminders(inv.getPropertyId(), id);
        if (list.isEmpty()) throw ApiException.conflict("NOTHING_DUE", "Nothing is due on this invoice");
        return list.get(0);
    }

    /** "Remind everyone unpaid": one ready-to-send WhatsApp link per tenant with overdue rent. */
    @GetMapping("/invoices/reminders")
    public List<Messages.WaMessage> remindAll(@RequestParam(required = false) Long propertyId) {
        return invoices.reminders(propertyId, null);
    }

    @GetMapping(value = "/invoices/{id}/html", produces = MediaType.TEXT_HTML_VALUE)
    @Transactional(readOnly = true)
    public String invoiceHtml(@PathVariable Long id) {
        Invoice inv = invoices.load(id);
        DocumentRenderer.InvoiceDoc d = jdbc.sql("""
                SELECT i.id, i.period, i.amount, i.paid_amount, i.due_date, i.status, t.name, r.name AS room, b.label AS bed,
                       p.name AS pname, p.address, COALESCE(p.upi_id, o.upi_id) AS upi, o.brand_name, o.brand_color, o.logo_url,
                       p.gst_number
                FROM invoices i JOIN tenants t ON t.id = i.tenant_id JOIN properties p ON p.id = i.property_id
                JOIN organizations o ON o.id = i.org_id LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                WHERE i.id = ?""").param(inv.getId())
                .query((rs, n) -> new DocumentRenderer.InvoiceDoc(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getBigDecimal(3),
                        rs.getBigDecimal(4), rs.getDate(5).toLocalDate(), rs.getString(6), rs.getString(7), rs.getString(8),
                        rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14),
                        rs.getString(15), rs.getString(16)))
                .single();
        return DocumentRenderer.invoice(d);
    }

    public record RentSummary(String month, int paidCount, BigDecimal paidAmount, int dueCount, BigDecimal dueAmount,
                              int overdueCount, BigDecimal overdueAmount, int claimCount, BigDecimal expected, BigDecimal collected) {}

    /** Counts and totals for the rent screen header: paid / due (not yet late) / overdue. */
    @GetMapping("/invoices/summary")
    @Transactional(readOnly = true)
    public RentSummary summary(@RequestParam(required = false) Long propertyId, @RequestParam(required = false) YearMonth month) {
        java.util.List<Long> scope = guard.scope(propertyId);
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        YearMonth m = month == null ? YearMonth.from(today) : month;
        return jdbc.sql("""
                SELECT COUNT(*) FILTER (WHERE status = 'PAID') AS paid_n,
                       COALESCE(SUM(paid_amount), 0) AS collected,
                       COALESCE(SUM(amount), 0) AS expected,
                       COUNT(*) FILTER (WHERE status <> 'PAID' AND due_date >= :today) AS due_n,
                       COALESCE(SUM(amount - paid_amount) FILTER (WHERE status <> 'PAID' AND due_date >= :today), 0) AS due_amt,
                       COUNT(*) FILTER (WHERE status <> 'PAID' AND due_date < :today) AS over_n,
                       COALESCE(SUM(amount - paid_amount) FILTER (WHERE status <> 'PAID' AND due_date < :today), 0) AS over_amt,
                       COUNT(*) FILTER (WHERE status = 'PENDING_CONFIRMATION') AS claim_n,
                       COALESCE(SUM(amount) FILTER (WHERE status = 'PAID'), 0) AS paid_amt
                FROM invoices WHERE property_id IN (:scope) AND period = :period""")
                .param("scope", scope).param("today", today).param("period", m.atDay(1))
                .query((rs, i) -> new RentSummary(m.toString(), rs.getInt("paid_n"), rs.getBigDecimal("paid_amt"), rs.getInt("due_n"),
                        rs.getBigDecimal("due_amt"), rs.getInt("over_n"), rs.getBigDecimal("over_amt"), rs.getInt("claim_n"),
                        rs.getBigDecimal("expected"), rs.getBigDecimal("collected")))
                .single();
    }

    public record OrgReceipt(Long id, String receiptNo, java.time.Instant issuedAt, BigDecimal amount, java.time.LocalDate period,
                             Long tenantId, String tenantName, String room, String method) {}

    /** All receipts across the visible PGs, newest first. */
    @GetMapping("/receipts")
    @Transactional(readOnly = true)
    public PageResult<OrgReceipt> receipts(@RequestParam(required = false) Long propertyId, @RequestParam(required = false) YearMonth month,
                                           @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        java.util.List<Long> scope = guard.scope(propertyId);
        int s = PageResult.clampSize(size);
        java.util.Map<String, Object> p = new java.util.HashMap<>();
        p.put("scope", scope);
        p.put("limit", s);
        p.put("offset", (long) Math.max(page, 0) * s);
        String where = " WHERE i.property_id IN (:scope)";
        if (month != null) {
            where += " AND i.period = :period";
            p.put("period", month.atDay(1));
        }
        String from = " FROM receipts rc JOIN payments pa ON pa.id = rc.payment_id JOIN invoices i ON i.id = pa.invoice_id"
                + " JOIN tenants t ON t.id = rc.tenant_id LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id" + where;
        java.util.List<OrgReceipt> items = jdbc.sql("SELECT rc.id, rc.receipt_no, rc.issued_at, rc.amount, i.period, t.id AS tid, t.name, r.name AS room, pa.method"
                        + from + " ORDER BY rc.issued_at DESC, rc.id DESC LIMIT :limit OFFSET :offset")
                .params(p)
                .query((rs, i) -> new OrgReceipt(rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getBigDecimal(4),
                        rs.getDate(5).toLocalDate(), rs.getLong(6), rs.getString(7), rs.getString(8), rs.getString(9)))
                .list();
        long total = jdbc.sql("SELECT count(*)" + from).params(p).query(Long.class).single();
        return new PageResult<>(items, page, s, total);
    }

    @GetMapping("/payments/pending")
    public List<PaymentService.PendingClaim> pending(@RequestParam(required = false) Long propertyId) { return payments.pending(propertyId); }

    @PostMapping("/payments/{id}/confirm")
    public PaymentService.PaymentResult confirm(@PathVariable Long id) { return payments.confirm(id); }

    @PostMapping("/payments/{id}/reject")
    public void reject(@PathVariable Long id, @Valid @RequestBody(required = false) RejectRequest r) {
        payments.reject(id, r == null ? null : r.reason());
    }

    @GetMapping("/receipts/{id}")
    public ReceiptService.ReceiptDoc receipt(@PathVariable Long id) { return receipts.load(id); }

    @GetMapping(value = "/receipts/{id}/html", produces = MediaType.TEXT_HTML_VALUE)
    public String receiptHtml(@PathVariable Long id) { return DocumentRenderer.receipt(receipts.load(id)); }

    @GetMapping("/tenants/{tenantId}/receipts")
    public List<ReceiptService.ReceiptRow> tenantReceipts(@PathVariable Long tenantId) {
        long org = CurrentUser.get().orgId();
        Long propertyId = jdbc.sql("SELECT property_id FROM tenants WHERE id = ? AND org_id = ?").params(tenantId, org)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Tenant"));
        guard.requireProperty(propertyId);
        return receipts.forTenant(org, tenantId);
    }

    @GetMapping("/tenants/{tenantId}/hra")
    public HraService.HraReceipt hraJson(@PathVariable Long tenantId, @RequestParam String fy) { return hra.build(tenantId, fy); }

    @GetMapping(value = "/tenants/{tenantId}/hra/html", produces = MediaType.TEXT_HTML_VALUE)
    public String hraHtml(@PathVariable Long tenantId, @RequestParam String fy) { return DocumentRenderer.hra(hra.build(tenantId, fy)); }
}
