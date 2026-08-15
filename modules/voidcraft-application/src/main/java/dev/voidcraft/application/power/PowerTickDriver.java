package dev.voidcraft.application.power;

import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTickResult;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies the P4 topology budget without naming a game runtime.
 *
 * <p>P4 publishes completed bounded topology jobs and schedules work for dirty regions; an idle
 * server pumps nothing. P5 consumers — Issue #16's solver — must read
 * {@link #published(ShipKey)}, never the live graph, and must degrade on a dirty or
 * ownership-invalid view rather than inventing a path.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerTickDriver {

    private final PowerNetworkSystem power;

    /**
     * @param power the authoritative power system
     */
    public PowerTickDriver(PowerNetworkSystem power) {
        this.power = Objects.requireNonNull(power, "power");
    }

    /**
     * P4: publish completed topology jobs, then schedule dirty work under the tier budget.
     *
     * @return per-call metrics
     */
    @CalledIn(TickPhase.P4_PUBLISH_TOPOLOGY)
    public PowerTickResult publishTopology() {
        return power.pumpTopology();
    }

    /**
     * The cached view a P5 solver may read.
     *
     * @param ship the ship
     * @return the published view, or empty when the ship is not admitted
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Optional<PowerPublishedView> published(ShipKey ship) {
        return power.published(Objects.requireNonNull(ship, "ship"));
    }
}
