package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/**
 * The blocks Issue #28 gives atmosphere meaning to, and the component types among them.
 *
 * <p>Most of this list is pure classification: hull plating, bulkhead plating, viewports, and
 * vents are decided entirely by {@link ProductionSealCatalog}, carry no mutable state, and need
 * no component. A door is the exception — its conductance moves, and no Ship API read answers
 * "is this door open" — so exactly one component type exists here, with exactly one field.
 *
 * <p>Both door blocks author the <em>same</em> component type. What separates a pressure door
 * from a blast door is the seal catalog's bulkhead grading of the block, which is hull design and
 * therefore not something a command may change; the component only carries the position.
 */
public final class AtmosphereTypes {

    /** The door type: its commanded position is authoritative and unreadable from the world. */
    public static final ComponentTypeId DOOR = new ComponentTypeId("voidcraft", "atmosphere/door");

    /** Declared by the door type; the topology system's capability query. */
    public static final CapabilityId DOOR_CONTROLLABLE =
            new CapabilityId("voidcraft", "atmosphere/door_controllable");

    /**
     * The ADR-0034 D3 life-support type: a bounded gas source and sink that runs on real watts.
     *
     * <p>The second type in this class, and it exists for the same reason the first does — it
     * carries state no block read answers. A unit's switch position is a crew decision, not a
     * property of the block, and the power it draws has to be reserved against a component the
     * power graph can actually find by placement.
     */
    public static final ComponentTypeId LIFE_SUPPORT =
            new ComponentTypeId("voidcraft", "atmosphere/life_support");

    /** Declared by the life-support type; the atmosphere and power systems' capability query. */
    public static final CapabilityId LIFE_SUPPORT_UNIT =
            new CapabilityId("voidcraft", "atmosphere/life_support_unit");

    /**
     * Issue #129's airlock type: the cycle's own state machine, on the block that runs it.
     *
     * <p>The third type in this class, and the third time the same test decided it: a cycle's
     * phase is not a property of any block the Ship API publishes, it has to survive a reload, and
     * it has to be the one authoritative answer to "is this lock sealed". A door's position is not
     * enough on its own — two closed doors are the same world state whether a cycle is parked
     * between them or halfway through pumping down.
     */
    public static final ComponentTypeId AIRLOCK_CONTROLLER =
            new ComponentTypeId("voidcraft", "atmosphere/airlock_controller");

    /** Declared by the airlock type; the airlock and power systems' capability query. */
    public static final CapabilityId AIRLOCK_CONTROL =
            new CapabilityId("voidcraft", "atmosphere/airlock_control");

    /** Ordinary sealed hull. */
    public static final BlockTypeId HULL_PLATING = new BlockTypeId("voidcraft", "hull_plating");

    /** Bulkhead-grade sealed hull; Issue #30's automatic policy finds it by the bulkhead flag. */
    public static final BlockTypeId BULKHEAD_PLATING =
            new BlockTypeId("voidcraft", "bulkhead_plating");

    /** Transparent hull. Seals exactly like plating; it is the material model that differs. */
    public static final BlockTypeId VIEWPORT_PANEL =
            new BlockTypeId("voidcraft", "viewport_panel");

    /** A grate or duct: sealed to movement, permanently conducting gas. */
    public static final BlockTypeId ATMOSPHERE_VENT =
            new BlockTypeId("voidcraft", "atmosphere_vent");

    /** A crew door. Authors a {@link #DOOR} component; graded ordinary. */
    public static final BlockTypeId PRESSURE_DOOR = new BlockTypeId("voidcraft", "pressure_door");

    /** A mechanically coupled bay hatch cell, controlled by its bay drive. */
    public static final BlockTypeId BAY_LEAF_BLOCK = new BlockTypeId("voidcraft", "drone_bay_leaf");
    public static final ComponentTypeId BAY_LEAF = new ComponentTypeId("voidcraft", "atmosphere/bay_leaf");

