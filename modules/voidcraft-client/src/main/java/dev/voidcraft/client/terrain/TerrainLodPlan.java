package dev.voidcraft.client.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** World-aligned quadtree leaves, ordered with distant coverage and the vanilla handoff first. */
public record TerrainLodPlan(List<Region> regions, List<Tile> requests, int overlap) {
    public static final int CHUNK = 16;
    static final int ROOT = 512;
    static final int WIDE_ROOT = ROOT * 2;
    private static final int NEAR_COVERAGE_ROOTS = 16;
    public static final int STANDARD_CHUNKS = 192;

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
        return around(chunkX, chunkZ, vanillaChunks, visualChunks, minimumTile,
                visualChunks > STANDARD_CHUNKS, Integer.MAX_VALUE);
    }

    public static TerrainLodPlan around(int chunkX, int chunkZ, int vanillaChunks, int visualChunks, int minimumTile,
            boolean wide, int drawCeiling) {
        int x = chunkX * CHUNK + CHUNK / 2;
        int z = chunkZ * CHUNK + CHUNK / 2;
        int radius = visualChunks * CHUNK;
        int core = Math.max(0, vanillaChunks - 3) * CHUNK;
        int overlap = (vanillaChunks + 1) * CHUNK;
        List<Region> regions = new ArrayList<>();
        List<Region> detail = new ArrayList<>();
        int width = wide ? WIDE_ROOT : ROOT;
        int extent = radius + CHUNK;
        int bounds = wide ? extent : radius;
        Comparator<Region> nearFirst = Comparator.comparingDouble(region -> region.root().radialDistanceSquared(x, z));
        for (int i = Math.floorDiv(x - bounds, width) * width; i <= x + bounds; i += width) {
            for (int j = Math.floorDiv(z - bounds, width) * width; j <= z + bounds; j += width) {
                Tile root = new Tile(i, j, width, true);
                if (root.outsideRadius(x, z, extent)) {
                    continue;
                }
                if (!wide) {
                    Region region = detailed(root, x, z, core, overlap, radius, minimumTile);
                    regions.add(region);
                    detail.add(region);
                    continue;
                }
                List<Region> children = new ArrayList<>(4);
                if (root.distance(x, z) <= WIDE_ROOT) {
                    for (int dx = 0; dx < WIDE_ROOT; dx += ROOT) {
                        for (int dz = 0; dz < WIDE_ROOT; dz += ROOT) {
                            Tile child = new Tile(i + dx, j + dz, ROOT, true);
                            // A parent can be fully replaced only if each quadrant also has coverage.
                            Region region = child.outsideRadius(x, z, extent) ? new Region(child, List.of(), List.of(),
                                    List.of()) : detailed(child, x, z, core, overlap, radius, minimumTile);
                            children.add(region);
                            detail.add(region);
                        }
                    }
                    children.sort(nearFirst);
                }
                regions.add(new Region(root, List.of(), List.of(), children));
            }
        }
        regions.sort(nearFirst);
        detail.sort(nearFirst);
        return new TerrainLodPlan(regions, requests(regions, detail, wide, drawCeiling), overlap);
    }

    private static List<Tile> requests(List<Region> regions, List<Region> detail, boolean wide, int drawCeiling) {
        // Keep each parent resident until all of its selected children can replace it together.
        // Stable aligned parents keep the view filled during a camera move or a budget refusal.
        var requests = new LinkedHashSet<Tile>();
        int roots = Math.min(drawCeiling, regions.size());
        boolean canRefine = drawCeiling - roots >= (wide ? 3 : 1);
        if (wide && canRefine && roots > 0) {
            // Fill a nearby area first, then give the camera's own coarse region priority at the vanilla handoff.
            regions.subList(0, Math.min(NEAR_COVERAGE_ROOTS, roots)).forEach(region -> requests.add(region.root()));
            regions.get(0).children().forEach(child -> requests.add(child.root()));
        }
        for (Region region : regions.subList(0, roots)) {
            requests.add(region.root());
        }
        if (!canRefine) {
            return List.copyOf(requests);
        }
        for (Region region : detail) {
            requests.add(region.root());
        }
        for (Region region : detail) {
            for (Section section : region.sections()) {
                requests.add(section.parent());
            }
        }
        for (Region region : detail) {
            requests.addAll(region.leaves());
        }
        return List.copyOf(requests);
    }

    private static Region detailed(Tile root, int x, int z, int core, int overlap, int radius, int minimumTile) {
        Tile tile = new Tile(root.x(), root.z(), ROOT);
        List<Tile> leaves = new ArrayList<>();
        select(tile, x, z, core, overlap, radius, minimumTile, leaves);
        leaves.sort(Comparator.comparingInt(leaf -> leaf.distance(x, z)));
        return new Region(root, leaves, sections(tile, leaves, x, z, radius), List.of());
    }

    /** Select a complete replacement for a parent, or retain the parent under upload or draw pressure. */
    public void selectReady(int drawBudget, Predicate<Tile> ready, Consumer<Tile> draw, Consumer<Tile> uncovered) {
        int extra = Math.max(0, drawBudget - regions.size());
        for (int i = 0; i < regions.size(); i++) {
            Region region = regions.get(i);
            if (i < drawBudget) {
                extra = region.selectReady(extra, ready, draw, uncovered);
            } else {
                uncovered.accept(region.root());
            }
        }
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

    public record Region(Tile root, List<Tile> leaves, List<Section> sections, List<Region> children) {
        public Region {
            leaves = List.copyOf(leaves);
            sections = List.copyOf(sections);
            children = List.copyOf(children);
        }

        private int selectReady(int extra, Predicate<Tile> ready, Consumer<Tile> draw, Consumer<Tile> uncovered) {
            int childCost = children.size() - 1;
            int sectionCost = sections.size() - 1;
            if (childCost >= 0 && childCost <= extra && children.stream().allMatch(child -> ready.test(child.root))) {
                extra -= childCost;
                for (Region child : children) {
                    extra = child.selectReady(extra, ready, draw, uncovered);
                }
            } else if (sectionCost >= 0 && sectionCost <= extra
                    && (!ready.test(root) || sections.stream().allMatch(section -> ready.test(section.parent())))) {
                // A remote radius can exclude a root and an outer section indefinitely. When no root is
                // available, keep the inner sections and limit the fade to the nearest actual hole.
                extra -= sectionCost;
                for (Section section : sections) {
                    int cost = section.leaves().size() - 1;
                    if (cost <= extra && section.leaves().stream().allMatch(ready)) {
                        section.leaves().forEach(draw);
                        extra -= cost;
                    } else if (ready.test(section.parent())) {
                        draw.accept(section.parent());
                    } else {
                        uncovered.accept(section.parent());
                    }
                }
            } else if (ready.test(root)) {
                draw.accept(root);
            } else {
                uncovered.accept(root);
            }
            return extra;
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
