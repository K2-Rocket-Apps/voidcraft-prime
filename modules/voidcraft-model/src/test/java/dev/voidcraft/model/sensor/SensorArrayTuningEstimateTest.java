package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 6.3 (fire-control array): how tight an array's position estimate is, as one more number in its tuning row.
 *
 * <p>The search and survey arrays keep the estimate the sweep has always made (1000 permille of it); a fire-control
 * array narrows it. It is a property of the hardware, so a class changes it no more than it changes the arc.
 */
class SensorArrayTuningEstimateTest {

    private static final SensorArrayTuning SURVEY =
            new SensorArrayTuning(3200, 70, ScanTier.DEEP, 30, 2, 240, 60, 4, 360, 180, 300);

    @Test
    @DisplayName("an array tuned without an estimate term keeps the sweep's own estimate")
    void theElevenNumberRowKeepsTheWholeEstimate() {
        assertEquals(1000, SURVEY.estimatePermille());
    }

    @Test
    @DisplayName("a narrower estimate is carried through every class unchanged")
    void everyClassKeepsTheHardwaresEstimate() {
        SensorArrayTuning fireControl =
                new SensorArrayTuning(800, 20, ScanTier.BETTER, 4, 1, 240, 3, 4, 120, 90, 250, 250);
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(250, fireControl.inClass(grade).estimatePermille(), grade.name());
        }
    }

    @Test
    @DisplayName("an estimate term outside 1 to 1000 permille is refused")
    void anEstimateOutsideItsRangeIsRefused() {
        assertThrows(IllegalArgumentException.class, () ->
                new SensorArrayTuning(800, 20, ScanTier.BETTER, 4, 1, 240, 3, 4, 120, 90, 250, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new SensorArrayTuning(800, 20, ScanTier.BETTER, 4, 1, 240, 3, 4, 120, 90, 250, 1001));
    }
}
