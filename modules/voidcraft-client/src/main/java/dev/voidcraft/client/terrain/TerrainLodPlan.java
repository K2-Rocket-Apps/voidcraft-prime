package dev.voidcraft.client.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/** World-aligned quadtree leaves, ordered with distant coverage and the vanilla handoff first. */
public record TerrainLodPlan(List<Region> regions, List<Tile> requests, int overlap) {
    public static final int CHUNK = 16;
    static final int ROOT = 512;

    public TerrainLodPlan {
        regions = List.copyOf(regions);
        requests = List.copyOf(requests);
    }

    public static TerrainLodPlan around(int chunkX, int chunkZ, int vanillaChunks, int visualChunks) {
        int x = chunkX * CHUNK + CHUNK / 2;
        int z = chunkZ * CHUNK + CHUNK / 2;
        int radius = visualChunks * CHUNK;
        int core = Math.max(0, vanillaChunks - 3) * CHUNK;
        int overlap = (vanillaChunks + 1) * CHUNK;
        List<Region> regions = new ArrayList<>();
        for (int i = Math.floorDiv(x - radius, ROOT) * ROOT; i <= x + radius; i += ROOT) {
            for (int j = Math.floorDiv(z - radius, ROOT) * ROOT; j <= z + radius; j += ROOT) {
                Tile root = new Tile(i, j, ROOT);
                List<Tile> leaves = new ArrayList<>();
                select(root, x, z, core, overlap, radius, leaves);
                if (!leaves.isEmpty()) {
                    leaves.sort(Comparator.comparingInt(tile -> tile.distance(x, z)));
                    regions.add(new Region(root, leaves));
                }
            }
        }
        regions.sort(Comparator.comparingDouble(region -> region.root().radialDistanceSquared(x, z)));
        // Keep each parent resident until all of its selected children can replace it together.
        // Stable aligned parents keep the view filled during a camera move or a budget refusal.
        var requests = new LinkedHashSet<Tile>();
        for (Region region : regions) {
            requests.add(region.root());
        }
        for (Region region : regions) {
            requests.addAll(region.leaves());
        }
        return new TerrainLodPlan(regions, List.copyOf(requests), overlap);
    }

    public record Region(Tile root, List<Tile> leaves) {
        public Region {
            leaves = List.copyOf(leaves);
        }
    }

    private static void select(Tile tile, int x, int z, int core, int overlap, int radius, List<Tile> result) {
        int distance = tile.distance(x, z);
        if (tile.outsideRadius(x, z, radius + CHUNK) || tile.farthest(x, z) <= core) {
            return;
        }
        // Split any tile at the vanilla handoff and refine tiles near the camera. The highest
        // tier can fill the outer radius quickly while fine terrain is still getting built.
        if (tile.blocks() > CHUNK && distance < Math.max(tile.blocks() * 2, overlap)) {
            int half = tile.blocks() / 2;
            select(new Tile(tile.x(), tile.z(), half), x, z, core, overlap, radius, result);
            select(new Tile(tile.x() + half, tile.z(), half), x, z, core, overlap, radius, result);
            select(new Tile(tile.x(), tile.z() + half, half), x, z, core, overlap, radius, result);
            select(new Tile(tile.x() + half, tile.z() + half, half), x, z, core, overlap, radius, result);
        } else {
            result.add(tile);
        }
    }

    public record Tile(int x, int z, int blocks) {
        public int distance(int fromX, int fromZ) {
            int dx = Math.max(x - fromX, fromX - (x + blocks));
            int dz = Math.max(z - fromZ, fromZ - (z + blocks));
            return Math.max(0, Math.max(dx, dz));
        }

        public double radialDistanceSquared(double fromX, double fromZ) {
            double dx = Math.max(0, Math.max(x - fromX, fromX - (x + blocks)));
            double dz = Math.max(0, Math.max(z - fromZ, fromZ - (z + blocks)));
            return dx * dx + dz * dz;
        }

        private boolean outsideRadius(int fromX, int fromZ, int radius) {
            return radialDistanceSquared(fromX, fromZ) > (double) radius * radius;
        }

        private int farthest(int fromX, int fromZ) {
            return Math.max(Math.max(Math.abs(fromX - x), Math.abs(fromX - x - blocks)),
                    Math.max(Math.abs(fromZ - z), Math.abs(fromZ - z - blocks)));
        }
    }
}
