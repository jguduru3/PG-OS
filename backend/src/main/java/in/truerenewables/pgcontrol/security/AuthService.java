package in.truerenewables.pgcontrol.security;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Phones;
import in.truerenewables.pgcontrol.common.Tokens;
import in.truerenewables.pgcontrol.config.AppProperties;
import in.truerenewables.pgcontrol.org.Organization;
import in.truerenewables.pgcontrol.org.OrganizationRepository;
import in.truerenewables.pgcontrol.staff.Staff;
import in.truerenewables.pgcontrol.staff.StaffRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;

/**
 * Login, owner sign-up, staff invites and tenant magic links.
 * PIN hashing always happens outside database transactions (see PinHasher), so a
 * burst of logins cannot exhaust the connection pool.
 */
@Service
public class AuthService {
    private final StaffRepository staffRepo;
    private final OrganizationRepository orgRepo;
    private final PinHasher hasher;
    private final JwtService jwt;
    private final AppProperties props;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final PrincipalLoader loader;
    private final TransactionTemplate tx;
    // Equalises timing when the mobile number is unknown.
    private final String dummyHash;

    public AuthService(StaffRepository staffRepo, OrganizationRepository orgRepo, PinHasher hasher, JwtService jwt,
                       AppProperties props, AuditService audit, JdbcClient jdbc, PrincipalLoader loader, TransactionTemplate tx) {
        this.staffRepo = staffRepo;
        this.orgRepo = orgRepo;
        this.hasher = hasher;
        this.jwt = jwt;
        this.props = props;
        this.audit = audit;
        this.jdbc = jdbc;
        this.loader = loader;
        this.tx = tx;
        this.dummyHash = hasher.hash("839201");
    }

    public record AuthResult(String token, Instant expiresAt, Long userId, Long orgId, String role, String name) {}

    static void validatePin(String pin) {
        if (pin == null || !pin.matches("\\d{4,6}")) {
            throw ApiException.badRequest("BAD_PIN", "PIN must be 4 to 6 digits");
        }
        if (pin.chars().distinct().count() == 1 || "1234".equals(pin) || "123456".equals(pin)) {
            throw ApiException.badRequest("WEAK_PIN", "Choose a PIN that is harder to guess");
        }
    }

    public AuthResult registerOwner(String orgName, String ownerName, String mobile, String pin, String language) {
        String m = Phones.normalize(mobile);
        validatePin(pin);
        if (staffRepo.existsByMobile(m)) throw ApiException.conflict("MOBILE_TAKEN", "This mobile number is already registered");
        String pinHash = hasher.hash(pin);
        return tx.execute(status -> {
            Organization org = new Organization();
            org.setName(orgName.trim());
            org.setBrandName(orgName.trim());
            org.setLanguage(language == null ? "en" : language);
            org = orgRepo.save(org);

            Staff owner = new Staff();
            owner.setOrgId(org.getId());
            owner.setName(ownerName.trim());
            owner.setMobile(m);
            owner.setRole(AppPrincipal.Role.OWNER);
            owner.setPinHash(pinHash);
            owner = staffRepo.save(owner);

            jdbc.sql("INSERT INTO org_festivals (org_id, code, enabled) SELECT DISTINCT ?, code, TRUE FROM festivals")
                    .param(org.getId()).update();
            audit.log(org.getId(), "STAFF", owner.getId(), "ORG_REGISTERED", "organization", org.getId(), Map.of("name", org.getName()));
            JwtService.Token t = jwt.issueStaff(owner.getId(), org.getId());
            return new AuthResult(t.token(), t.expiresAt(), owner.getId(), org.getId(), "OWNER", owner.getName());
        });
    }

    private record LoginRow(long id, long orgId, String role, String name, String pinHash, boolean active, Instant lockedUntil) {}

