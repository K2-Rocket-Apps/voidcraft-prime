package dev.voidcraft.client.schematic;

import java.util.Objects;

/**
 * Which ship system a block belongs to on the schematic, by its block id, and the colour each
 * system is drawn in. The hull is a faint blue glass; every system block glows in its family's
 * colour through it, so the display reads as a systems diagram rather than a model.
 */
public final class SchematicPalette {

    /** The namespace of Voidcraft's own block and component ids. */
    public static final String NAMESPACE = "voidcraft";

    private SchematicPalette() {
    }

    /** The families the schematic colours blocks by. */
    public enum Family {
        HULL(0x3C78C8, 0x38),
        POWER(0xFF9A3C, 0xE0),
        SHIELDS(0x40E0FF, 0xE0),
        WEAPONS(0xFF4458, 0xE0),
        PROPULSION(0xFFD040, 0xE0),
        SENSORS(0xB080FF, 0xE0),
        STATIONS(0xE6ECFF, 0xE0),
        LIFE_SUPPORT(0x60E080, 0xE0);

        private final int rgb;
        private final int alpha;

        Family(int rgb, int alpha) {
            this.rgb = rgb;
            this.alpha = alpha;
        }

        /** @return the family's colour, {@code 0xAARRGGBB} */
        public int argb() {
            return (alpha << 24) | rgb;
        }
    }

    /**
     * @param namespace a block id's namespace
     * @param path its path
     * @return the family the block is drawn as
     */
    public static Family familyOf(String namespace, String path) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (!namespace.equals(NAMESPACE)) {
            return Family.HULL;
        }
        if (path.contains("reactor") || path.contains("conduit") || path.startsWith("power_")
                || path.equals("emergency_cable")) {
            return Family.POWER;
        }
        // ADR-0158: the hull's own defenses stand beside the shields in her damage order (shields, then the
        // polarized plating, then the blocks), so they glow in the field's colour.
        if (path.contains("shield") || path.startsWith("hull_field_emitter") || path.startsWith("cloaking_device")) {
            return Family.SHIELDS;
        }
        // A tractor emitter is operated from the fire-control (WEAPONS) station (ADR-0072), so it is
        // drawn in the weapons colour beside the mounts.
        if (path.contains("mount") || path.contains("magazine") || path.contains("launcher")
                || path.contains("tractor")) {
            return Family.WEAPONS;
        }
        if (path.contains("thruster") || path.contains("engine") || path.contains("reaction_wheel")) {
            return Family.PROPULSION;
        }
        if (path.contains("array") || path.equals("hull_camera") || path.equals("jammer_array")) {
            return Family.SENSORS;
        }
        if (path.contains("console") || path.equals("viewscreen") || path.equals("viewport")
                || path.equals("bridge_station")) {
            return Family.STATIONS;
        }
        if (path.contains("life_support") || path.contains("airlock") || path.contains("door")) {
            return Family.LIFE_SUPPORT;
        }
        return Family.HULL;
    }

    /**
     * A face's colour, lit by which way it faces: tops brightest, sides dimmer, undersides dimmest.
     *
     * @param argb the family colour
     * @param normalY the face normal's vertical component, from -1 to 1
     * @return the shaded colour, alpha unchanged
     */
    public static int shade(int argb, double normalY) {
        double light = normalY > 0.5 ? 1.0 : normalY < -0.5 ? 0.55 : 0.78;
        int r = (int) Math.round(((argb >> 16) & 0xFF) * light);
        int g = (int) Math.round(((argb >> 8) & 0xFF) * light);
        int b = (int) Math.round((argb & 0xFF) * light);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }
}
