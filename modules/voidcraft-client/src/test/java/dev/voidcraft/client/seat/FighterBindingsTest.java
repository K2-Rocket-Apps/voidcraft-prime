package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FighterBindingsTest {
    private static final Map<String, String> OLD = Map.of("down", "key.keyboard.left.control",
            "brake", "key.keyboard.x", "damping", "key.keyboard.c");

    @Test
    void thePreviousUntouchedDefaultsBecomeTheOwnerLayoutOnce() {
        assertEquals(Map.of("down", "key.keyboard.c", "brake", "key.keyboard.left.control",
                "damping", "key.keyboard.x"), FighterBindings.migrateDefaults(1, OLD));
        assertTrue(FighterBindings.migrateDefaults(2, OLD).isEmpty(),
                "a pilot may deliberately choose the old layout after migration");
    }

    @Test
    void aCustomBindingKeepsTheEntireTrioToAvoidIntroducingAConflict() {
        for (String action : OLD.keySet()) {
            Map<String, String> custom = new HashMap<>(OLD);
            custom.put(action, "key.keyboard.c");
            if (custom.equals(OLD)) {
                custom.put(action, "key.keyboard.unknown");
            }
            assertTrue(FighterBindings.migrateDefaults(1, custom).isEmpty(), action);
        }
        assertTrue(FighterBindings.migrateDefaults(1, Map.of()).isEmpty());
    }
}
