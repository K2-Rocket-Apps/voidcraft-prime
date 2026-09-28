package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;

/**
 * One 16-cube of the Cosco while it is being painted: the only block buffer the generator holds.
 *
 * <p>Beside the section's own blocks it keeps two halos. The shell-depth halo ({@value #DEPTH_HALO}
 * cells) says how far each cell is from open space, so the skin, armour belt and liner can be told
 * apart at the section's faces exactly as in its middle — four, because whether a belted cell one
 * step outside the section is interior depends on every cell within three of it. The zone halo (one
 * cell) says which pressure zone each interior cell belongs to, so a bulkhead is placed wherever two
 * zones meet, on whichever side of a section face that happens to be.
 */
final class SectionCanvas {

    static final int S = HullSource.SECTION;
    static final int DEPTH_HALO = 4;
    static final int DEPTH_SPAN = S + 2 * DEPTH_HALO;
    static final int ZONE_SPAN = S + 2;

    /** Shell depth of a cell that is not hull. */
    static final byte OUTSIDE = 0;
    /** Shell depth of a cell four or more cells from open space. */
    static final byte DEEP = 4;

    final int x0;
    final int y0;
    final int z0;
    final byte[] depth = new byte[DEPTH_SPAN * DEPTH_SPAN * DEPTH_SPAN];
    final byte[] belted = new byte[ZONE_SPAN * ZONE_SPAN * ZONE_SPAN];
    final short[] zones = new short[ZONE_SPAN * ZONE_SPAN * ZONE_SPAN];
    final byte[] blocks = new byte[S * S * S];
    final byte[] facings = new byte[S * S * S];
    final byte[] marks = new byte[S * S * S];

    /** A cell a feature has claimed outright: the zone pass leaves it alone. */
    static final byte MARK_EXEMPT = 1;
    /** A cell the band pass made a bulkhead or door. */
    static final byte MARK_BAND = 2;

    SectionCanvas(HullSource.SectionKey key) {
        this.x0 = key.minX();
        this.y0 = key.minY();
        this.z0 = key.minZ();
    }

    BlockRegion box() {
        return BlockRegion.between(new BlockCell(x0, y0, z0), new BlockCell(x0 + S - 1, y0 + S - 1, z0 + S - 1));
    }

    boolean meets(BlockRegion region) {
        return region.min().x() <= x0 + S - 1 && region.max().x() >= x0
                && region.min().y() <= y0 + S - 1 && region.max().y() >= y0
                && region.min().z() <= z0 + S - 1 && region.max().z() >= z0;
    }

    boolean contains(int x, int y, int z) {
        return x >= x0 && x < x0 + S && y >= y0 && y < y0 + S && z >= z0 && z < z0 + S;
    }

    private int index(int x, int y, int z) {
        return ((x - x0) * S + (y - y0)) * S + (z - z0);
    }

    static int depthIndex(int dx, int dy, int dz) {
        return (dx * DEPTH_SPAN + dy) * DEPTH_SPAN + dz;
    }

    private int zoneIndex(int x, int y, int z) {
        return ((x - x0 + 1) * ZONE_SPAN + (y - y0 + 1)) * ZONE_SPAN + (z - z0 + 1);
    }

    /** @return the raw distance of a cell from open space, 0 outside; valid within the depth halo */
    int depth(int x, int y, int z) {
        return depth[depthIndex(x - x0 + DEPTH_HALO, y - y0 + DEPTH_HALO, z - z0 + DEPTH_HALO)];
    }

    /** @return whether a cell within the zone halo lies under an armour belt */
    boolean belted(int x, int y, int z) {
        return belted[zoneIndex(x, y, z)] != 0;
    }

    /** @return how many layers the shell has at a cell within the zone halo: 3 under a belt, else 2 */
    int shellLayers(int x, int y, int z) {
        return belted(x, y, z) ? 3 : 2;
    }

    /** @return whether a cell within the zone halo is hull interior: inside, and deeper than the shell */
    boolean interior(int x, int y, int z) {
        return depth(x, y, z) > shellLayers(x, y, z);
    }

    /** @return whether a cell within the zone halo is shell: inside, but within the shell's layers */
    boolean shell(int x, int y, int z) {
        int d = depth(x, y, z);
        return d > 0 && d <= shellLayers(x, y, z);
    }

    /** @return the zone of an interior cell within the zone halo, 0 otherwise */
    int zone(int x, int y, int z) {
        return zones[zoneIndex(x, y, z)];
    }

    void setZone(int x, int y, int z, int zone) {
        zones[zoneIndex(x, y, z)] = (short) zone;
    }

    void setBelted(int x, int y, int z, boolean value) {
        belted[zoneIndex(x, y, z)] = (byte) (value ? 1 : 0);
    }

    CoscoBlocks.Block get(int x, int y, int z) {
        if (!contains(x, y, z)) {
            return null;
        }
        byte code = blocks[index(x, y, z)];
        return code == 0 ? null : CoscoBlocks.Block.ofCode(code);
    }

    BlockFacing facing(int x, int y, int z) {
        byte code = facings[index(x, y, z)];
        return code == 0 ? null : BlockFacing.values()[code - 1];
    }

    void set(int x, int y, int z, CoscoBlocks.Block block) {
        set(x, y, z, block, null);
    }

    void set(int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
        if (!contains(x, y, z)) {
            return;
        }
        int i = index(x, y, z);
        blocks[i] = block == null ? 0 : block.code();
        facings[i] = facing == null ? 0 : (byte) (facing.ordinal() + 1);
    }

    void clear(int x, int y, int z) {
        set(x, y, z, null, null);
    }

    boolean isEmpty(int x, int y, int z) {
        return contains(x, y, z) && blocks[index(x, y, z)] == 0;
    }

    void mark(int x, int y, int z, byte mark) {
        if (contains(x, y, z)) {
            marks[index(x, y, z)] |= mark;
        }
    }

    boolean marked(int x, int y, int z, byte mark) {
        return contains(x, y, z) && (marks[index(x, y, z)] & mark) != 0;
    }

    /** Sets an interior cell only: a feature never paints over the pressure hull. */
    void setInterior(int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
        if (contains(x, y, z) && interior(x, y, z)) {
            set(x, y, z, block, facing);
        }
    }

    void setInterior(int x, int y, int z, CoscoBlocks.Block block) {
        setInterior(x, y, z, block, null);
    }

    void clearInterior(int x, int y, int z) {
        setInterior(x, y, z, null, null);
    }

    int minX() {
        return x0;
    }

    int maxX() {
        return x0 + S - 1;
    }

    int minY() {
        return y0;
    }

    int maxY() {
        return y0 + S - 1;
    }

    int minZ() {
        return z0;
    }

    int maxZ() {
        return z0 + S - 1;
    }
}
