package in.truerenewables.pgcontrol.security;

import java.util.Set;

/**
 * Who is calling. Staff have a role and a property scope; tenants have role TENANT
 * and exactly one property.
 */
public record AppPrincipal(Long id, Long orgId, Role role, Set<Long> propertyIds, String name) {

    public enum Role { OWNER, MANAGER, CARETAKER, COOK, TENANT }

    public boolean isTenant() { return role == Role.TENANT; }

    public boolean isOwner() { return role == Role.OWNER; }

    /** Owners see every property of the organisation. */
    public boolean seesAllProperties() { return role == Role.OWNER; }

    public String actorType() { return isTenant() ? "TENANT" : "STAFF"; }
}
