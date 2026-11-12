package dev.voidcraft.client.schematic;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * The Master Systems Display's visual modes, one per tab along its bottom edge.
 *
 * <p>A mode is not a filter over one picture; each is its own view of the ship. It says where the
 * camera stands ({@link #fitRadius()}, {@link #pitch()}, whether the hologram turns by itself), how
 * strongly each overlay is drawn ({@link #weight}), which systems' blocks glow at full strength and
 * which fall back into the hull ({@link #emphasis}), and the tint the hull itself takes. Switching
 * modes eases every one of those from the old mode's value to the new one's
 * ({@link DisplayTransition}), so the ship swings round and the overlays cross-fade rather than
 * cutting.
 */
public enum SystemsDisplayMode {

    /** The whole ship, every overlay at a glance, and the alerts that matter most. */
    OVERVIEW(0xFFD060, 0x3CA8FF, 0.74, 0.42, true, EnumSet.allOf(SchematicPalette.Family.class),
            weights(1.0, 0.35, 0.0, 0.9, 0.3, 0.8, 0.35, 0.25, 0.0, 1.0, 0.45, 0.3, 0.45, 0.0)),

    /** The field face by face, lit in the crew's own colour, with each face's charge on it. */
    SHIELDS(0x40E0FF, 0x4A90D0, 1.02, 0.32, true, EnumSet.of(SchematicPalette.Family.SHIELDS),
            weights(0.55, 1.0, 1.0, 0.4, 0.0, 0.25, 0.0, 0.0, 0.0, 0.4, 0.3, 0.25, 0.0, 0.0)),

    /** Generation, distribution and load: the flow from every live source down every conduit. */
    POWER(0xFF9A3C, 0x566A8C, 0.64, 0.78, true, EnumSet.of(SchematicPalette.Family.POWER),
            weights(0.45, 0.08, 0.0, 0.85, 1.0, 1.0, 0.0, 0.0, 0.0, 0.3, 0.0, 0.0, 0.0, 0.0)),

    /** Every mount, where it points, whether it is ready, and the contacts it could bear on. */
    WEAPONS(0xFF4458, 0x4C78B0, 0.86, 0.5, true, EnumSet.of(SchematicPalette.Family.WEAPONS),
            weights(0.55, 0.2, 0.0, 0.7, 0.0, 0.3, 1.0, 0.0, 0.0, 0.45, 0.85, 0.0, 0.0, 0.0)),

    /** Where she is hurt: hit blocks glowing by how badly, failed systems, open hull, and the fields over it. */
    DAMAGE(0xFFB030, 0x7C8898, 0.66, 0.55, true, EnumSet.noneOf(SchematicPalette.Family.class),
            weights(0.65, 0.12, 0.0, 1.0, 0.12, 0.6, 0.2, 0.3, 0.0, 1.0, 0.0, 0.0, 0.8, 0.0)),

    /** Every sealed room filled to its pressure, and what is venting where. */
    ATMOSPHERE(0x40D8C8, 0x3C84A8, 0.66, 0.62, true, EnumSet.of(SchematicPalette.Family.LIFE_SUPPORT),
            weights(0.4, 0.08, 0.0, 0.45, 0.0, 0.2, 0.0, 1.0, 1.0, 0.35, 0.0, 0.0, 0.45, 0.0)),

    /** A plan view, bow up, with the sensor rings and every contact around her. */
    SENSORS(0xB080FF, 0x6E78C8, 1.34, 1.2, false, EnumSet.of(SchematicPalette.Family.SENSORS),
            weights(0.6, 0.25, 0.0, 0.45, 0.0, 0.2, 0.25, 0.0, 0.0, 0.2, 1.0, 0.0, 0.0, 0.4)),

    /**
     * Her hull defenses (ADR-0158): the polarized plating section by section as a lattice over her skin, each
     * emitter's reach, every breach field holding a hole shut, the cloaking devices, and the stealth field as a
     * signature ring round her: how much of her return it takes away, the engines' load on it, and how stable it is.
     */
    DEFENSE(0x8C7CFF, 0x4C5CB8, 0.94, 0.4, true, EnumSet.of(SchematicPalette.Family.SHIELDS),
            weights(0.75, 0.1, 0.0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.35, 0.0, 1.0, 1.0, 1.0));

    /** The overlays a mode weighs. */
    public enum Overlay {
        HULL,
        SHIELDS,
        SHIELD_LABELS,
        SYSTEMS,
        POWER_FLOW,
        REACTORS,
        WEAPONS,
        ROOMS,
        ROOM_LABELS,
        DAMAGE,
        CONTACTS,
        /** The polarized plating, section by section (ADR-0158). */
        POLARIZATION,
        /** The emitters, their reach, the cloaking devices and every breach field (ADR-0158). */
        HULL_FIELDS,
        /** The stealth field's signature ring (ADR-0158). */
        STEALTH
    }

    /** How far a system block outside the mode's emphasis falls back, as a share of full strength. */
    public static final double RECEDED = 0.3;

    private final int accentRgb;
    private final int hullRgb;
    private final double fitRadius;
    private final double pitch;
    private final boolean turns;
    private final Set<SchematicPalette.Family> emphasis;
    private final double[] weights;

    SystemsDisplayMode(int accentRgb, int hullRgb, double fitRadius, double pitch, boolean turns,
            Set<SchematicPalette.Family> emphasis, double[] weights) {
        this.accentRgb = accentRgb;
        this.hullRgb = hullRgb;
        this.fitRadius = fitRadius;
        this.pitch = pitch;
        this.turns = turns;
        this.emphasis = Set.copyOf(emphasis);
        this.weights = weights;
    }

    private static double[] weights(double... values) {
        // One weight per overlay, in the overlay's order.
        if (values.length != Overlay.values().length) {
            throw new IllegalArgumentException(Integer.toString(values.length));
        }
        return values;
    }

    /** @return the translation key naming the mode */
    public String key() {
        return SystemsDisplayPresentation.keyOf("voidcraft.systems.mode", this);
    }

    /** @return the translation key of the line that says what the mode shows */
    public String hintKey() {
        return SystemsDisplayPresentation.keyOf("voidcraft.systems.mode_hint", this);
    }

    /** @return the mode's accent colour, {@code 0xRRGGBB}, for its tab and its heading */
    public int accentRgb() {
        return accentRgb;
    }

    /** @return the colour the hull's glass takes in this mode, {@code 0xRRGGBB} */
    public int hullRgb() {
        return hullRgb;
    }

    /** @return how much of the view the shield bubble's horizontal radius fills: above 1 draws out */
    public double fitRadius() {
        return fitRadius;
    }

    /** @return how far above the ship the camera looks down from, radians */
    public double pitch() {
        return pitch;
    }

    /** @return whether the hologram turns by itself; a mode that does not settles bow-up */
    public boolean turns() {
        return turns;
    }

    /**
     * @param overlay an overlay
     * @return how strongly this mode draws it, 0 not at all to 1 in full
     */
    public double weight(Overlay overlay) {
        return weights[Objects.requireNonNull(overlay, "overlay").ordinal()];
    }

    /**
     * How strongly a system's blocks and marks glow in this mode.
     *
     * @param family a system
     * @return 1 for plain hull and for the systems the mode is about, {@link #RECEDED} for the rest
     */
    public double emphasis(SchematicPalette.Family family) {
        Objects.requireNonNull(family, "family");
        return family == SchematicPalette.Family.HULL || emphasis.contains(family) ? 1.0 : RECEDED;
    }

    /**
     * The mode after or before this one along the tabs, wrapping.
     *
     * @param step how many tabs to move, negative to go back
     * @return the mode there
     */
    public SystemsDisplayMode step(int step) {
        int count = values().length;
        return values()[Math.floorMod(ordinal() + step, count)];
    }
}
