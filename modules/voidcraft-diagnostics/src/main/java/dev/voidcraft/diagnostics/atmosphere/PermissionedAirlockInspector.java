package dev.voidcraft.diagnostics.atmosphere;

import dev.voidcraft.diagnostics.component.InspectionAuthority;
import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Permission and rate boundary preventing airlock diagnostics from becoming an enemy oracle.
 *
 * <p>The same boundary {@link PermissionedCompartmentInspector} and
 * {@link PermissionedDecompressionInspector} draw, and for the same reason: an airlock view names
 * compartment ids, aperture ids and per-room pressures, and interior layout is exactly the state an
 * enemy must not be able to ask for. It adds one fact those two do not carry — <em>where the way in
 * is, and whether it is open right now</em> — which makes it the least appropriate of the three to
 * leave unguarded.
 *
 * <p>The developer command suite does not go through this: it is already gated by
 * {@code -Dvoidcraft.devCommands=true} plus permission level 4, exactly as the compartment
 * inspector's own caller is. This exists for the caller that is not, whenever one appears, so the
 * answer is written once rather than re-derived by whoever adds it.
 */
public final class PermissionedAirlockInspector {

    private final AirlockInspector inspector;
    private final InspectionAuthority authority;
    private final int maximumPrincipals;
    private final int requestsPerTick;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();

    public PermissionedAirlockInspector(
            AirlockInspector inspector,
            InspectionAuthority authority,
            int maximumPrincipals,
            int requestsPerTick) {
        this.inspector = Objects.requireNonNull(inspector, "inspector");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (maximumPrincipals < 1 || requestsPerTick < 1) {
            throw new IllegalArgumentException("inspection limits must be positive");
        }
        this.maximumPrincipals = maximumPrincipals;
        this.requestsPerTick = requestsPerTick;
    }

    /**
     * One ship's airlock view, if this principal may ask for it this tick.
     *
     * @param principal who is asking
     * @param ship the ship
     * @param tick the asking tick
     * @return the view, or the named refusal
     */
    public InspectionResponse<AirlockShipView> inspect(
            String principal, ShipKey ship, TickStamp tick) {
        InspectionRefusal refusal = admit(principal, tick);
        if (refusal != null) {
            return InspectionResponse.refused(refusal);
        }
        return inspector.inspect(ship)
                .<InspectionResponse<AirlockShipView>>map(InspectionResponse::allowed)
                .orElseGet(() -> InspectionResponse.refused(InspectionRefusal.NOT_FOUND));
    }

    /** Drop a principal's rate window, so the map tracks live askers rather than every asker. */
    public void releasePrincipal(String principal) {
        windows.remove(Objects.requireNonNull(principal, "principal"));
    }

    private InspectionRefusal admit(String principal, TickStamp tick) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(tick, "tick");
        if (!authority.mayInspect(principal)) {
            return InspectionRefusal.UNAUTHORIZED;
        }
        RateWindow window = windows.get(principal);
        if (window == null) {
            if (windows.size() >= maximumPrincipals) {
                return InspectionRefusal.TOO_MANY_PRINCIPALS;
            }
            windows.put(principal, new RateWindow(tick.tick(), 1));
            return null;
        }
        if (tick.tick() < window.tick()) {
            return InspectionRefusal.STALE_TICK;
        }
        if (tick.tick() > window.tick()) {
            windows.put(principal, new RateWindow(tick.tick(), 1));
            return null;
        }
        if (window.count() >= requestsPerTick) {
            return InspectionRefusal.RATE_LIMITED;
        }
        windows.put(principal, new RateWindow(window.tick(), window.count() + 1));
        return null;
    }

    private record RateWindow(long tick, int count) {
    }
}
