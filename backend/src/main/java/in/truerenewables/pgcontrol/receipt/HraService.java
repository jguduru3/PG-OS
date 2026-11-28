package in.truerenewables.pgcontrol.receipt;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Fy;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Yearly HRA rent receipt for a tenant's tax claim. Landlord PAN is required by
 * the Income Tax rules when annual rent exceeds ₹1,00,000; the response flags it.
 */
@Service
public class HraService {
    public static final BigDecimal PAN_THRESHOLD = new BigDecimal("100000");
    private final JdbcClient jdbc;

    public HraService(JdbcClient jdbc) { this.jdbc = jdbc; }

    public record Month(LocalDate period, BigDecimal paid) {}

    public record HraReceipt(String fy, Long tenantId, String tenantName, String propertyName, String propertyAddress,
                             String landlordName, String landlordPan, List<Month> months, BigDecimal total,
                             boolean panRequired, boolean panMissing, String brandName, String brandColor, String logoUrl) {}

    @Transactional(readOnly = true)
    public HraReceipt build(Long tenantId, String fy) {
        AppPrincipal me = CurrentUser.get();
        LocalDate from = Fy.start(fy), to = Fy.end(fy);
        Map<String, Object> head = jdbc.sql("""
                SELECT t.name, t.property_id, p.name AS pname, p.address, o.landlord_name, o.landlord_pan, o.brand_name,
                       o.brand_color, o.logo_url
                FROM tenants t JOIN properties p ON p.id = t.property_id JOIN organizations o ON o.id = t.org_id
                WHERE t.id = ? AND t.org_id = ?""")
                .params(tenantId, me.orgId()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Tenant"));
        long propertyId = ((Number) head.get("property_id")).longValue();
        boolean allowed = me.isTenant() ? me.id().equals(tenantId) : me.propertyIds().contains(propertyId);
        if (!allowed) throw ApiException.notFound("Tenant");

        List<Month> months = jdbc.sql("""
                SELECT i.period, SUM(p.amount) AS paid
                FROM payments p JOIN invoices i ON i.id = p.invoice_id
                WHERE p.tenant_id = ? AND p.status = 'CONFIRMED' AND i.period BETWEEN ? AND ?
                GROUP BY i.period ORDER BY i.period""")
                .params(tenantId, from, to)
                .query((rs, i) -> new Month(rs.getDate(1).toLocalDate(), rs.getBigDecimal(2))).list();
        BigDecimal total = months.stream().map(Month::paid).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean panRequired = total.compareTo(PAN_THRESHOLD) > 0;
        String pan = (String) head.get("landlord_pan");
        return new HraReceipt(fy, tenantId, (String) head.get("name"), (String) head.get("pname"), (String) head.get("address"),
                (String) head.get("landlord_name"), pan, months, total, panRequired, panRequired && pan == null,
                (String) head.get("brand_name"), (String) head.get("brand_color"), (String) head.get("logo_url"));
    }
}
