package dev.voidcraft.model.warp;

import static dev.voidcraft.model.component.ComponentGrade.CAPITAL;
import static dev.voidcraft.model.component.ComponentGrade.LIGHT;
import static dev.voidcraft.model.component.ComponentGrade.STANDARD;
import static dev.voidcraft.model.component.ComponentGrade.STRATEGIC;
import static dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.Test;

/** ADR-0185: warp factors 1 to 9, the speed of each, and the top factor each coil class reaches. */
class WarpFactorsTest {

    @Test
    void speedsAreThePlansTable() {
        double[] want = {0.3, 0.5, 0.7, 0.85, 1.0, 1.2, 1.4, 1.7, 2.0};
        for (int f = WarpFactors.MIN; f <= WarpFactors.MAX; f++) {
            assertEquals(want[f - 1], WarpFactors.speed(f), 1e-9, "factor " + f);
        }
    }

    @Test
    void topsAreThreeFiveSevenEightNine() {
        assertEquals(3, WarpFactors.top(LIGHT));
        assertEquals(5, WarpFactors.top(STANDARD));
        assertEquals(7, WarpFactors.top(CAPITAL));
        assertEquals(8, WarpFactors.top(SUPERCAPITAL));
        assertEquals(9, WarpFactors.top(STRATEGIC));
    }

    /** A ship at her top factor flies exactly as fast as her coils did before factors existed. */
    @Test
    void eachTopIsTodaysCoilSpeed() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(WarpCoilRatings.tuningFor(grade).speedFactor(), WarpFactors.speed(WarpFactors.top(grade)),
                    1e-9, grade.id());
        }
    }

    @Test
    void sustainScalesWithTheSquare() {
        assertEquals(Math.pow(0.7 / 1.4, 2), WarpFactors.sustainScale(3, CAPITAL), 1e-9);
        assertEquals(1.0, WarpFactors.sustainScale(7, CAPITAL), 1e-9);
    }

    @Test
    void factorOutsideOneToNineIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> WarpFactors.speed(0));
        assertThrows(IllegalArgumentException.class, () -> WarpFactors.speed(10));
        assertThrows(IllegalArgumentException.class, () -> WarpFactors.sustainScale(0, CAPITAL));
    }

    @Test
    void clampKeepsAnAskedFactorBetweenOneAndTheTop() {
        assertEquals(3, WarpFactors.clamp(7, 3));
        assertEquals(1, WarpFactors.clamp(-2, 5));
        assertEquals(4, WarpFactors.clamp(4, 9));
        assertEquals(5, WarpFactors.clamp(0, 5), "zero is her top");
    }
}
