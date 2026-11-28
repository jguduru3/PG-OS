package in.truerenewables.pgcontrol.idcheck;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.receipt.Html;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static in.truerenewables.pgcontrol.receipt.Html.esc;

/**
 * ID checks for the police register. Only the ID type, last 4 characters
 * (encrypted) and address are stored, with the tenant's consent. Staff check the
 * original card in person; no full ID number or image is ever stored.
 */
@RestController
@RequestMapping("/api")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class IdCheckController {
    public enum IdType { AADHAAR, PASSPORT, DRIVING_LICENCE, VOTER_ID, PAN }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final IdCrypto crypto;
    private final AuditService audit;

    public IdCheckController(JdbcClient jdbc, AccessGuard guard, IdCrypto crypto, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.crypto = crypto;
        this.audit = audit;
    }

    public record VerifyRequest(@NotNull IdType idType,
                                @NotBlank @Pattern(regexp = "^[A-Za-z0-9]{4}$", message = "Enter only the last 4 characters") String last4,
                                @NotBlank @Size(max = 500) String address,
                                @AssertTrue(message = "The tenant's consent is required") boolean consent) {}

    @PostMapping("/tenants/{tenantId}/id-verification")
    @Transactional
    public Map<String, Object> verify(@PathVariable Long tenantId, @Valid @RequestBody VerifyRequest r) {
        guard.requireFeature(Feature.ID_REGISTER);
        AppPrincipal me = CurrentUser.get();
        Long propertyId = jdbc.sql("SELECT property_id FROM tenants WHERE id = ? AND org_id = ? AND status <> 'LEFT'")
                .params(tenantId, me.orgId()).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Tenant"));
        guard.requireProperty(propertyId);
        if (r.idType() == IdType.AADHAAR && !r.last4().matches("\\d{4}")) {
            throw ApiException.badRequest("BAD_ID", "Aadhaar last 4 must be digits");
        }
        jdbc.sql("""
                INSERT INTO id_verifications (tenant_id, id_type, last4_enc, address, consent_at, verified_by)
                VALUES (?, ?, ?, ?, now(), ?)
                ON CONFLICT (tenant_id) DO UPDATE SET id_type = EXCLUDED.id_type, last4_enc = EXCLUDED.last4_enc,
                    address = EXCLUDED.address, consent_at = EXCLUDED.consent_at, verified_by = EXCLUDED.verified_by, verified_at = now()""")
                .params(tenantId, r.idType().name(), crypto.encrypt(r.last4().toUpperCase()), r.address().trim(), me.id())
                .update();
        jdbc.sql("UPDATE tenants SET id_verified = TRUE WHERE id = ?").param(tenantId).update();
        audit.log("ID_VERIFIED", "tenant", tenantId, Map.of("idType", r.idType())); // never log the digits
        return Map.of("tenantId", tenantId, "verified", true);
    }

    public record RegisterRow(Long tenantId, String name, String phone, String room, String bed, LocalDate moveIn, LocalDate moveOut,
                              String status, String idType, String idMasked, String address, Instant verifiedAt, String verifiedBy) {}

    @GetMapping("/properties/{propertyId}/police-register")
    @Transactional // writes an audit entry: who viewed the register
    public List<RegisterRow> register(@PathVariable Long propertyId, @RequestParam(defaultValue = "false") boolean includeLeft) {
        guard.requireFeature(Feature.ID_REGISTER);
        guard.requireProperty(propertyId);
        List<RegisterRow> rows = jdbc.sql("""
                SELECT t.id, t.name, t.phone, r.name AS room, b.label AS bed, t.move_in_date, t.move_out_date, t.status,
                       v.id_type, v.last4_enc, v.address, v.verified_at, s.name AS verified_by
                FROM tenants t LEFT JOIN id_verifications v ON v.tenant_id = t.id LEFT JOIN staff s ON s.id = v.verified_by
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                WHERE t.property_id = ? AND (? OR t.status <> 'LEFT')
                ORDER BY r.name, b.label, t.move_in_date""")
                .params(propertyId, includeLeft)
                .query((rs, i) -> new RegisterRow(rs.getLong("id"), rs.getString("name"), rs.getString("phone"), rs.getString("room"),
                        rs.getString("bed"), rs.getDate("move_in_date").toLocalDate(),
                        rs.getDate("move_out_date") == null ? null : rs.getDate("move_out_date").toLocalDate(), rs.getString("status"),
                        rs.getString("id_type"), rs.getString("last4_enc") == null ? null : "XXXX-" + crypto.decrypt(rs.getString("last4_enc")),
                        rs.getString("address"), rs.getTimestamp("verified_at") == null ? null : rs.getTimestamp("verified_at").toInstant(),
                        rs.getString("verified_by")))
                .list();
        audit.log("POLICE_REGISTER_VIEWED", "property", propertyId, Map.of("rows", rows.size()));
        return rows;
    }

    @GetMapping(value = "/properties/{propertyId}/police-register/html", produces = MediaType.TEXT_HTML_VALUE)
    @Transactional
    public String registerHtml(@PathVariable Long propertyId) {
        List<RegisterRow> rows = register(propertyId, false);
        Map<String, Object> head = jdbc.sql("""
                SELECT p.name, p.address, o.brand_name, o.brand_color, o.logo_url
                FROM properties p JOIN organizations o ON o.id = p.org_id WHERE p.id = ?""")
                .param(propertyId).query().singleRow();
        StringBuilder b = new StringBuilder("<h2>Tenant register — ").append(esc(head.get("name"))).append("</h2><p class=\"muted\">")
                .append(esc(head.get("address"))).append(" · printed ").append(esc(LocalDate.now())).append("</p>")
                .append("<table><tr><th>#</th><th>Name</th><th>Phone</th><th>Room/Bed</th><th>Since</th><th>ID</th><th>Address</th></tr>");
        int n = 1;
        for (RegisterRow r : rows) {
            b.append("<tr><td>").append(n++).append("</td><td>").append(esc(r.name())).append("</td><td>").append(esc(r.phone()))
                    .append("</td><td>").append(esc(r.room())).append(" / ").append(esc(r.bed())).append("</td><td>").append(esc(r.moveIn()))
                    .append("</td><td>").append(r.idType() == null ? "<strong>Not verified</strong>" : esc(r.idType() + " " + r.idMasked()))
                    .append("</td><td>").append(esc(r.address())).append("</td></tr>");
        }
        b.append("</table>");
        return Html.page("Tenant register", (String) head.get("brand_color"), (String) head.get("logo_url"), (String) head.get("brand_name"), b.toString());
    }
}
