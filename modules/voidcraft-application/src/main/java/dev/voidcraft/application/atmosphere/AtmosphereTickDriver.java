package dev.voidcraft.application.atmosphere;

import dev.voidcraft.domain.atmosphere.AtmosphereTickResult;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTickResult;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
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
 * Places compartment mirror updates and topology publication on the authoritative tick phases
 * without naming a game runtime.
 *
 * <p>P2 spends a cell budget turning observed structure into cell classifications; P4 publishes
 * completed bounded jobs and schedules dirty work. An idle server samples nothing and pumps
 * nothing. Later phases read {@link #published(ShipKey)} and never the live mirror; a dirty or
 * ownership-invalid view is not solvable, and Issue #29's pressure step is required to degrade
 * rather than flow gas across a topology known to be behind.
 */
@CalledOn(ThreadRole.GAME)
public final class AtmosphereTickDriver {

    private final CompartmentTopologySystem atmosphere;
    private final CompartmentAtmosphereSystem gas;
    private final int cellBudget;

    /**
     * @param atmosphere the authoritative compartment topology
     * @param cellBudget authoritative block samples one P2 call may read, positive
     */
    public AtmosphereTickDriver(CompartmentTopologySystem atmosphere, int cellBudget) {
        this(atmosphere, null, cellBudget);
    }

    /**
     * The same driver with Issue #29's gas simulation attached.
     *
     * @param atmosphere the authoritative compartment topology
     * @param gas the authoritative gas simulation, or {@code null} for topology alone
     * @param cellBudget authoritative block samples one P2 call may read, positive
     */
    public AtmosphereTickDriver(
            CompartmentTopologySystem atmosphere,
            CompartmentAtmosphereSystem gas,
            int cellBudget) {
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
        this.gas = gas;
        if (cellBudget < 1) {
            throw new IllegalArgumentException("cell budget must be positive, got " + cellBudget);
        }
        this.cellBudget = cellBudget;
    }

    /** The authoritative topology system, for composition-root registration only. */
    public CompartmentTopologySystem system() {
        return atmosphere;
    }

    /** The authoritative gas simulation, for composition-root registration only. */
    public Optional<CompartmentAtmosphereSystem> gas() {
        return Optional.ofNullable(gas);
    }

    /**
     * P0/P2: admit a ship and schedule its initial mirror build.
     *
     * @param ship the incarnation
     * @param tick the admitting tick
     * @return true when the ship is tracked
     */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P2_APPLY_STRUCTURE_EVENTS})
    public boolean admit(ShipHandle ship, TickStamp tick) {
        return atmosphere.register(
                Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(tick, "tick"));
    }

    /**
     * P2: classify queued cells and regions under the configured budget.
     *
     * @param tick the applying tick
     * @return per-call metrics
     */
    @CalledIn(TickPhase.P2_APPLY_STRUCTURE_EVENTS)
    public AtmosphereTickResult applyStructureEvents(TickStamp tick) {
        return atmosphere.applyStructureEvents(Objects.requireNonNull(tick, "tick"), cellBudget);
    }

    /**
     * P8: classify cells dirtied by commits made in this same phase, so a breach reaches the
     * mirror on the tick it was blown rather than the next one.
     *
     * @param tick the committing tick
     * @return per-call metrics
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public AtmosphereTickResult applyCommittedMutations(TickStamp tick) {
        return atmosphere.applyStructureEvents(Objects.requireNonNull(tick, "tick"), cellBudget);
    }

    /**
     * P4: publish completed topology jobs, then schedule dirty work under the tier budget.
     *
     * @return per-call metrics
     */
    @CalledIn(TickPhase.P4_PUBLISH_TOPOLOGY)
    public CompartmentTickResult publishTopology() {
        return atmosphere.pumpTopology();
    }

    /**
     * P3: let life support reserve its watts before the power solve runs.
     *
     * <p>This is the whole reason the ordering exists. If life support declared its draw after P5
     * it would be reading last tick's allocation, and "the machine works because it says it does"
     * is exactly the shape ADR-0034 D3 forbids.
     *
     * @param ship the incarnation
     * @param tick the ingesting tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareLifeSupportDemand(ShipHandle ship, TickStamp tick) {
        if (gas != null) {
            gas.declareDemand(
                    Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(tick, "tick"));
        }
    }

    /**
     * P6: reconcile gas onto the published topology and advance the awake part of the ship.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the solve, empty when no gas simulation is attached
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public Optional<AtmosphereShipView> solveAtmosphere(ShipHandle ship, TickStamp tick) {
        if (gas == null) {
            return Optional.empty();
        }
        return gas.solve(
                Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(tick, "tick"));
    }

    /**
     * The cached view later phases may read.
     *
     * @param ship the ship
     * @return the published view, or empty when the ship is not tracked
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public Optional<CompartmentPublishedView> published(ShipKey ship) {
        return atmosphere.published(Objects.requireNonNull(ship, "ship"));
    }
}
