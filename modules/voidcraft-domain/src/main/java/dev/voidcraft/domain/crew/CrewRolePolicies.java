package dev.voidcraft.domain.crew;

import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Which policy plans each role's work (ADR-0112 D6).
 *
 * <p>{@link #standard()} gives every built-in console role its baseline: Damage Control its repair hand, and
 * Captain, Helm, Tactical, Engineering and Science the order-carrying hand, as does a single-seat ship's Conn
 * (ADR-0130), so a crew member can be ordered to her one seat. A role behaviour (Issue #45) or an
 * enemy command (Issue #46) {@link #with replaces} one; nothing else about the framework changes.
 */
public final class CrewRolePolicies {

    private final Map<StationRole, CrewRolePolicy> policies;

    private CrewRolePolicies(Map<StationRole, CrewRolePolicy> policies) {
        this.policies = Map.copyOf(policies);
    }

    /** @return the shipped baseline for every built-in console role */
    public static CrewRolePolicies standard() {
        Map<StationRole, CrewRolePolicy> policies = new LinkedHashMap<>();
        for (StationRole role : new StationRole[] {
            StationRoles.CAPTAIN, StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
            StationRoles.SCIENCE, StationRoles.CONN}) {
            policies.put(role, new StationOrderPolicy(role));
        }
        policies.put(StationRoles.DAMAGE_CONTROL, new DamageControlPolicy());
        return new CrewRolePolicies(policies);
    }

    /**
     * @param policy a policy to install for its role
     * @return a registry with it in place of whatever planned that role
     */
    public CrewRolePolicies with(CrewRolePolicy policy) {
        Objects.requireNonNull(policy, "policy");
        Map<StationRole, CrewRolePolicy> next = new LinkedHashMap<>(policies);
        next.put(policy.role(), policy);
        return new CrewRolePolicies(next);
    }

    /**
     * @param role a role
     * @return its policy, empty when no policy plans it
     */
    public Optional<CrewRolePolicy> of(StationRole role) {
        return Optional.ofNullable(policies.get(Objects.requireNonNull(role, "role")));
    }
}
