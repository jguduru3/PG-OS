package in.truerenewables.pgcontrol.ops;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Phones;
import in.truerenewables.pgcontrol.common.Tokens;
import in.truerenewables.pgcontrol.config.AppProperties;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.rent.InvoiceService;
import in.truerenewables.pgcontrol.security.JwtService;
import in.truerenewables.pgcontrol.security.PrincipalLoader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/**
 * Machine and support endpoints, not used by the apps:
 *  - POST /internal/jobs/generate-invoices  (Cloud Scheduler / cron, header X-Jobs-Token)
 *  - POST /internal/admin/owner-pin-reset    (support desk, header X-Admin-Token)
 * Each is disabled (404) unless its token is configured.
 */
@RestController
@RequestMapping("/internal")
public class InternalController {
    private final AppProperties props;
    private final InvoiceService invoices;
    private final Clock clock;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final PrincipalLoader loader;

    public InternalController(AppProperties props, InvoiceService invoices, Clock clock, JdbcClient jdbc, AuditService audit, PrincipalLoader loader) {
        this.props = props;
        this.invoices = invoices;
        this.clock = clock;
        this.jdbc = jdbc;
        this.audit = audit;
        this.loader = loader;
    }

    @PostMapping("/jobs/generate-invoices")
    public Map<String, Object> generateInvoices(@RequestHeader(value = "X-Jobs-Token", required = false) String token) {
        require(props.jobsToken(), token);
        YearMonth month = YearMonth.from(clock.today());
        return Map.of("month", month.toString(), "created", invoices.generate(month));
    }

    public record OwnerReset(@NotBlank String mobile) {}

    /**
     * Owner forgot their PIN: support verifies the owner by phone, then issues a new
     * set-PIN link. The old PIN stops working immediately and sessions end within 30 s.
     */
    @PostMapping("/admin/owner-pin-reset")
    @Transactional
    public Map<String, Object> ownerPinReset(@RequestHeader(value = "X-Admin-Token", required = false) String token,
                                             @Valid @RequestBody OwnerReset r) {
        require(props.adminToken(), token);
        String mobile = Phones.normalize(r.mobile());
        record S(long id, long orgId) {}
        S s = jdbc.sql("SELECT id, org_id FROM staff WHERE mobile = ? AND role = 'OWNER'").param(mobile)
                .query((rs, i) -> new S(rs.getLong(1), rs.getLong(2))).optional()
                .orElseThrow(() -> ApiException.notFound("Owner"));
        String invite = Tokens.newToken();
        Instant expires = Instant.now().plus(1, ChronoUnit.DAYS);
        jdbc.sql("UPDATE staff SET pin_hash = NULL, invite_token_hash = ?, invite_expires_at = ?, failed_attempts = 0, locked_until = NULL WHERE id = ?")
                .params(Tokens.sha256(invite), java.sql.Timestamp.from(expires), s.id()).update();
        loader.evict(JwtService.TYPE_STAFF, s.id());
        audit.log(s.orgId(), "SUPPORT", null, "OWNER_PIN_RESET", "staff", s.id(), null);
        return Map.of("setPinLink", props.publicBaseUrl() + "/join?token=" + invite, "expiresAt", expires.toString());
    }

    private static void require(String configured, String given) {
        if (configured == null || configured.isBlank()) throw ApiException.notFound("Endpoint");
        boolean ok = given != null && MessageDigest.isEqual(configured.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
        if (!ok) throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_TOKEN", "Missing or wrong token");
    }
}
