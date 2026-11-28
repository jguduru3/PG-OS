package in.truerenewables.pgcontrol.rent;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.Money;
import in.truerenewables.pgcontrol.config.AppProperties;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.org.Organization;
import in.truerenewables.pgcontrol.org.OrganizationRepository;
import in.truerenewables.pgcontrol.receipt.ReceiptService;
import in.truerenewables.pgcontrol.rent.RentRepositories.InvoiceRepository;
import in.truerenewables.pgcontrol.rent.RentRepositories.PaymentRepository;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import in.truerenewables.pgcontrol.tenant.Tenant;
import in.truerenewables.pgcontrol.tenant.TenantRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * Rent collection without a gateway:
 *  - staff "Mark paid" (cash or UPI seen on their phone) -> confirmed + receipt
 *  - tenant "I've paid" -> claim; staff "Confirm paid" -> confirmed + receipt, or reject.
 * Every money path locks the invoice row first, so double taps and two staff
 * confirming at once cannot double-count.
 */
@Service
public class PaymentService {
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final TenantRepository tenants;
    private final OrganizationRepository orgs;
    private final ReceiptService receipts;
    private final AccessGuard guard;
    private final AuditService audit;
    private final AppProperties props;
    private final JdbcClient jdbc;

    public PaymentService(InvoiceRepository invoices, PaymentRepository payments, TenantRepository tenants, OrganizationRepository orgs,
                          ReceiptService receipts, AccessGuard guard, AuditService audit, AppProperties props, JdbcClient jdbc) {
        this.invoices = invoices;
        this.payments = payments;
        this.tenants = tenants;
        this.orgs = orgs;
        this.receipts = receipts;
        this.guard = guard;
        this.audit = audit;
        this.props = props;
        this.jdbc = jdbc;
    }

    public record PaymentResult(Long paymentId, Long invoiceId, Invoice.Status invoiceStatus, BigDecimal paidAmount,
                                BigDecimal remaining, ReceiptService.Receipt receipt, Messages.WaMessage whatsapp) {}

    @Transactional
    public PaymentResult markPaid(Long invoiceId, BigDecimal amount, Payment.Method method, String reference) {
        AppPrincipal me = CurrentUser.get();
        Invoice inv = lockOwned(invoiceId, me);
        guard.requireProperty(inv.getPropertyId());
        if (inv.getStatus() == Invoice.Status.PAID) throw ApiException.conflict("ALREADY_PAID", "This invoice is already paid");
        if (payments.existsByInvoiceIdAndStatus(inv.getId(), Payment.Status.CLAIMED)) {
            throw ApiException.conflict("CLAIM_PENDING", "The tenant says they've paid. Confirm or reject that first.");
        }
        BigDecimal amt = amount == null ? inv.remaining() : Money.of(amount);
        validateAmount(inv, amt);

        Payment p = new Payment();
        p.setOrgId(inv.getOrgId());
        p.setInvoiceId(inv.getId());
        p.setTenantId(inv.getTenantId());
        p.setAmount(amt);
        p.setMethod(method == null ? Payment.Method.CASH : method);
        p.setReference(reference);
        p.setStatus(Payment.Status.CONFIRMED);
        p.setRecordedBy(me.id());
        p.setConfirmedAt(Instant.now());
        p = payments.save(p);
        return settle(inv, p, "PAYMENT_MARKED_PAID");
    }

    @Transactional
    public PaymentResult confirm(Long paymentId) {
        AppPrincipal me = CurrentUser.get();
        // Read only the invoice id first: the payment entity must be loaded *after* the
        // invoice lock, otherwise a concurrent confirm would see a stale CLAIMED status.
        Invoice inv = lockOwned(invoiceIdOf(paymentId, me), me);
        guard.requireProperty(inv.getPropertyId());
        Payment p = payments.findById(paymentId).orElseThrow();
        if (p.getStatus() != Payment.Status.CLAIMED) throw ApiException.conflict("NOT_PENDING", "This payment is not waiting for confirmation");
        if (p.getAmount().compareTo(inv.remaining()) > 0) p.setAmount(inv.remaining());
        p.setStatus(Payment.Status.CONFIRMED);
        p.setRecordedBy(me.id());
        p.setConfirmedAt(Instant.now());
        payments.save(p);
        return settle(inv, p, "PAYMENT_CONFIRMED");
    }

    @Transactional
    public void reject(Long paymentId, String reason) {
        AppPrincipal me = CurrentUser.get();
        // Read only the invoice id first: the payment entity must be loaded *after* the
        // invoice lock, otherwise a concurrent confirm would see a stale CLAIMED status.
        Invoice inv = lockOwned(invoiceIdOf(paymentId, me), me);
        guard.requireProperty(inv.getPropertyId());
        Payment p = payments.findById(paymentId).orElseThrow();
        if (p.getStatus() != Payment.Status.CLAIMED) throw ApiException.conflict("NOT_PENDING", "This payment is not waiting for confirmation");
        p.setStatus(Payment.Status.REJECTED);
        p.setRecordedBy(me.id());
        payments.save(p);
        inv.setStatus(inv.getPaidAmount().signum() > 0 ? Invoice.Status.PARTIAL : Invoice.Status.UNPAID);
        invoices.save(inv);
        audit.log("PAYMENT_REJECTED", "payment", p.getId(), Map.of("invoice", inv.getId(), "reason", reason == null ? "" : reason));
    }

