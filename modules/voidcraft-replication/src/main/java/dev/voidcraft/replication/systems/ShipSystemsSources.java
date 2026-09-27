package dev.voidcraft.replication.systems;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * The authoritative state the Captain's systems display is projected from, read-only.
 *
 * <p>Every member is a system the server already holds for its own simulation; nothing here is
 * computed for the display. The atmosphere topology, breach and block reads are narrow interfaces
 * rather than the systems themselves so a test can hand them in without building the flood machinery
 * or a world.
 *
 * @param components the component registry
 * @param shields the authoritative shield banks
 * @param power the authoritative power topology
 * @param allocation each hull's committed power allocation for the publishing tick
 * @param reactors the authoritative reactor/thermal system
 * @param atmosphere the authoritative gas simulation
 * @param topology each hull's published compartment topology
 * @param breaches each hull's durable breach cells
 * @param blocks what block stands in a hull's cell now, so a partial-integrity entry the damage state
 *     has not yet invalidated is not shown for a block that is no longer there
 * @param damage the authoritative per-block integrity
 * @param destroyedBlocks each hull's destroyed blocks still owed a rebuild (ADR-0068)
 */
public record ShipSystemsSources(
        ComponentRegistry components,
        ShieldSystem shields,
        PowerNetworkSystem power,
        Function<ShipKey, Optional<PowerAllocationView>> allocation,
        ReactorThermalSystem reactors,
        CompartmentAtmosphereSystem atmosphere,
        Function<ShipKey, Optional<CompartmentPublishedView>> topology,
        BreachSource breaches,
        BlockSource blocks,
        DamageState damage,
        ToIntFunction<ShipKey> destroyedBlocks) {

    public ShipSystemsSources {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(atmosphere, "atmosphere");
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(breaches, "breaches");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(damage, "damage");
        Objects.requireNonNull(destroyedBlocks, "destroyedBlocks");
    }

    /** The sources before ADR-0068, with no destroyed-block count. */
    public ShipSystemsSources(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerNetworkSystem power,
            Function<ShipKey, Optional<PowerAllocationView>> allocation,
            ReactorThermalSystem reactors,
            CompartmentAtmosphereSystem atmosphere,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology,
            BreachSource breaches,
            BlockSource blocks,
            DamageState damage) {
        this(components, shields, power, allocation, reactors, atmosphere, topology, breaches, blocks, damage,
                ship -> 0);
    }

    /** A hull's durable breach cells, read without copying the whole set. */
    public interface BreachSource {

        /**
         * @param ship the hull
         * @param limit the most cells to return
         * @return at most {@code limit} breach cells, in mint order
         */
        List<BlockCell> first(ShipKey ship, int limit);

        /**
         * @param ship the hull
         * @return how many breach cells it holds
         */
        int count(ShipKey ship);
    }

    /** The block standing in one of a hull's cells now. */
    @FunctionalInterface
    public interface BlockSource {

        /**
         * @param ship the hull
         * @param cell a ship-local cell
         * @return the block's type, or empty when it cannot be read without loading anything
         */
        Optional<BlockTypeId> typeAt(ShipKey ship, BlockCell cell);
    }
}
