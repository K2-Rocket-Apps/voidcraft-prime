package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * How far the server has got in understanding a ship it was just given: how much of it discovery,
 * the atmosphere mirror, and the two topologies still have to read or solve.
 *
 * <p>A read, for scenario progress and the scale probe (Issue #270). It samples no block and
 * advances nothing; every number is one the owning system already keeps.
 */
public final class ShipBuildProgress {

    private final IncrementalComponentDiscovery discovery;
    private final CompartmentTopologySystem atmosphere;
    private final PowerNetworkSystem power;

    /**
     * Reads over the live systems.
     *
     * @param discovery component discovery
     * @param atmosphere the compartment mirror and topology
     * @param power the power topology
     */
    public ShipBuildProgress(
            IncrementalComponentDiscovery discovery, CompartmentTopologySystem atmosphere, PowerNetworkSystem power) {
        this.discovery = Objects.requireNonNull(discovery, "discovery");
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
        this.power = Objects.requireNonNull(power, "power");
    }

    /**
     * One topology's state for a ship.
     *
     * @param published whether a view has been published at all
     * @param dirty whether the published view is behind the ship
     * @param size the input the next solve would take: power nodes plus edges, or occupied 8-cube regions
     * @param maxInput the most input the scheduler will ever give one job
     */
    public record Topology(boolean published, boolean dirty, long size, long maxInput) {

        /** @return true when the ship is too large for the scheduler ever to solve it */
        public boolean refusedForSize() {
            return size > maxInput;
        }

        /** @return true when a view is published and current */
        public boolean current() {
            return published && !dirty;
        }
    }

    /**
     * @param ship the ship
     * @return cells discovery still has to examine; 0 when current, -1 when not yet known
     */
    public long discoveryPendingCells(ShipKey ship) {
        return discovery.pendingCells(ship);
    }

    /**
     * @param ship the ship
     * @return cells the atmosphere mirror still has to classify
     */
    public long atmospherePendingCells(ShipKey ship) {
        return atmosphere.pendingCells(ship);
    }

    /**
     * @param ship the ship
     * @return whether the atmosphere mirror is waiting to walk the whole ship
     */
    public boolean atmosphereWholeShipPending(ShipKey ship) {
        return atmosphere.wholeShipPending(ship);
    }

    /**
     * @param ship the ship
     * @return the power topology's state
     */
    public Topology power(ShipKey ship) {
        long size = power.graph(ship).map(graph -> (long) graph.size()).orElse(0L);
        return new Topology(power.published(ship).isPresent(), power.dirty(ship), size,
                power.scheduler().budgetsFor(ship).maxInput());
    }

    /**
     * @param ship the ship
     * @return the version of the compartment topology last published for her, or -1 before the first
     */
    public long compartmentsVersion(ShipKey ship) {
        return atmosphere.published(ship).map(view -> view.topologyVersion()).orElse(-1L);
    }

    /**
     * @param ship the ship
     * @return the compartment topology's state
     */
    public Topology compartments(ShipKey ship) {
        long size = atmosphere.grid(ship).map(grid -> (long) grid.occupiedRegionCount()).orElse(0L);
        return new Topology(atmosphere.published(ship).isPresent(), atmosphere.dirty(ship), size,
                atmosphere.scheduler().budgetsFor(ship).maxInput());
    }
}
