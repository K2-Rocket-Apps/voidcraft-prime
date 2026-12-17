package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** Meshes use tile-local X/Z and a shared sixteen-block height/color profile on every tile edge. */
public final class TerrainLodMesh {
    private static final int CELLS = 8;
    private static final int EDGE_STEP = 16;
    public static final int MAX_VERTICES = (CELLS * CELLS * 4 + 4 * CELLS * 3) * 3;
    private final Vertex[] vertices;
    private final int count;
    private final float bottom;
    private final float top;

    private TerrainLodMesh(Vertex[] vertices, int count, float bottom, float top) {
        this.vertices = vertices;
        this.count = count;
        this.bottom = bottom;
        this.top = top;
    }

    public int count() { return count; }

    public float bottom() { return bottom; }

    public float top() { return top; }

    public void visit(Consumer<Vertex> visitor) {
        for (int i = 0; i < count; i++) {
            visitor.accept(vertices[i]);
        }
    }

    public static TerrainLodMesh build(Tile tile, Surface surface) {
        return new Builder(tile, surface).build();
    }

    @FunctionalInterface
    public interface Surface {
        Sample sample(int x, int z);
    }

    public record Sample(float height, int rgb) {
    }

    public record Vertex(int x, float y, int z, int rgb) {
    }

    private static final class Builder {
        private final Tile tile;
        private final Surface surface;
        private final Map<Long, Sample> samples = new HashMap<>();
        private final Vertex[] vertices = new Vertex[MAX_VERTICES];
        private int count;
        private float bottom = Float.POSITIVE_INFINITY;
        private float top = Float.NEGATIVE_INFINITY;

        Builder(Tile tile, Surface surface) {
            this.tile = tile;
            this.surface = surface;
        }

        TerrainLodMesh build() {
            int size = tile.blocks();
            int step = size / CELLS;
            for (int z = 0; z < size; z += step) {
                for (int x = 0; x < size; x += step) {
                    Vertex centre = vertex(x + step / 2, z + step / 2);
                    side(centre, x, z, 0, 1, step, x == 0);
                    side(centre, x, z + step, 1, 0, step, z + step == size);
                    side(centre, x + step, z + step, 0, -1, step, x + step == size);
                    side(centre, x + step, z, -1, 0, step, z == 0);
                }
            }
            return new TerrainLodMesh(vertices, count, bottom, top);
        }

        private void side(Vertex centre, int x, int z, int dx, int dz, int length, boolean outside) {
            int step = outside ? Math.min(length, EDGE_STEP) : length;
            Vertex from = vertex(x, z);
            for (int offset = step; offset <= length; offset += step) {
                Vertex to = vertex(x + dx * offset, z + dz * offset);
                add(centre);
                add(from);
                add(to);
                from = to;
            }
        }

        private void add(Vertex vertex) {
            vertices[count++] = vertex;
            bottom = Math.min(bottom, vertex.y());
            top = Math.max(top, vertex.y());
        }

        private Vertex vertex(int x, int z) {
            int size = tile.blocks();
            boolean xEdge = x == 0 || x == size;
            boolean zEdge = z == 0 || z == size;
            Sample sample;
            if (xEdge && z % EDGE_STEP != 0) {
                int anchor = z / EDGE_STEP * EDGE_STEP;
                sample = interpolate(sample(x, anchor), sample(x, anchor + EDGE_STEP), z - anchor);
            } else if (zEdge && x % EDGE_STEP != 0) {
                int anchor = x / EDGE_STEP * EDGE_STEP;
                sample = interpolate(sample(anchor, z), sample(anchor + EDGE_STEP, z), x - anchor);
            } else {
                sample = sample(x, z);
            }
            return new Vertex(x, sample.height(), z, sample.rgb());
        }

        private Sample sample(int x, int z) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            long key = ((long) x << 32) | z;
            return samples.computeIfAbsent(key, ignored -> surface.sample(tile.x() + x, tile.z() + z));
        }

        private static Sample interpolate(Sample a, Sample b, int offset) {
            float height = a.height() + (b.height() - a.height()) * (offset / (float) EDGE_STEP);
            int rgb = 0;
            for (int shift = 0; shift <= 16; shift += 8) {
                int from = a.rgb() >> shift & 255;
                int to = b.rgb() >> shift & 255;
                rgb |= ((from * (EDGE_STEP - offset) + to * offset) / EDGE_STEP) << shift;
            }
            return new Sample(height, rgb);
        }
    }
}
