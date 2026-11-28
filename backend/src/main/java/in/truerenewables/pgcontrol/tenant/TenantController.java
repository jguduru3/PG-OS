package in.truerenewables.pgcontrol.tenant;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/tenants")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class TenantController {
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private final TenantService service;
    private final TenantExcelService excel;

    public TenantController(TenantService service, TenantExcelService excel) {
        this.service = service;
        this.excel = excel;
    }

    public record CreateRequest(@NotNull Long bedId, @NotBlank @Size(max = 120) String name, @NotBlank String phone,
                                @Pattern(regexp = "en|te|hi") String language, LocalDate dateOfBirth, LocalDate moveInDate,
                                BigDecimal monthlyRent, BigDecimal depositAmount, Boolean mealsEnabled) {}
    public record NoticeRequest(@NotNull LocalDate moveOutDate) {}
    public record MoveOutRequest(LocalDate date, boolean depositRefunded) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TenantService.TenantView create(@Valid @RequestBody CreateRequest r) {
        return service.create(new TenantService.NewTenant(r.bedId(), r.name(), r.phone(), r.language(), r.dateOfBirth(),
                r.moveInDate(), r.monthlyRent(), r.depositAmount(), r.mealsEnabled()));
    }

    @GetMapping
    public in.truerenewables.pgcontrol.common.PageResult<TenantService.TenantView> list(
            @RequestParam(required = false) Long propertyId,
            @RequestParam(defaultValue = "ALL") TenantService.Filter filter,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.list(propertyId, filter, page, size);
    }

    @GetMapping("/search")
    public List<TenantService.TenantView> search(@RequestParam String q, @RequestParam(required = false) Long propertyId) {
        return service.search(q, propertyId);
    }

    @GetMapping("/{id}")
    public TenantService.TenantView get(@PathVariable Long id) { return service.get(id); }

    @PatchMapping("/{id}")
    public TenantService.TenantView update(@PathVariable Long id, @RequestBody TenantService.TenantUpdate u) { return service.update(id, u); }

    @PostMapping("/{id}/notice")
    public TenantService.TenantView notice(@PathVariable Long id, @Valid @RequestBody NoticeRequest r) { return service.giveNotice(id, r.moveOutDate()); }

    @PostMapping("/{id}/move-out")
    public TenantService.TenantView moveOut(@PathVariable Long id, @RequestBody MoveOutRequest r) {
        return service.moveOut(id, r.date(), r.depositRefunded());
    }

    @PostMapping("/{id}/app-link")
    public TenantService.AppLink appLink(@PathVariable Long id) { return service.appLink(id); }

    @PostMapping(value = "/import", consumes = "multipart/form-data")
    public TenantExcelService.ImportResult importSheet(@RequestParam Long propertyId, @RequestParam("file") MultipartFile file,
                                                      @RequestParam(defaultValue = "false") boolean commit) {
        return excel.importSheet(propertyId, file, commit);
    }

    @GetMapping("/export")
    public void export(@RequestParam(required = false) Long propertyId, HttpServletResponse res) throws IOException {
        res.setContentType(XLSX);
        res.setHeader("Content-Disposition", "attachment; filename=\"tenants.xlsx\"");
        excel.export(propertyId, res.getOutputStream());
    }

    @GetMapping("/import-template")
    public void template(HttpServletResponse res) throws IOException {
        res.setContentType(XLSX);
        res.setHeader("Content-Disposition", "attachment; filename=\"tenant-import-template.xlsx\"");
        excel.template(res.getOutputStream());
    }
}
