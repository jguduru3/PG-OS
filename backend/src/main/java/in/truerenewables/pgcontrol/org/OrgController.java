package in.truerenewables.pgcontrol.org;

import in.truerenewables.pgcontrol.audit.AuditService;
import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.common.Phones;
import in.truerenewables.pgcontrol.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Settings: language, brand, UPI, WhatsApp number, landlord details, add-ons. */
@RestController
@RequestMapping("/api/settings")
public class OrgController {
    private final OrganizationRepository repo;
    private final FeatureService features;
    private final AuditService audit;

    public OrgController(OrganizationRepository repo, FeatureService features, AuditService audit) {
        this.repo = repo;
        this.features = features;
        this.audit = audit;
    }

    public record SettingsView(Long id, String name, String brandName, String language, String logoUrl, String brandColor,
                               String upiId, String whatsappNumber, String landlordName, String landlordPan,
                               Map<Feature, Boolean> features) {}

    public record SettingsUpdate(@Size(max = 120) String brandName,
                                 @Pattern(regexp = "en|te|hi") String language,
                                 @Size(max = 500) @Pattern(regexp = "^https://.*", message = "Logo must be an https URL") String logoUrl,
                                 @Pattern(regexp = "^#[0-9A-Fa-f]{6}$") String brandColor,
                                 @Pattern(regexp = "^[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}$", message = "Enter a valid UPI ID like name@bank") String upiId,
                                 String whatsappNumber,
                                 @Size(max = 120) String landlordName,
                                 @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$", message = "Enter a valid PAN") String landlordPan) {}

    @GetMapping
    public SettingsView get() {
        long org = CurrentUser.get().orgId();
        return view(repo.findById(org).orElseThrow(() -> ApiException.notFound("Organisation")));
    }

    @PutMapping
    @PreAuthorize("hasRole('OWNER')")
    @Transactional
    public SettingsView update(@Valid @RequestBody SettingsUpdate u) {
        Organization o = repo.findById(CurrentUser.get().orgId()).orElseThrow(() -> ApiException.notFound("Organisation"));
        if (u.brandName() != null) o.setBrandName(u.brandName().trim());
        if (u.language() != null) o.setLanguage(u.language());
        if (u.logoUrl() != null) o.setLogoUrl(u.logoUrl());
        if (u.brandColor() != null) o.setBrandColor(u.brandColor());
        if (u.upiId() != null) o.setUpiId(u.upiId());
        if (u.whatsappNumber() != null) o.setWhatsappNumber(Phones.normalize(u.whatsappNumber()));
        if (u.landlordName() != null) o.setLandlordName(u.landlordName().trim());
        if (u.landlordPan() != null) o.setLandlordPan(u.landlordPan());
        repo.save(o);
        audit.log("SETTINGS_UPDATED", "organization", o.getId(), null);
        return view(o);
    }

    @PutMapping("/features/{feature}")
    @PreAuthorize("hasRole('OWNER')")
    @Transactional
    public Map<Feature, Boolean> toggle(@PathVariable Feature feature, @RequestParam boolean enabled) {
        long org = CurrentUser.get().orgId();
        features.set(org, feature, enabled);
        audit.log("FEATURE_TOGGLED", "organization", org, Map.of("feature", feature, "enabled", enabled));
        return features.all(org);
    }

    private SettingsView view(Organization o) {
        return new SettingsView(o.getId(), o.getName(), o.getBrandName(), o.getLanguage(), o.getLogoUrl(), o.getBrandColor(),
                o.getUpiId(), o.getWhatsappNumber(), o.getLandlordName(), o.getLandlordPan(), features.all(o.getId()));
    }
}
