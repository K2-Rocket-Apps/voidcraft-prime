package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.HullSource;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

/**
 * Issue #337 changed the generator so a second hull could use it. The Cosco's output must not have moved: the
 * digests below cover every block's position, type and facing in section order, at the test length, at a length
 * in between and at her design length, and equal the digests of the generator as it stood before the Tempest
 * (commit {@code 0b7291f}), which were taken by compiling that commit and running the same digest over it. A
 * change that moves one block of the Cosco at those lengths fails here, whatever else still passes.
 *
 * <p>The digest feeds every coordinate, the type's hash and the facing as whole integers; an earlier version fed
 * {@code CRC32.update(int)}, which keeps only the low byte, so two coordinates 256 apart looked the same.
 *
 * <p>If a deliberate change to the Cosco makes these fail, say so in the change and re-take them from the new
 * generator; they are a tripwire on accident, not a ban on change. The Tempest's is pinned the same way.
 */
class CoscoOutputPinTest {

    private static long[] digest(int length) {
        return digest(new CoscoHull(length));
    }

    private static long[] digest(CoscoHull hull) {
        CRC32 crc = new CRC32();
        ByteBuffer buffer = ByteBuffer.allocate(17);
        long[] blocks = new long[1];
        for (HullSource.SectionKey key : hull.sections()) {
            hull.fillSection(key, (x, y, z, type, facing) -> {
                buffer.clear();
                buffer.putInt(x).putInt(y).putInt(z).putInt(type.toString().hashCode())
                        .put((byte) (int) facing.map(f -> f.ordinal() + 1).orElse(0));
                buffer.flip();
                crc.update(buffer);
                blocks[0]++;
            });
        }
        assertEquals(hull.blockCount(), blocks[0], "the hull reports the blocks it emits");
        return new long[] {blocks[0], crc.getValue()};
    }

    @Test
    void theCoscoAtTheTestLengthIsBlockForBlockWhatItWas() {
        long[] d = digest(CoscoSpec.TEST_LENGTH);
        assertEquals(124_543L, d[0], "blocks at length 200");
        assertEquals(0x158f4a7dL, d[1], "digest at length 200");
    }

    @Test
    void theCoscoBetweenTheTwoIsBlockForBlockWhatItWas() {
        // Lengths between 180 and 230 are the ones a gate on the Tempest's plan can silently reach: an ungated
        // change to where a unit stands moved the Cosco's output here while 200 and 520 held.
        long[] d = digest(230);
        assertEquals(164_579L, d[0], "blocks at length 230");
        assertEquals(0xc35a6f00L, d[1], "digest at length 230");
    }

    @Test
    void theCoscoAtHerDesignLengthIsBlockForBlockWhatItWas() {
        long[] d = digest(CoscoSpec.LENGTH);
        assertEquals(1_180_242L, d[0], "blocks at length 520");
        assertEquals(0xea9173d2L, d[1], "digest at length 520");
    }

    @Test
    void theCoscoPlanRefusesWhereItOnceHidTwoFeaturesInOneCell() {
        // At 250 the Cosco's plan put the captain's console inside the warp-core shaft, and the generator did not
        // say so. The reservation ledger refuses it now, naming both features: the Cosco is supported at 180-230
        // and 520, and a length the plan cannot hold fails here instead of building a ship with a console in a
        // reactor.
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> new CoscoHull(250).layout());
        assertTrue(refused.getMessage().contains("two features claim"), refused.getMessage());
    }

    /**
     * The Tempest is held the same way. Her digest is a tripwire on accident, not a ban on change: a deliberate
     * change to her plan re-takes it, with the reason in the change.
     */
    @Test
    void theTempestIsBlockForBlockWhatTheDocumentsDescribe() {
        long[] d = digest(new CoscoHull(HullProfile.TEMPEST));
        assertEquals(243_707L, d[0], "blocks at her design length");
        assertEquals(0xbeba71cfL, d[1], "digest at her design length");
    }
}
