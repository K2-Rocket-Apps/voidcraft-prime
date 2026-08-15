package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Compact kinematics stay inside ADR-0003's {@code high-rate-presentation} envelope.
 *
 * <p>The stream class is unreliable, timestamped, DROP_OLDEST, spatial. The patrol queue cap is
 * 16 samples per observer. This serializes one sample's compact fields; it is not a live packet
 * capture and does not include envelope overhead. Issue #49 owns the real queue.
 */
class HelmNetworkBudgetTest {

    /** ADR-0003 patrol cap for {@code voidcraft.queue.replication.high-rate-presentation}. */
    private static final int PATROL_QUEUE_CAP = 16;

    @Test
    @DisplayName("serializing one kinematics sample is 128 compact bytes; a patrol queue is 2 KiB")
    void compactSampleFitsHighRatePresentation() {
        KinematicsSample sample = new KinematicsSample(
                new ShipKey(1),
                new TickStamp(10),
                1L,
                new WorldPoint(1000, 70, 2000),
                Rotation.IDENTITY,
                new WorldVector(1, 0, 0),
                WorldVector.ZERO);
        int payloadBytes = serializedBytes(sample);
        assertEquals(128, payloadBytes);
        int patrolQueueBytes = payloadBytes * PATROL_QUEUE_CAP;
        assertEquals(2048, patrolQueueBytes);
        assertTrue(patrolQueueBytes <= 4 * 1024,
                "a full patrol high-rate queue must stay a small slice of an observer budget");
    }

    /**
     * ship(8) + tick(8) + sequence(8) + position(24) + quaternion(32) + linear(24) + angular(24).
     */
    private static int serializedBytes(KinematicsSample sample) {
        ByteBuffer buffer = ByteBuffer.allocate(256);
        buffer.putLong(sample.ship().value());
        buffer.putLong(sample.tick().tick());
        buffer.putLong(sample.sequence());
        buffer.putDouble(sample.position().x());
        buffer.putDouble(sample.position().y());
        buffer.putDouble(sample.position().z());
        buffer.putDouble(sample.orientation().x());
        buffer.putDouble(sample.orientation().y());
        buffer.putDouble(sample.orientation().z());
        buffer.putDouble(sample.orientation().w());
        buffer.putDouble(sample.linearVelocityMetresPerSecond().x());
        buffer.putDouble(sample.linearVelocityMetresPerSecond().y());
        buffer.putDouble(sample.linearVelocityMetresPerSecond().z());
        buffer.putDouble(sample.angularVelocityRadiansPerSecond().x());
        buffer.putDouble(sample.angularVelocityRadiansPerSecond().y());
        buffer.putDouble(sample.angularVelocityRadiansPerSecond().z());
        return buffer.position();
    }
}