    public AuthResult login(String mobile, String pin) {
        String m;
        try { m = Phones.normalize(mobile); } catch (ApiException e) { throw invalidLogin(); }
        LoginRow s = jdbc.sql("SELECT id, org_id, role, name, pin_hash, active, locked_until FROM staff WHERE mobile = ?")
                .param(m)
                .query((rs, i) -> new LoginRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getBoolean(6), rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant()))
                .optional().orElse(null);
        if (s == null || !s.active() || s.pinHash() == null) {
            hasher.matches(pin, dummyHash);
            throw invalidLogin();
        }
        if (s.lockedUntil() != null && s.lockedUntil().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many wrong PINs. Try again later.");
        }
        if (!hasher.matches(pin, s.pinHash())) {
            // Atomic counter: concurrent wrong guesses are all counted.
            Boolean locked = jdbc.sql("""
                    UPDATE staff SET
                      failed_attempts = CASE WHEN failed_attempts + 1 >= :max THEN 0 ELSE failed_attempts + 1 END,
                      locked_until    = CASE WHEN failed_attempts + 1 >= :max THEN now() + make_interval(secs => :lockSecs) ELSE locked_until END
                    WHERE id = :id
                    RETURNING locked_until IS NOT NULL AND locked_until > now()""")
                    .param("max", props.loginMaxAttempts())
                    .param("lockSecs", props.loginLockDuration().toSeconds())
                    .param("id", s.id())
                    .query(Boolean.class).single();
            if (Boolean.TRUE.equals(locked)) audit.log(s.orgId(), "STAFF", s.id(), "LOGIN_LOCKED", "staff", s.id(), null);
            throw invalidLogin();
        }
        jdbc.sql("UPDATE staff SET failed_attempts = 0, locked_until = NULL WHERE id = ? AND (failed_attempts <> 0 OR locked_until IS NOT NULL)")
                .param(s.id()).update();
        JwtService.Token t = jwt.issueStaff(s.id(), s.orgId());
        return new AuthResult(t.token(), t.expiresAt(), s.id(), s.orgId(), s.role(), s.name());
    }

    private static ApiException invalidLogin() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_LOGIN", "Mobile number or PIN is wrong");
    }

    public AuthResult acceptInvite(String token, String pin) {
        validatePin(pin);
        String tokenHash = Tokens.sha256(token);
        Staff pending = staffRepo.findByInviteTokenHash(tokenHash)
                .orElseThrow(() -> ApiException.badRequest("INVITE_INVALID", "This invite link is not valid"));
        if (pending.getInviteExpiresAt() == null || pending.getInviteExpiresAt().isBefore(Instant.now())) {
            throw ApiException.badRequest("INVITE_EXPIRED", "This invite link has expired. Ask for a new one.");
        }
        String pinHash = hasher.hash(pin);
        return tx.execute(status -> {
            // Single use: only the request that clears the token wins.
            int n = jdbc.sql("UPDATE staff SET pin_hash = ?, invite_token_hash = NULL, invite_expires_at = NULL WHERE id = ? AND invite_token_hash = ?")
                    .params(pinHash, pending.getId(), tokenHash).update();
            if (n == 0) throw ApiException.badRequest("INVITE_INVALID", "This invite link is not valid");
            loader.evict(JwtService.TYPE_STAFF, pending.getId());
            audit.log(pending.getOrgId(), "STAFF", pending.getId(), "INVITE_ACCEPTED", "staff", pending.getId(), null);
            JwtService.Token t = jwt.issueStaff(pending.getId(), pending.getOrgId());
            return new AuthResult(t.token(), t.expiresAt(), pending.getId(), pending.getOrgId(), pending.getRole().name(), pending.getName());
        });
    }

    public AuthResult tenantLogin(String token) {
        if (token == null || token.length() < 20) throw ApiException.badRequest("LINK_INVALID", "This link is not valid");
        record T(long id, long orgId, String name) {}
        T t = jdbc.sql("SELECT id, org_id, name FROM tenants WHERE app_token_hash = ? AND status <> 'LEFT'")
                .param(Tokens.sha256(token))
                .query((rs, i) -> new T(rs.getLong(1), rs.getLong(2), rs.getString(3)))
                .optional()
                .orElseThrow(() -> ApiException.badRequest("LINK_INVALID", "This link is not valid. Ask your PG for a new one."));
        JwtService.Token jt = jwt.issueTenant(t.id(), t.orgId());
        return new AuthResult(jt.token(), jt.expiresAt(), t.id(), t.orgId(), "TENANT", t.name());
    }
}
