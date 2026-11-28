package in.truerenewables.pgcontrol.property;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class PropertyController {
    private final PropertyService service;

    public PropertyController(PropertyService service) { this.service = service; }

    public record PropertyRequest(@NotBlank @Size(max = 120) String name, @Size(max = 500) String address,
                                  @Size(max = 100) String upiId, @Size(max = 15) String gstNumber) {}
    public record RoomRequest(@NotBlank @Size(max = 30) String name, @Size(max = 10) String floor,
                              @Size(max = 20) List<@Valid BedRequest> beds) {}
    public record BedRequest(@NotBlank @Size(max = 10) String label, @NotNull BigDecimal monthlyRent) {}
    public record BedUpdate(BigDecimal monthlyRent, Boolean active) {}

    @GetMapping("/properties")
    public List<PropertyService.PropertyView> list() { return service.list(); }

    @PostMapping("/properties")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OWNER')")
    public PropertyService.PropertyView create(@Valid @RequestBody PropertyRequest r) {
        return service.create(r.name(), r.address(), r.upiId(), r.gstNumber());
    }

    @PutMapping("/properties/{id}")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public PropertyService.PropertyView update(@PathVariable Long id, @Valid @RequestBody PropertyRequest r) {
        return service.update(id, r.name(), r.address(), r.upiId());
    }

    @PostMapping("/properties/{id}/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public Map<String, Object> addRoom(@PathVariable Long id, @Valid @RequestBody RoomRequest r) {
        List<PropertyService.BedInput> beds = r.beds() == null ? List.of()
                : r.beds().stream().map(b -> new PropertyService.BedInput(b.label(), b.monthlyRent())).toList();
        return service.addRoom(id, r.name(), r.floor(), beds);
    }

    @PostMapping("/rooms/{roomId}/beds")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public Map<String, Long> addBed(@PathVariable Long roomId, @Valid @RequestBody BedRequest r) {
        return Map.of("bedId", service.addBed(roomId, new PropertyService.BedInput(r.label(), r.monthlyRent())));
    }

    @PatchMapping("/beds/{bedId}")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public void updateBed(@PathVariable Long bedId, @RequestBody BedUpdate r) { service.updateBed(bedId, r.monthlyRent(), r.active()); }

    @GetMapping("/properties/{id}/beds")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
    public PropertyService.Board board(@PathVariable Long id) { return service.board(id); }

    @GetMapping("/beds/empty")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
    public List<PropertyService.EmptyBed> empty(@RequestParam(required = false) Long propertyId) { return service.emptyBeds(propertyId); }
}
