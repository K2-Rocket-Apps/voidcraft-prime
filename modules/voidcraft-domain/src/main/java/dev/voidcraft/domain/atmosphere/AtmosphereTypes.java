package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/**
 * The blocks Issue #28 gives atmosphere meaning to, and the one component type among them.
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
     * @param typeId the component type
     * @return true for the door type
     */
    public static boolean isAtmosphereType(ComponentTypeId typeId) {
        return DOOR.equals(typeId);
    }

    /** The descriptor for the door type: required extension, locatable by capability query. */
    public static ComponentTypeDescriptor doorDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                DOOR, Set.of(DOOR_CONTROLLABLE), new DoorExtensionCodec());
    }

    /** The descriptor for the life-support type. */
    public static ComponentTypeDescriptor lifeSupportDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                LIFE_SUPPORT, Set.of(LIFE_SUPPORT_UNIT), new LifeSupportExtensionCodec());
    }

    /**
     * Registers both atmosphere types into an existing catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(doorDescriptor());
        catalog.register(lifeSupportDescriptor());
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
