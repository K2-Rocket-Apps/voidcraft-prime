package dev.voidcraft.model.celestial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What may travel to a client as a key (ADR-0025 D8): ASCII a person could read, never a control code. */
class CelestialKeyTest {

    @Test
    @DisplayName("a plain key, one with a slash and a dot, and one at the length cap are replicable")
    void ordinaryKeys() {
        assertTrue(new CelestialKey("voidcraft", "sol/earth").isReplicable());
        assertTrue(new CelestialKey("voidcraft", "cradle_rocks/g1/-12.34.0").isReplicable());
        assertTrue(new CelestialKey("voidcraft", "a".repeat(CelestialKey.MAX_REPLICABLE_PART_CHARS)).isReplicable());
    }

    @Test
    @DisplayName("TEXT_ORDER is the order of the key's text, character by character, whatever the namespace's "
            + "length, so a file sorted by it is the file a sort by toString() wrote (review I3)")
    void textOrderIsTheOrderOfTheText() {
        // "a-b:x" sorts before "a:x" as text ('-' is below ':') although the namespace "a" is the shorter.
        java.util.List<CelestialKey> keys = new java.util.ArrayList<>(java.util.List.of(
                new CelestialKey("a", "x"), new CelestialKey("a-b", "x"), new CelestialKey("a", "x/y"),
                new CelestialKey("a", "xy"), new CelestialKey("ab", "x"), new CelestialKey("b", "a"),
                new CelestialKey("voidcraft", "cradle_rocks/g1/10.0.0"),
                new CelestialKey("voidcraft", "cradle_rocks/g1/9.0.0"),
                new CelestialKey("voidcraft", "cradle_rocks/g1/-1.0.0")));
        for (CelestialKey first : keys) {
            for (CelestialKey second : keys) {
                assertEquals(Integer.signum(first.toString().compareTo(second.toString())),
                        Integer.signum(CelestialKey.TEXT_ORDER.compare(first, second)),
                        first + " against " + second);
            }
        }
        java.util.List<CelestialKey> byText = new java.util.ArrayList<>(keys);
        byText.sort(java.util.Comparator.comparing(CelestialKey::toString));
        java.util.List<CelestialKey> byOrder = new java.util.ArrayList<>(keys);
        byOrder.sort(CelestialKey.TEXT_ORDER);
        assertEquals(byText, byOrder);
        assertEquals(0, CelestialKey.TEXT_ORDER.compare(new CelestialKey("a", "x"), new CelestialKey("a", "x")));
    }

    @Test
    @DisplayName("non-ASCII, a control character, a newline and DEL are not replicable")
    void notReplicable() {
        // A review found a key with a newline in it was admitted and replicated, which lets an operator's
        // file put forged lines into every server log that names the key.
        assertFalse(new CelestialKey("voidcraft", "röck").isReplicable());
        assertFalse(new CelestialKey("voidcraft", "ro\u0000ck").isReplicable());
        assertFalse(new CelestialKey("voidcraft", "rock\n[ERROR] forged").isReplicable());
        assertFalse(new CelestialKey("voidcraft", "rock\u001b[31m").isReplicable());
        assertFalse(new CelestialKey("voidcraft", "rock\u007f").isReplicable());
        assertFalse(new CelestialKey("vo\rid", "rock").isReplicable());
        assertFalse(new CelestialKey("voidcraft", "a".repeat(CelestialKey.MAX_REPLICABLE_PART_CHARS + 1))
                .isReplicable());
    }
}
