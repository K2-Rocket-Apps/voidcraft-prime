package dev.voidcraft.model.lifesupport;

import java.util.OptionalInt;

/**
 * The server's ledger of one player's suit tank (ADR-0107 D3), between the item it is written to and
 * {@link VacuumExposure}, which steps it.
 *
 * <p>The level lives here and reaches the item at most once every {@link #WRITE_EVERY_TICKS} ticks
 * and at every air/vacuum transition, because a stack whose tag changes is re-sent to its owner. A
 * review found the consequence: moving a suit copies its stack with the level last written, so
 * whatever was breathed since would come back with the copy, and two suits swapped faster than a
 * write never drained at all. The ledger therefore carries <b>the air not yet written as a debt</b>
 * and charges it to the next tank worn: a swap moves air between suits, and never makes or loses it.
 *
 * <p>Usage, once a tick: {@link #wear} when the worn chest stack changed (writing {@link #writeTo()}
 * to the old one first if it is still a live stack), then {@link #breathe} or, with the head under water,
 * {@link #underWater}, then {@link #dueWrite()}.
 * Pure and single-threaded.
 */
public final class SuitTankLedger {

    /** The most ticks of change the item may lag the ledger by. */
    public static final int WRITE_EVERY_TICKS = 20;

    private int tankTicks = VacuumExposure.NO_TANK;
    private int writtenTicks = VacuumExposure.NO_TANK;
    private int debt;
    private int unwrittenTicks;
    private int exposedTicks;
    private boolean lastBreathable = true;
    private boolean flipped;

    /** @return the tank level now, or {@link VacuumExposure#NO_TANK} */
    public int tankTicks() {
        return tankTicks;
    }

    /**
     * What to write to the stack being taken off, if it is still a live stack.
     *
     * @return the level, or empty when it already holds it or there is no tank
     */
    public OptionalInt writeTo() {
        if (tankTicks == VacuumExposure.NO_TANK || tankTicks == writtenTicks) {
            return OptionalInt.empty();
        }
        writtenTicks = tankTicks;
        unwrittenTicks = 0;
        return OptionalInt.of(tankTicks);
    }

    /**
     * The worn chest stack changed.
     *
     * @param previousWritten whether {@link #writeTo()} was written to the old stack; false when the
     *     old stack was emptied by a move that copied it away with its last written level
     * @param newLevel the new stack's recorded level, or {@link VacuumExposure#NO_TANK} for no tank
     * @return the level to write to the new stack, when the debt changed it
     */
    public OptionalInt wear(boolean previousWritten, int newLevel) {
        if (!previousWritten && tankTicks != VacuumExposure.NO_TANK && writtenTicks != VacuumExposure.NO_TANK) {
            debt += writtenTicks - tankTicks;
        }
        unwrittenTicks = 0;
        if (newLevel == VacuumExposure.NO_TANK) {
            tankTicks = VacuumExposure.NO_TANK;
            writtenTicks = VacuumExposure.NO_TANK;
            return OptionalInt.empty();
        }
        int charged = Math.max(0, Math.min(VacuumExposure.TANK_CAPACITY_TICKS, newLevel - debt));
        // What the clamp could not charge stays owed; what it could, is paid.
        debt -= newLevel - charged;
        tankTicks = charged;
        writtenTicks = newLevel;
        if (charged == newLevel) {
            return OptionalInt.empty();
        }
        writtenTicks = charged;
        return OptionalInt.of(charged);
    }

    /**
     * One tick of breathing.
     *
     * @param breathable whether the player's air is breathable
     * @param sealed whether all four suit pieces are worn
     * @return what {@link VacuumExposure} decided, including whether to hurt
     */
    public VacuumExposure.Step breathe(boolean breathable, boolean sealed) {
        return take(VacuumExposure.step(breathable, sealed, tankTicks, exposedTicks), breathable);
    }

    /**
     * One tick with the head under water.
     *
     * @param sealed whether all four suit pieces are worn
     * @return what {@link VacuumExposure} decided: never any harm
     */
    public VacuumExposure.Step underWater(boolean sealed) {
        return take(VacuumExposure.underWater(sealed, tankTicks), false);
    }

    private VacuumExposure.Step take(VacuumExposure.Step step, boolean breathable) {
        if (step.tankTicks() != tankTicks) {
            unwrittenTicks++;
        }
        flipped |= breathable != lastBreathable;
        lastBreathable = breathable;
        tankTicks = step.tankTicks();
        exposedTicks = step.exposedTicks();
        return step;
    }

    /**
     * Whether the item should be written now: once a second of change, at an air/vacuum transition,
     * and on reaching empty or full.
     *
     * @return the level to write, or empty
     */
    public OptionalInt dueWrite() {
        boolean edge = tankTicks == 0 || tankTicks == VacuumExposure.TANK_CAPACITY_TICKS;
        if (tankTicks == VacuumExposure.NO_TANK || tankTicks == writtenTicks
                || !(flipped || unwrittenTicks >= WRITE_EVERY_TICKS || edge)) {
            flipped = false;
            return OptionalInt.empty();
        }
        flipped = false;
        return writeTo();
    }
}
