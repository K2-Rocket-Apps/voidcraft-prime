package dev.voidcraft.client.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #684: the shake follows the experienced jolt, and the settings only ever take it away. */
final class CollisionShakeTest {

    private static final AccessibilityConfig CONFIG = AccessibilityConfig.defaults();

    @Test
    void zeroFeltIsNoShake() {
        CollisionShake shake = new CollisionShake();
        shake.jolt(0.0);
        shake.jolt(Double.NaN);
        shake.advance();
        assertFalse(shake.active());
        assertArrayEquals(new double[] {0, 0, 0}, shake.offset(0.5, CONFIG, 1.0), 0.0);
    }

    @Test
    void aHarderJoltShakesHarderUpToTheCap() {
        CollisionShake soft = new CollisionShake();
        soft.jolt(5.0);
        CollisionShake hard = new CollisionShake();
        hard.jolt(20.0);
        assertTrue(hard.amplitude() > soft.amplitude());
        CollisionShake huge = new CollisionShake();
        huge.jolt(10_000);
        assertEquals(CollisionShake.MAX_DEGREES, huge.amplitude());
    }

    @Test
    void theSliderAndReducedMotionTakeItAway() {
        assertEquals(0.0, CollisionShake.share(CONFIG, 0.0));
        assertEquals(1.0, CollisionShake.share(CONFIG, 1.0));
        assertEquals(0.0, CollisionShake.share(new AccessibilityConfig(true, false, false, 1, false, true), 1.0));
        assertEquals(0.25, CollisionShake.share(new AccessibilityConfig(false, false, true, 1, false, true), 1.0));
        CollisionShake shake = new CollisionShake();
        shake.jolt(20);
        shake.advance();
        assertArrayEquals(new double[] {0, 0, 0}, shake.offset(0.3, CONFIG, 0.0), 0.0);
    }

    @Test
    void itSettles() {
        CollisionShake shake = new CollisionShake();
        shake.jolt(20);
        for (int i = 0; i < 200; i++) {
            shake.advance();
        }
        assertFalse(shake.active());
    }

    @Test
    void settingsRoundTripAndFallBack(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("voidcraft-collision-client.json");
        assertEquals(CollisionClientSettings.defaults(), CollisionClientSettings.load(file));
        new CollisionClientSettings(0.4, 0.0).save(file);
        assertEquals(new CollisionClientSettings(0.4, 0.0), CollisionClientSettings.load(file));
        Files.writeString(file, "{\"volume\": 3.0, \"shake\": 1.0}");
        assertEquals(CollisionClientSettings.defaults(), CollisionClientSettings.load(file));
        Files.writeString(file, "{\"volume\": 0.5}");
        assertEquals(CollisionClientSettings.defaults(), CollisionClientSettings.load(file));
    }
}
