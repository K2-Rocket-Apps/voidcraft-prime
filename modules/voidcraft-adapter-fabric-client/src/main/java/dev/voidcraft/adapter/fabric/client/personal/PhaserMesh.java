package dev.voidcraft.adapter.fabric.client.personal;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * A handheld phaser's mesh, as {@code scripts/blender/build_phasers.py} exports it (ADR-0149): a full level of detail
 * for the hands and a reduced one for inventories, the ground and item frames. Each level's triangles are lit ones
 * first, then emissive ones the renderer draws at full brightness.
 *
 * <p>The format is little-endian: {@code VMSH}, u16 version (1), u16 level count; per level six f32 (the box the
 * positions are quantised to, in block units), u32 vertex count, u32 lit-triangle count, u32 emissive-triangle count,
 * the vertices (u16 x, y, z; i8 nx, ny, nz; u16 u, v) and then u16 indices, or u32 when there are more than 65,535
 * vertices. A file that is short, oversized or inconsistent is refused whole.
 */
public final class PhaserMesh {

    /** The most vertices or triangles one level may hold; far above the exported meshes, far below a heap hazard. */
    static final int MAX_ELEMENTS = 250_000;

    private static final byte[] MAGIC = "VMSH".getBytes(StandardCharsets.US_ASCII);

    /**
     * One level of detail.
     *
     * @param positions x, y, z per vertex, in block units
     * @param normals nx, ny, nz per vertex, in -1..1
     * @param uvs u, v per vertex
     * @param indices three per triangle, lit triangles first
     * @param litTriangles how many triangles are lit by the world
     * @param emissiveTriangles how many triangles after them glow
     */
    public record Level(float[] positions, float[] normals, float[] uvs, int[] indices, int litTriangles,
            int emissiveTriangles) {

        /** @return every triangle */
        public int triangles() {
            return litTriangles + emissiveTriangles;
        }
    }

    private final Level full;
    private final Level reduced;

    private final Level distant;

    private PhaserMesh(Level full, Level reduced, Level distant) {
        this.distant = distant;
        this.full = full;
        this.reduced = reduced;
    }

    /** @return the level drawn in the hands */
    public Level full() {
        return full;
    }

    /** @return the level drawn small: in an inventory, on the ground, in a frame */
    public Level reduced() {
        return reduced;
    }

    /** A third distance mesh when supplied. Existing two-level equipment retains the reduced mesh. */
    public Level distant() {
        return distant;
    }

    /**
     * Reads a mesh.
     *
     * @param bytes the file
     * @return the mesh
     * @throws IOException when the file is not a well-formed version-1 mesh
     */
    public static PhaserMesh read(byte[] bytes) throws IOException {
        ByteBuffer in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        try {
            for (byte expected : MAGIC) {
                if (in.get() != expected) {
                    throw new IOException("not a VMSH mesh");
                }
            }
            int version = Short.toUnsignedInt(in.getShort());
            if (version != 1) {
                throw new IOException("unsupported VMSH version " + version);
            }
            int levels = Short.toUnsignedInt(in.getShort());
            if (levels < 1 || levels > 4) {
                throw new IOException("VMSH level count " + levels);
            }
            Level first = level(in);
            Level second = levels > 1 ? level(in) : first;
            Level distant = levels > 2 ? level(in) : second;
            for (int i = 3; i < levels; i++) {
                level(in);
            }
            if (in.hasRemaining()) {
                throw new IOException("VMSH has " + in.remaining() + " trailing bytes");
            }
            return new PhaserMesh(first, second, distant);
        } catch (BufferUnderflowException truncated) {
            throw new IOException("VMSH mesh is truncated", truncated);
        }
    }

    private static Level level(ByteBuffer in) throws IOException {
        float[] lo = {in.getFloat(), in.getFloat(), in.getFloat()};
        float[] hi = {in.getFloat(), in.getFloat(), in.getFloat()};
        for (int i = 0; i < 3; i++) {
            if (!Float.isFinite(lo[i]) || !Float.isFinite(hi[i]) || hi[i] < lo[i] || hi[i] - lo[i] > 4.0f) {
                throw new IOException("VMSH bounds are not a box of at most four blocks");
            }
        }
        long vertices = Integer.toUnsignedLong(in.getInt());
        long lit = Integer.toUnsignedLong(in.getInt());
        long emissive = Integer.toUnsignedLong(in.getInt());
        if (vertices < 3 || vertices > MAX_ELEMENTS || lit + emissive < 1 || lit + emissive > MAX_ELEMENTS) {
            throw new IOException("VMSH counts out of range: " + vertices + " vertices, " + (lit + emissive)
                    + " triangles");
        }
        int count = (int) vertices;
        float[] positions = new float[count * 3];
        float[] normals = new float[count * 3];
        float[] uvs = new float[count * 2];
        for (int v = 0; v < count; v++) {
            for (int axis = 0; axis < 3; axis++) {
                float t = Short.toUnsignedInt(in.getShort()) / 65535.0f;
                positions[v * 3 + axis] = lo[axis] + (hi[axis] - lo[axis]) * t;
            }
            for (int axis = 0; axis < 3; axis++) {
                normals[v * 3 + axis] = in.get() / 127.0f;
            }
            uvs[v * 2] = Short.toUnsignedInt(in.getShort()) / 65535.0f;
            uvs[v * 2 + 1] = Short.toUnsignedInt(in.getShort()) / 65535.0f;
        }
        int triangles = (int) (lit + emissive);
        int[] indices = new int[triangles * 3];
        boolean wide = count > 65535;
        for (int i = 0; i < indices.length; i++) {
            int index = wide ? in.getInt() : Short.toUnsignedInt(in.getShort());
            if (index < 0 || index >= count) {
                throw new IOException("VMSH index " + index + " outside " + count + " vertices");
            }
            indices[i] = index;
        }
        return new Level(positions, normals, uvs, indices, (int) lit, (int) emissive);
    }
}
