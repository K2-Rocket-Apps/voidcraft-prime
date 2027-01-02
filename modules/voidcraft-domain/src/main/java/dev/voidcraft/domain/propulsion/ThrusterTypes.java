package dev.voidcraft.domain.propulsion;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import java.util.Objects;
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

    /**
     * A ventral lift engine: a main engine's thrust with no alignment cone, mounted to carry a
     * hull's weight. A main engine is admitted only when the maneuver points along it, which is
     * right for a spinal engine and wrong for one whose whole job is holding the ship up under
     * every maneuver, so the lift engine is its own type rather than a main engine turned over.
     */
    public static final ComponentTypeId LIFT_ENGINE =
            new ComponentTypeId("voidcraft", "thruster/lift_engine");

    /**
     * A swivel engine (ADR-0197): two main engines' thrust and draw, through a nozzle that turns to wherever the
     * push is needed, anywhere but back into its mount. Only the prototype Endeavour carries any.
     */
    public static final ComponentTypeId SWIVEL_ENGINE =
            new ComponentTypeId("voidcraft", "thruster/swivel_engine");

    /** Declared by every propulsion actuator; the allocator's capability query. */
    public static final CapabilityId PROPULSION_ACTUATOR =
            new CapabilityId("voidcraft", "propulsion/actuator");

    /**
     * The block a placed maneuvering thruster is.
     *
     * <p>{@code voidcraft:thruster} rather than a new {@code thruster_maneuvering}:
     * {@code ProductionMaterialCatalog} has priced a {@code voidcraft:thruster} as a ship system
     * since Issue #24, and minting a parallel id would have left the one the damage model already
     * knows about pointing at nothing.
     */
    public static final BlockTypeId MANEUVERING_THRUSTER_BLOCK =
            new BlockTypeId("voidcraft", "thruster");

    /** The block a placed main engine is. */
    public static final BlockTypeId MAIN_ENGINE_BLOCK =
            new BlockTypeId("voidcraft", "main_engine");

    /** The block a placed lift engine is; its nozzle faces where the exhaust goes, usually down. */
    public static final BlockTypeId LIFT_ENGINE_BLOCK =
            new BlockTypeId("voidcraft", "lift_engine");

    /** The block a placed swivel engine is; its facing is the way it stands off the hull. */
    public static final BlockTypeId SWIVEL_ENGINE_BLOCK =
            new BlockTypeId("voidcraft", "swivel_engine");

    /** A swivel engine is a prototype, built in one class. */
    public static final Set<ComponentGrade> SWIVEL_GRADES = Set.of(ComponentGrade.STANDARD);

    /**
     * The classes every actuator family is built in (Issue #271): all three. Each family's light
     * and capital blocks are {@code GradedBlocks.variant} of its standard block.
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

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
                new ThrusterExtensionCodec(MANEUVERING_THRUSTER)).withSupportedGrades(GRADES);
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
                new ThrusterExtensionCodec(MAIN_ENGINE)).withSupportedGrades(GRADES);
    }

    /**
     * The lift-engine descriptor: required extension, locatable by the same capability query.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor liftEngineDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                LIFT_ENGINE,
                Set.of(PROPULSION_ACTUATOR),
                new ThrusterExtensionCodec(LIFT_ENGINE)).withSupportedGrades(GRADES);
    }

    /**
     * The swivel-engine descriptor: required extension, locatable by the same capability query.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor swivelEngineDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                SWIVEL_ENGINE,
                Set.of(PROPULSION_ACTUATOR),
                new ThrusterExtensionCodec(SWIVEL_ENGINE)).withSupportedGrades(SWIVEL_GRADES);
    }

    /**
     * Which rating family an actuator type is.
     *
     * @param type one of the actuator types
     * @return its family
     * @throws IllegalArgumentException for any other type
     */
    public static ThrusterRatings.Family familyOf(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        if (MANEUVERING_THRUSTER.equals(type)) {
            return ThrusterRatings.Family.MANEUVERING_THRUSTER;
        }
        if (MAIN_ENGINE.equals(type)) {
            return ThrusterRatings.Family.MAIN_ENGINE;
        }
        if (LIFT_ENGINE.equals(type)) {
            return ThrusterRatings.Family.LIFT_ENGINE;
        }
        if (SWIVEL_ENGINE.equals(type)) {
            return ThrusterRatings.Family.SWIVEL_ENGINE;
        }
        throw new IllegalArgumentException(type + " is not a propulsion actuator");
    }

    /**
     * The watts one operational actuator draws (Issue #271): {@link ThrusterRatings#demandWatts} by
     * its family and class. Every standard actuator draws the 8 W every actuator drew before
     * classes, and so does any actuator type this package does not author, rather than failing a
     * power solve over a record it cannot classify.
     *
     * @param record an actuator's live record
     * @return watts
     */
    public static int demandWatts(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        boolean swivel = SWIVEL_ENGINE.equals(record.typeId());
        if (record.grade() == ComponentGrade.STANDARD && !swivel || !isActuatorType(record.typeId())) {
            return ThrusterRatings.demandWatts(ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.STANDARD);
        }
        return ThrusterRatings.demandWatts(familyOf(record.typeId()), record.grade());
    }

    /**
     * What the Helm's engine pips do to one actuator (ADR-0098): the multiplier on its rated thrust and on the
     * watts it asks for.
     *
     * <p>Above a balanced engine share ({@code enginesFactor > 1}) every actuator is multiplied by the factor.
     * Below it every actuator <i>except a lift engine</i> is, so that taking power from the engines makes her
     * slower and cheaper to run, and never costs her the lift that carries her weight. A balanced share is exactly
     * {@code 1}.
     *
     * @param type the actuator's component type
     * @param enginesFactor the engines' factor, pips over four
     * @return the multiplier, {@code 1} when the pips do nothing to this actuator
     */
    public static double enginePipScale(ComponentTypeId type, double enginesFactor) {
        Objects.requireNonNull(type, "type");
        if (enginesFactor >= 1.0) {
            return enginesFactor;
        }
        return LIFT_ENGINE.equals(type) ? 1.0 : enginesFactor;
    }

    /**
     * Whether a component type is one of the propulsion actuators this package authors.
     *
     * @param type the type
     * @return true for a maneuvering thruster, a main engine, a lift engine or a swivel engine
     */
    public static boolean isActuatorType(ComponentTypeId type) {
        return MANEUVERING_THRUSTER.equals(type) || MAIN_ENGINE.equals(type) || LIFT_ENGINE.equals(type)
                || SWIVEL_ENGINE.equals(type);
    }

    /**
     * A catalog containing every actuator type.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers every actuator type into an existing catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(maneuveringDescriptor());
        catalog.register(mainEngineDescriptor());
        catalog.register(liftEngineDescriptor());
        catalog.register(swivelEngineDescriptor());
    }
}