    /** A blast door. Authors a {@link #DOOR} component; graded bulkhead. */
    public static final BlockTypeId BLAST_DOOR = new BlockTypeId("voidcraft", "blast_door");

    /**
     * A life-support unit. Authors a {@link #LIFE_SUPPORT} component; seals like any machine.
     *
     * <p>It is deliberately not registered in {@link ProductionSealCatalog}: an unregistered solid
     * block already seals, which is the right answer for a machine that fills a cell.
     */
    public static final BlockTypeId LIFE_SUPPORT_UNIT_BLOCK =
            new BlockTypeId("voidcraft", "life_support_unit");

    /**
     * The classes a life-support unit is built in (Issue #271): all three. A light unit moves half
     * a standard unit's gas for half its watts, a capital one four times both. Doors and airlock
     * controllers stay standard only.
     */
    public static final Set<ComponentGrade> LIFE_SUPPORT_GRADES = ComponentGrade.all();

    /**
     * An airlock controller. Authors an {@link #AIRLOCK_CONTROLLER} component; seals like a machine.
     *
     * <p>Unregistered in {@link ProductionSealCatalog} for the same reason the life-support unit is:
     * an unregistered solid block already seals, which is the right answer for a cabinet bolted to
     * a bulkhead. It does take a cell of air out of the lock it stands in, which is why its
     * discovery rule names {@code ATMOSPHERE_TOPOLOGY} like the others.
     */
    public static final BlockTypeId AIRLOCK_CONTROLLER_BLOCK =
            new BlockTypeId("voidcraft", "airlock_controller");

    private AtmosphereTypes() {
    }

    /**
     * Whether a component type participates in compartment topology.
     *
     * <p>Life support is deliberately absent. Its <em>block</em> does affect topology — it is solid,
     * so it takes a cell of air out of the room, which is why its discovery rule names
     * {@code ATMOSPHERE_TOPOLOGY} — but its <em>component state</em> does not. Nothing the topology
     * system reads changes when a unit is switched on or off, so it must not be in the set of
     * component types that reach {@code CompartmentTopologySystem}'s listener as door-shaped work.
     *
     * <p>The airlock controller is absent for the same reason. Its <em>block</em> is solid and
     * therefore topological, which its discovery rule names; its <em>cycle phase</em> changes
     * nothing the topology system reads, and a controller ticking through a cycle must not reach
     * that listener as door-shaped work.
     *
     * @param typeId the component type
     * @return true for the door type
     */
    public static boolean isAtmosphereType(ComponentTypeId typeId) {
        return DOOR.equals(typeId) || BAY_LEAF.equals(typeId);
    }

    /** The descriptor for the door type: required extension, locatable by capability query. */
    public static ComponentTypeDescriptor doorDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                DOOR, Set.of(DOOR_CONTROLLABLE), new DoorExtensionCodec());
    }

    /** The descriptor for the life-support type. */
    public static ComponentTypeDescriptor lifeSupportDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                LIFE_SUPPORT, Set.of(LIFE_SUPPORT_UNIT), new LifeSupportExtensionCodec())
                .withSupportedGrades(LIFE_SUPPORT_GRADES);
    }

    /** The descriptor for the airlock type: required extension, locatable by capability query. */
    public static ComponentTypeDescriptor airlockDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                AIRLOCK_CONTROLLER, Set.of(AIRLOCK_CONTROL), new AirlockExtensionCodec());
    }

    /**
     * Registers both atmosphere types into an existing catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(doorDescriptor());
        catalog.register(ComponentTypeDescriptor.withRequiredExtension(
                BAY_LEAF, Set.of(DOOR_CONTROLLABLE), new DoorExtensionCodec(BAY_LEAF)));
        catalog.register(lifeSupportDescriptor());
        catalog.register(airlockDescriptor());
    }

    /**
     * A catalog containing the atmosphere types alone.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }
}
