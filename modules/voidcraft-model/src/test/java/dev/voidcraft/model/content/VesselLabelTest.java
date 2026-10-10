package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselLabelTest {

    private static final String SLUG = "[a-z0-9-]{1,64}";

    @Test
    @DisplayName("a label is a slug the engine accepts, whatever the key, and starts with vessel-<path>-r<revision>-")
    void alwaysASlug() {
        List<CelestialKey> keys = List.of(
                new CelestialKey("voidcraft", "cradle_skiff"),
                new CelestialKey("voidcraft", "a"),
                new CelestialKey("voidcraft", "x".repeat(64)),
                new CelestialKey("pack", "deep/space/outpost_9"),
                new CelestialKey("pack", "___"),
                new CelestialKey("my_pack", "UPPER/Case-ish"));
        for (CelestialKey key : keys) {
            for (int revision : new int[] {1, 7, 9_999}) {
                String label = VesselLabel.of(key, revision);
                assertTrue(label.matches(SLUG), label);
                assertTrue(label.length() <= 58, label);
                assertTrue(label.startsWith("vessel-"), label);
                assertTrue(label.contains("-r" + revision + "-"), label);
            }
        }
    }

    @Test
    @DisplayName("two namespaces, two revisions and two keys that share a path give four different labels")
    void distinct() {
        CelestialKey a = new CelestialKey("alpha", "skiff");
        CelestialKey b = new CelestialKey("beta", "skiff");
        assertNotEquals(VesselLabel.of(a, 1), VesselLabel.of(b, 1));
        assertNotEquals(VesselLabel.of(a, 1), VesselLabel.of(a, 2));
        assertNotEquals(VesselLabel.of(a, 1), VesselLabel.of(new CelestialKey("alpha", "skiff2"), 1));
        assertEquals(VesselLabel.of(a, 1), VesselLabel.of(new CelestialKey("alpha", "skiff"), 1), "stable");
    }

    @Test
    @DisplayName("a label does not change between builds: a golden")
    void golden() {
        assertEquals("vessel-cradle-skiff-alpha-r1-1e64c3e9",
                VesselLabel.of(new CelestialKey("voidcraft", "Cradle_Skiff/Alpha"), 1));
    }

    @Test
    @DisplayName("a revision outside 1 to 9,999 is refused")
    void revisionBounds() {
        CelestialKey key = new CelestialKey("voidcraft", "skiff");
        assertThrows(IllegalArgumentException.class, () -> VesselLabel.of(key, 0));
        assertThrows(IllegalArgumentException.class, () -> VesselLabel.of(key, 10_000));
    }
}
