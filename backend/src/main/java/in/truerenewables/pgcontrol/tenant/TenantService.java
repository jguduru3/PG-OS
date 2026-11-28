package in.truerenewables.pgcontrol.tenant;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.*;
import in.truerenewables.pgcontrol.config.AppProperties;
import in.truerenewables.pgcontrol.config.Clock;
import in.truerenewables.pgcontrol.messaging.Messages;
import in.truerenewables.pgcontrol.org.Organization;
import in.truerenewables.pgcontrol.org.OrganizationRepository;
import in.truerenewables.pgcontrol.property.Bed;
import in.truerenewables.pgcontrol.property.PropertyRepositories.BedRepository;
import in.truerenewables.pgcontrol.rent.InvoiceService;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import in.truerenewables.pgcontrol.security.JwtService;
import in.truerenewables.pgcontrol.security.PrincipalLoader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

@Service
public class TenantService {
    private final TenantRepository repo;
    private final BedRepository beds;
    private final OrganizationRepository orgs;
    private final InvoiceService invoices;
    private final AccessGuard guard;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final AppProperties props;
    private final PrincipalLoader loader;

    public TenantService(TenantRepository repo, BedRepository beds, OrganizationRepository orgs, InvoiceService invoices,
                         AccessGuard guard, AuditService audit, JdbcClient jdbc, Clock clock, AppProperties props, PrincipalLoader loader) {
        this.repo = repo;
        this.beds = beds;
        this.orgs = orgs;
        this.invoices = invoices;
        this.guard = guard;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
        this.props = props;
        this.loader = loader;
    }

    public record NewTenant(Long bedId, String name, String phone, String language, LocalDate dateOfBirth,
                            LocalDate moveInDate, BigDecimal monthlyRent, BigDecimal depositAmount, Boolean mealsEnabled) {}

    public record TenantView(Long id, Long propertyId, Long bedId, String room, String bed, String name, String phone,
                             String language, LocalDate dateOfBirth, LocalDate moveInDate, LocalDate noticeDate,
                             LocalDate moveOutDate, Tenant.Status status, BigDecimal monthlyRent, BigDecimal depositAmount,
                             boolean depositRefunded, boolean mealsEnabled, boolean idVerified, String rentStatus,
                             BigDecimal currentDue, Long currentInvoiceId) {}

    /** Fill a bed: creates the tenant and the first month's invoice, prorated for the days left. */
    @Transactional
    public TenantView create(NewTenant n) {
        AppPrincipal me = CurrentUser.get();
        Bed bed = beds.lockById(n.bedId()).orElseThrow(() -> ApiException.notFound("Bed"));
        guard.requireProperty(bed.getPropertyId());
        if (!bed.isActive()) throw ApiException.badRequest("BED_INACTIVE", "This bed is switched off");
        LocalDate moveIn = n.moveInDate() == null ? clock.today() : n.moveInDate();
        if (moveIn.isAfter(clock.today().plusDays(60))) throw ApiException.badRequest("BAD_DATE", "Move-in date is too far ahead");
        if (n.dateOfBirth() != null && n.dateOfBirth().isAfter(clock.today().minusYears(15))) {
            throw ApiException.badRequest("BAD_DOB", "Date of birth looks wrong");
        }
        BigDecimal rent = n.monthlyRent() != null ? n.monthlyRent() : bed.getMonthlyRent();
        if (rent.signum() < 0) throw ApiException.badRequest("BAD_RENT", "Rent cannot be negative");

        Tenant t = new Tenant();
        t.setOrgId(me.orgId());
        t.setPropertyId(bed.getPropertyId());
        t.setBedId(bed.getId());
        t.setName(n.name().trim());
        t.setPhone(Phones.normalize(n.phone()));
        t.setLanguage(n.language() == null ? "en" : n.language());
        t.setDateOfBirth(n.dateOfBirth());
        t.setMoveInDate(moveIn);
        t.setMonthlyRent(rent);
        t.setDepositAmount(n.depositAmount() == null ? BigDecimal.ZERO : n.depositAmount());
        t.setMealsEnabled(n.mealsEnabled() == null || n.mealsEnabled());
        t = repo.saveAndFlush(t); // flush now so the one-tenant-per-bed index is checked here

        BigDecimal first = Money.prorate(rent, moveIn);
        invoices.createForTenant(t, YearMonth.from(moveIn).atDay(1), first, moveIn);
        audit.log("TENANT_ADDED", "tenant", t.getId(), Map.of("bed", bed.getId(), "rent", rent, "firstInvoice", first));
        return get(t.getId());
    }

