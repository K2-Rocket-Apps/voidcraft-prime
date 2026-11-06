package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * A ship as ordinary blocks, relative to its own origin.
 *
 * <p>Nothing in a blueprint is a component. A scenario commits these blocks through the Ship API's
 * block commit — the path damage and repair write blocks through — and production discovery authors
 * every conduit, reactor, mount, array, emitter, engine and console from them, exactly as it would
 * for a ship a player built. A later placement at a cell replaces an earlier one, as a second
 * {@code /setblock} would.
 */
public final class Blueprint {

    /** One block. */
    public record Placement(BlockTypeId type, Optional<BlockFacing> facing) {
        public Placement {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(facing, "facing");
        }
    }

    private final Map<BlockCell, Placement> blocks = new LinkedHashMap<>();
    /** The rooms this hull's generator named, by a cell of each room's air (plan section 7.3, step 4). */
    private final Map<BlockCell, String> rooms = new LinkedHashMap<>();

    /**
     * Names the room whose air holds a cell, for the transporter's landing markers.
     *
     * @param cell a cell of the room's air, relative to the origin
     * @param name the room's name
     * @return this blueprint
     */
    public Blueprint name(BlockCell cell, String name) {
        rooms.put(Objects.requireNonNull(cell, "cell"), Objects.requireNonNull(name, "name"));
        return this;
    }

    /** @return the named rooms, by a cell of each, in the order named */
    public Map<BlockCell, String> rooms() {
        return Collections.unmodifiableMap(rooms);
    }

    /**
     * @param origin where the origin lands in ship-local space
     * @return the named rooms at that origin
     */
    public Map<BlockCell, String> roomsAt(BlockCell origin) {
        Map<BlockCell, String> placed = new LinkedHashMap<>();
        rooms.forEach((cell, name) -> placed.put(new BlockCell(origin.x() + cell.x(), origin.y() + cell.y(),
                origin.z() + cell.z()), name));
        return placed;
    }

    /**
     * Places a block.
     *
     * @param cell the cell, relative to the origin
     * @param type the block
     * @return this blueprint
     */
    public Blueprint set(BlockCell cell, BlockTypeId type) {
        blocks.put(Objects.requireNonNull(cell, "cell"), new Placement(type, Optional.empty()));
        return this;
    }

    /**
     * Places a block facing a direction.
     *
     * @param cell the cell
     * @param type the block
     * @param facing which way it faces
     * @return this blueprint
     */
    public Blueprint set(BlockCell cell, BlockTypeId type, BlockFacing facing) {
        blocks.put(Objects.requireNonNull(cell, "cell"), new Placement(type, Optional.of(facing)));
        return this;
    }

    /**
     * Fills a box, as {@code /fill} would.
     *
     * @param low one corner
     * @param high the opposite corner
     * @param type the block
     * @return this blueprint
     */
    public Blueprint fill(BlockCell low, BlockCell high, BlockTypeId type) {
        for (int x = Math.min(low.x(), high.x()); x <= Math.max(low.x(), high.x()); x++) {
            for (int y = Math.min(low.y(), high.y()); y <= Math.max(low.y(), high.y()); y++) {
                for (int z = Math.min(low.z(), high.z()); z <= Math.max(low.z(), high.z()); z++) {
                    set(new BlockCell(x, y, z), type);
                }
            }
        }
        return this;
    }

    /**
     * Clears a cell back to air, as a later {@code /setblock ... air} would.
     *
     * @param cell the cell
     * @return this blueprint
     */
    public Blueprint clear(BlockCell cell) {
        blocks.remove(cell);
        return this;
    }

    /**
     * This blueprint reflected across its origin's {@code x = 0} plane, as its mirror image: every
     * cell's x negated and every east- or west-facing block turned to face the other way. A ship
     * built facing {@code +X} becomes the same ship facing {@code -X}.
     *
     * @return a new blueprint; this one is unchanged
     */
    public Blueprint mirroredX() {
        Blueprint mirror = new Blueprint();
        for (Map.Entry<BlockCell, Placement> block : blocks.entrySet()) {
            BlockCell cell = block.getKey();
            Placement placement = block.getValue();
            mirror.blocks.put(new BlockCell(-cell.x(), cell.y(), cell.z()),
                    new Placement(placement.type(), placement.facing().map(Blueprint::mirrorX)));
        }
        rooms.forEach((cell, name) -> mirror.rooms.put(new BlockCell(-cell.x(), cell.y(), cell.z()), name));
        return mirror;
    }

