package dev.voidcraft.model.content;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A ship as data: the blocks a content vessel is built from, relative to the centre of the assembled plate
 * (ADR-0111 D2).
 *
 * <p>Cell {@code (0, 0, 0)} is the middle block of the 7x7 stone plate the assembler item turns into a ship,
 * {@code +Z} is the bow, {@code +X} is port and {@code +Y} is up (ADR-0062). The plate is part of every ship, so the
 * blocks here are what is committed on top of it, plus {@linkplain #plateRemovals() the plate cells the template
 * empties}. A template holds blocks and nothing else: no block entity, no inventory, no power.
 *
 * <p>Immutable, and canonical: blocks are held in the order {@code y}, {@code z}, {@code x} with one per cell, so two
 * templates that place the same blocks are equal however their file was written, and share a
 * {@link #fingerprint()}.
 */
public final class VesselTemplate {

    /** The most cells either side of the plate centre, on x and on z. */
    public static final int HALF_EXTENT = 64;

    /** The lowest {@code y} relative to the plate layer. */
    public static final int MIN_Y = -32;

    /** The highest {@code y} relative to the plate layer. */
    public static final int MAX_Y = 127;

    /** The plate reaches this far from its centre block on x and z. */
    public static final int PLATE_RADIUS = 3;

    /** The longest title. */
    public static final int MAX_TITLE_CHARS = 64;

    /**
     * One block of a template.
     *
     * @param cell where, relative to the plate centre
     * @param type what
     * @param facing which way it points, when it has a front
     */
    public record Block(BlockCell cell, BlockTypeId type, Optional<BlockFacing> facing) {

        public Block {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(facing, "facing");
            if (type.equals(BlockTypeId.AIR)) {
                throw new IllegalArgumentException("air is not a block of a template; empty a cell with remove");
            }
            if (Math.abs(cell.x()) > HALF_EXTENT || Math.abs(cell.z()) > HALF_EXTENT
                    || cell.y() < MIN_Y || cell.y() > MAX_Y) {
                throw new IllegalArgumentException(cell + " is outside x and z within " + HALF_EXTENT + " and y "
                        + MIN_Y + ".." + MAX_Y + " of the plate centre");
            }
        }
    }

    /** The canonical order: bottom up, then along the keel, then across (the order a build commits in). */
    public static final Comparator<BlockCell> CELL_ORDER = Comparator.comparingInt(BlockCell::y)
            .thenComparingInt(BlockCell::z).thenComparingInt(BlockCell::x);

    private final CelestialKey key;
    private final String title;
    private final List<Block> blocks;
    private final List<BlockCell> plateRemovals;
    private final long fingerprint;

    /**
     * @param key the template's key
     * @param title a name for diagnostics, possibly empty
     * @param blocks the blocks, one per cell, at least one, at most {@link ContentLimits#CEILING_VESSEL_BLOCKS}
     * @param plateRemovals plate cells the build empties; none may also hold a block
     * @throws IllegalArgumentException when any of that is not so
     */
    public VesselTemplate(
            CelestialKey key, String title, Collection<Block> blocks, Collection<BlockCell> plateRemovals) {
        this.key = Objects.requireNonNull(key, "key");
        this.title = Objects.requireNonNull(title, "title");
        if (title.length() > MAX_TITLE_CHARS) {
            throw new IllegalArgumentException("a title is at most " + MAX_TITLE_CHARS + " characters");
        }
        List<Block> sorted = new ArrayList<>(Objects.requireNonNull(blocks, "blocks"));
        sorted.sort(Comparator.comparing(Block::cell, CELL_ORDER));
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("a template places at least one block");
        }
        if (sorted.size() > ContentLimits.CEILING_VESSEL_BLOCKS) {
            throw new IllegalArgumentException("a template places at most " + ContentLimits.CEILING_VESSEL_BLOCKS
                    + " blocks, got " + sorted.size());
        }
        Set<BlockCell> cells = new HashSet<>();
        for (Block block : sorted) {
            if (!cells.add(block.cell())) {
                throw new IllegalArgumentException("two blocks at " + block.cell());
            }
        }
        List<BlockCell> removals = new ArrayList<>(Objects.requireNonNull(plateRemovals, "plateRemovals"));
        removals.sort(CELL_ORDER);
        Set<BlockCell> seen = new HashSet<>();
        for (BlockCell cell : removals) {
            if (!isPlateCell(cell)) {
                throw new IllegalArgumentException(cell + " is not a plate cell, so there is nothing to remove");
            }
            if (cells.contains(cell) || !seen.add(cell)) {
                throw new IllegalArgumentException(cell + " is both removed and set, or removed twice");
            }
        }
        this.blocks = List.copyOf(sorted);
        this.plateRemovals = List.copyOf(removals);
        this.fingerprint = computeFingerprint(this.blocks, this.plateRemovals);
    }

    /**
     * @param cell a cell relative to the plate centre
     * @return whether the assembled plate has a block there: the 7x7 square on the plate layer
     */
    public static boolean isPlateCell(BlockCell cell) {
        return cell.y() == 0 && Math.abs(cell.x()) <= PLATE_RADIUS && Math.abs(cell.z()) <= PLATE_RADIUS;
    }

    /** @return the template's key */
    public CelestialKey key() {
        return key;
    }

    /** @return its title, possibly empty */
    public String title() {
        return title;
    }

    /** @return the blocks in canonical order */
    public List<Block> blocks() {
        return blocks;
    }

    /** @return the plate cells the build empties, in canonical order */
    public List<BlockCell> plateRemovals() {
        return plateRemovals;
    }

    /** @return how many blocks it places, not counting the plate */
    public int blockCount() {
        return blocks.size();
    }

    /**
     * @return the box holding every block and the whole plate: what the ship occupies, relative to the plate centre
     */
    public BlockRegion bounds() {
        int minX = -PLATE_RADIUS;
        int maxX = PLATE_RADIUS;
        int minY = 0;
        int maxY = 0;
        int minZ = -PLATE_RADIUS;
        int maxZ = PLATE_RADIUS;
        for (Block block : blocks) {
            BlockCell c = block.cell();
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minY = Math.min(minY, c.y());
            maxY = Math.max(maxY, c.y());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
        }
        return BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    /**
     * The first 64 bits of the SHA-256 of the template's canonical text, so that reformatting a file never reads as
     * a change. The text is one line per block, {@code y,z,x,type,FACING-or--}, and one per plate removal,
     * {@code R,y,z,x}, all sorted as strings and joined by newlines. A title is not part of it.
     *
     * @return the fingerprint
     */
    public long fingerprint() {
        return fingerprint;
    }

    /**
     * This template turned about the vertical so that what faced {@code +Z} faces {@code bow}.
     *
     * <p>A quarter turn takes {@code (x, z)} to {@code (x fx - z fz, x fz + z fx)} for the direction {@code (fx, fz)}
     * that {@code +X} is turned to, which for a bow {@code (bx, bz)} is {@code (bz, -bx)}. {@code UP} and {@code DOWN}
     * facings are unchanged. The plate is square, so its removals map onto plate cells.
     *
     * @param bow a horizontal facing
     * @return the turned template, with the same key and title
     * @throws IllegalArgumentException when {@code bow} is {@code UP} or {@code DOWN}
     */
    public VesselTemplate turnedBowToward(BlockFacing bow) {
        Objects.requireNonNull(bow, "bow");
        if (bow == BlockFacing.UP || bow == BlockFacing.DOWN) {
            throw new IllegalArgumentException("a vessel turns about the vertical only, not to face " + bow);
        }
        int fx = bow.stepZ();
        int fz = -bow.stepX();
        List<Block> turned = new ArrayList<>(blocks.size());
        for (Block block : blocks) {
            turned.add(new Block(turn(block.cell(), fx, fz), block.type(), block.facing().map(f -> turn(f, fx, fz))));
        }
        List<BlockCell> removals = new ArrayList<>(plateRemovals.size());
        for (BlockCell cell : plateRemovals) {
            removals.add(turn(cell, fx, fz));
        }
        return new VesselTemplate(key, title, turned, removals);
    }

    private static BlockCell turn(BlockCell c, int fx, int fz) {
        return new BlockCell(c.x() * fx - c.z() * fz, c.y(), c.x() * fz + c.z() * fx);
    }

    private static BlockFacing turn(BlockFacing f, int fx, int fz) {
        if (f == BlockFacing.UP || f == BlockFacing.DOWN) {
            return f;
        }
        int nx = f.stepX() * fx - f.stepZ() * fz;
        int nz = f.stepX() * fz + f.stepZ() * fx;
        for (BlockFacing candidate : BlockFacing.values()) {
            if (candidate.stepY() == 0 && candidate.stepX() == nx && candidate.stepZ() == nz) {
                return candidate;
            }
        }
        throw new IllegalStateException("no horizontal facing steps (" + nx + ", " + nz + ")");
    }

    private static long computeFingerprint(List<Block> blocks, List<BlockCell> removals) {
        List<String> lines = new ArrayList<>(blocks.size() + removals.size());
        for (Block block : blocks) {
            BlockCell c = block.cell();
            lines.add(String.format(Locale.ROOT, "%d,%d,%d,%s,%s", c.y(), c.z(), c.x(), block.type(),
                    block.facing().map(Enum::name).orElse("-")));
        }
        for (BlockCell c : removals) {
            lines.add(String.format(Locale.ROOT, "R,%d,%d,%d", c.y(), c.z(), c.x()));
        }
        lines.sort(Comparator.naturalOrder());
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (sum[i] & 0xffL);
            }
            return value;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("every JDK has SHA-256", impossible);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VesselTemplate that && key.equals(that.key) && title.equals(that.title)
                && blocks.equals(that.blocks) && plateRemovals.equals(that.plateRemovals);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, title, blocks, plateRemovals);
    }

    @Override
    public String toString() {
        return "VesselTemplate[" + key + ", " + blocks.size() + " blocks, fingerprint "
                + String.format(Locale.ROOT, "%016x", fingerprint) + "]";
    }
}
