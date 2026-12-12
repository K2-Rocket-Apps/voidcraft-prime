package dev.voidcraft.contract.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

/** Issue #684: the jolt's bytes are strict both ways. */
final class CrewJoltWireTest {

    @Test
    void roundTrips() {
        var jolt = new CrewJoltWire.Jolt(21.45f, 4);
        assertEquals(jolt, CrewJoltWire.decode(CrewJoltWire.encode(jolt)));
        assertEquals(CrewJoltWire.BYTES, CrewJoltWire.encode(jolt).length);
    }

    @Test
    void refusesWhatIsNotOneJolt() {
        byte[] good = CrewJoltWire.encode(new CrewJoltWire.Jolt(3f, 1));
        byte[] wrongVersion = good.clone();
        wrongVersion[0] = 9;
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CrewJoltWire.decode(wrongVersion));
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CrewJoltWire.decode(new byte[5]));
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CrewJoltWire.decode(new byte[7]));
        for (float felt : new float[] {Float.NaN, -1f, 2000f}) {
            byte[] bad = ByteBuffer.allocate(6).put((byte) 1).putFloat(felt).put((byte) 2).array();
            assertThrows(MalformedCollisionEventPayloadException.class, () -> CrewJoltWire.decode(bad));
        }
        for (int tier : new int[] {0, 5, 255}) {
            byte[] bad = ByteBuffer.allocate(6).put((byte) 1).putFloat(4f).put((byte) tier).array();
            assertThrows(MalformedCollisionEventPayloadException.class, () -> CrewJoltWire.decode(bad));
        }
    }
}
