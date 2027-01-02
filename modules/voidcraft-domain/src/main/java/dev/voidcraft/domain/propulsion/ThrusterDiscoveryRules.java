package dev.voidcraft.domain.propulsion;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentDiscoveryRule;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed thruster or main engine becomes an actuator the control allocator can command.
 *
 * <p>ADR-0010 D1 left the discovery catalog empty on purpose and said "a later gameplay issue
 * registers its block rule together with the real type it implements". This is that, for Issue
 * #12's two actuator types. Until it existed, every thruster in the repository came from
 * {@code /voidcraftdev fixture install}, so a player-built ship could not move at all.
 *
 * <p><b>Orientation is the substance of this class.</b> Everything else here is a constant. A
 * placed block has a {@link BlockFacing}; an actuator has a ship-local thrust axis; those are
 * values in two different coordinate spaces and {@link BlockFacingAxes} is the named boundary
 * between them, per AGENTS.md. The negation is this class's own decision and
 * {@link #thrustAxisOf} is where it is taken: <b>the block's facing is where the exhaust goes</b>,
 * which is what a player sees when they aim a nozzle, and {@code ActuatorDescriptor} is explicit
 * that its direction "is the direction of force on the ship, not the exhaust direction". So a
 * thruster whose nozzle faces aft pushes the hull forward, and the plume
 * ({@code ActuatorPlumeSample#exhaustDirection}) comes back out of the face the player pointed.
 *
 * <p><b>A sample with no facing is refused.</b> {@link ThrusterTypes} builds both descriptors with
 * {@code withRequiredExtension}, so an actuator without a rating is not an actuator — and an
 * actuator without an axis is worse, because a default axis is a number nobody chose that the
 * allocator will nonetheless push a hull with. {@link ComponentDiscoveryRule} admits a refusal for
 * exactly this, and the cell is then treated as though no rule were registered for it at all.
 */
public final class ThrusterDiscoveryRules {

    /**
     * Rated thrust of a freshly placed maneuvering thruster, in newtons.
     *
     * <p>Uniform within a class, and deliberately so: per-block rating variation was later content,
     * exactly as {@code PowerDiscoveryRules} said for watts, and Issue #271's classes are that
     * content — this is the standard class, and {@link ThrusterRatings} holds the light (100 kN)
     * and capital (4 MN) ratings beside it. The number is sized off the one hull mass this
     * repository has actually measured. {@code scripts/helm-flight-smoke.sh} records a 7x7 plate
     * at 122 500 kg — 2 500 kg per block — so 250 kN holds about ten such blocks against one
     * gravity. That makes the build rule a player can discover by building: roughly one
     * maneuvering thruster per ten blocks of structure to hover, and more to manoeuvre. A rating
     * that could lift its own block and no more would make a hull of them a decoration, and the
     * defect {@code helm-flight-smoke.sh} exists to catch was precisely a bank too small to move
     * its own ship.
     */
    public static final double MANEUVERING_MAX_THRUST_NEWTONS = ThrusterRatings.maxThrustNewtons(
            ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.STANDARD);

    /**
     * Rated thrust of a freshly placed main engine, in newtons.
     *
     * <p>Ten maneuvering thrusters in one block, which is what makes a main engine worth the
     * cell it costs and worth the alignment constraint it carries.
     */
    public static final double MAIN_ENGINE_MAX_THRUST_NEWTONS = ThrusterRatings.maxThrustNewtons(
            ThrusterRatings.Family.MAIN_ENGINE, ComponentGrade.STANDARD);

    /**
     * The half-angle of a main engine's admission cone, in radians.
     *
     * <p>Fifteen degrees, matching the spinal cone ADR-0014's own alignment tests use. A main
     * engine participates only when the demanded linear force lies within this of its axis:
     * outside it — including a pure-torque demand — the allocator excludes it with
     * {@code ALIGNMENT_EXCLUDED} rather than firing a spinal engine to trim yaw.
     */
    public static final double MAIN_ENGINE_CONE_RADIANS = Math.toRadians(15);

    /**
     * Rated thrust of a freshly placed lift engine, in newtons: a main engine's, because it is the
     * same machine mounted to hold a hull up. It carries no alignment cone (see
     * {@link ThrusterTypes#LIFT_ENGINE}), so it answers weight support and vertical maneuvers
     * whatever else the pilot is asking for.
     */
    public static final double LIFT_ENGINE_MAX_THRUST_NEWTONS = MAIN_ENGINE_MAX_THRUST_NEWTONS;

    /**
     * Structural hit points every freshly placed standard actuator starts with; a light or capital
     * one starts at its class's {@link ComponentGrade#freshHealth()}.
     */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    /**
     * What a placed or broken actuator invalidates.
     *
     * <p>{@link InvalidationTopic#PROPULSION_STATE} because {@code PropulsionSystem} caches the
     * actuator set per ship and that cache is exactly what a new thruster falsifies — it is the
     * topic the propulsion system journals its own solves under, so it is the one this rule names
     * rather than the one that happened to be convenient. {@link InvalidationTopic#POWER_TOPOLOGY}
     * as well, and not as decoration: ADR-0016 attaches an actuator to a network by adjacency, so
     * a thruster appearing beside a conduit changes the power graph's load, and one appearing
     * beside nothing is unpowered and has to be seen to be so.
     */
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.PROPULSION_STATE, InvalidationTopic.POWER_TOPOLOGY);

    private ThrusterDiscoveryRules() {
    }

    /**
     * Registers every actuator block rule into a discovery catalog: the three families, each in
     * every class {@link ThrusterTypes#GRADES} names (Issue #271).
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(
                catalog,
                ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                ThrusterTypes.GRADES,
                ThrusterTypes.MANEUVERING_THRUSTER,
                TOPICS,
                (sample, grade) -> discover(sample, ThrusterTypes.MANEUVERING_THRUSTER, grade));
        GradedBlocks.register(
                catalog,
                ThrusterTypes.MAIN_ENGINE_BLOCK,
                ThrusterTypes.GRADES,
                ThrusterTypes.MAIN_ENGINE,
                TOPICS,
                (sample, grade) -> discover(sample, ThrusterTypes.MAIN_ENGINE, grade));
        GradedBlocks.register(
                catalog,
                ThrusterTypes.LIFT_ENGINE_BLOCK,
                ThrusterTypes.GRADES,
                ThrusterTypes.LIFT_ENGINE,
                TOPICS,
                (sample, grade) -> discover(sample, ThrusterTypes.LIFT_ENGINE, grade));
        GradedBlocks.register(
                catalog,
                ThrusterTypes.SWIVEL_ENGINE_BLOCK,
                ThrusterTypes.SWIVEL_GRADES,
                ThrusterTypes.SWIVEL_ENGINE,
                TOPICS,
                (sample, grade) -> discover(sample, ThrusterTypes.SWIVEL_ENGINE, grade));
    }

    /**
     * The ship-local direction of force on the hull produced by a thruster placed this way.
     *
     * <p>This is the conversion the issue calls a named, tested boundary, and the negation is the
     * whole of it: {@link BlockFacingAxes} relabels a block-space facing onto ship axes, and this
     * says which end of that axis the force is on. Public because the parity tests, the fixture
     * oracle, and anything that has to state a layout in facings all need the same answer, and a
     * second copy of "aft nozzle means forward push" is how a fleet ends up flying backwards.
     *
     * @param nozzleFacing the way the placed block points, which is where its exhaust goes
     * @return the unit ship-local direction of the force on the hull
     */
    public static ModelVector thrustAxisOf(BlockFacing nozzleFacing) {
        return BlockFacingAxes.opposedShipLocalAxis(nozzleFacing);
    }

    /**
     * The extension a freshly placed actuator of one type starts with.
     *
     * <p>Exposed so a test or a fixture can build the actuator a player would actually get rather
     * than one tuned to pass. A main engine carries the alignment cone; a maneuvering thruster
     * carries none, because a maneuvering thruster exists precisely to answer demands off its own
     * axis.
     *
     * @param typeId one of the two actuator types
     * @param thrustAxis the ship-local direction of force, used as the main engine's cone axis
     * @return the payload a rule would author
     */
    public static ThrusterExtension defaultExtension(ComponentTypeId typeId, ModelVector thrustAxis) {
        return defaultExtension(typeId, thrustAxis, ComponentGrade.STANDARD);
    }

    /**
     * The extension a freshly placed actuator of one type and class starts with: the class's
     * {@link ThrusterRatings#maxThrustNewtons} rating, and for a main engine the same 15-degree
     * cone in every class.
     *
     * @param typeId one of the three actuator types
     * @param thrustAxis the ship-local direction of force
     * @param grade the placed block's class
     * @return the payload a rule would author
     */
    public static ThrusterExtension defaultExtension(
            ComponentTypeId typeId, ModelVector thrustAxis, ComponentGrade grade) {
        boolean mainEngine = typeId.equals(ThrusterTypes.MAIN_ENGINE);
        double rating = ThrusterRatings.maxThrustNewtons(ThrusterTypes.familyOf(typeId), grade);
        return new ThrusterExtension(
                typeId,
                rating,
                ActuatorControlState.ENABLED,
                // Unpowered until the power allocator says otherwise. ADR-0016 attaches actuators
                // to networks by adjacency, and a thruster bolted to bare hull is attached to
                // nothing; starting at 1.0 would let a placed block push a ship for one tick on a
                // supply it never had.
                0.0,
                0.0,
                mainEngine
                        ? Optional.of(AlignmentConstraint.along(thrustAxis, MAIN_ENGINE_CONE_RADIANS))
                        : Optional.empty());
    }

    private static Optional<DiscoveredComponent> discover(
            BlockSample sample, ComponentTypeId type, ComponentGrade grade) {
        Optional<BlockFacing> facing = sample.facing();
        if (facing.isEmpty()) {
            // No facing, no axis, no actuator. See the class note: refusing is the honest answer.
            return Optional.empty();
        }
        ModelVector thrustAxis = thrustAxisOf(facing.orElseThrow());
        return Optional.of(new DiscoveredComponent(
                type,
                new ComponentPlacement(sample.cell(), thrustAxis),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(defaultExtension(type, thrustAxis, grade)),
                grade));
    }

    /**
     * Whether a block type is one this class registers, in any class.
     *
     * @param block the block type
     * @return true when placing it authors an actuator
     */
    public static boolean isActuatorBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.GRADES)
                || GradedBlocks.isVariantOf(block, ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.GRADES)
                || GradedBlocks.isVariantOf(block, ThrusterTypes.LIFT_ENGINE_BLOCK, ThrusterTypes.GRADES)
                || block.equals(ThrusterTypes.SWIVEL_ENGINE_BLOCK);
    }
}
