package dev.voidcraft.model.tractor;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One tractor emitter's state as a watching client may know it (tractor v2): enough to draw the emitter
 * opening, charging, holding, straining, overheating and folding, and to word its console line.
 *
 * <p><b>Units.</b> Ticks are Voidcraft simulation ticks (20 a second). {@code phaseTicks} is how long the
 * current timed phase lasts in all; {@code elapsedTicks} how much of it had run when the server took the
 * sample, so a client counts on from there by its own clock and the bar moves smoothly between packets.
 * An untimed phase carries {@code 0} for both. Strain is in twentieths of the link's limit, the console's
 * "STRAIN 14/20"; heat is the emitter's own heat, 0 to 1000 (warn 600, damage 800, trip 900).
 *
 * <p><b>What is deliberately absent:</b> no {@code ShipKey}, no component key, no watts, no force, no fault
 * code and no target. The emitter is named by its cell in its own ship's model space, which is the block
 * position of its block in the shipyard; its hull is named by the packet that carries it.
 *
 * @param cell the emitter block's cell, ship-local (its shipyard block position)
 * @param grade 0 light, 1 standard, 2 capital, 3 supercapital, 4 strategic
 * @param phase where it is in its cycle
 * @param phaseTicks the timed phase's whole length, ticks; {@code 0} when untimed
 * @param elapsedTicks ticks of it already run when sampled, {@code 0..phaseTicks}
 * @param mode what its beam is doing while one is out or what it is charging for; {@link TractorMode#RELEASE}
 *     when nothing
 * @param groupId the group it belongs to aboard its ship, {@code 1..255}; {@code 0} when none
 * @param flags {@link #QUICK}, {@link #STAY_ARMED}, {@link #LEAD}, {@link #AUTO_RELATCH}, {@link #CANT_HOLD},
 *     {@link #STANDBY}, {@link #CALLED}, {@link #SYNC_HOLD}
 * @param strainTwentieths {@code 0..20}
 * @param heat {@code 0..1000}
 */
public record TractorEmitterSample(
        BlockCell cell,
        int grade,
        TractorEmitterPhase phase,
        int phaseTicks,
        int elapsedTicks,
        TractorMode mode,
        int groupId,
        int flags,
        int strainTwentieths,
        int heat) {

    /** The charge (or boot) is the quick start's: the hull is already held or was just lost. */
    public static final int QUICK = 1;
    /** The crew's Stay armed switch is on: it waits READY instead of folding. */
    public static final int STAY_ARMED = 1 << 1;
    /** It leads its group. */
    public static final int LEAD = 1 << 2;
    /** Auto re-latch is in effect for it (the crew's switch, or the default for its mode). */
    public static final int AUTO_RELATCH = 1 << 3;
    /** Its group gave up on the hull: "Can't hold her". */
    public static final int CANT_HOLD = 1 << 4;
    /** It waits open as its group's standby. */
    public static final int STANDBY = 1 << 5;
    /** Its group called it in to help. */
    public static final int CALLED = 1 << 6;
    /** It is at full charge, held for the group's sync latch. */
    public static final int SYNC_HOLD = 1 << 7;

    /** The highest grade index. */
    public static final int MAX_GRADE = 4;
    /** The longest timed phase the wire carries, ticks. */
    public static final int MAX_PHASE_TICKS = 0xFFFF;
    /** The strain at which a link breaks, in the wire's twentieths. */
    public static final int STRAIN_SCALE = 20;
    /** The hottest an emitter can be. */
    public static final int MAX_HEAT = 1000;

    public TractorEmitterSample {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(mode, "mode");
        if (grade < 0 || grade > MAX_GRADE) {
            throw new IllegalArgumentException("grade must be 0.." + MAX_GRADE + ", got " + grade);
        }
        if (phaseTicks < 0 || phaseTicks > MAX_PHASE_TICKS) {
            throw new IllegalArgumentException("phaseTicks out of range: " + phaseTicks);
        }
        if (elapsedTicks < 0 || elapsedTicks > phaseTicks) {
            throw new IllegalArgumentException("elapsedTicks must be 0.." + phaseTicks + ", got " + elapsedTicks);
        }
        if (groupId < 0 || groupId > 255) {
            throw new IllegalArgumentException("groupId must be 0..255, got " + groupId);
        }
        if (flags < 0 || flags > 0xFF) {
            throw new IllegalArgumentException("flags must fit a byte, got " + flags);
        }
        if (strainTwentieths < 0 || strainTwentieths > STRAIN_SCALE) {
            throw new IllegalArgumentException("strain must be 0.." + STRAIN_SCALE + ", got " + strainTwentieths);
        }
        if (heat < 0 || heat > MAX_HEAT) {
            throw new IllegalArgumentException("heat must be 0.." + MAX_HEAT + ", got " + heat);
        }
    }

    /**
     * A folded, cold emitter: what a client assumes of any emitter it was told nothing about.
     *
     * @param cell the cell
     * @param grade the grade index
     * @return the sample
     */
    public static TractorEmitterSample cold(BlockCell cell, int grade) {
        return new TractorEmitterSample(cell, grade, TractorEmitterPhase.COLD, 0, 0, TractorMode.RELEASE, 0, 0, 0, 0);
    }

    /**
     * Whether a flag is set.
     *
     * @param flag one of the flag constants
     * @return whether it is set
     */
    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    /**
     * How far through its timed phase the emitter is, counting on from the sample by the client's own clock.
     *
     * @param ticksSinceSample ticks (may be fractional) since the sample was taken
     * @return {@code 0..1}; {@code 1} for an untimed phase
     */
    public double progress(double ticksSinceSample) {
        if (phaseTicks <= 0) {
            return 1.0;
        }
        double run = elapsedTicks + Math.max(0.0, ticksSinceSample);
        return Math.max(0.0, Math.min(1.0, run / phaseTicks));
    }

    /**
     * How many ticks are left of its timed phase.
     *
     * @param ticksSinceSample ticks since the sample was taken
     * @return ticks left, never negative; {@code 0} for an untimed phase
     */
    public double remainingTicks(double ticksSinceSample) {
        if (phaseTicks <= 0) {
            return 0.0;
        }
        return Math.max(0.0, phaseTicks - elapsedTicks - Math.max(0.0, ticksSinceSample));
    }

    /**
     * Strain as a fraction of the breaking limit.
     *
     * @return {@code 0..1}
     */
    public double strainFraction() {
        return strainTwentieths / (double) STRAIN_SCALE;
    }

    /**
     * Whether this sample would draw or read differently from another: the change test the publisher sends on.
     * The elapsed count is left out, because it moves every tick and the client counts it on by itself.
     *
     * @param other the last sample sent
     * @return whether it differs in anything but elapsed time
     */
    public boolean differsFrom(TractorEmitterSample other) {
        return other == null || !cell.equals(other.cell) || grade != other.grade || phase != other.phase
                || phaseTicks != other.phaseTicks || mode != other.mode || groupId != other.groupId
                || flags != other.flags || strainTwentieths != other.strainTwentieths || heat != other.heat;
    }

    /**
     * Strain in the wire's twentieths, rounded down, from a link's strain and limit.
     *
     * @param strain the link's accumulated strain
     * @param limit the strain that breaks it
     * @return {@code 0..20}
     */
    public static int strainTwentiethsOf(double strain, double limit) {
        if (!(limit > 0.0) || !Double.isFinite(strain)) {
            return strain > 0.0 ? STRAIN_SCALE : 0;
        }
        return (int) Math.max(0, Math.min(STRAIN_SCALE, Math.floor(strain / limit * STRAIN_SCALE)));
    }

    /**
     * Heat as the wire carries it: whole units, clamped, rounded down to tens so a cooling emitter is not sent
     * every tick.
     *
     * @param heat the live heat
     * @return {@code 0..1000}, a multiple of ten
     */
    public static int heatOf(double heat) {
        if (!Double.isFinite(heat)) {
            return MAX_HEAT;
        }
        int whole = (int) Math.max(0, Math.min(MAX_HEAT, Math.floor(heat)));
        return whole - whole % 10;
    }
}
