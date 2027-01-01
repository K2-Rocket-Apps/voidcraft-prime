package dev.voidcraft.adapter.fabric.client.defense;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.hullfield.HullSkin;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;

/**
 * One ship's {@link HullSkin} on the GPU (Issue #600): every exterior face once, as four identical vertices carrying
 * the face's cell (local to the skin's origin, so a float holds it exactly however far out the shipyard puts her) and
 * its direction in the colour's red byte, which of the cell's neighbours are hull in the green. {@code
 * hull_armour.vsh} places the corners and computes every animation from uniforms, so the mesh is written once a build,
 * off the render thread, and never again until her hull changes.
 *
 * <p>Its indices are Minecraft's shared sequential quad index buffer, bound again at every draw because it grows (and
 * widens its type) whenever anything draws more quads than it held, as in {@code HologramBuffers}. Render thread only,
 * except {@link #vertices}.
 */
final class HullSkinMesh implements AutoCloseable {

    private final int vertexArray;
    private final int vertexBuffer;
    private final int faces;
    private final long bytes;
    private boolean closed;

    private HullSkinMesh(int vertexArray, int vertexBuffer, int faces, long bytes) {
        this.vertexArray = vertexArray;
        this.vertexBuffer = vertexBuffer;
        this.faces = faces;
        this.bytes = bytes;
    }

    /**
     * Writes a skin's vertices into native memory: on the builder thread. The caller owns the buffer and must hand it
     * to {@link #upload} or {@link MemoryUtil#memFree} it.
     *
     * @param skin the skin
     * @return its vertices, or null for an empty skin
     */
    static ByteBuffer vertices(HullSkin skin) {
        int faces = skin.size();
        if (faces == 0) {
            return null;
        }
        ByteBuffer out = MemoryUtil.memAlloc(faces * 4 * HullSkinShader.STRIDE);
        long address = MemoryUtil.memAddress(out);
        int ox = skin.originX();
        int oy = skin.originY();
        int oz = skin.originZ();
        for (int face = 0; face < faces; face++) {
            float x = skin.x(face) - ox;
            float y = skin.y(face) - oy;
            float z = skin.z(face) - oz;
            int colour = colour(skin, face);
            for (int corner = 0; corner < 4; corner++) {
                MemoryUtil.memPutFloat(address, x);
                MemoryUtil.memPutFloat(address + 4, y);
                MemoryUtil.memPutFloat(address + 8, z);
                MemoryUtil.memPutInt(address + 12, colour);
                address += HullSkinShader.STRIDE;
            }
        }
        return out;
    }

    /**
     * What a face's vertices carry as their colour: red the direction, green which neighbours are hull; alpha is
     * opaque so no driver treats the vertex as empty.
     */
    static int colour(HullSkin skin, int face) {
        return (skin.direction(face) & 0xFF) | (skin.beside(face) & 0xFF) << 8 | 0xFF000000;
    }

    /**
     * Uploads vertices written by {@link #vertices} and frees them.
     *
     * @param vertices the vertices
     * @param faces how many faces they hold
     * @return the mesh
     */
    static HullSkinMesh upload(ByteBuffer vertices, int faces) {
        RenderSystem.assertOnRenderThread();
        long size = vertices.remaining();
        BufferUploader.invalidate();
        int array = GlStateManager._glGenVertexArrays();
        int buffer = GlStateManager._glGenBuffers();
        try {
            GlStateManager._glBindVertexArray(array);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            GlStateManager._glBufferData(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STATIC_DRAW);
            DefaultVertexFormat.POSITION_COLOR.setupBufferState();
            RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS).bind(faces * 6);
        } finally {
            GlStateManager._glBindVertexArray(0);
            BufferUploader.invalidate();
            MemoryUtil.memFree(vertices);
        }
        return new HullSkinMesh(array, buffer, faces, size);
    }

    /** Draws every face with the program already applied. */
    void draw() {
        if (closed) {
            return;
        }
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        BufferUploader.invalidate();
        try {
            GlStateManager._glBindVertexArray(vertexArray);
            int count = faces * 6;
            indices.bind(count);
            RenderSystem.drawElements(GL11.GL_TRIANGLES, count, indices.type().asGLType);
        } finally {
            GlStateManager._glBindVertexArray(0);
            BufferUploader.invalidate();
        }
    }

    /** @return the faces it holds */
    int faces() {
        return faces;
    }

    /** @return the bytes it holds on the GPU */
    long bytes() {
        return bytes;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        RenderSystem.glDeleteBuffers(vertexBuffer);
        RenderSystem.glDeleteVertexArrays(vertexArray);
    }
}