    /**
     * This blueprint turned about the vertical so that what faced {@code +X} faces {@code forward}:
     * a quarter turn for {@link BlockFacing#SOUTH} or {@link BlockFacing#NORTH}, a half turn for
     * {@link BlockFacing#WEST}. Every block's facing turns with it. Unlike {@link #mirroredX} this is
     * a rotation, so a hull keeps its handedness.
     *
     * @param forward where {@code +X} should point; horizontal
     * @return the turned copy
     */
    public Blueprint turned(BlockFacing forward) {
        Objects.requireNonNull(forward, "forward");
        if (forward == BlockFacing.UP || forward == BlockFacing.DOWN) {
            throw new IllegalArgumentException("a hull turns about the vertical only, not to face " + forward);
        }
        Blueprint turned = new Blueprint();
        for (Map.Entry<BlockCell, Placement> block : blocks.entrySet()) {
            BlockCell cell = block.getKey();
            Placement placement = block.getValue();
            turned.blocks.put(turn(cell, forward), new Placement(placement.type(),
                    placement.facing().map(facing -> turn(facing, forward))));
        }
        rooms.forEach((cell, name) -> turned.rooms.put(turn(cell, forward), name));
        return turned;
    }

    /** Where a cell goes when {@code +X} turns to face {@code forward}. */
    static BlockCell turn(BlockCell cell, BlockFacing forward) {
        return switch (forward) {
            case EAST -> cell;
            case SOUTH -> new BlockCell(-cell.z(), cell.y(), cell.x());
            case WEST -> new BlockCell(-cell.x(), cell.y(), -cell.z());
            case NORTH -> new BlockCell(cell.z(), cell.y(), -cell.x());
            default -> throw new IllegalArgumentException("not horizontal: " + forward);
        };
    }

    /** Where a block's facing goes when {@code +X} turns to face {@code forward}. */
    static BlockFacing turn(BlockFacing facing, BlockFacing forward) {
        if (facing == BlockFacing.UP || facing == BlockFacing.DOWN) {
            return facing;
        }
        BlockFacing[] clockwise = {BlockFacing.EAST, BlockFacing.SOUTH, BlockFacing.WEST, BlockFacing.NORTH};
        int by = java.util.Arrays.asList(clockwise).indexOf(forward);
        return clockwise[(java.util.Arrays.asList(clockwise).indexOf(facing) + by) % 4];
    }

    private static BlockFacing mirrorX(BlockFacing facing) {
        return switch (facing) {
            case EAST -> BlockFacing.WEST;
            case WEST -> BlockFacing.EAST;
            default -> facing;
        };
    }

    /** @return every block, in placement order */
    public Map<BlockCell, Placement> blocks() {
        return Collections.unmodifiableMap(blocks);
    }

    /** @return how many blocks */
    public int size() {
        return blocks.size();
    }

    /**
     * This blueprint as a {@link HullSource}, so a small hull and a capital one take the same
     * streamed build. The view is a snapshot: later placements on this blueprint do not show.
     *
     * @return the source
     */
    public HullSource asSource() {
        TreeMap<HullSource.SectionKey, List<Map.Entry<BlockCell, Placement>>> bySection = new TreeMap<>();
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Map.Entry<BlockCell, Placement> block : blocks.entrySet()) {
            BlockCell cell = block.getKey();
            bySection.computeIfAbsent(HullSource.SectionKey.containing(cell.x(), cell.y(), cell.z()),
                    key -> new ArrayList<>()).add(Map.entry(cell, block.getValue()));
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        BlockRegion bounds = blocks.isEmpty()
                ? BlockRegion.of(new BlockCell(0, 0, 0))
                : BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
        List<HullSource.SectionKey> sections = List.copyOf(bySection.keySet());
        long count = blocks.size();
        Map<BlockCell, String> named = Map.copyOf(rooms);
        return new HullSource() {
            @Override
            public BlockRegion bounds() {
                return bounds;
            }

            @Override
            public Map<BlockCell, String> rooms() {
                return named;
            }

            @Override
            public List<SectionKey> sections() {
                return sections;
            }

            @Override
            public void fillSection(SectionKey section, Sink sink) {
                for (Map.Entry<BlockCell, Placement> block : bySection.getOrDefault(section, List.of())) {
                    BlockCell cell = block.getKey();
                    sink.place(cell.x(), cell.y(), cell.z(), block.getValue().type(), block.getValue().facing());
                }
            }

            @Override
            public long blockCount() {
                return count;
            }
        };
    }

    /**
     * The blocks as mutations at an origin.
     *
     * @param origin where the blueprint's origin lands in ship-local space
     * @return one mutation per block
     */
    public List<BlockMutation> mutationsAt(BlockCell origin) {
        List<BlockMutation> mutations = new ArrayList<>(blocks.size());
        for (Map.Entry<BlockCell, Placement> block : blocks.entrySet()) {
            BlockCell local = block.getKey();
            mutations.add(new BlockMutation.SetBlock(
                    new BlockCell(origin.x() + local.x(), origin.y() + local.y(), origin.z() + local.z()),
                    block.getValue().type(), block.getValue().facing()));
        }
        return mutations;
    }
}
