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

    /** Ground-level coverage starts smaller and expands in stable bands as the camera climbs. */
    public static int coverageChunks(int vanillaChunks, int maximum, double heightAboveSea) {
        int band = (int) Math.max(0, Math.min(16, heightAboveSea / 256.0));
        int ground = Math.max(vanillaChunks + 3, maximum * 3 / 4);
        return Math.min(maximum, ground + band * 16);
    }

    public static int minimumTileSize(double heightAboveSea) {
        return heightAboveSea < 768 ? CHUNK : heightAboveSea < 1536 ? 32 : 64;
    }

    public static TerrainLodPlan around(int chunkX, int chunkZ, int vanillaChunks, int visualChunks) {
        return around(chunkX, chunkZ, vanillaChunks, visualChunks, CHUNK);
    }

    public static TerrainLodPlan around(int chunkX, int chunkZ, int vanillaChunks, int visualChunks, int minimumTile) {
        int x = chunkX * CHUNK + CHUNK / 2;
        int z = chunkZ * CHUNK + CHUNK / 2;
        int radius = visualChunks * CHUNK;
        int core = Math.max(0, vanillaChunks - 3) * CHUNK;
        int overlap = (vanillaChunks + 1) * CHUNK;
        List<Region> regions = new ArrayList<>();
        for (int i = Math.floorDiv(x - radius, ROOT) * ROOT; i <= x + radius; i += ROOT) {
            for (int j = Math.floorDiv(z - radius, ROOT) * ROOT; j <= z + radius; j += ROOT) {
                Tile root = new Tile(i, j, ROOT, true);
                Tile detail = new Tile(i, j, ROOT);
                List<Tile> leaves = new ArrayList<>();
                select(detail, x, z, core, overlap, radius, minimumTile, leaves);
                if (!leaves.isEmpty()) {
                    leaves.sort(Comparator.comparingInt(tile -> tile.distance(x, z)));
                    regions.add(new Region(root, leaves, sections(detail, leaves, x, z, radius)));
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
            for (Section section : region.sections()) {
                requests.add(section.parent());
            }
        }
        for (Region region : regions) {
            requests.addAll(region.leaves());
        }
        return new TerrainLodPlan(regions, List.copyOf(requests), overlap);
    }

    private static List<Section> sections(Tile root, List<Tile> leaves, int x, int z, int radius) {
        if (leaves.contains(root)) {
            return List.of(new Section(root, leaves));
        }
        int half = ROOT / 2;
        var sections = new ArrayList<Section>(4);
        for (int dx = 0; dx < ROOT; dx += half) {
            for (int dz = 0; dz < ROOT; dz += half) {
                Tile parent = new Tile(root.x() + dx, root.z() + dz, half);
                if (!parent.outsideRadius(x, z, radius + CHUNK)) {
                    List<Tile> inside = leaves.stream().filter(parent::contains).toList();
                    sections.add(new Section(parent, inside.isEmpty() ? List.of(parent) : inside));
                }
            }
        }
        return List.copyOf(sections);
    }

    public record Region(Tile root, List<Tile> leaves, List<Section> sections) {
        public Region {
            leaves = List.copyOf(leaves);
            sections = List.copyOf(sections);
        }
    }

    public record Section(Tile parent, List<Tile> leaves) {
        public Section {
            leaves = List.copyOf(leaves);
        }
    }

    private static void select(Tile tile, int x, int z, int core, int overlap, int radius,
            int minimumTile, List<Tile> result) {
        int distance = tile.distance(x, z);
        if (tile.outsideRadius(x, z, radius + CHUNK)) {
            return;
        }
        if (tile.farthest(x, z) <= core) {
            result.add(tile);
            return;
        }
        // Split any tile at the vanilla handoff and refine tiles near the camera. The highest
        // tier can fill the outer radius quickly while fine terrain is still getting built.
        if (tile.blocks() > minimumTile && distance < Math.max(tile.blocks() * 2, overlap)) {
            int half = tile.blocks() / 2;
            select(new Tile(tile.x(), tile.z(), half), x, z, core, overlap, radius, minimumTile, result);
            select(new Tile(tile.x() + half, tile.z(), half), x, z, core, overlap, radius, minimumTile, result);
            select(new Tile(tile.x(), tile.z() + half, half), x, z, core, overlap, radius, minimumTile, result);
            select(new Tile(tile.x() + half, tile.z() + half, half), x, z, core, overlap, radius, minimumTile, result);
        } else {
            result.add(tile);
        }
    }

    public record Tile(int x, int z, int blocks, boolean coverage) {
        public Tile(int x, int z, int blocks) {
            this(x, z, blocks, false);
        }

        private boolean contains(Tile other) {
            return other.x >= x && other.z >= z
                    && other.x + other.blocks <= x + blocks && other.z + other.blocks <= z + blocks;
        }

        public boolean touches(Tile other) {
            return x <= other.x + other.blocks && other.x <= x + blocks
                    && z <= other.z + other.blocks && other.z <= z + blocks;
        }

        public boolean affectedByChunk(int chunkX, int chunkZ) {
            int x0 = chunkX * CHUNK;
            int z0 = chunkZ * CHUNK;
            return x0 + CHUNK > x - 128 && x0 <= x + blocks + 128
                    && z0 + CHUNK > z - 128 && z0 <= z + blocks + 128;
        }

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
