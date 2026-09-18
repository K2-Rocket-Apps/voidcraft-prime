package dev.voidcraft.adapter.fabric.client.shield;

/**
 * The layout of the {@code voidcraft:textures/effect/shield_field.png} atlas
 * {@link ShieldFieldRenderer} samples, and the mapping from a patch's field coordinates into it.
 *
 * <p>Plain constants and arithmetic with no Minecraft type, so the test that opens the committed
 * PNG can pin the same layout the renderer assumes without a client. The atlas is authored by
 * {@code scripts/render-shield-field-texture.py}; its docstring, this class, and
 * {@code ShieldFieldTextureTest} describe one layout and must change together.
 *
 * <p>Two square tiles stacked vertically:
 *
 * <ul>
 *   <li>the <b>lattice</b> tile in the top half — a hexagonal cell lattice, opaque on the cell
 *       walls and faint inside, sampled across the band so the field reads as a structured
 *       surface. It is laid over the face's whole cap disc, so an expanding band reveals a fixed
 *       lattice rather than stretching one;</li>
 *   <li>the <b>disc</b> tile in the bottom half — a soft radial falloff, opaque at the centre and
 *       transparent at the rim, sampled by the impact core and the residual glow squares.</li>
 * </ul>
 *
 * <p>Every texel is white: the renderer tints by vertex colour, so one atlas serves every severity
 * and both accessibility palettes. The atlas is uploaded with linear filtering and clamped
 * addressing ({@code shield_field.png.mcmeta}), so the lattice's anti-aliased walls are smooth
 * rather than blocky and no coordinate can wrap; the last {@link #GUTTER_ROWS} rows of the
 * lattice tile are fully transparent and the lattice mapping stops short of them, so a linear
 * sample at the disc tile's top edge never blends a lattice wall into the core or the glow.
 */
public final class ShieldFieldAtlas {

    /** Path under {@code assets/voidcraft/}. */
    public static final String TEXTURE_PATH = "textures/effect/shield_field.png";

    /** Width of the atlas, and of each square tile, in texels. */
    public static final int WIDTH = 128;

    /** Height of the atlas: two stacked tiles. */
    public static final int HEIGHT = WIDTH * 2;

    /** Transparent rows at the bottom of the lattice tile, between it and the disc tile. */
    public static final int GUTTER_ROWS = 2;

    /** Top texture coordinate of the lattice tile. */
    public static final float LATTICE_V0 = 0.0f;

    /** Bottom texture coordinate of the lattice mapping, above the gutter. */
    public static final float LATTICE_V1 = (float) (WIDTH - GUTTER_ROWS) / HEIGHT;

    /** Top texture coordinate of the disc tile. */
    public static final float DISC_V0 = 0.5f;

    /** Bottom texture coordinate of the disc tile. */
    public static final float DISC_V1 = 1.0f;

    private ShieldFieldAtlas() {
    }

    /**
     * The atlas {@code u} for a field coordinate: the tiles span the full width.
     *
     * @param fieldS the first field coordinate, {@code [0, 1]}
     * @return the texture {@code u}
     */
    public static float u(double fieldS) {
        return (float) fieldS;
    }

    /**
     * The atlas {@code v} for a field coordinate inside the lattice tile.
     *
     * @param fieldT the second field coordinate, {@code [0, 1]}
     * @return the texture {@code v}
     */
    public static float latticeV(double fieldT) {
        return LATTICE_V0 + (LATTICE_V1 - LATTICE_V0) * (float) fieldT;
    }

    /**
     * The atlas {@code v} for a square corner inside the disc tile.
     *
     * <p>A layer square is sampled with the whole disc — its corners map to the tile's corners —
     * regardless of where on the face it sits, which is what makes the core a soft spot at the
     * anchor rather than a window onto the lattice.
     *
     * @param corner the square corner, {@code 0..3}, wound {@code u} then {@code v}
     * @return the texture {@code v}
     */
    public static float discV(int corner) {
        return corner == 2 || corner == 3 ? DISC_V1 : DISC_V0;
    }

    /**
     * The atlas {@code u} for a square corner inside the disc tile.
     *
     * @param corner the square corner, {@code 0..3}, wound {@code u} then {@code v}
     * @return the texture {@code u}
     */
    public static float discU(int corner) {
        return corner == 1 || corner == 2 ? 1.0f : 0.0f;
    }
}
