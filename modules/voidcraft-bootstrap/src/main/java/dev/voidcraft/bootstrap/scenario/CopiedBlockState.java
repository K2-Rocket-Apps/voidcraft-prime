package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.Set;

/**
 * Which of a block's state properties a ship copy carries and which it leaves for the new ship to work out (ADR-0144).
 *
 * <p>A copy carries what was <em>built</em>: the way a block faces, a stair's half and shape, a log's axis, the flight
 * style a pilot's chair was set to. It does not carry what the simulation <em>said</em>. Some of Voidcraft's own blocks
 * wear a property that is only a presentation of a component's runtime state, written by a server tick from what the
 * component last committed:
 *
 * <ul>
 * <li>{@code open} on the power breaker and the atmosphere door: whether the breaker or door component is open;</li>
 * <li>{@code heat} on the reactor core: its thermal band;</li>
 * <li>{@code load} on the power conduit: how hard it is carrying;</li>
 * <li>{@code alert_level} on every bridge console and command chair: the ship's alert;</li>
 * <li>{@code condition}, {@code motion} and {@code charge} on the transporter blocks: whether an installation is lit,
 * how far through a transport it is, and its capacitor (ADR-0152 Amendment 17);</li>
 * <li>{@code status} on the assembly core: the current scan presentation.</li>
 * </ul>
 *
 * <p>Carrying one onto a new ship would paint another ship's reactor heat or open breaker on a component that has
 * neither, until its own tick next rewrote it; the new ship's components are discovered afresh and project their own
 * state, exactly as a ship built from a blueprint does. They are dropped for blocks in Voidcraft's namespace only: an
 * {@code open} trapdoor from the base game is something somebody built.
 *
 * <p>The names are the properties' names in the block classes that declare them
 * ({@code PowerBreakerBlock.OPEN}, {@code AtmosphereDoorBlock.OPEN}, {@code ReactorCoreBlock.HEAT},
 * {@code PowerConduitBlock.LOAD}, {@code BridgeStationBlock.ALERT_LEVEL}, {@code BreachFieldBlock.PHASE},
 * {@code TransporterPadBlock.CONDITION}, {@code TransporterMachineBlock.MOTION},
 * {@code TransporterMachineBlock.CHARGE}), each documented there as a projection.
 * {@code CopiedBlockStateTest} reads the static {@code Property} fields of every Voidcraft {@code Block} class and
 * fails when one declares a property this class has not classified, so a new block cannot be copied by accident. A
 * property a block adds inline, with no static field to name it, is invisible to that test and has to be classified
 * by whoever adds it.
 */
final class CopiedBlockState {

    /** The namespace whose blocks may wear a projection. */
    static final String VOIDCRAFT = "voidcraft";

    /** The properties of Voidcraft blocks that only present runtime state; never carried. */
    static final Set<String> RUNTIME_PROJECTIONS = Set.of("open", "heat", "load", "alert_level", "phase",
            "condition", "motion", "charge", "signal", "glow", "status");

    /**
     * The configuration a Voidcraft block may carry besides its facing: set by a builder (the pilot's chair, a shield
     * emitter's {@code placed}, ADR-0048 Amendment 1) and read
     * by the simulation, never written by it.
     */
    static final Set<String> CONFIGURATION = Set.of("flight_style", "flight_comparison", "placed", "axis");

    private CopiedBlockState() {
    }

    /**
     * Whether a block is never copied at all, so its cell is empty in the copy.
     *
     * <p>An emergency breach field (ADR-0148) is energy the source ship's field system holds over a hole, not
     * something anybody built: a copy gets the hole, never the field, so a field can never be duplicated by copying
     * the ship it seals.
     *
     * @param type the block
     * @return true for blocks a copy leaves out
     */
    static boolean notCopied(BlockTypeId type) {
        return dev.voidcraft.domain.hullfield.HullFieldTypes.BREACH_FIELD_BLOCK.equals(type);
    }

    /**
     * The properties of a block that a copy places.
     *
     * @param type the block
     * @param properties every property the source block wore, besides its facing
     * @return those to place
     */
    static BlockProperties carried(BlockTypeId type, BlockProperties properties) {
        if (properties.isEmpty() || !VOIDCRAFT.equals(type.namespace())) {
            return properties;
        }
        return properties.without((name, value) -> RUNTIME_PROJECTIONS.contains(name));
    }
}
