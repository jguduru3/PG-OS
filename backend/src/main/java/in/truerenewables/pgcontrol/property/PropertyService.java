package in.truerenewables.pgcontrol.property;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.org.FeatureService;
import in.truerenewables.pgcontrol.property.PropertyRepositories.BedRepository;
import in.truerenewables.pgcontrol.property.PropertyRepositories.PropertyRepository;
import in.truerenewables.pgcontrol.property.PropertyRepositories.RoomRepository;
import in.truerenewables.pgcontrol.security.AccessGuard;
import in.truerenewables.pgcontrol.security.AppPrincipal;
import in.truerenewables.pgcontrol.security.CurrentUser;
import in.truerenewables.pgcontrol.security.JwtService;
import in.truerenewables.pgcontrol.security.PrincipalLoader;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
public class PropertyService {
    private final PropertyRepository properties;
    private final RoomRepository rooms;
    private final BedRepository beds;
    private final AccessGuard guard;
    private final FeatureService features;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final PrincipalLoader loader;
    private final in.truerenewables.pgcontrol.config.Clock clock;

    public PropertyService(PropertyRepository properties, RoomRepository rooms, BedRepository beds, AccessGuard guard,
                           FeatureService features, AuditService audit, JdbcClient jdbc, PrincipalLoader loader,
                           in.truerenewables.pgcontrol.config.Clock clock) {
        this.properties = properties;
        this.rooms = rooms;
        this.beds = beds;
        this.guard = guard;
        this.features = features;
        this.audit = audit;
        this.jdbc = jdbc;
        this.loader = loader;
        this.clock = clock;
    }

    public record PropertyView(Long id, String name, String address, String upiId, String gstNumber) {
        static PropertyView of(Property p) { return new PropertyView(p.getId(), p.getName(), p.getAddress(), p.getUpiId(), p.getGstNumber()); }
    }

    public record BedInput(String label, BigDecimal monthlyRent) {}

    @Transactional(readOnly = true)
    public List<PropertyView> list() {
        AppPrincipal p = CurrentUser.get();
        return properties.findByOrgIdAndActiveTrueOrderByName(p.orgId()).stream()
                .filter(x -> p.propertyIds().contains(x.getId()))
                .map(PropertyView::of).toList();
    }

    @Transactional
    public PropertyView create(String name, String address, String upiId, String gstNumber) {
        AppPrincipal me = CurrentUser.get();
        if (properties.countByOrgIdAndActiveTrue(me.orgId()) >= 1 && !features.isEnabled(me.orgId(), Feature.MULTI_PROPERTY)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FEATURE_DISABLED", "Switch on the multiple properties add-on to add another PG");
        }
        if (gstNumber != null && !features.isEnabled(me.orgId(), Feature.GST_INVOICING)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FEATURE_DISABLED", "Switch on GST invoicing to save a GST number");
        }
        Property p = new Property();
        p.setOrgId(me.orgId());
        p.setName(name.trim());
        p.setAddress(address);
        p.setUpiId(upiId);
        p.setGstNumber(gstNumber);
        p = properties.save(p);
        loader.evict(JwtService.TYPE_STAFF, me.id());
        audit.log("PROPERTY_CREATED", "property", p.getId(), Map.of("name", p.getName()));
        return PropertyView.of(p);
    }

    @Transactional
    public PropertyView update(Long id, String name, String address, String upiId) {
        guard.requireProperty(id);
        Property p = properties.findById(id).orElseThrow(() -> ApiException.notFound("Property"));
        if (name != null) p.setName(name.trim());
        if (address != null) p.setAddress(address);
        if (upiId != null) p.setUpiId(upiId);
        audit.log("PROPERTY_UPDATED", "property", id, null);
        return PropertyView.of(properties.save(p));
    }

    @Transactional
    public Map<String, Object> addRoom(Long propertyId, String name, String floor, List<BedInput> bedInputs) {
        guard.requireProperty(propertyId);
        String roomName = name.trim();
        if (rooms.existsByPropertyIdAndName(propertyId, roomName)) throw ApiException.conflict("ROOM_EXISTS", "Room " + roomName + " already exists");
        Room r = new Room();
        r.setPropertyId(propertyId);
        r.setName(roomName);
        r.setFloor(floor);
        r = rooms.save(r);
        List<Long> bedIds = new ArrayList<>();
        Set<String> labels = new HashSet<>();
        for (BedInput b : bedInputs == null ? List.<BedInput>of() : bedInputs) {
            if (!labels.add(b.label().trim())) throw ApiException.badRequest("DUPLICATE_BED", "Bed " + b.label() + " is listed twice");
            bedIds.add(createBed(r, b).getId());
        }
        audit.log("ROOM_CREATED", "room", r.getId(), Map.of("name", roomName, "beds", bedIds.size()));
        return Map.of("roomId", r.getId(), "bedIds", bedIds);
    }

    @Transactional
    public Long addBed(Long roomId, BedInput input) {
        Room r = rooms.findById(roomId).orElseThrow(() -> ApiException.notFound("Room"));
        guard.requireProperty(r.getPropertyId());
        if (beds.existsByRoomIdAndLabel(roomId, input.label().trim())) throw ApiException.conflict("BED_EXISTS", "Bed already exists");
        Bed b = createBed(r, input);
        audit.log("BED_CREATED", "bed", b.getId(), null);
        return b.getId();
    }

