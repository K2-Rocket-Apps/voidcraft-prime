package dev.voidcraft.model.tractor;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * One tractor emitter class: its force, its reach, and its power scale, over the shared
 * {@link TractorBehaviour} (ADR-0072 D4, ADR-0081 D1).
 *
 * <p>Three classes ship, one per component grade (ADR-0070): {@link #LIGHT} for shuttles and small
 * hulls, {@link #STANDARD} for ordinary towing, {@link #CAPITAL} for a flagship's beam that grabs and
 * moves whole ships. {@code TractorTypes.tuningOf} picks one from the emitter's grade. Nothing else in
 * the simulation reads a grade: every force, range, cone and wattage is taken from the emitter's own
 * tuning, so several emitters of different classes on one target simply add.
 *
 * <p>1.5 MN out-pulls a maneuvering thruster (250 kN) and loses to a main engine's full burn
 * (2.5 MN): a disabled hull can be towed, and a hull under power can fight its way out
 * ({@code OVERSTRAINED}). A light beam's 0.5 MN loses to that engine at once; a capital beam's 12 MN out-pulls
 * it several times over. Whatever the class, the shared acceleration limit ({@link TractorBehaviour}) still
 * caps a beam at the lighter hull's mass times the Helm stick's 20 m/s².
 *
 * @param grade the class name, lower-case, for diagnostics
 * @param maxForceNewtons the emitter's force cap at full strength, power, health and range
 * @param rangeMetres the reach an engage may latch within
 * @param powerMultiplierPermille how this class's draw scales the shared wattage, 1000 = ×1
 * @param behaviour everything the classes share
 */
public record TractorTuning(
        String grade, double maxForceNewtons, double rangeMetres, int powerMultiplierPermille,
        TractorBehaviour behaviour) {

    /** The light emitter, for shuttles and small hulls: 0.5 MN, 64 m, half the standard draw (20–120 W). */
    public static final TractorTuning LIGHT =
            new TractorTuning("light", 500_000.0, 64.0, 500, TractorBehaviour.DEFAULT);

    /** The standard emitter: 1.5 MN, 96 m, 40–240 W. */
    public static final TractorTuning STANDARD =
            new TractorTuning("standard", 1_500_000.0, 96.0, 1000, TractorBehaviour.DEFAULT);

    /** The capital emitter, a flagship's: 12 MN, 160 m, six times the standard draw (240–1,440 W). */
    public static final TractorTuning CAPITAL =
            new TractorTuning("capital", 12_000_000.0, 160.0, 6_000, TractorBehaviour.DEFAULT);

    /** The supercapital emitter (ADR-0174): 60 MN, 224 m, twenty times the standard draw. */
    public static final TractorTuning SUPERCAPITAL =
            new TractorTuning("supercapital", 60_000_000.0, 224.0, 20_000, TractorBehaviour.DEFAULT);

    /** The strategic emitter (ADR-0174): 240 MN, 288 m, sixty times the standard draw. */
    public static final TractorTuning STRATEGIC =
            new TractorTuning("strategic", 240_000_000.0, 288.0, 60_000, TractorBehaviour.DEFAULT);

    public TractorTuning {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(behaviour, "behaviour");
        if (grade.isBlank()) {
            throw new IllegalArgumentException("grade must be named");
        }
        if (!(maxForceNewtons > 0.0) || !Double.isFinite(maxForceNewtons)) {
            throw new IllegalArgumentException("maxForceNewtons must be finite and positive");
        }
        if (!(rangeMetres > behaviour.minStandoffMetres()) || !Double.isFinite(rangeMetres)) {
            throw new IllegalArgumentException("range must be finite and longer than the minimum standoff");
        }
        if (powerMultiplierPermille <= 0) {
            throw new IllegalArgumentException("powerMultiplierPermille must be positive");
        }
    }

    /**
     * The tuning of one class: the one place a grade becomes a tractor's force, range and draw.
     *
     * @param grade the emitter's class
     * @return {@link #LIGHT}, {@link #STANDARD} or {@link #CAPITAL}
     */
    public static TractorTuning forGrade(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }

    /** @return the length past which a latched link breaks as {@code OUT_OF_RANGE} */
    public double breakRangeMetres() {
        return rangeMetres * behaviour.breakRangeFactor();
    }

    /** @return the length a push reels out to before it lets go */
    public double pushReleaseMetres() {
        return rangeMetres * behaviour.pushReleaseRangeFraction();
    }

    // -----------------------------------------------------------------------------------------------------------
    // Tractor v2: the emitter cycle and groups. Every number and every owner's choice is one line here.
    // -----------------------------------------------------------------------------------------------------------

    /** Owner's default: an armed emitter waits open (READY) instead of the arm being only a faster cold start. */
    public static final boolean READY_STATE = true;
    /** Owner's default: the warm window after a beam ends, ticks (5 s). */
    public static final int WARM_TICKS = 100;
    /** Owner's default: one warm re-latch per emitter per this many ticks (10 s); a second one charges quickly. */
    public static final int WARM_RELATCH_EVERY_TICKS = 200;
    /** A hull the ship held, or lost within this many ticks (5 s), is charged for with the quick start. */
    public static final int QUICK_WINDOW_TICKS = 100;
    /** Owner's default: a tripped emitter stays locked until its heat is this low. */
    public static final int TRIP_RESET_HEAT = 300;
    /** Owner's default: the modes auto re-latch defaults to on for; off for PUSH. */
    public static final Set<TractorMode> AUTO_RELATCH_MODES = Collections.unmodifiableSet(
            EnumSet.of(TractorMode.HOLD, TractorMode.PULL, TractorMode.TOW, TractorMode.DOCK));
    /** Owner's default: a cold emitter's standby draw, permille of its full draw (5%: 12 W standard). */
    public static final int COLD_DRAW_PERMILLE = 50;
    /** Booting draws half its full draw. */
    public static final int BOOTING_DRAW_PERMILLE = 500;
    /** Owner's default: READY draws a quarter. */
    public static final int READY_DRAW_PERMILLE = 250;
    /** Charging (and held at full charge for a sync latch) draws all of it. */
    public static final int CHARGING_DRAW_PERMILLE = 1000;
    /** Owner's default: WARM draws a quarter. */
    public static final int WARM_DRAW_PERMILLE = 250;
    /** Closing draws a quarter. */
    public static final int CLOSING_DRAW_PERMILLE = 250;
    /** Heat a charging emitter gains a tick; READY and WARM hold their heat, every other unlinked phase cools. */
    public static final int CHARGING_HEAT_PER_TICK = 5;
    /** A second strain-out on the same hull within this many ticks (10 s) is "Can't hold her". */
    public static final int CANT_HOLD_TICKS = 200;
    /** The longest a group holds charged helpers (and its warm lead) for the sync latch, ticks after the call. */
    public static final int SYNC_WAIT_TICKS = 20;
    /** The share of a beam's strain limit at which its group calls help and the beam shows amber (10 of 20). */
    public static final double GROUP_CALL_STRAIN_FRACTION = 0.5;
    /** A group links enough emitters that its need is at most this share of their combined cap. */
    public static final double GROUP_HEADROOM = 0.8;
    /** The most beams one ship puts on one hull. */
    public static final int MAX_LINKS_PER_TARGET = 6;
    /** How many emitters a group keeps waiting open as standbys. */
    public static final int STANDBYS_PER_GROUP = 1;
    /** Ticks between one standby starting to boot and the next. */
    public static final int STANDBY_STAGGER_TICKS = 3;
    /** A linked member this hot hands its share to a fresh emitter when one is free. */
    public static final int ROTATE_HEAT = 600;
    /** How long the old and the new beam hold together in a handover, ticks (1 s). */
    public static final int ROTATE_OVERLAP_TICKS = 20;
    /** After one beam of a group snaps, the others gain strain at this rate for {@link #ANTI_CASCADE_TICKS}. */
    public static final double ANTI_CASCADE_STRAIN_FACTOR = 0.5;
    /** How long the no-cascade rule lasts after a snap, ticks. */
    public static final int ANTI_CASCADE_TICKS = 10;
    /** How often a charging emitter's line to its hull is walked again, ticks; the fire uses the last walk. */
    public static final int AIM_CHECK_TICKS = 5;
    /** A ship's tractor level until her crew sets another (the spec's default). */
    public static final TractorAutoLevel DEFAULT_AUTO_LEVEL = TractorAutoLevel.AUTO_GROUP;
    /** The least time between two call-ins of one group, ticks: a call is answered before the next is made. */
    public static final int GROUP_CALL_EVERY_TICKS = 20;

    /** Auto catch tries the same listed ship again at most this often (1 s). */
    public static final int CATCH_RETRY_TICKS = 20;

    /** Owner's question 1, default: a group boots a standby only when the hull can fight back (thrust on, or the
     *  beams' ask at half their cap or more). False boots one for every group. */
    public static final boolean STANDBY_ONLY_WHEN_TARGET_FIGHTS = true;
    /** Owner's question 2, default: the {@code =} movie plays at the game's own speeds (2 m/s reels, 1 m/s dock);
     *  the camera stretches its shots by the reel's progress instead of the film's clock. */
    public static final boolean MOVIE_AT_GAME_SPEED = true;
    /** Owner's question 3, default: the Cosco's drop out of warp in the movie is a look over her standing hull,
     *  not a real warp. */
    public static final boolean MOVIE_ARRIVAL_IS_A_LOOK = true;
    /** Owner's question 4, default: {@code =} with nothing to watch offers operators (developer commands on) the
     *  three movie scenes; everyone else is told there is nothing to watch. */
    public static final boolean EQUALS_KEY_PICKER_FOR_OPERATORS = true;
    /** Owner's question 5, default: Auto catch takes only ships of the same owner or crew (or the same scenario). */
    public static final boolean AUTO_CATCH_OWN_SHIPS_ONLY = true;

    /**
     * This class's cycle timing (tractor v2).
     *
     * @return boot, charge, quick, closing and reach ticks
     */
    public TractorCycleTiming cycle() {
        return switch (grade) {
            case "light" -> TractorCycleTiming.LIGHT;
            case "capital" -> TractorCycleTiming.CAPITAL;
            case "supercapital" -> TractorCycleTiming.SUPERCAPITAL;
            case "strategic" -> TractorCycleTiming.STRATEGIC;
            default -> TractorCycleTiming.STANDARD;
        };
    }

    /**
     * What this class draws at full output: full strength at full range.
     *
     * @return watts
     */
    public int fullDrawWatts() {
        return fullDrawWatts(TractorEmitterExtension.MAX_STRENGTH_PERMILLE);
    }

    /**
     * What an emitter of this class set to a strength draws at full range: the base every phase's share is of, so a
     * crew that turns strength down turns the whole cycle's draw down with it.
     *
     * @param strengthPermille the emitter's strength setting
     * @return watts
     */
    public int fullDrawWatts(int strengthPermille) {
        return TractorPowerHeatMath.demandWatts(this, strengthPermille, rangeMetres);
    }

    /**
     * What this class draws in one phase of its cycle at full strength.
     *
     * @param phase the phase
     * @return watts, {@code 0} for a phase that draws nothing
     */
    public int phaseDrawWatts(TractorEmitterPhase phase) {
        return phaseDrawWatts(phase, TractorEmitterExtension.MAX_STRENGTH_PERMILLE);
    }

    /**
     * What this class draws in one phase of its cycle, watts; a linked phase draws by strength and length instead.
     *
     * @param phase the phase
     * @param strengthPermille the emitter's strength setting
     * @return watts, {@code 0} for a phase that draws nothing
     */
    public int phaseDrawWatts(TractorEmitterPhase phase, int strengthPermille) {
        int permille = switch (phase) {
            case COLD -> COLD_DRAW_PERMILLE;
            case BOOTING -> BOOTING_DRAW_PERMILLE;
            case READY -> READY_DRAW_PERMILLE;
            case CHARGING -> CHARGING_DRAW_PERMILLE;
            case WARM -> WARM_DRAW_PERMILLE;
            case CLOSING -> CLOSING_DRAW_PERMILLE;
            case OFFLINE, TRIPPED, NO_POWER, LATCHING, HOLDING -> 0;
        };
        return (int) Math.ceil(fullDrawWatts(strengthPermille) * permille / 1000.0);
    }
}
