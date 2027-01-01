package dev.voidcraft.engine.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.ground.GroundSource;
import org.junit.jupiter.api.Test;

final class SharedPlateTest {
    @Test
    void aPlateTornBetweenTwoEqualNosesSlowsBothEqually() {
        squeeze(30, false);
        squeeze(30, true);
    }

    @Test
    void onePercentMoreSpeedDoesNotHandOverTheEntirePlate() {
        squeeze(30.3, false);
        squeeze(30.3, true);
    }

    private static void squeeze(double speed, boolean swap) {
        var region = Small.region(GroundSource.space());
        var nose = Small.box(Small.ARMOR, 1, 1, 3);
        var left = swap ? Small.THREE : Small.ONE;
        var right = swap ? Small.ONE : Small.THREE;
        Small.add(region, Small.ONE, BodyKind.HULL, nose, swap ? Small.at(0, 0, 1, -30) : Small.at(0, 0, -3, speed));
        Small.add(region, Small.TWO, BodyKind.HULL, Small.box(Small.PLATE, 1, 1, 1), Small.at(0, 0, 0, 0));
        Small.add(region, Small.THREE, BodyKind.HULL, nose, swap ? Small.at(0, 0, -3, speed) : Small.at(0, 0, 1, -30));
        var result = Small.run(region, StepInput.NONE, 1);
        assertEquals(1, Small.lost(result, Small.TWO));
        double forward = Small.speed(region, left);
        double backward = -Small.speed(region, right);
        if (speed == 30) {
            // Each 3 t nose paid a 4 MN push for 1/60 s and then collected half a stationary tonne.
            double expected = (3_000 * 30 - 4e6 / 60) / 3_500;
            assertEquals(expected, forward, 1e-6);
            assertEquals(expected, backward, 1e-6);
        } else {
            assertTrue(Math.abs(forward - backward) <= 0.3, forward + " versus " + backward);
        }
    }
}
