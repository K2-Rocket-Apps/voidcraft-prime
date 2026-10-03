package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.bootstrap.scenario.HullSource;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

/**
 * Issue #337 changed the generator so a second hull could use it. The Cosco's output must not have moved: the
 * digests below cover every block's position, type and facing in section order, at the test length and at her
 * design length, and were taken from the generator as it stood before the Tempest (commit {@code 0b7291f}) and
 * re-checked after every change that touched the generator. A change that moves one block of the Cosco fails here,
 * whatever else still passes.
 *
 * <p>If a deliberate change to the Cosco makes these fail, say so in the change and re-take them from the new
 * generator; they are a tripwire on accident, not a ban on change.
 */
class CoscoOutputPinTest {

    private static long[] digest(int length) {
        return digest(new CoscoHull(length));
    }

    private static long[] digest(CoscoHull hull) {
        CRC32 crc = new CRC32();
        long[] blocks = new long[1];
        for (HullSource.SectionKey key : hull.sections()) {
            hull.fillSection(key, (x, y, z, type, facing) -> {
                crc.update(x);
                crc.update(y);
                crc.update(z);
                crc.update(type.toString().hashCode());
                crc.update(facing.map(f -> f.ordinal() + 1).orElse(0));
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
        assertEquals(0xcfd2c893L, d[1], "digest at length 200");
    }

    @Test
    void theCoscoAtHerDesignLengthIsBlockForBlockWhatItWas() {
        long[] d = digest(CoscoSpec.LENGTH);
        assertEquals(1_180_242L, d[0], "blocks at length 520");
        assertEquals(0xbd941d05L, d[1], "digest at length 520");
    }

    /**
     * The Tempest is held the same way. Her digest is a tripwire on accident, not a ban on change: a deliberate
     * change to her plan re-takes it, with the reason in the change.
     */
    @Test
    void theTempestIsBlockForBlockWhatTheDocumentsDescribe() {
        long[] d = digest(new CoscoHull(HullProfile.TEMPEST));
        assertEquals(242_485L, d[0], "blocks at her design length");
        assertEquals(0xff0f2c30L, d[1], "digest at her design length");
    }
}