    @Transactional(readOnly = true)
    public TenantView get(Long id) {
        AppPrincipal me = CurrentUser.get();
        LocalDate period = clock.today().withDayOfMonth(1);
        TenantView v = jdbc.sql("""
                SELECT t.*, r.name AS room_name, b.label AS bed_label,
                       i.status AS inv_status, i.id AS inv_id, (i.amount - i.paid_amount) AS due
                FROM tenants t
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                LEFT JOIN invoices i ON i.tenant_id = t.id AND i.period = ?
                WHERE t.id = ? AND t.org_id = ?""")
                .params(period, id, me.orgId())
                .query(TenantService::mapView).optional()
                .orElseThrow(() -> ApiException.notFound("Tenant"));
        guard.requireProperty(v.propertyId());
        return v;
    }

    static TenantView mapView(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new TenantView(rs.getLong("id"), rs.getLong("property_id"), (Long) rs.getObject("bed_id"),
                rs.getString("room_name"), rs.getString("bed_label"), rs.getString("name"), rs.getString("phone"),
                rs.getString("language"), toLocal(rs.getDate("date_of_birth")), toLocal(rs.getDate("move_in_date")),
                toLocal(rs.getDate("notice_date")), toLocal(rs.getDate("move_out_date")),
                Tenant.Status.valueOf(rs.getString("status")), rs.getBigDecimal("monthly_rent"),
                rs.getBigDecimal("deposit_amount"), rs.getBoolean("deposit_refunded"), rs.getBoolean("meals_enabled"),
                rs.getBoolean("id_verified"), rs.getString("inv_status") == null ? "NO_INVOICE" : rs.getString("inv_status"),
                rs.getBigDecimal("due"), (Long) rs.getObject("inv_id"));
    }

    private static LocalDate toLocal(java.sql.Date d) { return d == null ? null : d.toLocalDate(); }

    public enum Filter { ALL, ACTIVE, NOTICE, LEFT, ID_PENDING, UNPAID }

    @Transactional(readOnly = true)
    public PageResult<TenantView> list(Long propertyId, Filter filter, int page, int size) {
        List<Long> scope = guard.scope(propertyId);
        int s = PageResult.clampSize(size);
        String where = switch (filter == null ? Filter.ALL : filter) {
            case ALL -> "t.status <> 'LEFT'";
            case ACTIVE -> "t.status = 'ACTIVE'";
            case NOTICE -> "t.status = 'NOTICE'";
            case LEFT -> "t.status = 'LEFT'";
            case ID_PENDING -> "t.status <> 'LEFT' AND NOT t.id_verified";
            case UNPAID -> "t.status <> 'LEFT' AND i.status IS NOT NULL AND i.status <> 'PAID'";
        };
        Map<String, Object> params = new HashMap<>();
        params.put("scope", scope);
        params.put("period", clock.today().withDayOfMonth(1));
        params.put("limit", s);
        params.put("offset", (long) Math.max(page, 0) * s);
        String from = """
                FROM tenants t
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                LEFT JOIN invoices i ON i.tenant_id = t.id AND i.period = :period
                WHERE t.property_id IN (:scope) AND\s""" + where;
        List<TenantView> items = jdbc.sql("SELECT t.*, r.name AS room_name, b.label AS bed_label, i.status AS inv_status, i.id AS inv_id, (i.amount - i.paid_amount) AS due "
                        + from + " ORDER BY t.name, t.id LIMIT :limit OFFSET :offset")
                .params(params).query(TenantService::mapView).list();
        long total = jdbc.sql("SELECT count(*) " + from).params(params).query(Long.class).single();
        return new PageResult<>(items, page, s, total);
    }

