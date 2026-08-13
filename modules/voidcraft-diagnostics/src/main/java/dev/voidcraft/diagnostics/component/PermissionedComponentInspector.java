package dev.voidcraft.diagnostics.component;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Permission and rate boundary around {@link ComponentInspector}.
 *
 * <p>Permission is checked before allocating per-principal rate state, so forged ordinary-client
 * identities cannot fill the bounded map or learn whether a component exists from the refusal.
 */
@CalledOn(ThreadRole.GAME)
public final class PermissionedComponentInspector {

    private final ComponentInspector inspector;
    private final InspectionAuthority authority;
    private final int maximumPrincipals;
    private final int requestsPerTick;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();

    public PermissionedComponentInspector(
            ComponentInspector inspector,
            InspectionAuthority authority,
            int maximumPrincipals,
            int requestsPerTick) {
        this.inspector = Objects.requireNonNull(inspector, "inspector");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (maximumPrincipals < 1 || requestsPerTick < 1) {
            throw new IllegalArgumentException("inspection principal and rate limits must be positive");
        }
        this.maximumPrincipals = maximumPrincipals;
        this.requestsPerTick = requestsPerTick;
    }

    public InspectionResponse<ComponentInspector.ComponentInspection> inspect(
            String principal, ComponentKey component, TickStamp tick) {
        InspectionRefusal refusal = admit(principal, tick);
        if (refusal != null) {
            return InspectionResponse.refused(refusal);
        }
        return inspector.inspect(component)
                .map(InspectionResponse::allowed)
                .orElseGet(() -> InspectionResponse.refused(InspectionRefusal.NOT_FOUND));
    }

    public InspectionResponse<ComponentInspector.ShipInspection> inspectShip(
            String principal, ShipKey ship, TickStamp tick) {
        InspectionRefusal refusal = admit(principal, tick);
        if (refusal != null) {
            return InspectionResponse.refused(refusal);
        }
        return InspectionResponse.allowed(inspector.inspectShip(ship));
    }

    public int trackedPrincipals() {
        return windows.size();
    }

    /** Releases rate state when an authenticated operator session closes. */
    public void releasePrincipal(String principal) {
        windows.remove(Objects.requireNonNull(principal, "principal"));
    }

    private InspectionRefusal admit(String principal, TickStamp tick) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(tick, "tick");
        if (!authority.mayInspect(principal)) {
            return InspectionRefusal.UNAUTHORIZED;
        }
        RateWindow existing = windows.get(principal);
        if (existing == null) {
            if (windows.size() >= maximumPrincipals) {
                return InspectionRefusal.TOO_MANY_PRINCIPALS;
            }
            windows.put(principal, new RateWindow(tick.tick(), 1));
            return null;
        }
        if (tick.tick() < existing.tick()) {
            return InspectionRefusal.STALE_TICK;
        }
        if (tick.tick() > existing.tick()) {
            windows.put(principal, new RateWindow(tick.tick(), 1));
            return null;
        }
        if (existing.count() >= requestsPerTick) {
            return InspectionRefusal.RATE_LIMITED;
        }
        windows.put(principal, new RateWindow(existing.tick(), existing.count() + 1));
        return null;
    }

    private record RateWindow(long tick, int count) {
    }
}