    @Transactional
    public void updateBed(Long bedId, BigDecimal rent, Boolean active) {
        Bed b = beds.findById(bedId).orElseThrow(() -> ApiException.notFound("Bed"));
        guard.requireProperty(b.getPropertyId());
        if (rent != null) {
            if (rent.signum() < 0) throw ApiException.badRequest("BAD_RENT", "Rent cannot be negative");
            b.setMonthlyRent(rent);
        }
        if (active != null) {
            if (!active) {
                Integer live = jdbc.sql("SELECT count(*) FROM tenants WHERE bed_id = ? AND status IN ('ACTIVE','NOTICE')")
                        .param(bedId).query(Integer.class).single();
                if (live > 0) throw ApiException.conflict("BED_OCCUPIED", "Move the tenant out before removing this bed");
            }
            b.setActive(active);
        }
        beds.save(b);
        audit.log("BED_UPDATED", "bed", bedId, Map.of("rent", String.valueOf(b.getMonthlyRent()), "active", b.isActive()));
    }

    private Bed createBed(Room r, BedInput input) {
        if (input.label() == null || input.label().isBlank()) throw ApiException.badRequest("BAD_BED", "Bed label is required");
        if (input.monthlyRent() == null || input.monthlyRent().signum() < 0) throw ApiException.badRequest("BAD_RENT", "Enter the bed's monthly rent");
        Bed b = new Bed();
        b.setRoomId(r.getId());
        b.setPropertyId(r.getPropertyId());
        b.setLabel(input.label().trim());
        b.setMonthlyRent(input.monthlyRent());
        return beds.save(b);
    }

    // ---------- Bed board ----------

    public enum BedStatus { EMPTY, OCCUPIED, NOTICE }

    public record BedTile(Long bedId, String label, BigDecimal monthlyRent, BedStatus status, Long tenantId,
                          String tenantName, boolean rentUnpaid, LocalDate moveOutDate) {}

    public record RoomBoard(Long roomId, String room, String floor, List<BedTile> beds) {}

    public record Board(Long propertyId, int total, int occupied, int onNotice, int empty, List<RoomBoard> rooms) {}

    /** Colour-coded board: one query for all rooms, beds, tenants and this month's dues. */
    @Transactional(readOnly = true)
    public Board board(Long propertyId) {
        guard.requireProperty(propertyId);
        LocalDate period = clock.today().withDayOfMonth(1);
        Map<Long, RoomBoard> byRoom = new LinkedHashMap<>();
        int[] counts = new int[3];
        jdbc.sql("""
                SELECT r.id AS room_id, r.name AS room, r.floor, b.id AS bed_id, b.label, b.monthly_rent,
                       t.id AS tenant_id, t.name AS tenant_name, t.status, t.move_out_date,
                       (i.id IS NOT NULL AND i.status <> 'PAID') AS unpaid
                FROM rooms r
                JOIN beds b ON b.room_id = r.id AND b.active
                LEFT JOIN tenants t ON t.bed_id = b.id AND t.status IN ('ACTIVE','NOTICE')
                LEFT JOIN invoices i ON i.tenant_id = t.id AND i.period = ?
                WHERE r.property_id = ?
                ORDER BY r.name, b.label""")
                .params(period, propertyId)
                .query(rs -> {
                    long roomId = rs.getLong("room_id");
                    RoomBoard rb = byRoom.computeIfAbsent(roomId, k -> {
                        try { return new RoomBoard(roomId, rs.getString("room"), rs.getString("floor"), new ArrayList<>()); }
                        catch (java.sql.SQLException e) { throw new IllegalStateException(e); }
                    });
                    String st = rs.getString("status");
                    BedStatus status = st == null ? BedStatus.EMPTY : "NOTICE".equals(st) ? BedStatus.NOTICE : BedStatus.OCCUPIED;
                    counts[status.ordinal()]++;
                    java.sql.Date mo = rs.getDate("move_out_date");
                    rb.beds().add(new BedTile(rs.getLong("bed_id"), rs.getString("label"), rs.getBigDecimal("monthly_rent"), status,
                            (Long) rs.getObject("tenant_id"), rs.getString("tenant_name"), rs.getBoolean("unpaid"),
                            mo == null ? null : mo.toLocalDate()));
                });
        int total = counts[0] + counts[1] + counts[2];
        return new Board(propertyId, total, counts[1], counts[2], counts[0], List.copyOf(byRoom.values()));
    }

    public record EmptyBed(Long bedId, Long propertyId, String property, String room, String label, BigDecimal monthlyRent) {}

    @Transactional(readOnly = true)
    public List<EmptyBed> emptyBeds(Long propertyId) {
        List<Long> scope = guard.scope(propertyId);
        return jdbc.sql("""
                SELECT b.id, p.id AS pid, p.name AS property, r.name AS room, b.label, b.monthly_rent
                FROM beds b JOIN rooms r ON r.id = b.room_id JOIN properties p ON p.id = b.property_id
                WHERE b.property_id IN (:scope) AND b.active
                  AND NOT EXISTS (SELECT 1 FROM tenants t WHERE t.bed_id = b.id AND t.status IN ('ACTIVE','NOTICE'))
                ORDER BY p.name, r.name, b.label LIMIT 500""")
                .param("scope", scope)
                .query((rs, i) -> new EmptyBed(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6)))
                .list();
    }
}
