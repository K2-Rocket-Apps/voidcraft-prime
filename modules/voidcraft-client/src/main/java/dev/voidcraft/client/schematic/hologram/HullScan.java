package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * One pass over a ship's blocks, a bounded number of sections a frame, into a new {@link HullVoxels}.
 *
 * <p>The client's blocks may only be read on its render thread, so the hologram's one job there is
 * this read, and it is bounded twice: by cells ({@link #step}'s budget, which a step never exceeds —
 * a section whose read could take it past the budget waits for the next frame) and by time (the
 * caller's clock, checked after every section). Everything after — comparing, meshing — happens on
 * the finished, frozen store off the render thread.
 *
 * <p>As each section is read it is compared with the same section of the previous pass, so a pass
 * over an unchanged hull reports nothing {@link Result#changed() changed} and the sections that did
 * change are named exactly ({@link Result#dirtySections()}): the hologram rebuilds only the parts of
 * its mesh those sections touch. The mounts' and arrays' facings and the power blocks' cells, which
 * the bearing fans and the power walk need, are collected on the way.
 */
public final class HullScan {

    /** What reading a section with blocks in it costs against a step's budget, in cells. */
    public static final int SECTION_COST = HullVoxels.SECTION_CELLS;

    /** What reading a section the client holds no block in costs: it is skipped whole. */
    public static final int EMPTY_SECTION_COST = 64;

    /** The most mounts and arrays whose facing is kept. */
    public static final int MAX_AIMS = 256;

    /** The most power blocks kept for the power walk; past this the walk names nothing dark. */
    public static final int MAX_POWER_CELLS = 262_144;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();
    private static final BlockFacing[] FACINGS = BlockFacing.values();
    private static final int POWER = SchematicPalette.Family.POWER.ordinal() + 1;
    private static final int WEAPONS = SchematicPalette.Family.WEAPONS.ordinal() + 1;
    private static final int SENSORS = SchematicPalette.Family.SENSORS.ordinal() + 1;

    /** Reads one world section of the ship's blocks. */
    @FunctionalInterface
    public interface SectionReader {

        /**
         * Reads a section.
         *
         * @param sectionX the world section's x: its chunk x
         * @param sectionY its section y
         * @param sectionZ its chunk z
         * @param codes where each cell's code goes, indexed {@code (y << 8) | (z << 4) | x}: 0 for
         *     nothing, else the family's ordinal plus one; every cell is written when this returns true
         * @param facings where a mount's or an array's facing goes, the {@link BlockFacing} ordinal plus
         *     one; zeroed before the call, and only cells with a facing need be written
         * @return false when the section holds no block at all, or is not loaded: it is skipped
         */
        boolean read(int sectionX, int sectionY, int sectionZ, byte[] codes, byte[] facings);
    }

    /**
     * A mount or array and the way it faces.
     *
     * @param cell where it is, ship-local
     * @param facing the way its block faces
     * @param family weapons or sensors
     */
    public record Aim(BlockCell cell, BlockFacing facing, SchematicPalette.Family family) {

        public Aim {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(family, "family");
        }
    }

    /**
     * What a finished pass found.
     *
     * @param voxels the blocks, frozen
     * @param dirtySections the sections that differ from the previous pass's; every section when there
     *     was no previous pass over the same extent
     * @param changed whether any block differs from the previous pass
     * @param aims every mount and array with a facing, up to {@link #MAX_AIMS}, in scan order
     * @param power every power block, up to {@link #MAX_POWER_CELLS}
     * @param powerComplete whether {@code power} holds every power block the pass read
     */
    public record Result(HullVoxels voxels, BitSet dirtySections, boolean changed, List<Aim> aims,
            Set<BlockCell> power, boolean powerComplete) {

        public Result {
            Objects.requireNonNull(voxels, "voxels");
            Objects.requireNonNull(dirtySections, "dirtySections");
            Objects.requireNonNull(aims, "aims");
            Objects.requireNonNull(power, "power");
        }
    }

    private final HullVoxels building;
    private final HullVoxels previous;
    private final BitSet dirty = new BitSet();
    private final byte[] codes = new byte[HullVoxels.SECTION_CELLS];
    private final byte[] facings = new byte[HullVoxels.SECTION_CELLS];
    private final List<Aim> aims = new ArrayList<>();
    private final Set<BlockCell> power = new HashSet<>();
    private boolean powerOverflow;
    private int next;
    private Result result;

    /**
     * Starts a pass.
     *
     * @param extent the ship's block extent, which {@link HullVoxels#fits}
     * @param previous the last finished pass's store, or null; one over another extent counts as none
     */
    public HullScan(BlockRegion extent, HullVoxels previous) {
        this.building = new HullVoxels(extent);
        this.previous = previous != null && previous.extent().equals(extent) ? previous : null;
    }

    /** @return the extent being read */
    public BlockRegion extent() {
        return building.extent();
    }

    /** @return whether every section has been read */
    public boolean done() {
        return next >= building.sectionCount();
    }

    /** @return how much of the pass is done, 0 to 1 */
    public double progress() {
        return building.sectionCount() == 0 ? 1.0 : (double) next / building.sectionCount();
    }

    /**
     * Reads sections until the budget or the time is spent, or the pass is done.
     *
     * @param reader what reads the client's blocks
     * @param cellBudget the most cells this step may cost; below {@link #SECTION_COST} it is raised to
     *     one section, so a pass always moves
     * @param outOfTime asked after every section read; true stops the step there
     * @return the cells this step cost, never more than the budget
     */
    public int step(SectionReader reader, int cellBudget, BooleanSupplier outOfTime) {
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(outOfTime, "outOfTime");
        int budget = Math.max(SECTION_COST, cellBudget);
        int spent = 0;
        while (!done() && spent + SECTION_COST <= budget) {
            spent += readSection(reader, next);
            next++;
            if (outOfTime.getAsBoolean()) {
                break;
            }
        }
        return spent;
    }

    /** @return what the pass found; only once it is {@link #done()} */
    public Result result() {
        if (!done()) {
            throw new IllegalStateException("the pass has not finished");
        }
        if (result == null) {
            building.freeze();
            if (previous == null) {
                dirty.set(0, building.sectionCount());
            }
            // The pass writes nothing more once done, so what it collected is handed over as it is: a
            // copy of tens of thousands of power cells would cost the render thread the hitch the
            // bounded read exists to avoid.
            result = new Result(building, dirty, previous == null || !dirty.isEmpty(),
                    Collections.unmodifiableList(aims), Collections.unmodifiableSet(power), !powerOverflow);
        }
        return result;
    }

    private int readSection(SectionReader reader, int section) {
        int wsx = building.worldSectionX(section);
        int wsy = building.worldSectionY(section);
        int wsz = building.worldSectionZ(section);
        Arrays.fill(facings, (byte) 0);
        boolean any = reader.read(wsx, wsy, wsz, codes, facings);
        if (!any) {
            if (previous != null && !previous.sectionEmpty(section)) {
                dirty.set(section);
            }
            return EMPTY_SECTION_COST;
        }
        BlockRegion extent = building.extent();
        int x0 = Math.max(0, extent.min().x() - wsx * HullVoxels.SECTION);
        int y0 = Math.max(0, extent.min().y() - wsy * HullVoxels.SECTION);
        int z0 = Math.max(0, extent.min().z() - wsz * HullVoxels.SECTION);
        int x1 = Math.min(HullVoxels.SECTION - 1, extent.max().x() - wsx * HullVoxels.SECTION);
        int y1 = Math.min(HullVoxels.SECTION - 1, extent.max().y() - wsy * HullVoxels.SECTION);
        int z1 = Math.min(HullVoxels.SECTION - 1, extent.max().z() - wsz * HullVoxels.SECTION);
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    int i = HullVoxels.localIndex(x, y, z);
                    int code = codes[i];
                    if (code < 0 || code >= HullVoxels.CODES) {
                        throw new IllegalArgumentException("the reader wrote code " + code);
                    }
                    if (code == POWER) {
                        if (power.size() < MAX_POWER_CELLS) {
                            power.add(new BlockCell(wsx * 16 + x, wsy * 16 + y, wsz * 16 + z));
                        } else {
                            powerOverflow = true;
                        }
                    } else if ((code == WEAPONS || code == SENSORS) && facings[i] > 0 && facings[i] <= FACINGS.length
                            && aims.size() < MAX_AIMS) {
                        aims.add(new Aim(new BlockCell(wsx * 16 + x, wsy * 16 + y, wsz * 16 + z),
                                FACINGS[facings[i] - 1], FAMILIES[code - 1]));
                    }
                }
            }
        }
        building.putSection(wsx, wsy, wsz, codes);
        if (previous != null && !building.sameSection(previous, section)) {
            dirty.set(section);
        }
        return SECTION_COST;
    }
}
