package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The scene is a pure function of a sky and its settings, so a frame already built for the same pair can be
 * handed back. A review found a frame rebuilt some ten thousand objects every time it was drawn.
 */
class SkySceneCacheTest {

    private static final SkySettings MAIN = new SkySettings(true, false, 0.001, false, false, false);
    private static final SkySettings VIEWSCREEN = new SkySettings(true, true, 0.001, false, false, false);

    private static SkyProjection sky(long revision) {
        CelestialProjection sun = new CelestialProjection(new CelestialKey("voidcraft", "sol"), CelestialKind.STAR,
                new WorldVector(0, 0, 1), 0.01, SpaceLod.SHELL, SkyAppearance.STAR_YELLOW);
        return new SkyProjection(true, revision, List.of(sun), 0);
    }

    @Test
    @DisplayName("the same sky and settings give back the very frame already built")
    void sameInputsSameFrame() {
        SkySceneCache cache = new SkySceneCache();
        SkyProjection sky = sky(1);
        SkyScene.Frame first = cache.frame(sky, MAIN);
        assertSame(first, cache.frame(sky, MAIN));
        assertEquals(SkyScene.build(sky, MAIN), first, "a cached frame is exactly what the scene builds");
    }

    @Test
    @DisplayName("a new sky or new settings are built afresh")
    void changedInputsRebuild() {
        SkySceneCache cache = new SkySceneCache();
        SkyProjection sky = sky(1);
        SkyScene.Frame first = cache.frame(sky, MAIN);
        SkyProjection equalButNew = sky(1);
        assertEquals(sky, equalButNew, "the fixture should be equal but a different object");
        assertNotSame(first, cache.frame(equalButNew, MAIN), "a packet is a new object even when equal");
        assertNotSame(first, cache.frame(sky(2), MAIN));
        assertNotSame(first, cache.frame(sky, new SkySettings(true, false, 0.002, false, false, false)));
    }

    @Test
    @DisplayName("the main pass and the viewscreen's nested pass each keep their own frame, evicting neither")
    void nestedPassDoesNotThrash() {
        // ADR-0060 forbids a per-camera cache because the viewscreen runs this sky again inside the frame.
        // Keyed by settings, the nested pass is just another entry.
        SkySceneCache cache = new SkySceneCache();
        SkyProjection sky = sky(1);
        SkyScene.Frame main = cache.frame(sky, MAIN);
        SkyScene.Frame nested = cache.frame(sky, VIEWSCREEN);
        for (int frame = 0; frame < 5; frame++) {
            assertSame(main, cache.frame(sky, MAIN));
            assertSame(nested, cache.frame(sky, VIEWSCREEN));
        }
    }

    @Test
    @DisplayName("it never holds more than a handful, whatever the settings do")
    void bounded() {
        SkySceneCache cache = new SkySceneCache();
        SkyProjection sky = sky(1);
        for (int i = 1; i <= 50; i++) {
            cache.frame(sky, new SkySettings(true, false, 0.001 + i * 1.0e-5, false, false, false));
        }
        assertTrue(cache.size() <= SkySceneCache.CAPACITY, "held " + cache.size());
    }
}
