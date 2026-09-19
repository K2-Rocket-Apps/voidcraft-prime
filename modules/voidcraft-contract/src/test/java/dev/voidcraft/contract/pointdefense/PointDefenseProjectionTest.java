package dev.voidcraft.contract.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #156: what a Tactical seat is told about how its own hull's point-defense array is set.
 */
class PointDefenseProjectionTest {

    @Test
    @DisplayName("each mode reads back the count the projection was built with")
    void eachModeReadsBack() {
        PointDefenseProjection projection = new PointDefenseProjection(1, 3, 2);

        assertEquals(1, projection.of(PointDefenseMode.OFF));
        assertEquals(3, projection.of(PointDefenseMode.AUTO));
        assertEquals(2, projection.of(PointDefenseMode.MANUAL));
        assertEquals(6, projection.total());
    }

    @Test
    @DisplayName("a projection of no mounts at all cannot exist: absence is how a ship with none is reported")
    void aProjectionOfNoMountsIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(0, 0, 0));
    }

    @Test
    @DisplayName("a negative count, or one wider than its wire byte, is refused rather than clamped")
    void countsOutsideTheWireRangeAreRefused() {
        int widest = PointDefenseProjection.MAXIMUM_MOUNTS_PER_MODE;
        assertEquals(255, widest);
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(-1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(1, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(1, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(widest + 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(0, widest + 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseProjection(0, 0, widest + 1));
        assertEquals(widest, new PointDefenseProjection(widest, widest, widest).of(PointDefenseMode.AUTO));
    }

    @Test
    @DisplayName("counts from the domain carry across unchanged")
    void countsCarryAcrossUnchanged() {
        Optional<PointDefenseProjection> projection =
                PointDefenseProjection.from(new PointDefenseModeCounts(1, 3, 2));

        assertEquals(Optional.of(new PointDefenseProjection(1, 3, 2)), projection);
    }

    @Test
    @DisplayName("a ship with no operational mount projects to nothing")
    void noMountsProjectsToNothing() {
        assertEquals(Optional.empty(), PointDefenseProjection.from(PointDefenseModeCounts.NONE));
    }

    @Test
    @DisplayName("an absurdly large array saturates at the wire ceiling instead of throwing on the publish path")
    void anAbsurdlyLargeArraySaturates() {
        int widest = PointDefenseProjection.MAXIMUM_MOUNTS_PER_MODE;

        PointDefenseProjection projection =
                PointDefenseProjection.from(new PointDefenseModeCounts(0, widest + 500, 0)).orElseThrow();

        assertEquals(widest, projection.of(PointDefenseMode.AUTO));
    }
}
