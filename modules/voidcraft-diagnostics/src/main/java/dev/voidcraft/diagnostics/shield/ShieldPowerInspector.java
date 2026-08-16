package dev.voidcraft.diagnostics.shield;

import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of the per-quadrant shield power picture.
 *
 * <p>Reads the committed per-tick view only; never steps the system. Each summary names why a
 * quadrant is not at full charge — starved, shed, tripped, collapsed, or emitterless — so a
 * developer or operator can answer "why is the forward shield down" without a debugger.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldPowerInspector {

    private final ShieldPowerSystem system;

    /**
     * @param system the live shield power system
     */
    public ShieldPowerInspector(ShieldPowerSystem system) {
        this.system = Objects.requireNonNull(system, "system");
    }

    /**
     * Inspects one ship's six quadrant power pictures.
     *
     * @param ship the ship
     * @return the inspection, empty when the ship has never been stepped
     */
    public Optional<PowerInspection> inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<ShieldPowerView> last = system.last(ship);
        if (last.isEmpty()) {
            return Optional.empty();
        }
        ShieldPowerView view = last.get();
        List<String> summaries = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            Optional<ShieldQuadrantStatus> status = view.region(region);
            if (status.isEmpty()) {
                continue;
            }
            ShieldQuadrantStatus quadrant = status.get();
            summaries.add(region.name()
                    + ":charge=" + (long) Math.floor(quadrant.state().charge())
                    + "/" + quadrant.nominalCapacityWattTicks()
                    + ":overcharge=" + quadrant.state().overcharge()
                    + ":heat=" + quadrant.state().heat()
                    + ":stress=" + quadrant.state().overchargeStress()
                    + ":emitters=" + quadrant.operationalEmitters()
                    + ":demand=" + quadrant.demandWatts()
                    + ":delivered=" + quadrant.deliveredWatts()
                    + ":shed=" + quadrant.worstShed()
                    + ":tripped=" + (quadrant.state().tripTicksRemaining() > 0)
                    + ":collapsed=" + quadrant.state().collapsed()
                    + ":alarm=" + quadrant.alarmLevel()
                    + "/" + quadrant.alarmCause());
        }
        return Optional.of(new PowerInspection(ship, view.revision(), List.copyOf(summaries)));
    }

    /**
     * One bounded inspection result.
     *
     * @param ship the ship
     * @param revision the bank revision the view was computed against
     * @param regionSummaries one line per region
     */
    public record PowerInspection(ShipKey ship, long revision, List<String> regionSummaries) {
        public PowerInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(regionSummaries, "regionSummaries");
            regionSummaries = List.copyOf(regionSummaries);
        }
    }
}
