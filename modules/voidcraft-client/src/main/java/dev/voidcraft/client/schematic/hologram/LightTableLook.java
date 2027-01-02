package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Objects;

/**
 * The figures behind a ship standing on a console's light table: how she rises out of it, how bright she and her
 * systems are, and how large the table is under her.
 *
 * <p>Every console that stands a ship on the table reads these, so she looks the same at each of them. Nothing here
 * knows Minecraft, which is what lets the rise be tested without a client. The shaders {@code light_hull} and
 * {@code light_part} work out the same {@link #front} for each block themselves.
 */
public final class LightTableLook {

    /** How long the table is lit before she starts to rise, seconds. */
    public static final double RISE_DELAY = 0.12;

    /** How long she takes to rise, seconds. */
    public static final double RISE_SECONDS = 1.65;

    /** The faintest her hull gets, in the modes that are about what is inside it. */
    public static final double FAINTEST = 0.74;

    /**
     * How much of a mode's own hull tint she takes, the rest staying the overview's blue: those tints are made for a
     * hull that only adds light, and on a solid one they read as grey paint.
     */
    private static final double TINT = 0.4;

    /** Half the drawn size of a system's block: a hair over the block itself, so it stands proud of the plate. */
    public static final double PART_HALF = 0.57;

    /** The most a system's block grows to stay visible on a ship too large for its blocks to show. */
    public static final double PART_HALF_MOST = 1.3;

    /** How much of the first hologram's scan lines a solid hull keeps: any more and they read as grey paint. */
    public static final double SCANLINES_KEPT = 0.4;

    /** Half the GUI pixels a system's block is kept from shrinking below. */
    private static final double PART_PIXELS = 2.7;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();

    private LightTableLook() {
    }

    /**
     * How far she has risen.
     *
     * @param age seconds since her hull was first ready to draw on this table
     * @param still whether the viewer asked for reduced motion: then she is simply there
     * @return 0 not begun to 1 whole
     */
    public static double risen(double age, boolean still) {
        if (still) {
            return 1.0;
        }
        double t = Math.max(0.0, Math.min(1.0, (age - RISE_DELAY) / RISE_SECONDS));
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * The height blocks are arriving at.
     *
     * @param risen how far she has risen
     * @param height her height, blocks
     * @param late how late this block comes among its neighbours, 0 to 1
     * @return blocks below this height, measured from her lowest, have arrived
     */
    public static double front(double risen, double height, double late) {
        double ragged = 2.5 + height * 0.30;
        return risen * (height + 4.0 + ragged) - 2.0 - late * ragged;
    }

    /**
     * @param risen how far she has risen
     * @param height her height, blocks
     * @return the height below which every block has arrived, infinity once she is whole
     */
    public static double whole(double risen, double height) {
        return risen >= 1.0 ? Double.POSITIVE_INFINITY : front(risen, height, 1.0);
    }

    /**
     * Each family's colour and strength on the table. A system the mode is not about sinks into the hull's own tint
     * rather than going dark, which would read as a hole in her.
     *
     * @param view the mode, eased
     * @return 32 floats, red, green, blue and strength a family, by ordinal
     */
    public static float[] hull(DisplayTransition view) {
        Objects.requireNonNull(view, "view");
        double plate = Math.max(FAINTEST, 0.85 * view.weight(Overlay.HULL));
        int paint = blend(SystemsDisplayMode.OVERVIEW.hullRgb(), view.hullRgb(), TINT);
        float[] table = new float[32];
        for (SchematicPalette.Family family : FAMILIES) {
            double lit = family == SchematicPalette.Family.HULL ? 0.0 : 0.2 + 0.8 * lit(view, family);
            row(table, family, blend(paint, family.argb(), lit), plate + (0.98 - plate) * lit);
        }
        return table;
    }

    /**
     * Each family's colour and strength for the systems' own blocks: full colour, and fainter for a system the mode
     * is not about.
     *
     * @param view the mode, eased
     * @return 32 floats, as {@link #hull}
     */
    public static float[] parts(DisplayTransition view) {
        Objects.requireNonNull(view, "view");
        double weight = view.weight(Overlay.SYSTEMS);
        float[] table = new float[32];
        for (SchematicPalette.Family family : FAMILIES) {
            row(table, family, family.argb(), Math.min(1.0, view.emphasis(family) * (0.35 + 0.72 * weight)));
        }
        return table;
    }

    private static double lit(DisplayTransition view, SchematicPalette.Family family) {
        double share = (view.emphasis(family) - SystemsDisplayMode.RECEDED) / (1.0 - SystemsDisplayMode.RECEDED);
        return Math.max(0.0, Math.min(1.0, share));
    }

    private static void row(float[] table, SchematicPalette.Family family, int rgb, double strength) {
        int at = family.ordinal() * 4;
        table[at] = ((rgb >> 16) & 0xFF) / 255.0f;
        table[at + 1] = ((rgb >> 8) & 0xFF) / 255.0f;
        table[at + 2] = (rgb & 0xFF) / 255.0f;
        table[at + 3] = (float) strength;
    }

    private static int blend(int from, int to, double share) {
        int rgb = 0;
        for (int shift = 0; shift < 24; shift += 8) {
            int a = (from >> shift) & 0xFF;
            int b = (to >> shift) & 0xFF;
            rgb |= (int) Math.round(a + (b - a) * share) << shift;
        }
        return rgb;
    }

    /**
     * @param pixelsPerBlock GUI pixels one block spans at her centre
     * @return half the size a system's block is drawn at, blocks
     */
    public static double partHalf(double pixelsPerBlock) {
        return Math.min(PART_HALF_MOST, Math.max(PART_HALF, PART_PIXELS / Math.max(1.0e-6, pixelsPerBlock)));
    }

    /**
     * The table under a ship.
     *
     * @param floor its height, in her own axes
     * @param radius how wide it reaches, blocks
     */
    public record Ground(double floor, double radius) {
    }

    /**
     * @param extent the ship's extent
     * @return the table she stands over: a little wider than she is long, and far enough under her to be seen
     */
    public static Ground ground(BlockRegion extent) {
        Objects.requireNonNull(extent, "extent");
        double half = Math.max(4.0, Math.max(extent.max().x() - extent.min().x(), extent.max().z() - extent.min().z())
                * 0.5 + 0.5);
        return new Ground(extent.min().y() - 0.2 * half, 1.25 * half);
    }
}
