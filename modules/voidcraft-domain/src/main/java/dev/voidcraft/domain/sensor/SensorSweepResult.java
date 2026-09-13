package dev.voidcraft.domain.sensor;

/**
 * What one tick of sweeping did, for diagnostics and for the scale tests.
 *
 * <p>Counted rather than logged: these are the numbers a benchmark asserts a ceiling on, and the
 * numbers a developer needs when a contact will not acquire. Separating candidates considered from
 * returns produced is what distinguishes "the sweep never looked at that hull" from "it looked and
 * the return was too weak", which are different bugs.
 *
 * @param shipsSwept how many ships ran a sweep
 * @param arraysSwept how many individual arrays took a return
 * @param candidatesConsidered how many candidate hulls were evaluated
 * @param returnsProduced how many candidate hulls produced a detection for at least one observer
 * @param observationsApplied how many observations the ledger accepted
 * @param observationsRefused how many the ledger refused, budget included
 * @param observationsSkipped how many were shallower than the observer already held
 * @param analysesRecorded how many deep scans resolved a subsystem mapping
 */
public record SensorSweepResult(
        int shipsSwept,
        int arraysSwept,
        int candidatesConsidered,
        int returnsProduced,
        int observationsApplied,
        int observationsRefused,
        int observationsSkipped,
        int analysesRecorded) {

    /** A tick in which no ship was due to sweep. */
    public static final SensorSweepResult IDLE = new SensorSweepResult(0, 0, 0, 0, 0, 0, 0, 0);
}
