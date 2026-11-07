package dev.voidcraft.model.transporter;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * The eight coarse material classes of a contact's appearance shell (ADR-0154 D3, plan section 6.6): all a client is
 * told of a contact's surface at BETTER, and what a DEEP shell says of a block that is not on the allow-list.
 *
 * <p>Append only: the ordinal is on the wire. The class is read from the block's id alone, so it never depends on
 * anything the server would not show a player looking at the hull.
 */
public enum AppearanceMaterial {
    /** Plating and structure: what most of a hull is. */
    HULL,
    /** Heavy armour. */
    ARMOUR,
    /** Glass, windows and canopies. */
    GLASS,
    /** Light strips, lamps and other lit surfaces. */
    LIGHT,
    /** Engines, thrusters and their nozzles. */
    ENGINE,
    /** A weapon's mount. */
    WEAPON,
    /** A sensor array or dish. */
    SENSOR,
    /** Anything else. */
    OTHER;

    /**
     * @param type a block's id
     * @return its class, by the words its id is made of
     */
    public static AppearanceMaterial of(BlockTypeId type) {
        Objects.requireNonNull(type, "type");
        String path = type.path().toLowerCase(Locale.ROOT);
        if (has(path, "glass", "window", "canopy", "pane", "viewport")) {
            return GLASS;
        }
        if (has(path, "lamp", "light", "lantern", "glowstone", "shroomlight", "froglight", "torch", "beacon")) {
            return LIGHT;
        }
        if (has(path, "engine", "thruster", "nacelle", "nozzle", "impulse", "warp")) {
            return ENGINE;
        }
        if (has(path, "phaser", "torpedo", "launcher", "turret", "beam_mount", "weapon", "spinal", "disruptor",
                "cannon", "point_defense")) {
            return WEAPON;
        }
        if (has(path, "array", "sensor", "dish", "antenna")) {
            return SENSOR;
        }
        if (has(path, "armor", "armour", "obsidian", "netherite")) {
            return ARMOUR;
        }
        if (has(path, "hull", "plate", "plating", "iron", "steel", "concrete", "block", "deck", "frame", "slope",
                "stair", "slab", "wall", "terracotta", "copper", "stone", "brick", "plank", "log", "wool")) {
            return HULL;
        }
        return OTHER;
    }

    /**
     * Whether a DEEP shell may name a block of this class by its id (ADR-0154 D3's allow-list): hull, armour, glass,
     * light and engine blocks, whose look is what a hull shows. A weapon's, a sensor's or anything else's id would tell
     * more than its shape does, so it is sent as its class alone.
     *
     * @return whether the id is sent at DEEP
     */
    public boolean allowListed() {
        return this == HULL || this == ARMOUR || this == GLASS || this == LIGHT || this == ENGINE;
    }

    /**
     * Which of two blocks a coarse cell shows: the one whose class marks a feature (a light over a plate), so a coarse
     * shell keeps a hull's windows and engines.
     *
     * @return a higher number for the class a cell shows first
     */
    public int prominence() {
        return switch (this) {
            case LIGHT -> 8;
            case ENGINE -> 7;
            case GLASS -> 6;
            case WEAPON -> 5;
            case SENSOR -> 4;
            case ARMOUR -> 3;
            case HULL -> 2;
            case OTHER -> 1;
        };
    }

    private static boolean has(String path, String... words) {
        for (String word : words) {
            if (path.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
