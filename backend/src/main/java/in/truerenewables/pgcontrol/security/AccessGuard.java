package in.truerenewables.pgcontrol.security;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.org.Feature;
import in.truerenewables.pgcontrol.org.FeatureService;
import org.springframework.stereotype.Component;

import java.util.List;

/** Property-scope and add-on checks used by every service. */
@Component
public class AccessGuard {
    private final FeatureService features;

    public AccessGuard(FeatureService features) { this.features = features; }

    public AppPrincipal requireProperty(Long propertyId) {
        AppPrincipal p = CurrentUser.get();
        if (propertyId == null || !p.propertyIds().contains(propertyId)) {
            // Same response for "not yours" and "does not exist" to avoid leaking ids.
            throw ApiException.notFound("Property");
        }
        return p;
    }

    /**
     * Properties the current screen covers: one PG when the switcher picks one,
     * otherwise every PG the user can see.
     */
    public List<Long> scope(Long propertyId) {
        AppPrincipal p = CurrentUser.get();
        if (propertyId != null) {
            requireProperty(propertyId);
            return List.of(propertyId);
        }
        if (p.propertyIds().isEmpty()) return List.of(-1L); // matches nothing, keeps SQL valid
        return List.copyOf(p.propertyIds());
    }

    public void requireFeature(Feature f) { features.require(CurrentUser.get().orgId(), f); }
}
