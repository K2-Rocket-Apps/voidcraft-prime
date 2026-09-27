package dev.voidcraft.replication.systems;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The authoritative state the Captain's systems display is projected from, read-only.
 *
 * <p>Every member is a system the server already holds for its own simulation; nothing here is
 * computed for the display. The two atmosphere topology reads are functions rather than the
 * topology system itself so a test can hand in a published view without building the flood
 * machinery.
 *
 * @param components the component registry
 * @param shields the authoritative shield banks
 * @param power the authoritative power topology
 * @param allocation each hull's committed power allocation for the publishing tick
 * @param reactors the authoritative reactor/thermal system
 * @param atmosphere the authoritative gas simulation
 * @param topology each hull's published compartment topology
 * @param breaches each hull's durable breach cells, in mint order
 * @param damage the authoritative per-block integrity
 */
public record ShipSystemsSources(
        ComponentRegistry components,
        ShieldSystem shields,
        PowerNetworkSystem power,
        Function<ShipKey, Optional<PowerAllocationView>> allocation,
        ReactorThermalSystem reactors,
        CompartmentAtmosphereSystem atmosphere,
        Function<ShipKey, Optional<CompartmentPublishedView>> topology,
        Function<ShipKey, List<BlockCell>> breaches,
        DamageState damage) {

    public ShipSystemsSources {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(atmosphere, "atmosphere");
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(breaches, "breaches");
        Objects.requireNonNull(damage, "damage");
    }
}
