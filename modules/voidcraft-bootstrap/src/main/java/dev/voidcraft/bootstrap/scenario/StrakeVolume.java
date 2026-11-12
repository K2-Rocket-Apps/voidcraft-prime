package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The USS Strake's envelope rasterised once: every cell {@link StrakeShape} puts inside her, how
 * deep each hull cell lies under her skin, and which cells are her habitable interior.
 *
 * <p>Depth is measured inside the primary hull and the command blister alone, not through the wings
 * or nacelles, so a wing root never thickens or thins the pressure hull it joins. Interior cells are
 * those three layers or more under the skin and between the engineering aft wall and the main
 * viewscreen; every other deep cell is solid core. Nothing in her pressure hull is left as an air
 * pocket that is not a room somebody can walk into.
 */
final class StrakeVolume {

    private static final int MIN_X = -26;
    private static final int MAX_X = 26;
    private static final int MIN_Y = -1;
    private static final int MAX_Y = 18;
    private static final int MIN_Z = -52;
    private static final int MAX_Z = 58;

    private final Map<BlockCell, StrakeShape.Part> parts = new HashMap<>();
    private final Map<BlockCell, Integer> depth = new HashMap<>();
    private final Set<BlockCell> interior = new HashSet<>();
    private final Set<BlockCell> attached = new HashSet<>();

    /**
     * Rasterises her.
     *
     * @param firstInteriorZ the most aft interior z
     * @param lastInteriorZ the most forward interior z
     */
    StrakeVolume(int firstInteriorZ, int lastInteriorZ) {
        for (int x = MIN_X; x <= MAX_X; x++) {
            for (int y = MIN_Y; y <= MAX_Y; y++) {
                for (int z = MIN_Z; z <= MAX_Z; z++) {
                    StrakeShape.Part part = StrakeShape.part(x, y, z);
                    if (part != null) {
                        parts.put(new BlockCell(x, y, z), part);
                    }
                }
            }
        }
        measureDepth();
        for (Map.Entry<BlockCell, Integer> entry : depth.entrySet()) {
            BlockCell cell = entry.getKey();
            if (cell.y() >= 2 && entry.getValue() >= requiredDepth(cell.z())
                    && cell.z() >= firstInteriorZ && cell.z() <= lastInteriorZ) {
                interior.add(cell);
            }
        }
    }

    /**
     * How many layers of plating a pressure-hull wall needs at {@code z} before the cell behind it is
     * habitable. The bridge and bow section, which take the fire, are armoured two layers deep behind
     * the paint; the long main hall and engineering, whose flanks are covered by the wing roots, are
     * one. The deck (the cell row at {@code y = 1}) is always armour.
     */
    static int requiredDepth(int z) {
        return z > StrakeHull.BRIDGE_BULKHEAD ? 3 : 2;
    }

