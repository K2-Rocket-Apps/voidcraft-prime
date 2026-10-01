package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import java.util.Objects;

/**
 * How the hologram's hull looks this frame, as the numbers its shaders are given (ADR-0084): the
 * mode's palette, the key light, the rim, the scanlines, the scan band, the flicker, the section cap
 * and how strongly the feature edges are drawn.
 *
 * <p>Everything that moves stops for a viewer who asked for reduced motion — the scanlines hold still,
 * the band is gone, the flicker is steady — and the flicker is steady for one who asked for reduced
 * flashing too. Nothing here says anything about the ship's condition: that is the overlays', drawn
 * from the server's projection.
 */
public final class HologramLook {

    /** How bright plain hull is at full weight: dim enough that the systems glow out of it. */
    public static final double HULL_ALPHA = 0.8;

    /** How bright a system block is at full weight and emphasis. */
    public static final double SYSTEM_ALPHA = 1.0;

    /** The ambient share of the lighting, the rest coming from the key light. */
    public static final double AMBIENT = 0.3;

    /** How bright a face seen edge-on grows. */
    public static final double RIM = 1.0;

    /** How deep the scanlines cut. */
    public static final double SCANLINES = 0.18;

    /** How bright the panel lines ruled across the plates are. */
    public static final double PANEL_LINES = 0.45;

    /** The fewest framebuffer pixels between two panel lines. */
    public static final double PANEL_PIXELS = 7.0;

    /** How bright the feature edges are at full weight; the shader fades each by its length on screen. */
    public static final double EDGES = 0.7;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();

    private HologramLook() {
    }

    /**
     * The mode's palette: each family's colour and opacity, eight columns of RGBA, family by ordinal.
     *
     * @param view the mode, eased
     * @return 32 floats: families 0 to 3 are the first 16, as {@code FamilyLow} takes them, then 4 to 7
     */
    public static float[] familyTable(DisplayTransition view) {
        Objects.requireNonNull(view, "view");
        double weight = view.weight(Overlay.HULL);
        float[] table = new float[32];
        for (SchematicPalette.Family family : FAMILIES) {
            boolean plain = family == SchematicPalette.Family.HULL;
            int rgb = plain ? view.hullRgb() : family.argb() & 0xFFFFFF;
            double alpha = (plain ? HULL_ALPHA : SYSTEM_ALPHA) * view.emphasis(family) * weight;
            int at = family.ordinal() * 4;
            table[at] = ((rgb >> 16) & 0xFF) / 255.0f;
            table[at + 1] = ((rgb >> 8) & 0xFF) / 255.0f;
            table[at + 2] = (rgb & 0xFF) / 255.0f;
            table[at + 3] = (float) Math.max(0.0, Math.min(1.0, alpha));
        }
        return table;
    }

    /**
     * @return the key light, toward it in view space — above the viewer's left shoulder — and the
     *     ambient share
     */
    public static float[] light() {
        double x = -0.42;
        double y = 0.78;
        double z = 0.46;
        double length = Math.sqrt(x * x + y * y + z * z);
        return new float[] {(float) (x / length), (float) (y / length), (float) (z / length), (float) AMBIENT};
    }

    /**
     * @param seconds the display's clock
     * @param stillness whether the viewer asked for reduced motion
     * @param guiScale framebuffer pixels per GUI pixel
     * @return the rim's strength, the scanlines' depth, their period in framebuffer pixels and their
     *     phase, which drifts slowly unless the viewer asked for stillness
     */
    public static float[] shade(double seconds, boolean stillness, double guiScale) {
        double period = 2.0 * Math.max(1.0, guiScale);
        double phase = stillness ? 0.0 : (seconds * 4.0 * Math.max(1.0, guiScale)) % period;
        return new float[] {(float) RIM, (float) SCANLINES, (float) period, (float) phase};
    }

    /**
     * @param seconds the display's clock
     * @param stillness whether the viewer asked for reduced motion: then there is no band
     * @param height the hull's height, blocks
     * @param cut the deck cut's height in blocks from the hull's lowest, or {@link Double#POSITIVE_INFINITY}
     *     for none
     * @return the scan band's height and half-width in blocks and its strength, and the cut's height
     */
    public static float[] band(double seconds, boolean stillness, double height, double cut) {
        float cutHeight = Double.isInfinite(cut) ? 1.0e9f : (float) cut;
        if (stillness) {
            return new float[] {0.0f, 1.0f, 0.0f, cutHeight};
        }
        double at = -1.0 + ((seconds * 0.2) % 1.0) * (height + 2.0);
        double width = Math.max(1.4, height * 0.02);
        return new float[] {(float) at, (float) width, 0.25f, cutHeight};
    }

    /** @return the section cap's colour and strength: the inside of cut plate, pale and flat */
    public static float[] cap() {
        return new float[] {0.55f, 0.85f, 1.0f, 0.6f};
    }

    /**
     * The hologram's flicker: a gentle shimmer of its brightness.
     *
     * @param seconds the display's clock
     * @param stillness whether the viewer asked for reduced motion
     * @param steady whether the viewer asked for reduced flashing
     * @return the factor its opacity is multiplied by, 1 when either was asked for
     */
    public static double flicker(double seconds, boolean stillness, boolean steady) {
        if (stillness || steady) {
            return 1.0;
        }
        return 0.965 + 0.035 * Math.sin(seconds * 17.0) * Math.sin(seconds * 2.3 + 1.0);
    }

    /**
     * The panel lines ruled across the hull's plates: every so many blocks, the finest spacing whose
     * lines stand at least {@link #PANEL_PIXELS} apart at the hull's centre. The shader fades them
     * where perspective crowds them further.
     *
     * @param pixelsPerBlock framebuffer pixels one block spans at the hull's centre
     * @param cellSize the edge of the cells the hull is meshed from, blocks
     * @return the spacing in blocks and the lines' strength
     */
    public static float[] panelLines(double pixelsPerBlock, int cellSize) {
        double spacing = Math.max(1, cellSize);
        while (spacing * pixelsPerBlock < PANEL_PIXELS && spacing < 1_024) {
            spacing *= 2.0;
        }
        return new float[] {(float) spacing, (float) PANEL_LINES, 0.0f, 0.0f};
    }

    /**
     * The feature edges' colour and strength: the mode's hull tint lifted toward white, as bright as the
     * hull is weighted.
     *
     * @param view the mode, eased
     * @return red, green, blue and strength, 0 to 1
     */
    public static float[] edges(DisplayTransition view) {
        Objects.requireNonNull(view, "view");
        int rgb = view.hullRgb();
        float r = 0.55f + 0.45f * ((rgb >> 16) & 0xFF) / 255.0f;
        float g = 0.55f + 0.45f * ((rgb >> 8) & 0xFF) / 255.0f;
        float b = 0.55f + 0.45f * (rgb & 0xFF) / 255.0f;
        return new float[] {r, g, b, (float) (EDGES * view.weight(Overlay.HULL))};
    }
}
