package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ChaseCameraBoomTest {

    @Test
    void newObstructionsClampImmediatelyAndReleaseRecoversMonotonically() {
        ChaseCameraBoom boom = new ChaseCameraBoom();
        assertEquals(60, boom.update(60, 0));
        assertEquals(10, boom.update(10, 0.01));
        double previous = 10;
        for (int frame = 1; frame <= 120; frame++) {
            double next = boom.update(60, 0.01 + frame / 60.0);
            assertTrue(next >= previous && next <= 60);
            previous = next;
        }
        assertEquals(60, previous, 0.01);
        assertEquals(3, boom.update(3, 2.02), "a new moving hull always wins over recovery");
    }

    @Test
    void recoveryDoesNotDependOnFrameRateAndResetForgetsPreviousView() {
        assertEquals(recover(30), recover(144), 1e-8);
        ChaseCameraBoom boom = new ChaseCameraBoom();
        boom.update(3, 0);
        boom.reset();
        assertEquals(100, boom.update(100, 1));
    }

    private static double recover(int frames) {
        ChaseCameraBoom boom = new ChaseCameraBoom();
        boom.update(10, 0);
        double value = 0;
        for (int i = 1; i <= frames; i++) {
            value = boom.update(60, (double) i / frames);
        }
        return value;
    }
}
