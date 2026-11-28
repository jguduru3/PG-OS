package in.truerenewables.pgcontrol.receipt;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Fy;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Receipt numbers run per organisation per financial year (RCPT/2026-27/00001).
 * The counter row is incremented atomically inside the payment's transaction:
 * concurrent payments queue on that row, so numbers are unique and gapless, and a
 * rolled-back payment rolls its number back too, so numbers are never reused.
 */
@Service
public class ReceiptService {
    private final JdbcClient jdbc;
    private final Clock clock;

    public ReceiptService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Receipt(Long id, String receiptNo, String fy, long seq, Long paymentId, Long tenantId, BigDecimal amount, Instant issuedAt) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt issue(long orgId, long paymentId, long tenantId, BigDecimal amount) {
        LocalDate today = clock.today();
        String fy = Fy.of(today);
        long seq = jdbc.sql("""
                INSERT INTO receipt_sequences (org_id, fy, last_value) VALUES (?, ?, 1)
                ON CONFLICT (org_id, fy) DO UPDATE SET last_value = receipt_sequences.last_value + 1
                RETURNING last_value""")
                .params(orgId, fy).query(Long.class).single();
        String no = "RCPT/" + fy + "/" + String.format("%05d", seq);
        Long id = jdbc.sql("""
                INSERT INTO receipts (org_id, payment_id, tenant_id, fy, seq, receipt_no, amount)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(orgId, paymentId, tenantId, fy, seq, no, amount).query(Long.class).single();
        return new Receipt(id, no, fy, seq, paymentId, tenantId, amount, Instant.now());
    }

    public record ReceiptDoc(Long id, String receiptNo, Instant issuedAt, BigDecimal amount, String method, String reference,
                             LocalDate period, Long tenantId, String tenantName, String room, String bed, Long propertyId,
                             String propertyName, String propertyAddress, String brandName, String brandColor, String logoUrl,
                             String language) {}

    @Transactional(readOnly = true)
    public ReceiptDoc load(Long receiptId) {
        AppPrincipal me = CurrentUser.get();
        ReceiptDoc d = jdbc.sql("""
                SELECT rc.id, rc.receipt_no, rc.issued_at, rc.amount, p.method, p.reference, i.period, t.id AS tenant_id,
                       t.name AS tenant_name, r.name AS room, b.label AS bed, pr.id AS property_id, pr.name AS property_name,
                       pr.address, o.brand_name, o.brand_color, o.logo_url, t.language
                FROM receipts rc
                JOIN payments p ON p.id = rc.payment_id
                JOIN invoices i ON i.id = p.invoice_id
                JOIN tenants t ON t.id = rc.tenant_id
                JOIN properties pr ON pr.id = i.property_id
                JOIN organizations o ON o.id = rc.org_id
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                WHERE rc.id = ? AND rc.org_id = ?""")
                .params(receiptId, me.orgId())
                .query((rs, i) -> new ReceiptDoc(rs.getLong("id"), rs.getString("receipt_no"), rs.getTimestamp("issued_at").toInstant(),
                        rs.getBigDecimal("amount"), rs.getString("method"), rs.getString("reference"), rs.getDate("period").toLocalDate(),
                        rs.getLong("tenant_id"), rs.getString("tenant_name"), rs.getString("room"), rs.getString("bed"),
                        rs.getLong("property_id"), rs.getString("property_name"), rs.getString("address"), rs.getString("brand_name"),
                        rs.getString("brand_color"), rs.getString("logo_url"), rs.getString("language")))
                .optional().orElseThrow(() -> ApiException.notFound("Receipt"));
        boolean allowed = me.isTenant() ? d.tenantId().equals(me.id()) : me.propertyIds().contains(d.propertyId());
        if (!allowed) throw ApiException.notFound("Receipt");
        return d;
    }

    public record ReceiptRow(Long id, String receiptNo, Instant issuedAt, BigDecimal amount, LocalDate period) {}

    @Transactional(readOnly = true)
    public List<ReceiptRow> forTenant(long orgId, long tenantId) {
        return jdbc.sql("""
                SELECT rc.id, rc.receipt_no, rc.issued_at, rc.amount, i.period
                FROM receipts rc JOIN payments p ON p.id = rc.payment_id JOIN invoices i ON i.id = p.invoice_id
                WHERE rc.org_id = ? AND rc.tenant_id = ? ORDER BY rc.issued_at DESC LIMIT 120""")
                .params(orgId, tenantId)
                .query((rs, i) -> new ReceiptRow(rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getBigDecimal(4), rs.getDate(5).toLocalDate()))
                .list();
    }
}
