package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.model.space.BlockCell;
import java.nio.ByteBuffer;
import java.util.Objects;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

/**
 * One generation of the hologram's mesh on the GPU (ADR-0084): a vertex array per region for its faces
 * and one for its feature edges, uploaded once from the bytes the mesher's worker wrote and drawn every
 * frame with nothing but a matrix change.
 *
 * <p>Each region's vertices are position-colour-normal quads; their indices are Minecraft's shared
 * sequential quad index buffer, bound into each vertex array as vanilla's own {@code VertexBuffer} binds
 * it. That buffer may grow — and change its index type — whenever anything draws more quads than it
 * held, so every draw binds it again at the size it needs and reads its type then.
 *
 * <p>Render thread only. A region's arrays are deleted when a newer mesh of the region replaces them,
 * and the whole set when its generation is replaced or the hologram is closed.
 */
final class HologramBuffers implements AutoCloseable {

    private final long generation;
    private final int cellSize;
    private final BlockCell origin;
    private final Region[] faces;
    private final Region[] edges;
    private long bytes;

    /**
     * @param generation the region grid the set belongs to
     * @param cellSize the edge of the cells it is meshed from, blocks
     * @param origin the ship-local cell its vertices are measured from: the extent's least corner
     * @param regions how many regions the grid holds
     */
    HologramBuffers(long generation, int cellSize, BlockCell origin, int regions) {
        this.generation = generation;
        this.cellSize = cellSize;
        this.origin = Objects.requireNonNull(origin, "origin");
        this.faces = new Region[regions];
        this.edges = new Region[regions];
    }

    long generation() {
        return generation;
    }

    int cellSize() {
        return cellSize;
    }

    BlockCell origin() {
        return origin;
    }

    /** @return the bytes the set holds on the GPU */
    long bytes() {
        return bytes;
    }

    /**
     * Replaces one region's mesh.
     *
     * @param region the region's index
     * @param faceBytes its faces' vertices, or null for none
     * @param faceVertices how many
     * @param edgeBytes its edges' vertices, or null for none
     * @param edgeVertices how many
     */
    void put(int region, ByteBuffer faceBytes, int faceVertices, ByteBuffer edgeBytes, int edgeVertices) {
        RenderSystem.assertOnRenderThread();
        replace(faces, region, faceBytes, faceVertices);
        replace(edges, region, edgeBytes, edgeVertices);
    }

    private void replace(Region[] regions, int region, ByteBuffer vertices, int count) {
        Region old = regions[region];
        if (old != null) {
            bytes -= old.bytes;
            old.close();
            regions[region] = null;
        }
        if (vertices != null && count > 0) {
            regions[region] = Region.upload(vertices, count);
            bytes += regions[region].bytes;
        }
    }

    /** Draws every region's faces with the shader already applied. */
    void drawFaces() {
        draw(faces);
    }

    /** Draws every region's edges with the shader already applied. */
    void drawEdges() {
        draw(edges);
    }

    /** @return whether the set holds any edge */
    boolean hasEdges() {
        for (Region region : edges) {
            if (region != null) {
                return true;
            }
        }
        return false;
    }

    private static void draw(Region[] regions) {
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        BufferUploader.invalidate();
        try {
            for (Region region : regions) {
                if (region != null) {
                    region.draw(indices);
                }
            }
        } finally {
            GlStateManager._glBindVertexArray(0);
            BufferUploader.invalidate();
        }
    }

    @Override
    public void close() {
        RenderSystem.assertOnRenderThread();
        for (int i = 0; i < faces.length; i++) {
            if (faces[i] != null) {
                faces[i].close();
                faces[i] = null;
            }
            if (edges[i] != null) {
                edges[i].close();
                edges[i] = null;
            }
        }
        bytes = 0;
    }

    /** One region's vertices on the GPU. */
    private static final class Region implements AutoCloseable {

        private final int vertexArray;
        private final int vertexBuffer;
        private final int vertices;
        private final long bytes;

        private Region(int vertexArray, int vertexBuffer, int vertices, long bytes) {
            this.vertexArray = vertexArray;
            this.vertexBuffer = vertexBuffer;
            this.vertices = vertices;
            this.bytes = bytes;
        }

        static Region upload(ByteBuffer vertices, int count) {
            BufferUploader.invalidate();
            int array = GlStateManager._glGenVertexArrays();
            int buffer = GlStateManager._glGenBuffers();
            long size = vertices.remaining();
            try {
                GlStateManager._glBindVertexArray(array);
                GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
                GlStateManager._glBufferData(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STATIC_DRAW);
                DefaultVertexFormat.POSITION_COLOR_NORMAL.setupBufferState();
                RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS).bind(indexCount(count));
            } finally {
                GlStateManager._glBindVertexArray(0);
                BufferUploader.invalidate();
            }
            return new Region(array, buffer, count, size);
        }

        void draw(RenderSystem.AutoStorageIndexBuffer indices) {
            GlStateManager._glBindVertexArray(vertexArray);
            int count = indexCount(vertices);
            // Bound again every draw: the shared buffer grows in place when anything needs more
            // indices, and its type widens with it.
            indices.bind(count);
            RenderSystem.drawElements(GL11.GL_TRIANGLES, count, indices.type().asGLType);
        }

        private static int indexCount(int vertices) {
            return vertices / 4 * 6;
        }

        @Override
        public void close() {
            RenderSystem.glDeleteBuffers(vertexBuffer);
            RenderSystem.glDeleteVertexArrays(vertexArray);
        }
    }
}
