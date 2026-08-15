package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;

/**
 * Supplies per-generator output ceilings to the P5 allocation solve (ADR-0017 D2).
 *
 * <p>Implemented by {@link ReactorThermalSystem}; the allocator reads the ceilings the reactor
 * states held at the start of the tick, so commands admitted in P3 shape the same tick's watts
 * and the thermal step that follows sees exactly what allocation used.
 */
public interface GenerationGovernor {

    /**
     * The ramped output ceilings for one ship's generators.
     *
     * @param ship the ship being solved
     * @return watts per generator node; a missing entry means declared capacity
     */
    Map<PowerNodeId, Integer> generationCeilings(ShipKey ship);
}
