package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockFacing;
import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * A region's mesh as the bytes its vertex buffer holds (ADR-0084).
 *
 * <p>The layout is Minecraft's position-colour-normal vertex, twenty bytes: three floats of position,
 * four unsigned bytes of colour, three signed bytes of normal and one of padding. The client adapter
 * checks its vertex format is this size before it uploads a byte; the bytes themselves are written
 * here, on the mesher's worker thread, so the render thread only copies them to the GPU.
 *
 * <p><b>Faces.</b> Four vertices a quad, wound counter-clockwise seen from outside, so the side a
 * fragment is on is known (the deck cutaway draws the inside of cut plate as its section). Positions
 * are blocks from the extent's minimum. The colour is the family's own, lit from above as the
 * vanilla-shader fallback draws it; its alpha carries the family, {@code 255 - ordinal}, so the
 * hologram's shader can colour it by the mode's palette and the fallback still reads it as opaque.
 * The normal is the face's outward direction.
 *
 * <p><b>Edges.</b> Four vertices a segment: two at its first end and two at its second, each carrying
 * the segment's direction as its normal, so the edge shader can stretch it across the screen a fixed
 * number of pixels wide. The colour's red is the segment's length in blocks (at most 255) and its
 * green its kind, which is how the shader fades a segment too short on screen to be read.
 */
public final class HologramVertices {

    /** The bytes one vertex takes: Minecraft's position-colour-normal format. */
    public static final int STRIDE = 20;

    /** The bytes one quad or one edge takes. */
    public static final int PRIMITIVE_BYTES = 4 * STRIDE;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();

    private HologramVertices() {
    }

    /**
     * @param mesh a region's mesh
     * @return the bytes its faces take
     */
    public static int faceBytes(HullMesher.RegionMesh mesh) {
        return mesh.quads().length * PRIMITIVE_BYTES;
    }

    /**
     * @param mesh a region's mesh
     * @return the bytes its edges take
     */
    public static int edgeBytes(HullMesher.RegionMesh mesh) {
        return mesh.edges().length * PRIMITIVE_BYTES;
    }

    /**
     * Decodes a family from a vertex colour's alpha, as the shader does.
     *
     * @param alpha the alpha byte, 0 to 255
     * @return the family's ordinal
     */
    public static int familyOfAlpha(int alpha) {
        return 255 - alpha;
    }

    /**
     * Writes a region's faces.
     *
     * @param mesh the region's mesh
     * @param out where the vertices go, native byte order, with {@link #faceBytes} remaining
     */
    public static void writeFaces(HullMesher.RegionMesh mesh, ByteBuffer out) {
        Objects.requireNonNull(mesh, "mesh");
        Objects.requireNonNull(out, "out");
        int size = mesh.cellSize();
        float[] u = new float[3];
        float[] v = new float[3];
        float[] base = new float[3];
        float[] corner = new float[3];
        for (long quad : mesh.quads()) {
            BlockFacing facing = HullMesher.quadFacing(quad);
            int axis = facing.stepX() != 0 ? 0 : facing.stepY() != 0 ? 1 : 2;
            int sign = facing.stepX() + facing.stepY() + facing.stepZ();
            base[0] = (float) (mesh.originX() + HullMesher.quadX(quad)) * size;
            base[1] = (float) (mesh.originY() + HullMesher.quadY(quad)) * size;
            base[2] = (float) (mesh.originZ() + HullMesher.quadZ(quad)) * size;
            java.util.Arrays.fill(u, 0.0f);
            java.util.Arrays.fill(v, 0.0f);
            u[(axis + 1) % 3] = (float) HullMesher.quadWidth(quad) * size;
            v[(axis + 2) % 3] = (float) HullMesher.quadHeight(quad) * size;
            int family = HullMesher.quadFamily(quad);
            int rgb = SchematicPalette.shade(FAMILIES[family].argb(), facing.stepY()) & 0xFFFFFF;
            int alpha = 255 - family;
            byte nx = (byte) (facing.stepX() * 127);
            byte ny = (byte) (facing.stepY() * 127);
            byte nz = (byte) (facing.stepZ() * 127);
            for (int i = 0; i < 4; i++) {
                // Counter-clockwise from outside: (0,0) (u) (u+v) (v) for an outward normal along the
                // axis's positive direction, the reverse for its negative.
                int step = sign > 0 ? i : (4 - i) % 4;
                boolean alongU = step == 1 || step == 2;
                boolean alongV = step == 2 || step == 3;
                for (int k = 0; k < 3; k++) {
                    corner[k] = base[k] + (alongU ? u[k] : 0.0f) + (alongV ? v[k] : 0.0f);
                }
                vertex(out, corner[0], corner[1], corner[2], rgb, alpha, nx, ny, nz);
            }
        }
    }

    /**
     * Writes a region's feature edges.
     *
     * @param mesh the region's mesh
     * @param out where the vertices go, native byte order, with {@link #edgeBytes} remaining
     */
    public static void writeEdges(HullMesher.RegionMesh mesh, ByteBuffer out) {
        Objects.requireNonNull(mesh, "mesh");
        Objects.requireNonNull(out, "out");
        int size = mesh.cellSize();
        for (long edge : mesh.edges()) {
            int axis = HullMesher.edgeAxis(edge);
            float x = (float) (mesh.originX() + HullMesher.edgeX(edge)) * size;
            float y = (float) (mesh.originY() + HullMesher.edgeY(edge)) * size;
            float z = (float) (mesh.originZ() + HullMesher.edgeZ(edge)) * size;
            float length = (float) HullMesher.edgeLength(edge) * size;
            float ex = axis == 0 ? x + length : x;
            float ey = axis == 1 ? y + length : y;
            float ez = axis == 2 ? z + length : z;
            byte nx = (byte) (axis == 0 ? 127 : 0);
            byte ny = (byte) (axis == 1 ? 127 : 0);
            byte nz = (byte) (axis == 2 ? 127 : 0);
            // Red is the segment's length in blocks, so the shader can fade one too short on screen to
            // read; green is its kind. The colour it is drawn in is the mode's, not the vertex's.
            int rgb = Math.min(255, Math.round(length)) << 16 | HullMesher.edgeKind(edge) << 8;
            int alpha = 255;
            // Two vertices at each end; the shader pushes the first and last of each quad one way and
            // the middle two the other, which is what makes the line a band.
            vertex(out, x, y, z, rgb, alpha, nx, ny, nz);
            vertex(out, x, y, z, rgb, alpha, nx, ny, nz);
            vertex(out, ex, ey, ez, rgb, alpha, nx, ny, nz);
            vertex(out, ex, ey, ez, rgb, alpha, nx, ny, nz);
        }
    }

    private static void vertex(ByteBuffer out, float x, float y, float z, int rgb, int alpha, byte nx, byte ny,
            byte nz) {
        out.putFloat(x).putFloat(y).putFloat(z);
        out.put((byte) (rgb >> 16)).put((byte) (rgb >> 8)).put((byte) rgb).put((byte) alpha);
        out.put(nx).put(ny).put(nz).put((byte) 0);
    }
}
