package dev.voidcraft.client.seat;

import java.util.Map;

/** One-time migration of the initial flight defaults, preserving the pilot's custom layout. */
public final class FighterBindings {
    public static final int VERSION = 2;

    private FighterBindings() {
    }

    /** Returns only changed bindings, and only for an untouched older default trio. */
    public static Map<String, String> migrateDefaults(int version, Map<String, String> current) {
        if (version >= VERSION || !"key.keyboard.left.control".equals(current.get("down"))
                || !"key.keyboard.x".equals(current.get("brake"))
                || !"key.keyboard.c".equals(current.get("damping"))) {
            return Map.of();
        }
        return Map.of("down", "key.keyboard.c", "brake", "key.keyboard.left.control",
                "damping", "key.keyboard.x");
    }
}
