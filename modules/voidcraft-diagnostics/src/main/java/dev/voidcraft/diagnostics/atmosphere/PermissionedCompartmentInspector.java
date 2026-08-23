package dev.voidcraft.diagnostics.atmosphere;

import dev.voidcraft.diagnostics.component.InspectionAuthority;
import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Permission and rate boundary around {@link CompartmentInspector}.
 *
 * <p>Compartment topology is exactly the kind of state an enemy must not be able to ask for: the
 * interior layout of a ship, which rooms are breached, and where the doors are. Permission is
 * checked before any per-principal rate state is allocated, so a forged ordinary-client identity
 * can neither fill the bounded map nor learn from a refusal whether the ship exists. Refusals are
 * state-independent names; none of them discloses topology.
 *
 * <p>An over-sized visualization request is refused as
 * {@link InspectionRefusal#REQUEST_TOO_LARGE} rather than thrown: asking for a mega ship in one
 * call is a caller bug, and a bounded surface answers it with a refusal instead of an exception
 * crossing the tick loop. It is deliberately a different name from a rate refusal, so a caller can
 * tell "ask for less" from "ask less often".
 */
@CalledOn(ThreadRole.GAME)
public final class PermissionedCompartmentInspector {

    private final CompartmentInspector inspector;
    private final InspectionAuthority authority;
    private final int maximumPrincipals;
    private final int requestsPerTick;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();

    /**
     * @param inspector the bounded inspector
     * @param authority the server-owned permission check
     * @param maximumPrincipals distinct principals whose rate state is retained
     * @param requestsPerTick requests one principal may make in one tick
     */
    public PermissionedCompartmentInspector(
            CompartmentInspector inspector,
            InspectionAuthority authority,
            int maximumPrincipals,
            int requestsPerTick) {
        this.inspector = Objects.requireNonNull(inspector, "inspector");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (maximumPrincipals < 1 || requestsPerTick < 1) {
            throw new IllegalArgumentException(
                    "inspection principal and rate limits must be positive");
        }
        this.maximumPrincipals = maximumPrincipals;
        this.requestsPerTick = requestsPerTick;
    }

    /**
     * One ship's compartment diagnostics.
     *
     * @param principal the authenticated operator
     * @param ship the ship
     * @param tick the requesting tick
     * @return the inspection, or a named refusal
     */
    public InspectionResponse<CompartmentInspector.ShipInspection> inspectShip(
            String principal, ShipKey ship, TickStamp tick) {
        InspectionRefusal refusal = admit(principal, tick);
        if (refusal != null) {
            return InspectionResponse.refused(refusal);
        }
        CompartmentInspector.ShipInspection inspection = inspector.inspectShip(ship);
        if (!inspection.tracked()) {
            return InspectionResponse.refused(InspectionRefusal.NOT_FOUND);
        }
        return InspectionResponse.allowed(inspection);
    }

    /**
     * The compartment of every cell in a bounded region.
     *
     * @param principal the authenticated operator
     * @param ship the ship
     * @param region the region, no larger than the inspector's cell limit
     * @param tick the requesting tick
     * @return the cell lines, or a named refusal
     */
    public InspectionResponse<List<CompartmentInspector.CellLine>> visualize(
            String principal, ShipKey ship, BlockRegion region, TickStamp tick) {
        InspectionRefusal refusal = admit(principal, tick);
        if (refusal != null) {
            return InspectionResponse.refused(refusal);
        }
        List<CompartmentInspector.CellLine> lines;
        try {
            lines = inspector.visualize(ship, region);
        } catch (IllegalArgumentException tooLarge) {
            return InspectionResponse.refused(InspectionRefusal.REQUEST_TOO_LARGE);
        }
        if (lines.isEmpty()) {
            return InspectionResponse.refused(InspectionRefusal.NOT_FOUND);
        }
        return InspectionResponse.allowed(lines);
    }

    /** Principals whose rate state is currently retained. */
    public int trackedPrincipals() {
        return windows.size();
    }

    /**
     * Releases rate state when an authenticated operator session closes.
     *
     * @param principal the operator
     */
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
