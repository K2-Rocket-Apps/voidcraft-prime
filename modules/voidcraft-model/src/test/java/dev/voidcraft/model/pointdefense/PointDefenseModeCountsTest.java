package dev.voidcraft.model.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointDefenseModeCountsTest {

    @Test
    @DisplayName("the total is the sum of the three modes")
    void totalIsTheSumOfTheThreeModes() {
        assertEquals(6, new PointDefenseModeCounts(1, 3, 2).total());
    }

    @Test
    @DisplayName("NONE is a ship with no operational mounts")
    void noneHasNoMounts() {
        assertEquals(0, PointDefenseModeCounts.NONE.total());
    }

    @Test
    @DisplayName("each mode reads back the count it was built with")
    void eachModeReadsBack() {
        PointDefenseModeCounts counts = new PointDefenseModeCounts(1, 3, 2);

        assertEquals(1, counts.of(PointDefenseMode.OFF));
        assertEquals(3, counts.of(PointDefenseMode.AUTO));
        assertEquals(2, counts.of(PointDefenseMode.MANUAL));
    }

    @Test
    @DisplayName("a negative count is refused rather than clamped")
    void aNegativeCountIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseModeCounts(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseModeCounts(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseModeCounts(0, 0, -1));
    }
}