    /** Search by name (fuzzy), phone or room number across the visible properties. */
    @Transactional(readOnly = true)
    public List<TenantView> search(String q, Long propertyId) {
        String term = q == null ? "" : q.trim();
        if (term.length() < 2) return List.of();
        if (term.length() > 50) term = term.substring(0, 50);
        List<Long> scope = guard.scope(propertyId);
        String digits = term.replaceAll("[^0-9]", "");
        Map<String, Object> params = new HashMap<>();
        params.put("scope", scope);
        params.put("period", clock.today().withDayOfMonth(1));
        params.put("like", "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        params.put("room", term);
        params.put("phone", digits.length() >= 4 ? "%" + digits + "%" : "__no_match__");
        return jdbc.sql("""
                SELECT t.*, r.name AS room_name, b.label AS bed_label, i.status AS inv_status, i.id AS inv_id, (i.amount - i.paid_amount) AS due
                FROM tenants t
                LEFT JOIN beds b ON b.id = t.bed_id LEFT JOIN rooms r ON r.id = b.room_id
                LEFT JOIN invoices i ON i.tenant_id = t.id AND i.period = :period
                WHERE t.property_id IN (:scope) AND t.status <> 'LEFT'
                  AND (t.name ILIKE :like OR t.phone LIKE :phone OR r.name = :room)
                ORDER BY t.name LIMIT 25""")
                .params(params).query(TenantService::mapView).list();
    }

    public record TenantUpdate(String name, String phone, String language, LocalDate dateOfBirth, BigDecimal monthlyRent,
                               BigDecimal depositAmount, Boolean mealsEnabled) {}

    @Transactional
    public TenantView update(Long id, TenantUpdate u) {
        Tenant t = load(id);
        if (u.name() != null) t.setName(u.name().trim());
        if (u.phone() != null) t.setPhone(Phones.normalize(u.phone()));
        if (u.language() != null) t.setLanguage(Lang.of(u.language()).name());
        if (u.dateOfBirth() != null) t.setDateOfBirth(u.dateOfBirth());
        if (u.monthlyRent() != null) {
            if (u.monthlyRent().signum() < 0) throw ApiException.badRequest("BAD_RENT", "Rent cannot be negative");
            t.setMonthlyRent(u.monthlyRent());
        }
        if (u.depositAmount() != null) t.setDepositAmount(u.depositAmount());
        if (u.mealsEnabled() != null) t.setMealsEnabled(u.mealsEnabled());
        repo.saveAndFlush(t); // flush so the JDBC read in get() sees the change
        audit.log("TENANT_UPDATED", "tenant", id, null);
        return get(id);
    }

    @Transactional
    public TenantView giveNotice(Long id, LocalDate moveOutDate) {
        Tenant t = load(id);
        if (t.getStatus() != Tenant.Status.ACTIVE) throw ApiException.conflict("BAD_STATE", "Tenant is not active");
        LocalDate today = clock.today();
        if (moveOutDate == null || moveOutDate.isBefore(today)) throw ApiException.badRequest("BAD_DATE", "Pick a move-out date from today onwards");
        t.setStatus(Tenant.Status.NOTICE);
        t.setNoticeDate(today);
        t.setMoveOutDate(moveOutDate);
        repo.saveAndFlush(t); // flush so the JDBC read in get() sees the change
        audit.log("TENANT_NOTICE", "tenant", id, Map.of("moveOut", moveOutDate.toString()));
        return get(id);
    }

    @Transactional
    public TenantView moveOut(Long id, LocalDate date, boolean depositRefunded) {
        Tenant t = load(id);
        if (t.getStatus() == Tenant.Status.LEFT) throw ApiException.conflict("BAD_STATE", "Tenant has already moved out");
        t.setStatus(Tenant.Status.LEFT);
        t.setMoveOutDate(date == null ? clock.today() : date);
        t.setDepositRefunded(depositRefunded);
        t.setAppTokenHash(null);
        repo.saveAndFlush(t); // flush so the JDBC read in get() sees the change
        loader.evict(JwtService.TYPE_TENANT, id);
        audit.log("TENANT_MOVED_OUT", "tenant", id, Map.of("date", t.getMoveOutDate().toString(), "depositRefunded", depositRefunded));
        return get(id);
    }

    public record AppLink(String link, Messages.WaMessage whatsapp) {}

    /** Creates (or rotates) the tenant's no-password app link and a WhatsApp message carrying it. */
    @Transactional
    public AppLink appLink(Long id) {
        Tenant t = load(id);
        if (t.getStatus() == Tenant.Status.LEFT) throw ApiException.conflict("BAD_STATE", "Tenant has moved out");
        String token = Tokens.newToken();
        t.setAppTokenHash(Tokens.sha256(token));
        repo.saveAndFlush(t); // flush so the JDBC read in get() sees the change
        Organization org = orgs.findById(t.getOrgId()).orElseThrow();
        String link = props.publicBaseUrl() + "/t/" + token;
        String text = Messages.render(Lang.of(t.getLanguage()), Messages.Key.TENANT_APP_LINK,
                Map.of("name", t.getName(), "pg", org.getBrandName(), "link", link));
        audit.log("TENANT_APP_LINK", "tenant", id, null);
        return new AppLink(link, Messages.WaMessage.of(t.getPhone(), text));
    }

    public Tenant load(Long id) {
        Tenant t = repo.findByIdAndOrgId(id, CurrentUser.get().orgId()).orElseThrow(() -> ApiException.notFound("Tenant"));
        guard.requireProperty(t.getPropertyId());
        return t;
    }
}
