package in.truerenewables.pgcontrol.offer;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Partner offers, not ads: shown only with the add-on on; details shared only after explicit consent. */
@RestController
@RequestMapping("/api/offers")
@PreAuthorize("hasRole('OWNER')")
public class OfferController {
    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;

    public OfferController(JdbcClient jdbc, AccessGuard guard, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
    }

    public record Offer(Long id, String title, String category, String details, boolean consented) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<Offer> list() {
        guard.requireFeature(Feature.OFFERS);
        long org = CurrentUser.get().orgId();
        return jdbc.sql("""
                SELECT o.id, o.title, o.category, o.details, (c.org_id IS NOT NULL) AS consented
                FROM offers o LEFT JOIN offer_consents c ON c.offer_id = o.id AND c.org_id = ?
                WHERE o.active ORDER BY o.id DESC LIMIT 50""")
                .param(org)
                .query((rs, i) -> new Offer(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5))).list();
    }

    @PostMapping("/{id}/consent")
    @Transactional
    public Map<String, Object> consent(@PathVariable Long id) {
        guard.requireFeature(Feature.OFFERS);
        AppPrincipal me = CurrentUser.get();
        Integer exists = jdbc.sql("SELECT count(*) FROM offers WHERE id = ? AND active").param(id).query(Integer.class).single();
        if (exists == 0) throw ApiException.notFound("Offer");
        jdbc.sql("INSERT INTO offer_consents (org_id, offer_id, consented_by) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                .params(me.orgId(), id, me.id()).update();
        audit.log("OFFER_CONSENT_GIVEN", "offer", id, null);
        return Map.of("offerId", id, "consented", true);
    }

    @DeleteMapping("/{id}/consent")
    @Transactional
    public Map<String, Object> withdraw(@PathVariable Long id) {
        AppPrincipal me = CurrentUser.get();
        jdbc.sql("DELETE FROM offer_consents WHERE org_id = ? AND offer_id = ?").params(me.orgId(), id).update();
        audit.log("OFFER_CONSENT_WITHDRAWN", "offer", id, null);
        return Map.of("offerId", id, "consented", false);
    }
}
