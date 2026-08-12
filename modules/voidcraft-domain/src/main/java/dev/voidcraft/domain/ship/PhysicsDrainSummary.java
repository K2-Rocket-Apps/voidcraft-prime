package dev.voidcraft.domain.ship;

/**
 * What one phase P1 drain of a ship's result ring produced.
 *
 * <p>The dropped count is not diagnostic decoration. ADR-0002's result ring is bounded and drops
 * the oldest superseded frame when it overflows, and requires physics frame rejections to be
 * metered by reason. A drain that silently discarded frames would make a starving physics bridge
 * look identical to a healthy idle one.
 *
 * @param delivered how many frames reached the consumer
 * @param droppedBySupersession how many the ring discarded before the drain because newer frames
 *     arrived faster than the game thread consumed them
 */
public record PhysicsDrainSummary(int delivered, int droppedBySupersession) {

    /** A drain that found nothing, which is what an idle or unloaded ship produces. */
    public static final PhysicsDrainSummary EMPTY = new PhysicsDrainSummary(0, 0);

    public PhysicsDrainSummary {
        if (delivered < 0) {
            throw new IllegalArgumentException("delivered must not be negative, got " + delivered);
        }
        if (droppedBySupersession < 0) {
            throw new IllegalArgumentException(
                    "droppedBySupersession must not be negative, got " + droppedBySupersession);
        }
    }
}
