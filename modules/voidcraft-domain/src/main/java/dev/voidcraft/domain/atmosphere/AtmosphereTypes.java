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

    /** The one atmosphere component type: a door whose commanded position is authoritative. */
    public static final ComponentTypeId DOOR = new ComponentTypeId("voidcraft", "atmosphere/door");

    /** Declared by the door type; the topology system's capability query. */
    public static final CapabilityId DOOR_CONTROLLABLE =
            new CapabilityId("voidcraft", "atmosphere/door_controllable");

    /** Ordinary sealed hull. */
    public static final BlockTypeId HULL_PLATING = new BlockTypeId("voidcraft", "hull_plating");

    /** Bulkhead-grade sealed hull; Issue #29's blast policy finds it by the bulkhead flag. */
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

    private AtmosphereTypes() {
    }

    /**
     * Whether a component type participates in compartment topology.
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

    /**
     * Registers the door type into an existing catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(doorDescriptor());
    }

    /**
     * A catalog containing the door type alone.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }
}
