package dev.voidcraft.client.hullfield;

import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Map;
import java.util.Objects;

/**
 * What the charged-armour look of ADR-0148's polarization is told besides where it lies: how full each section looks,
 * whether hits wore it down to that, how big a hit looks, and how the idle look ends with distance. Where it lies is
 * {@link HullSkinLook}'s, and only the server's word decides it; nothing here decides protection either.
 */
public final class HullArmourLook {

    /** How long a section takes to look as full as its band says, in ticks: two thirds of the way. */
    static final double SETTLING_TICKS = 5.0;
    /** While she is being switched on a section looks at least this full, so that the front has plates to set. */
    static final double SPREADING_CHARGE = 0.45;
    /** The idle look fades over the last of its distance, in metres. */
    static final double NEAR_FADE_METRES = 12.0;

    /** How big a hit looks that left its section empty. */
    static final double BROKE_THROUGH = 0.8;

    private HullArmourLook() {
    }

    /**
     * How full a section looks.
     *
     * @param section the section, null when the state names none
     * @return 0, no plate holds, to 1, every one does
     */
    public static double charge(HullFieldStateProjection.Section section) {
        if (section == null) {
            return 0.3;
        }
        double charge = switch (section.band()) {
            case STRONG -> 1.0;
            case FAIR -> 0.7;
            case LOW -> 0.3;
            case DEPLETED -> 0.06;
        };
        return section.state() == SectionState.SPREADING ? Math.max(SPREADING_CHARGE, charge) : charge;
    }

    /**
     * Whether a section is low because it was worn down, which runs hot, and not because it is still filling up, which
     * is cold. All a client is told is the band, so it is worn from when its band falls until it is full again.
     *
     * @param section the section now, null when the state names none
     * @param before its band when last seen, null when it was not
     * @param was whether it was worn then
     * @return whether it is worn now
     */
    public static boolean worn(HullFieldStateProjection.Section section, HullFieldBand before, boolean was) {
        if (section == null || section.state() == SectionState.SPREADING || section.band() == HullFieldBand.STRONG) {
            return false;
        }
        if (before == null) {
            return section.band() != HullFieldBand.FAIR;
        }
        return was || section.band().compareTo(before) < 0;
    }

    /**
     * How big a hit looks, by the energy the plating took. One that emptied the section took all it had left, and how
     * much that was is the crew's to know and nobody else's (ADR-0148 D9): every such hit looks the same, a big one
     * that broke through.
     *
     * @param amount the energy
     * @param band the section's band after it
     * @return 0.15, a tap, to 1
     */
    public static double bite(int amount, HullFieldBand band) {
        if (band == HullFieldBand.DEPLETED) {
            return BROKE_THROUGH;
        }
        double size = (Math.log10(Math.max(1, amount)) - 1.5) / 2.5;
        return Math.max(0.15, Math.min(1.0, size));
    }

    /**
     * How much of the idle look is left at a distance.
     *
     * @param distance how far off she is, in metres
     * @param ends where it ends, in metres
     * @return 1 near, falling to 0 over the last {@link #NEAR_FADE_METRES}
     */
    public static double near(double distance, double ends) {
        return Math.max(0.0, Math.min(1.0, (ends - distance) / NEAR_FADE_METRES));
    }

    /**
     * Keeps a number that says where a pattern lies within what a float holds to a hundredth of a block, without the
     * pattern moving when the skin's origin does. Only where the origin passes a multiple of {@link #PATTERN} are the
     * plates, still in their places, given other shades.
     *
     * @param origin the skin's origin along one axis
     * @return it within {@link #PATTERN} blocks
     */
    public static int anchor(int origin) {
        return Math.floorMod(origin, PATTERN);
    }

    /** The plates repeat every 12 blocks along and every 3 across, so they fit this exactly. */
    public static final int PATTERN = 1_008;

    /** One ship's six sections as they look, each easing to what the state says. */
    public static final class Sections {

        private final float[] charge = new float[HullSkin.DIRECTIONS.length];
        private final float[] worn = new float[HullSkin.DIRECTIONS.length];
        private final float[] failing = new float[HullSkin.DIRECTIONS.length];
        private final HullFieldBand[] bands = new HullFieldBand[HullSkin.DIRECTIONS.length];
        private final boolean[] hurt = new boolean[HullSkin.DIRECTIONS.length];
        private double last = Double.NaN;

        /**
         * Takes in what the state says now. Not called while she is being switched off: the server empties her
         * sections at once then, and what drains away is what she had.
         *
         * @param sections the state's sections
         * @param now the client time, in ticks
         */
        public void update(Map<ShieldRegion, HullFieldStateProjection.Section> sections, double now) {
            Objects.requireNonNull(sections, "sections");
            double passed = Double.isNaN(last) ? Double.POSITIVE_INFINITY : Math.max(0.0, now - last);
            last = now;
            float step = (float) (1.0 - Math.exp(-passed / SETTLING_TICKS));
            for (int d = 0; d < charge.length; d++) {
                HullFieldStateProjection.Section section = sections.get(HullSkinLook.regionOf(d));
                hurt[d] = HullArmourLook.worn(section, bands[d], hurt[d]);
                bands[d] = section == null ? null : section.band();
                charge[d] += ((float) HullArmourLook.charge(section) - charge[d]) * step;
                worn[d] += ((hurt[d] ? 1.0f : 0.0f) - worn[d]) * step;
                boolean fails = section != null && section.state() == SectionState.FAILING;
                failing[d] += ((fails ? 1.0f : 0.0f) - failing[d]) * step;
            }
        }

        /** Begins afresh: she is switched on again, or was out of sight. */
        public void forget() {
            last = Double.NaN;
            java.util.Arrays.fill(bands, null);
            java.util.Arrays.fill(hurt, false);
        }

        /** @return how full each face direction's section looks */
        public float[] charge() {
            return charge.clone();
        }

        /** @return how far each face direction's section is worn down by hits, 0 or 1 once settled */
        public float[] worn() {
            return worn.clone();
        }

        /** @return how far each face direction's section fails, 0 or 1 once settled */
        public float[] failing() {
            return failing.clone();
        }
    }
}
