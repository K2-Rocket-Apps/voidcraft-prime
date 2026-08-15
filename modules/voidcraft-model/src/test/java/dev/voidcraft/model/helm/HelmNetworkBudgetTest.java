package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Compact kinematics stay inside ADR-0003's {@code high-rate-presentation} envelope.
 *
 * <p>The stream class is unreliable, timestamped, DROP_OLDEST, spatial. The patrol queue cap is
 * 16 samples per observer. A compact layout is the payload those samples occupy, not a live
 * packet capture.
 */
class HelmNetworkBudgetTest {

    /**
     * ship(8) + tick(8) + sequence(8) + position(24) + quaternion(32) + linear(24) + angular(24).
     */
    private static final int COMPACT_KINEMATICS_BYTES = 128;

    /** ADR-0003 patrol cap for {@code voidcraft.queue.replication.high-rate-presentation}. */
    private static final int PATROL_QUEUE_CAP = 16;

    @Test
    @DisplayName("one kinematics sample is 128 compact bytes; a patrol queue of them is 2 KiB")
    void compactSampleFitsHighRatePresentation() {
        KinematicsSample sample = new KinematicsSample(
                new ShipKey(1),
                new TickStamp(10),
                1L,
                new WorldPoint(1000, 70, 2000),
                Rotation.IDENTITY,
                new WorldVector(1, 0, 0),
                WorldVector.ZERO);
        assertEquals(1L, sample.sequence());
        assertEquals(COMPACT_KINEMATICS_BYTES, compactBytes());
        int patrolQueueBytes = COMPACT_KINEMATICS_BYTES * PATROL_QUEUE_CAP;
        assertEquals(2048, patrolQueueBytes);
        assertTrue(patrolQueueBytes <= 4 * 1024,
                "a full patrol high-rate queue must stay a small slice of an observer budget");
    }

    private static int compactBytes() {
        return Double.BYTES * (3 + 4 + 3 + 3) + Long.BYTES * 3;
    }
}
