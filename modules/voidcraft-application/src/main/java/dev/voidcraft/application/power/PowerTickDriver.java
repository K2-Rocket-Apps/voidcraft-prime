package dev.voidcraft.application.power;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTickResult;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies the P4 topology budget and the P5 allocation solve without naming a game runtime.
 *
 * <p>P4 publishes completed bounded topology jobs and schedules work for dirty regions; an idle
 * server pumps nothing. P5 reads {@link #published(ShipKey)} only, never the live graph, and
 * degrades on a dirty or ownership-invalid view rather than inventing a path.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerTickDriver {

    private final PowerNetworkSystem power;
    private final Optional<PowerAllocationSystem> allocation;

    /**
     * Topology-only driver, for tests that do not allocate.
     *
     * @param power the authoritative power topology
     */
    public PowerTickDriver(PowerNetworkSystem power) {
        this(power, null);
    }

    /**
     * @param power the authoritative power topology
     * @param allocation the P5 solver, or {@code null} when this driver only pumps topology
     */
    public PowerTickDriver(PowerNetworkSystem power, PowerAllocationSystem allocation) {
        this.power = Objects.requireNonNull(power, "power");
        this.allocation = Optional.ofNullable(allocation);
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
     * P5: allocate generation, storage, and consumers against the published view.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the allocation, empty when the ship has no view or this driver has no solver
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Optional<PowerAllocationView> solvePower(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        return allocation.flatMap(system -> system.solve(ship, tick));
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
