package dev.voidcraft.domain.propulsion;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/**
 * The propulsion actuator component types Issue #12 registers.
 *
 * <p>Two types, one capability: a maneuvering thruster and a main engine are found by the same
 * {@link #PROPULSION_ACTUATOR} capability query and reduced by the same feasibility rules, which
 * is the issue's "share one model" requirement expressed as registry data. What separates them is
 * their extension payload — a main engine usually carries an alignment constraint — not a second
 * discovery path.
 *
 * <p>Both types require their extension: an actuator without a rating is not an actuator, and
 * {@code extensionRequired} makes the registry refuse the registration rather than let a
 * rating-less thruster contribute an undefined force.
 */
public final class ThrusterTypes {

    /** Small attitude/translation thruster. */
    public static final ComponentTypeId MANEUVERING_THRUSTER =
            new ComponentTypeId("voidcraft", "thruster/maneuvering");

    /** High-thrust, usually spinal, engine. */
    public static final ComponentTypeId MAIN_ENGINE =
            new ComponentTypeId("voidcraft", "thruster/main_engine");

    /** Declared by every propulsion actuator; the allocator's capability query. */
    public static final CapabilityId PROPULSION_ACTUATOR =
            new CapabilityId("voidcraft", "propulsion/actuator");

    private ThrusterTypes() {
    }

    /**
     * The maneuvering-thruster descriptor: required extension, locatable by capability query.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor maneuveringDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                MANEUVERING_THRUSTER,
                Set.of(PROPULSION_ACTUATOR),
                new ThrusterExtensionCodec(MANEUVERING_THRUSTER));
    }

    /**
     * The main-engine descriptor: required extension, locatable by the same capability query.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor mainEngineDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                MAIN_ENGINE,
                Set.of(PROPULSION_ACTUATOR),
                new ThrusterExtensionCodec(MAIN_ENGINE));
    }

    /**
     * A catalog containing both actuator types.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers both actuator types into an existing catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(maneuveringDescriptor());
        catalog.register(mainEngineDescriptor());
    }
}
