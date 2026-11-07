package dev.voidcraft.bootstrap.bridge;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.replication.systems.ShipSystemsSources;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Assembles the Captain's systems display's sources from the systems a server runs, once, so the
 * production composition root and the in-process rigs that measure it read exactly the same things
 * the same way.
 */
public final class ShipSystemsWiring {

    private ShipSystemsWiring() {
    }

    /**
     * @param components the component registry
     * @param shields the shield banks
     * @param power the power topology
     * @param allocation the power allocation
     * @param reactors the reactor/thermal system
     * @param gas the gas simulation
     * @param topology the compartment topology, for published views and durable breaches
     * @param directory the ship directory, to resolve a hull's current handle for a block read
     * @param blocks the block port, read one cell at a time and never loading anything
     * @param damage the per-block integrity
     * @return the sources
     */
    public static ShipSystemsSources sources(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerNetworkSystem power,
            PowerAllocationSystem allocation,
            ReactorThermalSystem reactors,
            CompartmentAtmosphereSystem gas,
            CompartmentTopologySystem topology,
            ShipDirectory directory,
            ShipBlockPort blocks,
            DamageState damage) {
        return sources(components, shields, power, allocation, reactors, gas, topology, directory, blocks, damage,
                ship -> 0);
    }

    /**
     * The sources with ADR-0068's destroyed-block count: blocks destroyed outright and still owed a
     * rebuild, which the repair system's open work orders hold.
     *
     * @param destroyedBlocks each hull's destroyed blocks still owed a rebuild
     */
    public static ShipSystemsSources sources(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerNetworkSystem power,
            PowerAllocationSystem allocation,
            ReactorThermalSystem reactors,
            CompartmentAtmosphereSystem gas,
            CompartmentTopologySystem topology,
            ShipDirectory directory,
            ShipBlockPort blocks,
            DamageState damage,
            java.util.function.ToIntFunction<ShipKey> destroyedBlocks) {
        return sources(components, shields, power, allocation, reactors, gas, topology, directory, blocks, damage,
                destroyedBlocks, ShipSystemsSources.DefenseSource.NONE);
    }

    /**
     * The sources with ADR-0158's hull defenses as well.
     *
     * @param destroyedBlocks each hull's destroyed blocks still owed a rebuild
     * @param defense each hull's hull fields and stealth field
     */
    public static ShipSystemsSources sources(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerNetworkSystem power,
            PowerAllocationSystem allocation,
            ReactorThermalSystem reactors,
            CompartmentAtmosphereSystem gas,
            CompartmentTopologySystem topology,
            ShipDirectory directory,
            ShipBlockPort blocks,
            DamageState damage,
            java.util.function.ToIntFunction<ShipKey> destroyedBlocks,
            ShipSystemsSources.DefenseSource defense) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(blocks, "blocks");
        return new ShipSystemsSources(
                components, shields, power, Objects.requireNonNull(allocation, "allocation")::last, reactors, gas,
                topology::published,
                new ShipSystemsSources.BreachSource() {
                    @Override
                    public List<BlockCell> first(ShipKey ship, int limit) {
                        return topology.breachCells(ship, limit);
                    }

                    @Override
                    public int count(ShipKey ship) {
                        return topology.breachCount(ship);
                    }
                },
                (ship, cell) -> typeAt(directory, blocks, ship, cell),
                damage,
                destroyedBlocks,
                defense);
    }

    /**
     * A hull's defenses read from the server's hull field system (ADR-0158), looked up on every read so a source
     * built before the system exists, or kept across its replacement, never holds a stale one.
     *
     * @param fields the live hull field system, or null between server runs
     * @return the source
     */
    public static ShipSystemsSources.DefenseSource defense(
            java.util.function.Supplier<dev.voidcraft.domain.hullfield.HullFieldSystem> fields) {
        Objects.requireNonNull(fields, "fields");
        return new ShipSystemsSources.DefenseSource() {
            @Override
            public Optional<dev.voidcraft.model.hullfield.HullFieldReport> report(ShipKey ship) {
                dev.voidcraft.domain.hullfield.HullFieldSystem system = fields.get();
                return system == null ? Optional.empty() : system.report(ship);
            }

            @Override
            public Optional<dev.voidcraft.model.hullfield.HullFieldPresentation> presentation(ShipKey ship) {
                dev.voidcraft.domain.hullfield.HullFieldSystem system = fields.get();
                return system == null ? Optional.empty() : system.presentation(ship);
            }
        };
    }

    private static Optional<BlockTypeId> typeAt(
            ShipDirectory directory, ShipBlockPort blocks, ShipKey ship, BlockCell cell) {
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<BlockSample> sample = blocks.sample(handle.orElseThrow(), cell);
        return sample.isAvailable() ? Optional.of(sample.orElseThrow().type()) : Optional.empty();
    }
}
