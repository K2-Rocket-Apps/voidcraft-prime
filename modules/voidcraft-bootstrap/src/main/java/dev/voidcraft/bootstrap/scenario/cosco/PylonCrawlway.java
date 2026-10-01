package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;

/**
 * The crawlway up a pylon: from the secondary hull's spine, out along a stub corridor, then flight
 * after flight of four stairs climbing outboard inside the swept pylon — a landing on each deck where
 * it shifts aft with the pylon's sweep — until the last landing is inside the nacelle, and along its
 * cross corridor to the nacelle's spine.
 *
 * <p>It is two lanes wide throughout and walkable by a player: every stair has clear air above it to
 * the height a step up needs, the deck floor above each flight is cut away over it, and each landing
 * joins the next flight's foot on the same deck.
 */
final class PylonCrawlway implements CoscoFeature {

    /**
     * One flight: from floor {@code floor} at {@code x} (port-local), four stairs outboard to the
     * landing at {@code x + 5} on the next deck, in the lanes {@code z} and {@code z + 1}.
     */
    record Flight(int floor, int x, int z) {
    }

    /**
     * A flat run on a deck floor between two cells, inclusive, two lanes from {@code z}.
     */
    record Walk(int floor, int xFrom, int xTo, int zFrom, int zTo) {
    }

    private final String name;
    private final boolean mirrored;
    private final List<Flight> flights;
    private final List<Walk> walks;
    private final BlockRegion box;

    PylonCrawlway(String name, boolean mirrored, List<Flight> flights, List<Walk> walks) {
        this.name = name;
        this.mirrored = mirrored;
        this.flights = List.copyOf(flights);
        this.walks = List.copyOf(walks);
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Flight f : flights) {
            for (int x : new int[] {hullX(f.x()), hullX(f.x() + 5)}) {
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
            }
            minY = Math.min(minY, f.floor());
            maxY = Math.max(maxY, f.floor() + 2 * CoscoSpec.DECK_PITCH);
            minZ = Math.min(minZ, f.z());
            maxZ = Math.max(maxZ, f.z() + 1);
        }
        for (Walk w : walks) {
            for (int x : new int[] {hullX(w.xFrom()), hullX(w.xTo())}) {
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
            }
            minY = Math.min(minY, w.floor());
            maxY = Math.max(maxY, w.floor() + CoscoSpec.DECK_AIR);
            minZ = Math.min(minZ, Math.min(w.zFrom(), w.zTo()) - 1);
            maxZ = Math.max(maxZ, Math.max(w.zFrom(), w.zTo()) + 2);
        }
        this.box = BlockRegion.between(new BlockCell(minX - 1, minY, minZ), new BlockCell(maxX + 1, maxY, maxZ));
    }

    String name() {
        return name;
    }

    List<Flight> flights() {
        return flights;
    }

    List<Walk> walks() {
        return walks;
    }

    private int hullX(int localX) {
        return mirrored ? -1 - localX : localX;
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.STRUCTURE;
    }

    /**
     * Whether a cell is on the crawlway's walking route: a passage for the bulkhead pass.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return true on the route
     */
    boolean onRoute(int x, int y, int z) {
        if (!(x >= box.min().x() && x <= box.max().x() && y >= box.min().y() && y <= box.max().y()
                && z >= box.min().z() && z <= box.max().z())) {
            return false;
        }
        int lx = mirrored ? -1 - x : x;
        for (Walk w : walks) {
            int zLo = Math.min(w.zFrom(), w.zTo());
            int zHi = Math.max(w.zFrom(), w.zTo()) + 1;
            if (y > w.floor() && y <= w.floor() + CoscoSpec.DECK_AIR && lx >= Math.min(w.xFrom(), w.xTo())
                    && lx <= Math.max(w.xFrom(), w.xTo()) && z >= zLo && z <= zHi) {
                return true;
            }
        }
        for (Flight f : flights) {
            if (z >= f.z() && z <= f.z() + 1 && lx >= f.x() && lx <= f.x() + 5 && y > f.floor()
                    && y <= f.floor() + 9) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        for (Walk w : walks) {
            int zLo = Math.min(w.zFrom(), w.zTo());
            int zHi = Math.max(w.zFrom(), w.zTo()) + 1;
            for (int lx = Math.min(w.xFrom(), w.xTo()); lx <= Math.max(w.xFrom(), w.xTo()); lx++) {
                int x = hullX(lx);
                for (int z = zLo; z <= zHi; z++) {
                    c.setInterior(x, w.floor(), z, CoscoBlocks.Block.GRATE);
                    for (int level = 1; level <= CoscoSpec.DECK_AIR; level++) {
                        c.clearInterior(x, w.floor() + level, z);
                    }
                }
                // Side rails of the walk: wall where the lanes meet rooms or shelves.
                for (int z : new int[] {zLo - 1, zHi + 1}) {
                    for (int level = 1; level <= CoscoSpec.DECK_AIR; level++) {
                        if (c.isEmpty(x, w.floor() + level, z) && !onRoute(x, w.floor() + level, z)) {
                            c.setInterior(x, w.floor() + level, z, CoscoBlocks.Block.WALL_PANEL);
                        }
                    }
                }
            }
        }
        BlockFacing up = mirrored ? BlockFacing.WEST : BlockFacing.EAST;
        for (Flight f : flights) {
            for (int z = f.z(); z <= f.z() + 1; z++) {
                // The foot of the flight and its landing stand on floors.
                c.setInterior(hullX(f.x()), f.floor(), z, CoscoBlocks.Block.GRATE);
                c.setInterior(hullX(f.x() + 5), f.floor() + CoscoSpec.DECK_PITCH, z, CoscoBlocks.Block.GRATE);
                for (int step = 1; step <= 4; step++) {
                    int x = hullX(f.x() + step);
                    int top = f.floor() + step;
                    for (int y = f.floor() + 1; y < top; y++) {
                        c.setInterior(x, y, z, CoscoBlocks.Block.SMOOTH_QUARTZ);
                    }
                    c.setInterior(x, top, z, CoscoBlocks.Block.QUARTZ_STAIRS, up);
                    for (int y = top + 1; y <= top + 4; y++) {
                        c.clearInterior(x, y, z);
                    }
                }
                for (int y = f.floor() + 1; y <= f.floor() + CoscoSpec.DECK_AIR; y++) {
                    c.clearInterior(hullX(f.x()), y, z);
                }
                for (int y = f.floor() + CoscoSpec.DECK_PITCH + 1; y <= f.floor() + CoscoSpec.DECK_PITCH + 3; y++) {
                    c.clearInterior(hullX(f.x() + 5), y, z);
                }
            }
        }
    }
}
