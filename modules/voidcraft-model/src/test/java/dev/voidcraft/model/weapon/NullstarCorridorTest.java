package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.WorldVector;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class NullstarCorridorTest {
    @Test
    void splitIsExactForEveryGrade() {
        for (int b : new int[] {20_000, 60_000, 250_000}) {
            assertEquals(b, NullstarCorridor.punchShare(b) + NullstarCorridor.radialShare(b));
        }
        assertEquals(8_000, NullstarCorridor.punchShare(20_000));
        assertEquals(24_000, NullstarCorridor.punchShare(60_000));
        assertEquals(100_000, NullstarCorridor.punchShare(250_000));
    }

    @Test
    void pulsesSumToPunchAndSpiralFromCentre() {
        for (ComponentGrade g : ComponentGrade.values()) {
            NullstarTuning t = NullstarTuning.of(g);
            int punch = NullstarCorridor.punchShare(t.budget());
            int sum = 0;
            for (int i = 0; i < t.punchPulses(); i++) {
                sum += NullstarCorridor.pulseEnergy(t, punch, i);
            }
            assertEquals(punch, sum);
            List<int[]> offsets = NullstarCorridor.lateralOffsets(t);
            assertEquals(t.punchPulses(), offsets.size());
            assertArrayEquals(new int[] {0, 0}, offsets.get(0));
            assertEquals(offsets.size(), offsets.stream().map(Arrays::toString).distinct().count());
        }
        assertEquals(2_672, NullstarCorridor.pulseEnergy(NullstarTuning.of(ComponentGrade.STANDARD), 24_000, 0));
        assertEquals(2_666, NullstarCorridor.pulseEnergy(NullstarTuning.of(ComponentGrade.STANDARD), 24_000, 1));
        assertEquals(4_000, NullstarCorridor.pulseEnergy(NullstarTuning.of(ComponentGrade.CAPITAL), 100_000, 24));
    }

    @Test
    void lightCorridorIsAPlus() {
        Set<String> got = NullstarCorridor.lateralOffsets(NullstarTuning.of(ComponentGrade.LIGHT)).stream()
                .map(Arrays::toString).collect(Collectors.toSet());
        assertEquals(Set.of("[0, 0]", "[0, 1]", "[1, 0]", "[0, -1]", "[-1, 0]"), got);
    }

    @Test
    void basisIsOrthonormalAndPerpendicular() {
        for (WorldVector f : new WorldVector[] {
                new WorldVector(1, 0, 0), new WorldVector(0, 1, 0), new WorldVector(0, -1, 0),
                new WorldVector(0.3, 0.2, -0.9)}) {
            WorldVector[] b = NullstarCorridor.basis(f);
            assertEquals(2, b.length);
            assertEquals(1.0, b[0].length(), 1e-9);
            assertEquals(1.0, b[1].length(), 1e-9);
            assertEquals(0.0, b[0].dot(b[1]), 1e-9);
            assertTrue(Math.abs(b[0].dot(f)) < 1e-9);
            assertTrue(Math.abs(b[1].dot(f)) < 1e-9);
        }
    }
}
