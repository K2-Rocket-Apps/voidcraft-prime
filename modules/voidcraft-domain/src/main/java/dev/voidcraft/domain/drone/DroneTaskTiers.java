package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.drone.RepairPriorityTier;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Ranks a repair task into the scheduler's six tiers (spec section 12).
 *
 * <ol>
 *   <li>Hull breach / atmosphere: the outer skin and armour stack, hazard suppression, doors and airlocks.</li>
 *   <li>Critical power: conduits, emergency cables, generators, storage, breakers and the computer core.</li>
 *   <li>Life support / cooling: coolant paths, life support and gravity.</li>
 *   <li>Propulsion: thrusters, engines and warp coils.</li>
 *   <li>Other structural: interior structure (walls, ribs, bulkheads, lights, markings).</li>
 *   <li>Weapons, sensors and everything else, consoles included.</li>
 * </ol>
 */
public final class DroneTaskTiers {

    private static final Set<String> SKIN = Set.of("hull_plating", "hull_plate", "capital_hull_plate",
            "capital_armor", "belt_armor", "reactive_plate", "ablative_plate", "spall_liner");

    private final Function<ComponentKey, Optional<ComponentTypeId>> typeOf;

    /**
     * @param typeOf a component's type, from the component registry
     */
    public DroneTaskTiers(Function<ComponentKey, Optional<ComponentTypeId>> typeOf) {
        this.typeOf = Objects.requireNonNull(typeOf, "typeOf");
    }

    /**
     * @param task a server task
     * @return its tier
     */
    public RepairPriorityTier tierOf(RepairTask task) {
        Objects.requireNonNull(task, "task");
        return switch (task.kind()) {
            case SUPPRESS_HAZARD -> RepairPriorityTier.HULL_BREACH_ATMOSPHERE;
            case CONDUIT, EMERGENCY_CABLE, MAINTAIN_EMERGENCY_CABLE -> RepairPriorityTier.CRITICAL_POWER;
            case COOLANT_PATH -> RepairPriorityTier.LIFE_SUPPORT_COOLING;
            case CONSOLE -> RepairPriorityTier.WEAPONS_SENSORS_NONESSENTIAL;
            case COMPONENT -> componentTier(task);
            case HULL_SEAL -> task.target() instanceof RepairTarget.Component ? componentTier(task)
                    : blockTier(task.replacement());
        };
    }

    private static RepairPriorityTier blockTier(BlockTypeId replacement) {
        return replacement.namespace().equals("voidcraft") && SKIN.contains(replacement.path())
                ? RepairPriorityTier.HULL_BREACH_ATMOSPHERE : RepairPriorityTier.OTHER_STRUCTURAL;
    }

    private RepairPriorityTier componentTier(RepairTask task) {
        if (!(task.target() instanceof RepairTarget.Component component)) {
            return RepairPriorityTier.WEAPONS_SENSORS_NONESSENTIAL;
        }
        Optional<ComponentTypeId> type = typeOf.apply(component.key());
        if (type.isEmpty()) {
            return RepairPriorityTier.WEAPONS_SENSORS_NONESSENTIAL;
        }
        ComponentTypeId id = type.get();
        if (id.equals(AtmosphereTypes.DOOR) || id.equals(AtmosphereTypes.AIRLOCK_CONTROLLER)) {
            return RepairPriorityTier.HULL_BREACH_ATMOSPHERE;
        }
        if (id.equals(PowerTypes.CONSUMER)) {
            return RepairPriorityTier.WEAPONS_SENSORS_NONESSENTIAL;
        }
        String path = id.path();
        if (path.startsWith("power/") || id.equals(ComputerCoreTypes.CORE)) {
            return RepairPriorityTier.CRITICAL_POWER;
        }
        if (id.equals(AtmosphereTypes.LIFE_SUPPORT) || path.startsWith("gravity/") || path.startsWith("coolant/")) {
            return RepairPriorityTier.LIFE_SUPPORT_COOLING;
        }
        if (path.startsWith("thruster/") || path.startsWith("warp/")) {
            return RepairPriorityTier.PROPULSION;
        }
        return RepairPriorityTier.WEAPONS_SENSORS_NONESSENTIAL;
    }
}
