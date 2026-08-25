package dev.voidcraft.diagnostics.atmosphere;

import dev.voidcraft.diagnostics.component.InspectionAuthority;
import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Permission and rate boundary preventing decompression diagnostics from becoming an enemy oracle. */
public final class PermissionedDecompressionInspector {

    private final DecompressionInspector inspector;
    private final InspectionAuthority authority;
    private final int maximumPrincipals;
    private final int requestsPerTick;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();

    public PermissionedDecompressionInspector(
            DecompressionInspector inspector,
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

    public InspectionResponse<DecompressionShipView> inspect(
            String principal, ShipKey ship, TickStamp tick) {
        InspectionRefusal refusal = admit(principal, tick);
        if (refusal != null) {
            return InspectionResponse.refused(refusal);
        }
        return inspector.inspect(ship)
                .<InspectionResponse<DecompressionShipView>>map(InspectionResponse::allowed)
                .orElseGet(() -> InspectionResponse.refused(InspectionRefusal.NOT_FOUND));
    }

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
