package in.truerenewables.pgcontrol.insight;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/insights")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class InsightController {
    private final InsightService service;

    public InsightController(InsightService service) { this.service = service; }

    @GetMapping
    public InsightService.Insights get(@RequestParam(required = false) Long propertyId) { return service.build(propertyId); }

    /** Expected vs collected rent per month, for the trend chart (3 to 12 months). */
    @GetMapping("/series")
    public java.util.List<InsightService.MonthPoint> series(@RequestParam(required = false) Long propertyId, @RequestParam(defaultValue = "6") int months) {
        return service.series(propertyId, Math.max(3, Math.min(months, 12)));
    }
}