    private void measureDepth() {
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        for (Map.Entry<BlockCell, StrakeShape.Part> entry : parts.entrySet()) {
            if (!pressure(entry.getValue())) {
                continue;
            }
            BlockCell cell = entry.getKey();
            if (touchesOutside(cell)) {
                depth.put(cell, 1);
                queue.add(cell);
            }
        }
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            int next = depth.get(cell) + 1;
            for (BlockCell neighbour : neighbours(cell)) {
                if (isPressure(neighbour) && !depth.containsKey(neighbour)) {
                    depth.put(neighbour, next);
                    queue.add(neighbour);
                }
            }
        }
    }

    private boolean touchesOutside(BlockCell cell) {
        for (BlockCell neighbour : neighbours(cell)) {
            if (!isPressure(neighbour)) {
                return true;
            }
        }
        return false;
    }

    private boolean isPressure(BlockCell cell) {
        StrakeShape.Part part = parts.get(cell);
        return part != null && pressure(part);
    }

    private static boolean pressure(StrakeShape.Part part) {
        return part == StrakeShape.Part.HULL || part == StrakeShape.Part.BLISTER;
    }

    static BlockCell[] neighbours(BlockCell cell) {
        return new BlockCell[] {
            new BlockCell(cell.x() + 1, cell.y(), cell.z()), new BlockCell(cell.x() - 1, cell.y(), cell.z()),
            new BlockCell(cell.x(), cell.y() + 1, cell.z()), new BlockCell(cell.x(), cell.y() - 1, cell.z()),
            new BlockCell(cell.x(), cell.y(), cell.z() + 1), new BlockCell(cell.x(), cell.y(), cell.z() - 1)};
    }

    /** Every cell inside her envelope. */
    Set<BlockCell> solid() {
        return parts.keySet();
    }

    /** Whether a cell is inside her envelope, or holds a block bolted to the outside of it. */
    boolean contains(BlockCell cell) {
        return parts.containsKey(cell) || attached.contains(cell);
    }

    /**
     * Records a block mounted outside her envelope, so cells behind it are no longer exposed.
     *
     * @param cell the mount's cell
     */
    void attach(BlockCell cell) {
        if (!parts.containsKey(cell)) {
            attached.add(cell);
        }
    }

    /** The part a cell belongs to, or {@code null}. */
    StrakeShape.Part part(BlockCell cell) {
        return parts.get(cell);
    }

    /** Layers under the skin inside the pressure hull (1 is the skin); 0 for cells outside it. */
    int depth(BlockCell cell) {
        return depth.getOrDefault(cell, 0);
    }

    /** Whether a cell is habitable interior air. */
    boolean interior(BlockCell cell) {
        return interior.contains(cell);
    }

    /** Every interior cell. */
    Set<BlockCell> interior() {
        return interior;
    }

    /**
     * Which faces of a cell look into habitable air.
     *
     * @param cell a cell of her envelope
     * @return bit set, as {@link #exposure}: 1 +x, 2 -x, 4 +y, 8 -y, 16 +z, 32 -z
     */
    int inward(BlockCell cell) {
        int bits = 0;
        if (interior(new BlockCell(cell.x() + 1, cell.y(), cell.z()))) {
            bits |= 1;
        }
        if (interior(new BlockCell(cell.x() - 1, cell.y(), cell.z()))) {
            bits |= 2;
        }
        if (interior(new BlockCell(cell.x(), cell.y() + 1, cell.z()))) {
            bits |= 4;
        }
        if (interior(new BlockCell(cell.x(), cell.y() - 1, cell.z()))) {
            bits |= 8;
        }
        if (interior(new BlockCell(cell.x(), cell.y(), cell.z() + 1))) {
            bits |= 16;
        }
        if (interior(new BlockCell(cell.x(), cell.y(), cell.z() - 1))) {
            bits |= 32;
        }
        return bits;
    }

    /**
     * The outward directions of a cell: which of its six faces see open space.
     *
     * @param cell a cell of her envelope
     * @return bit set: 1 +x, 2 -x, 4 +y, 8 -y, 16 +z, 32 -z
     */
    int exposure(BlockCell cell) {
        int bits = 0;
        if (!contains(new BlockCell(cell.x() + 1, cell.y(), cell.z()))) {
            bits |= 1;
        }
        if (!contains(new BlockCell(cell.x() - 1, cell.y(), cell.z()))) {
            bits |= 2;
        }
        if (!contains(new BlockCell(cell.x(), cell.y() + 1, cell.z()))) {
            bits |= 4;
        }
        if (!contains(new BlockCell(cell.x(), cell.y() - 1, cell.z()))) {
            bits |= 8;
        }
        if (!contains(new BlockCell(cell.x(), cell.y(), cell.z() + 1))) {
            bits |= 16;
        }
        if (!contains(new BlockCell(cell.x(), cell.y(), cell.z() - 1))) {
            bits |= 32;
        }
        return bits;
    }
}
