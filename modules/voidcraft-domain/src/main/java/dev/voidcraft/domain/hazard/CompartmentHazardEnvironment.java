package dev.voidcraft.domain.hazard;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySource;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.hazard.CombustionConditions;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * Reads at most the six air cells touching a burning block from the published atmosphere view.
 *
 * <p>Fire never opens the mirror or floods a room: an invalid, dirty, or absent view simply says
 * its conditions are unknown, and the hazard system takes the conservative fast-decay path.
 */
public final class CompartmentHazardEnvironment implements HazardEnvironment {
    private final CompartmentTopologySource topology;
    private final CompartmentAtmosphereSystem atmosphere;

    public CompartmentHazardEnvironment(
            CompartmentTopologySource topology, CompartmentAtmosphereSystem atmosphere) {
        this.topology = Objects.requireNonNull(topology, "topology");
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
    }

    @Override
    public CombustionConditions conditionsAt(ShipKey ship, BlockCell cell) {
        CompartmentPublishedView view = topology.published(Objects.requireNonNull(ship, "ship"))
                .filter(candidate -> candidate.ownershipValid() && !candidate.dirty())
                .orElse(null);
        if (view == null) {
            return new CombustionConditions(false, 0.0, 0.0);
        }
        double oxygen = 0.0;
        double pressure = -1.0;
        boolean known = false;
        for (int[] offset : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            var compartment = view.lookup().compartmentAt(cell.offset(offset[0], offset[1], offset[2]));
            if (compartment.isEmpty()) {
                continue;
            }
            var status = atmosphere.status(ship, compartment.orElseThrow());
            if (status.isEmpty()) {
                continue;
            }
            CompartmentAtmosphereStatus active = status.orElseThrow();
            if (!known || active.pressurePascals() > pressure
                    || (active.pressurePascals() == pressure
                    && active.oxygenFraction() > oxygen)) {
                known = true;
                oxygen = active.oxygenFraction();
                pressure = active.pressurePascals();
            }
        }
        return new CombustionConditions(known, oxygen, known ? pressure : 0.0);
    }
}
