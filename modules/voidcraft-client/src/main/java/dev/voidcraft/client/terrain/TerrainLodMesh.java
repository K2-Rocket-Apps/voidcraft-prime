package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** Tile-local geometry, with the same edge height at every point shared by neighboring meshes. */
public final class TerrainLodMesh {
    private static final int CELLS = 8;
    private static final int ROOT_EDGE = 128;
    private static final int EDGE = 16;
    private static final int WEIGHT_BITS = 6;
    private static final int MAX_WEIGHT = (1 << WEIGHT_BITS) - 1;
    public static final int MAX_VERTICES = (CELLS * CELLS * 4 + 4 * CELLS) * 3;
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

    void write(DataOutput output) throws IOException {
        output.writeShort(count);
        for (int i = 0; i < count; i++) {
            Vertex vertex = vertices[i];
            output.writeShort(vertex.x());
            output.writeFloat(vertex.y());
            output.writeShort(vertex.z());
            output.writeInt(vertex.rgb());
            output.writeInt(vertex.materialsLow());
            output.writeInt(vertex.materialsHigh());
        }
    }

    static TerrainLodMesh read(DataInput input, int width) throws IOException {
        int count = input.readUnsignedShort();
        if (count == 0 || count > MAX_VERTICES || count % 3 != 0) {
            throw new IOException("Invalid terrain vertex count");
        }
        var vertices = new Vertex[count];
        float bottom = Float.POSITIVE_INFINITY;
        float top = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            int x = input.readUnsignedShort();
            float y = input.readFloat();
            int z = input.readUnsignedShort();
            // Minecraft biome colormaps can retain an alpha byte, which the GPU mesh never used.
            int rgb = input.readInt() & 0xffffff;
            int low = input.readInt();
            int high = input.readInt();
            if (x > width || z > width || !Float.isFinite(y) || Math.abs(y) > 32768
                    || (rgb | low | high) >>> 24 != 0 || (low | high) == 0) {
                throw new IOException("Invalid terrain vertex");
            }
            vertices[i] = new Vertex(x, y, z, rgb, low, high);
            bottom = Math.min(bottom, y);
            top = Math.max(top, y);
        }
        return new TerrainLodMesh(vertices, count, bottom, top);
    }

    public static TerrainLodMesh build(Tile tile, Surface surface) {
        return new Builder(tile, surface).build();
    }

    @FunctionalInterface
    public interface Surface {
        Sample sample(int x, int z);
    }

    public enum Material {
        GRASS, OAK_FOREST, SPRUCE_FOREST, WATER, SAND, STONE, SNOW, TERRACOTTA
    }

    public record Sample(float height, int rgb, Material material) {
    }

    public record Vertex(int x, float y, int z, int rgb, int materialsLow, int materialsHigh) {
    }

    private record ShadedColumn(float height, int rgb, int materialsLow, int materialsHigh) {
        static ShadedColumn from(Sample sample) {
            int material = sample.material().ordinal();
            int weight = MAX_WEIGHT << ((material % 4) * WEIGHT_BITS);
            return new ShadedColumn(sample.height(), sample.rgb() & 0xffffff, material < 4 ? weight : 0,
                    material >= 4 ? weight : 0);
        }
    }

    private record Point(int x, int z, ShadedColumn sample) {
    }

    private static final class Builder {
        private final Tile tile;
        private final Surface surface;
        private final Map<Long, ShadedColumn> samples = new HashMap<>();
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
            int step = size == TerrainLodPlan.ROOT && (tile.coverage() || !crossesShore()) ? ROOT_EDGE : size / CELLS;
            if (size == TerrainLodPlan.WIDE_ROOT) {
                // Keep the canonical 128 m samples on the shared perimeter and subsample the interior.
                step = ROOT_EDGE * 2;
            }
            for (int z = 0; z < size; z += step) {
                for (int x = 0; x < size; x += step) {
                    ShadedColumn fill = sample(x + step / 2, z + step / 2);
                    Point centre = new Point(x + step / 2, z + step / 2, fill);
                    if (size < TerrainLodPlan.ROOT && step <= EDGE && flatCell(x, z, step, centre)) {
                        continue;
                    }
                    side(centre, x, z, 0, 1, step, x == 0);
                    side(centre, x, z + step, 1, 0, step, z + step == size);
                    side(centre, x + step, z + step, 0, -1, step, x + step == size);
                    side(centre, x + step, z, -1, 0, step, z == 0);
                }
            }
            return new TerrainLodMesh(vertices, count, bottom, top);
        }

        private boolean flatCell(int x, int z, int step, Point centre) {
            Point a = vertex(x, z);
            Point b = vertex(x, z + step);
            Point c = vertex(x + step, z + step);
            Point d = vertex(x + step, z);
            ShadedColumn middle = centre.sample();
            if (!matches(a, middle) || !matches(b, middle) || !matches(c, middle) || !matches(d, middle)) {
                return false;
            }
            add(a);
            add(b);
            add(c);
            add(a);
            add(c);
            add(d);
            return true;
        }

        private static boolean matches(Point point, ShadedColumn centre) {
            ShadedColumn sample = point.sample();
            return Math.abs(sample.height() - centre.height()) < 0.375
                    && sample.materialsLow() == centre.materialsLow()
                    && sample.materialsHigh() == centre.materialsHigh();
        }

        private boolean crossesShore() {
            boolean water = false;
            boolean land = false;
            int waterWeight = MAX_WEIGHT << (Material.WATER.ordinal() * WEIGHT_BITS);
            for (int z = 0; z <= TerrainLodPlan.ROOT; z += ROOT_EDGE) {
                for (int x = 0; x <= TerrainLodPlan.ROOT; x += ROOT_EDGE) {
                    boolean submerged = sample(x, z).materialsLow() == waterWeight;
                    water |= submerged;
                    land |= !submerged;
                    if (water && land) {
                        return true;
                    }
                }
            }
            return false;
        }

        private void side(Point centre, int x, int z, int dx, int dz, int length, boolean outside) {
            int edge = edgeSpacing(dx == 0 ? tile.x() + x : tile.z() + z);
            int step = outside ? Math.min(length, edge) : length;
            Point from = vertex(x, z);
            for (int offset = step; offset <= length; offset += step) {
                Point to = vertex(x + dx * offset, z + dz * offset);
                add(centre);
                add(from);
                add(to);
                from = to;
            }
        }

        private void add(Point point) {
            ShadedColumn sample = point.sample();
            vertices[count++] = new Vertex(point.x(), sample.height(), point.z(), sample.rgb(),
                    sample.materialsLow(), sample.materialsHigh());
            bottom = Math.min(bottom, sample.height());
            top = Math.max(top, sample.height());
        }

        private Point vertex(int x, int z) {
            int size = tile.blocks();
            int worldX = tile.x() + x;
            int worldZ = tile.z() + z;
            // At a junction with a root edge, use its resolved height as the fine edge anchor.
            int offsetZ = Math.floorMod(worldZ, EDGE);
            int offsetX = Math.floorMod(worldX, EDGE);
            ShadedColumn surfaceSample;
            if ((x == 0 || x == size) && !rootAxis(worldX) && offsetZ != 0) {
                int start = z - offsetZ;
                surfaceSample = interpolate(rootEdgeSample(x, start), rootEdgeSample(x, start + EDGE), offsetZ, EDGE);
            } else if ((z == 0 || z == size) && !rootAxis(worldZ) && offsetX != 0) {
                int start = x - offsetX;
                surfaceSample = interpolate(rootEdgeSample(start, z), rootEdgeSample(start + EDGE, z), offsetX, EDGE);
            } else {
                surfaceSample = rootEdgeSample(x, z);
            }
            return new Point(x, z, surfaceSample);
        }

        private ShadedColumn rootEdgeSample(int x, int z) {
            int worldX = tile.x() + x;
            int worldZ = tile.z() + z;
            int offsetZ = Math.floorMod(worldZ, ROOT_EDGE);
            int offsetX = Math.floorMod(worldX, ROOT_EDGE);
            if (rootAxis(worldX) && offsetZ != 0) {
                int start = z - offsetZ;
                return interpolate(sample(x, start), sample(x, start + ROOT_EDGE), offsetZ, ROOT_EDGE);
            }
            if (rootAxis(worldZ) && offsetX != 0) {
                int start = x - offsetX;
                return interpolate(sample(start, z), sample(start + ROOT_EDGE, z), offsetX, ROOT_EDGE);
            }
            return sample(x, z);
        }

        private ShadedColumn sample(int x, int z) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            long key = ((long) x << 32) | (z & 0xffffffffL);
            return samples.computeIfAbsent(key,
                    ignored -> ShadedColumn.from(surface.sample(tile.x() + x, tile.z() + z)));
        }

        private static int edgeSpacing(int axis) {
            return rootAxis(axis) ? ROOT_EDGE : EDGE;
        }

        private static boolean rootAxis(int axis) {
            return Math.floorMod(axis, TerrainLodPlan.ROOT) == 0;
        }

        private static ShadedColumn interpolate(ShadedColumn a, ShadedColumn b, int offset, int step) {
            if (offset == 0) {
                return a;
            }
            float height = a.height() + (b.height() - a.height()) * (offset / (float) step);
            return new ShadedColumn(height, blend(a.rgb(), b.rgb(), offset, step, 8),
                    blend(a.materialsLow(), b.materialsLow(), offset, step, WEIGHT_BITS),
                    blend(a.materialsHigh(), b.materialsHigh(), offset, step, WEIGHT_BITS));
        }

        // Both RGB and the four weights in a group fit exactly in 24 bits.
        private static int blend(int a, int b, int offset, int step, int bits) {
            int mask = (1 << bits) - 1;
            int result = 0;
            for (int shift = 0; shift < 24; shift += bits) {
                int from = a >> shift & mask;
                int to = b >> shift & mask;
                int value = (from * (step - offset) + to * offset + step / 2) / step;
                result |= value << shift;
            }
            return result;
        }
    }
}
