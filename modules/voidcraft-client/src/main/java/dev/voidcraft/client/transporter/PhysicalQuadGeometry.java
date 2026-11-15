package dev.voidcraft.client.transporter;

import java.util.Objects;

/**
 * Where a {@link GreedyFaces.Merged} face's four corners stand and what local texture position each carries, for the
 * Physical hologram's core shader (plan section 6.4, step 2; ADR-0152 Amendment 20). The local position is in blocks,
 * so the shader's {@code spriteMin + fract(local) * spriteSize} tiles the block's texture once a block across a
 * merged quad. A side face's texture stands upright and none is mirrored as a viewer outside the hull sees it, as
 * vanilla draws blocks. Pure.
 */
public final class PhysicalQuadGeometry {

    /** The scale the shader divides a sprite's atlas bounds by: they travel as shorts. */
    public static final int SPRITE_SCALE = 32767;

    private PhysicalQuadGeometry() {
    }

    /**
     * @param merged the face
     * @param cell the size of one cell of its level of detail, blocks
     * @return its corners in the order of {@link GreedyFaces.Merged#occlusion()}, each {x, y, z, u, v}: a position in
     *     blocks from the grid's origin and the local texture position in blocks
     */
    public static float[][] corners(GreedyFaces.Merged merged, int cell) {
        Objects.requireNonNull(merged, "merged");
        if (cell < 1) {
            throw new IllegalArgumentException("cell must be at least 1: " + cell);
        }
        AppearanceGrid.Face face = merged.face();
        int[] u = switch (face) {
            case UP, DOWN, NORTH, SOUTH -> new int[] {1, 0, 0};
            case WEST, EAST -> new int[] {0, 0, 1};
        };
        int[] v = switch (face) {
            case UP, DOWN -> new int[] {0, 0, 1};
            default -> new int[] {0, 1, 0};
        };
        float ox = merged.x() + (face == AppearanceGrid.Face.EAST ? cell : 0);
        float oy = merged.y() + (face == AppearanceGrid.Face.UP ? cell : 0);
        float oz = merged.z() + (face == AppearanceGrid.Face.SOUTH ? cell : 0);
        boolean side = face != AppearanceGrid.Face.UP && face != AppearanceGrid.Face.DOWN;
        boolean mirrored = face == AppearanceGrid.Face.NORTH || face == AppearanceGrid.Face.EAST;
        int w = merged.width();
        int h = merged.height();
        int[][] steps = {{0, 0}, {w, 0}, {w, h}, {0, h}};
        float[][] out = new float[4][];
        for (int i = 0; i < 4; i++) {
            int du = steps[i][0];
            int dv = steps[i][1];
            out[i] = new float[] {ox + du * u[0] + dv * v[0], oy + du * u[1] + dv * v[1], oz + du * u[2] + dv * v[2],
                mirrored ? w - du : du, side ? h - dv : dv};
        }
        return out;
    }

    /**
     * @param fraction an atlas coordinate or extent, 0 to 1
     * @return it as the short the vertex carries
     */
    public static int encode(float fraction) {
        return Math.round(Math.max(0f, Math.min(1f, fraction)) * SPRITE_SCALE);
    }

    /**
     * A baked model's texture position as a local one, so the same shader draws a model block's own quads: inside its
     * sprite, never reaching 1, where {@code fract} would wrap it to the sprite's far side.
     *
     * @param atlas the vertex's atlas coordinate
     * @param min its sprite's least coordinate
     * @param max its sprite's greatest
     * @return the local position, 0 to just under 1
     */
    public static float local(float atlas, float min, float max) {
        float extent = max - min;
        if (extent <= 0f) {
            return 0f;
        }
        return Math.max(0f, Math.min(0.9999f, (atlas - min) / extent));
    }
}
