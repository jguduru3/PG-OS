package in.truerenewables.pgcontrol.staff;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.Phones;
import in.truerenewables.pgcontrol.common.Tokens;
import in.truerenewables.pgcontrol.config.AppProperties;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.org.Organization;
import in.truerenewables.pgcontrol.org.OrganizationRepository;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.AppPrincipal.Role;
import in.truerenewables.pgcontrol.security.CurrentUser;
import in.truerenewables.pgcontrol.security.JwtService;
import in.truerenewables.pgcontrol.security.PrincipalLoader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Invite staff, assign roles and properties, deactivate. */
@RestController
@RequestMapping("/api/staff")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class StaffController {
    private final StaffRepository repo;
    private final OrganizationRepository orgRepo;
    private final AuditService audit;
    private final AppProperties props;
    private final PrincipalLoader loader;

    public StaffController(StaffRepository repo, OrganizationRepository orgRepo, AuditService audit, AppProperties props, PrincipalLoader loader) {
        this.repo = repo;
        this.orgRepo = orgRepo;
        this.audit = audit;
        this.props = props;
        this.loader = loader;
    }

    public record StaffView(Long id, String name, String mobile, Role role, boolean active, boolean pinSet, Set<Long> propertyIds) {
        static StaffView of(Staff s) {
            return new StaffView(s.getId(), s.getName(), s.getMobile(), s.getRole(), s.isActive(), s.getPinHash() != null, s.getPropertyIds());
        }
    }

    public record InviteRequest(@NotBlank @Size(max = 120) String name, @NotBlank String mobile, @NotNull Role role,
                                @NotNull Set<Long> propertyIds) {}

    public record InviteResult(StaffView staff, String inviteLink, Messages.WaMessage whatsapp, Instant expiresAt) {}

    public record UpdateRequest(Role role, Set<Long> propertyIds, Boolean active) {}

    @GetMapping
    public List<StaffView> list() {
        return repo.findByOrgIdOrderByName(CurrentUser.get().orgId()).stream().map(StaffView::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public InviteResult invite(@Valid @RequestBody InviteRequest r) {
        AppPrincipal me = CurrentUser.get();
        checkRoleAssignable(me, r.role());
        checkProperties(me, r.propertyIds());
        String mobile = Phones.normalize(r.mobile());
        if (repo.existsByMobile(mobile)) throw ApiException.conflict("MOBILE_TAKEN", "This mobile number is already registered");

        Staff s = new Staff();
        s.setOrgId(me.orgId());
        s.setName(r.name().trim());
        s.setMobile(mobile);
        s.setRole(r.role());
        s.setPropertyIds(new HashSet<>(r.propertyIds()));
        return issueInvite(s, me);
    }

    @PostMapping("/{id}/reinvite")
    @Transactional
    public InviteResult reinvite(@PathVariable Long id) {
        AppPrincipal me = CurrentUser.get();
        Staff s = repo.findByIdAndOrgId(id, me.orgId()).orElseThrow(() -> ApiException.notFound("Staff"));
        if (s.getPinHash() != null) throw ApiException.conflict("ALREADY_JOINED", "This person has already set a PIN");
        checkRoleAssignable(me, s.getRole());
        return issueInvite(s, me);
    }

    /**
     * Forgotten PIN or lost phone: clears the PIN and sends a new set-PIN link.
     * Existing sessions stop within 30 seconds.
     */
    @PostMapping("/{id}/reset-pin")
    @Transactional
    public InviteResult resetPin(@PathVariable Long id) {
        AppPrincipal me = CurrentUser.get();
        Staff s = repo.findByIdAndOrgId(id, me.orgId()).orElseThrow(() -> ApiException.notFound("Staff"));
        if (s.getId().equals(me.id())) throw ApiException.badRequest("SELF_EDIT", "Ask another owner or support to reset your own PIN");
        checkRoleAssignable(me, s.getRole());
        s.setPinHash(null);
        s.setFailedAttempts(0);
        s.setLockedUntil(null);
        loader.evict(JwtService.TYPE_STAFF, s.getId());
        audit.log("STAFF_PIN_RESET", "staff", s.getId(), null);
        return issueInvite(s, me);
    }

    private InviteResult issueInvite(Staff s, AppPrincipal me) {
        String token = Tokens.newToken();
        s.setInviteTokenHash(Tokens.sha256(token));
        s.setInviteExpiresAt(Instant.now().plus(Duration.ofDays(7)));
        s = repo.save(s);
        Organization org = orgRepo.findById(me.orgId()).orElseThrow();
        String link = props.publicBaseUrl() + "/join?token=" + token;
        String text = Messages.render(Lang.of(org.getLanguage()), Messages.Key.STAFF_INVITE,
                Map.of("name", s.getName(), "pg", org.getBrandName(), "link", link));
        audit.log("STAFF_INVITED", "staff", s.getId(), Map.of("role", s.getRole(), "properties", s.getPropertyIds()));
        return new InviteResult(StaffView.of(s), link, Messages.WaMessage.of(s.getMobile(), text), s.getInviteExpiresAt());
    }

    @PatchMapping("/{id}")
    @Transactional
    public StaffView update(@PathVariable Long id, @RequestBody UpdateRequest r) {
        AppPrincipal me = CurrentUser.get();
        Staff s = repo.findByIdAndOrgId(id, me.orgId()).orElseThrow(() -> ApiException.notFound("Staff"));
        if (s.getId().equals(me.id())) throw ApiException.badRequest("SELF_EDIT", "You cannot change your own access");
        checkRoleAssignable(me, s.getRole());
        if (r.role() != null) {
            checkRoleAssignable(me, r.role());
            s.setRole(r.role());
        }
        if (r.propertyIds() != null) {
            checkProperties(me, r.propertyIds());
            s.setPropertyIds(new HashSet<>(r.propertyIds()));
        }
        if (r.active() != null) s.setActive(r.active());
        repo.save(s);
        loader.evict(JwtService.TYPE_STAFF, s.getId());
        audit.log("STAFF_UPDATED", "staff", s.getId(), Map.of("role", s.getRole(), "active", s.isActive()));
        return StaffView.of(s);
    }

    /** Owners manage everyone; managers can only manage caretakers and cooks. */
    private static void checkRoleAssignable(AppPrincipal me, Role target) {
        if (target == Role.TENANT) throw ApiException.badRequest("BAD_ROLE", "Not a staff role");
        if (target == Role.OWNER && !me.isOwner()) throw ApiException.forbidden("Only the owner can do this");
        if (target == Role.MANAGER && !me.isOwner()) throw ApiException.forbidden("Only the owner can manage managers");
    }

    private static void checkProperties(AppPrincipal me, Set<Long> ids) {
        if (ids.isEmpty()) throw ApiException.badRequest("NO_PROPERTY", "Pick at least one property");
        for (Long pid : ids) {
            if (!me.propertyIds().contains(pid)) throw ApiException.notFound("Property");
        }
    }
}