    /** Tenant taps "I've paid" in their app. */
    @Transactional
    public Map<String, Object> claim(Long invoiceId, String reference) {
        AppPrincipal me = CurrentUser.get();
        Invoice inv = lockOwned(invoiceId, me);
        if (!inv.getTenantId().equals(me.id())) throw ApiException.notFound("Invoice");
        if (inv.getStatus() == Invoice.Status.PAID) throw ApiException.conflict("ALREADY_PAID", "This invoice is already paid");
        if (payments.existsByInvoiceIdAndStatus(inv.getId(), Payment.Status.CLAIMED)) {
            throw ApiException.conflict("CLAIM_PENDING", "Your payment is already waiting for confirmation");
        }
        Payment p = new Payment();
        p.setOrgId(inv.getOrgId());
        p.setInvoiceId(inv.getId());
        p.setTenantId(me.id());
        p.setAmount(inv.remaining());
        p.setMethod(Payment.Method.UPI);
        p.setReference(reference);
        p.setStatus(Payment.Status.CLAIMED);
        p.setClaimedAt(Instant.now());
        p = payments.save(p);
        inv.setStatus(Invoice.Status.PENDING_CONFIRMATION);
        invoices.save(inv);
        audit.log("PAYMENT_CLAIMED", "payment", p.getId(), Map.of("invoice", inv.getId(), "amount", p.getAmount()));
        return Map.of("paymentId", p.getId(), "status", "PENDING_CONFIRMATION");
    }

    public record PendingClaim(Long paymentId, Long invoiceId, Long tenantId, String tenantName, String room, BigDecimal amount,
                               String reference, Instant claimedAt) {}

    @Transactional(readOnly = true)
    public List<PendingClaim> pending(Long propertyId) {
        List<Long> scope = guard.scope(propertyId);
        return jdbc.sql("""
                SELECT p.id, p.invoice_id, t.id AS tid, t.name, r.name AS room, p.amount, p.reference, p.claimed_at
                FROM payments p JOIN invoices i ON i.id = p.invoice_id JOIN tenants t ON t.id = p.tenant_id
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                WHERE p.status = 'CLAIMED' AND i.property_id IN (:scope) ORDER BY p.claimed_at LIMIT 500""")
                .param("scope", scope)
                .query((rs, i) -> new PendingClaim(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getBigDecimal(6), rs.getString(7), rs.getTimestamp(8).toInstant()))
                .list();
    }

    private PaymentResult settle(Invoice inv, Payment p, String action) {
        inv.setPaidAmount(inv.getPaidAmount().add(p.getAmount()));
        boolean full = inv.getPaidAmount().compareTo(inv.getAmount()) >= 0;
        inv.setStatus(full ? Invoice.Status.PAID : Invoice.Status.PARTIAL);
        if (full) inv.setPaidAt(Instant.now());
        invoices.save(inv);

        ReceiptService.Receipt rc = receipts.issue(inv.getOrgId(), p.getId(), inv.getTenantId(), p.getAmount());
        audit.log(action, "payment", p.getId(), Map.of("invoice", inv.getId(), "amount", p.getAmount(), "receipt", rc.receiptNo()));

        Tenant t = tenants.findById(inv.getTenantId()).orElseThrow();
        Organization org = orgs.findById(inv.getOrgId()).orElseThrow();
        Lang lang = Lang.of(t.getLanguage());
        String text = Messages.render(lang, Messages.Key.RECEIPT, Map.of(
                "name", t.getName(), "amount", Money.inr(p.getAmount()),
                "month", Messages.month(YearMonth.from(inv.getPeriod()), lang),
                "receipt", rc.receiptNo(), "link", props.publicBaseUrl() + "/receipts/" + rc.id(),
                "pg", org.getBrandName()));
        return new PaymentResult(p.getId(), inv.getId(), inv.getStatus(), inv.getPaidAmount(), inv.remaining(), rc,
                Messages.WaMessage.of(t.getPhone(), text));
    }

    private static void validateAmount(Invoice inv, BigDecimal amt) {
        if (amt.signum() <= 0) throw ApiException.badRequest("BAD_AMOUNT", "Amount must be more than zero");
        if (amt.compareTo(inv.remaining()) > 0) {
            throw ApiException.badRequest("OVERPAYMENT", "Only " + Money.inr(inv.remaining()) + " is due on this invoice");
        }
    }

    private Long invoiceIdOf(Long paymentId, AppPrincipal me) {
        return jdbc.sql("SELECT invoice_id FROM payments WHERE id = ? AND org_id = ?")
                .params(paymentId, me.orgId()).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Payment"));
    }

    private Invoice lockOwned(Long invoiceId, AppPrincipal me) {
        return invoices.lockById(invoiceId).filter(i -> i.getOrgId().equals(me.orgId()))
                .orElseThrow(() -> ApiException.notFound("Invoice"));
    }
}
