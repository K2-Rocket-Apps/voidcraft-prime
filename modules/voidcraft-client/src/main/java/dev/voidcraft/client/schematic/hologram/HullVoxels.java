package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Arrays;
import java.util.Objects;

/**
 * A ship's blocks at one-block resolution over its whole extent, stored a 16-cube section at a time
 * with a palette, for the Master Systems Display's hologram (ADR-0084).
 *
 * <p>Each cell holds a <em>code</em>: 0 for nothing, or a {@link SchematicPalette.Family} ordinal plus
 * one. A section with nothing in it costs a null reference; a section of one code costs its palette
 * alone; any other section packs its cells at 1, 2 or 4 bits each against a palette of the codes it
 * actually holds. A hull of plate and air therefore costs 512 bytes a section, and the Cosco's
 * 266 &times; 156 &times; 523 extent — twenty-one million cells — a few megabytes, where a byte a
 * cell would be twenty-one. The section grid is aligned to world sections, so a Minecraft chunk
 * section is exactly one of these.
 *
 * <p><b>Ownership.</b> A store is written by the one scan that builds it and then {@link #freeze()
 * frozen}; a frozen store refuses every write, so the mesher's worker thread can read it without a
 * lock or a copy. The encoding is canonical — a section's palette is sorted, its packing chosen by its
 * palette's size — so two sections hold the same cells exactly when their encodings are equal, which
 * is what a rescan compares to find what changed.
 */
public final class HullVoxels {

    /** The edge of a section, in cells: a Minecraft chunk section's. */
    public static final int SECTION = 16;

    /** The cells in one section. */
    public static final int SECTION_CELLS = SECTION * SECTION * SECTION;

    /** The longest extent along any axis a store is built for, in blocks. */
    public static final int MAX_EDGE = 1_024;

    /** The most cells a store's extent may hold: 600 &times; 320 &times; 640 fits. */
    public static final long MAX_CELLS = 1L << 27;

    /** How many distinct codes a cell may hold: nothing, and one per family. */
    public static final int CODES = SchematicPalette.Family.values().length + 1;

    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();

    private final BlockRegion extent;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int offX;
    private final int offY;
    private final int offZ;
    private final int baseSectionX;
    private final int baseSectionY;
    private final int baseSectionZ;
    private final int sectionsX;
    private final int sectionsY;
    private final int sectionsZ;
    private final Section[] sections;
    private long occupied;
    private boolean frozen;

    /**
     * An empty store over an extent.
     *
     * @param extent the ship's block extent
     * @throws IllegalArgumentException when the extent is larger than {@link #fits} allows
     */
    public HullVoxels(BlockRegion extent) {
        this.extent = Objects.requireNonNull(extent, "extent");
        if (!fits(extent)) {
            throw new IllegalArgumentException("extent " + extent + " exceeds " + MAX_EDGE + " a side or "
                    + MAX_CELLS + " cells");
        }
        BlockCell min = extent.min();
        BlockCell max = extent.max();
        this.sizeX = max.x() - min.x() + 1;
        this.sizeY = max.y() - min.y() + 1;
        this.sizeZ = max.z() - min.z() + 1;
        this.baseSectionX = Math.floorDiv(min.x(), SECTION);
        this.baseSectionY = Math.floorDiv(min.y(), SECTION);
        this.baseSectionZ = Math.floorDiv(min.z(), SECTION);
        this.offX = min.x() - baseSectionX * SECTION;
        this.offY = min.y() - baseSectionY * SECTION;
        this.offZ = min.z() - baseSectionZ * SECTION;
        this.sectionsX = Math.floorDiv(max.x(), SECTION) - baseSectionX + 1;
        this.sectionsY = Math.floorDiv(max.y(), SECTION) - baseSectionY + 1;
        this.sectionsZ = Math.floorDiv(max.z(), SECTION) - baseSectionZ + 1;
        this.sections = new Section[sectionsX * sectionsY * sectionsZ];
    }

    /**
     * @param extent a block extent
     * @return whether a store can be built over it: at most {@link #MAX_EDGE} a side and
     *     {@link #MAX_CELLS} in all
     */
    public static boolean fits(BlockRegion extent) {
        Objects.requireNonNull(extent, "extent");
        long x = (long) extent.max().x() - extent.min().x() + 1;
        long y = (long) extent.max().y() - extent.min().y() + 1;
        long z = (long) extent.max().z() - extent.min().z() + 1;
        return x <= MAX_EDGE && y <= MAX_EDGE && z <= MAX_EDGE && x * y * z <= MAX_CELLS;
    }

    /** @return the extent the store covers */
    public BlockRegion extent() {
        return extent;
    }

    /** @return the extent's size along x, in cells */
    public int sizeX() {
        return sizeX;
    }

    /** @return the extent's size along y, in cells */
    public int sizeY() {
        return sizeY;
    }

    /** @return the extent's size along z, in cells */
    public int sizeZ() {
        return sizeZ;
    }

    /** @return how many sections the store spans, empty or not */
    public int sectionCount() {
        return sections.length;
    }

    /** @return the sections along x */
    public int sectionsX() {
        return sectionsX;
    }

    /** @return the sections along y */
    public int sectionsY() {
        return sectionsY;
    }

    /** @return the sections along z */
    public int sectionsZ() {
        return sectionsZ;
    }

    /**
     * @param section a section index, from 0 to {@link #sectionCount()}
     * @return its world section x: the Minecraft chunk x it lies in
     */
    public int worldSectionX(int section) {
        return baseSectionX + section / (sectionsY * sectionsZ);
    }

    /**
     * @param section a section index
     * @return its world section y
     */
    public int worldSectionY(int section) {
        return baseSectionY + (section / sectionsZ) % sectionsY;
    }

    /**
     * @param section a section index
     * @return its world section z: the Minecraft chunk z it lies in
     */
    public int worldSectionZ(int section) {
        return baseSectionZ + section % sectionsZ;
    }

    /**
     * @param section a section index
     * @return whether it holds no block at all
     */
    public boolean sectionEmpty(int section) {
        return sections[section] == null;
    }

    /** @return how many cells hold a block */
    public long occupiedCount() {
        return occupied;
    }

    /** Refuses every later write, so the store can be read from another thread as it is. */
    public void freeze() {
        frozen = true;
    }

    /** @return whether the store has been frozen */
    public boolean frozen() {
        return frozen;
    }

    /**
     * What one cell holds.
     *
     * @param x a grid x: 0 is the extent's minimum
     * @param y a grid y
     * @param z a grid z
     * @return 0 for nothing, else the family's ordinal plus one; 0 outside the extent
     */
    public int code(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return 0;
        }
        int ax = x + offX;
        int ay = y + offY;
        int az = z + offZ;
        Section section = sections[((ax >> 4) * sectionsY + (ay >> 4)) * sectionsZ + (az >> 4)];
        return section == null ? 0 : section.get(((ay & 15) << 8) | ((az & 15) << 4) | (ax & 15));
    }

    /**
     * @param x a grid x
     * @param y a grid y
     * @param z a grid z
     * @return whether the cell holds a block; false outside the extent
     */
    public boolean occupied(int x, int y, int z) {
        return code(x, y, z) != 0;
    }

    /**
     * @param x a grid x
     * @param y a grid y
     * @param z a grid z
     * @return the family of the block there, or null for an empty cell or one outside the extent
     */
    public SchematicPalette.Family familyAt(int x, int y, int z) {
        int code = code(x, y, z);
        return code == 0 ? null : FAMILIES[code - 1];
    }

    /**
     * Records one block at a ship-local cell, rewriting its section: for tests and small edits, not
     * for a scan, which writes whole sections ({@link #putSection}).
     *
     * @param cell the cell, inside the extent
     * @param family the system it belongs to, or null to clear it
     */
    public void set(BlockCell cell, SchematicPalette.Family family) {
        Objects.requireNonNull(cell, "cell");
        if (!extent.contains(cell)) {
            throw new IllegalArgumentException(cell + " is outside " + extent);
        }
        int wsx = Math.floorDiv(cell.x(), SECTION);
        int wsy = Math.floorDiv(cell.y(), SECTION);
        int wsz = Math.floorDiv(cell.z(), SECTION);
        byte[] codes = new byte[SECTION_CELLS];
        Section old = sections[sectionIndex(wsx, wsy, wsz)];
        if (old != null) {
            old.decode(codes);
        }
        codes[localIndex(cell.x() & 15, cell.y() & 15, cell.z() & 15)] =
                (byte) (family == null ? 0 : family.ordinal() + 1);
        putSection(wsx, wsy, wsz, codes);
    }

    /**
     * Replaces one section's cells. Cells of the section outside the extent are stored as nothing.
     *
     * @param worldSectionX the section's world section x
     * @param worldSectionY its world section y
     * @param worldSectionZ its world section z
     * @param codes its {@value #SECTION_CELLS} codes, indexed as a Minecraft chunk section indexes its
     *     states: {@code (y << 8) | (z << 4) | x}; not kept
     * @throws IllegalStateException when the store is frozen
     */
    public void putSection(int worldSectionX, int worldSectionY, int worldSectionZ, byte[] codes) {
        if (frozen) {
            throw new IllegalStateException("a frozen store is not written");
        }
        Objects.requireNonNull(codes, "codes");
        if (codes.length != SECTION_CELLS) {
            throw new IllegalArgumentException("a section has " + SECTION_CELLS + " cells, not " + codes.length);
        }
        int index = sectionIndex(worldSectionX, worldSectionY, worldSectionZ);
        int x0 = Math.max(0, extent.min().x() - worldSectionX * SECTION);
        int y0 = Math.max(0, extent.min().y() - worldSectionY * SECTION);
        int z0 = Math.max(0, extent.min().z() - worldSectionZ * SECTION);
        int x1 = Math.min(SECTION - 1, extent.max().x() - worldSectionX * SECTION);
        int y1 = Math.min(SECTION - 1, extent.max().y() - worldSectionY * SECTION);
        int z1 = Math.min(SECTION - 1, extent.max().z() - worldSectionZ * SECTION);
        boolean clipped = x0 > 0 || y0 > 0 || z0 > 0 || x1 < SECTION - 1 || y1 < SECTION - 1 || z1 < SECTION - 1;
        byte[] kept = codes;
        if (clipped) {
            kept = new byte[SECTION_CELLS];
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    int row = localIndex(0, y, z);
                    System.arraycopy(codes, row + x0, kept, row + x0, x1 - x0 + 1);
                }
            }
        }
        Section encoded = Section.encode(kept);
        Section old = sections[index];
        occupied += (encoded == null ? 0 : encoded.count) - (old == null ? 0 : old.count);
        sections[index] = encoded;
    }

    /**
     * Whether another store over the same extent holds exactly the same cells in one section.
     *
     * @param other the other store
     * @param section a section index
     * @return whether the two sections are cell for cell the same
     */
    public boolean sameSection(HullVoxels other, int section) {
        Objects.requireNonNull(other, "other");
        if (!extent.equals(other.extent)) {
            return false;
        }
        Section a = sections[section];
        Section b = other.sections[section];
        if (a == null || b == null) {
            return a == b;
        }
        return a.bits == b.bits && a.count == b.count && Arrays.equals(a.palette, b.palette)
                && Arrays.equals(a.data, b.data);
    }

    /**
     * Copies a box of cells into a dense array, nothing outside the extent.
     *
     * @param x0 the box's least grid x; may be outside the extent
     * @param y0 its least grid y
     * @param z0 its least grid z
     * @param nx its size along x
     * @param ny its size along y
     * @param nz its size along z
     * @param out where the codes go, indexed {@code (x * ny + y) * nz + z}; at least
     *     {@code nx * ny * nz} long, and overwritten in full
     * @param scratch a {@value #SECTION_CELLS}-byte array to decode sections into
     */
    public void copyBox(int x0, int y0, int z0, int nx, int ny, int nz, byte[] out, byte[] scratch) {
        Arrays.fill(out, 0, nx * ny * nz, (byte) 0);
        int bx0 = Math.max(0, x0);
        int by0 = Math.max(0, y0);
        int bz0 = Math.max(0, z0);
        int bx1 = Math.min(sizeX, x0 + nx) - 1;
        int by1 = Math.min(sizeY, y0 + ny) - 1;
        int bz1 = Math.min(sizeZ, z0 + nz) - 1;
        if (bx0 > bx1 || by0 > by1 || bz0 > bz1) {
            return;
        }
        for (int sx = (bx0 + offX) >> 4; sx <= (bx1 + offX) >> 4; sx++) {
            for (int sy = (by0 + offY) >> 4; sy <= (by1 + offY) >> 4; sy++) {
                for (int sz = (bz0 + offZ) >> 4; sz <= (bz1 + offZ) >> 4; sz++) {
                    Section section = sections[(sx * sectionsY + sy) * sectionsZ + sz];
                    if (section == null) {
                        continue;
                    }
                    section.decode(scratch);
                    int gx0 = Math.max(bx0, sx * SECTION - offX);
                    int gx1 = Math.min(bx1, sx * SECTION - offX + SECTION - 1);
                    int gy0 = Math.max(by0, sy * SECTION - offY);
                    int gy1 = Math.min(by1, sy * SECTION - offY + SECTION - 1);
                    int gz0 = Math.max(bz0, sz * SECTION - offZ);
                    int gz1 = Math.min(bz1, sz * SECTION - offZ + SECTION - 1);
                    for (int gx = gx0; gx <= gx1; gx++) {
                        int lx = (gx + offX) & 15;
                        for (int gy = gy0; gy <= gy1; gy++) {
                            int ly = (gy + offY) & 15;
                            int to = ((gx - x0) * ny + (gy - y0)) * nz + (gz0 - z0);
                            for (int gz = gz0; gz <= gz1; gz++) {
                                out[to++] = scratch[(ly << 8) | (((gz + offZ) & 15) << 4) | lx];
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Counts the blocks in each horizontal layer of the extent, for finding the decks.
     *
     * @return one count per grid y
     */
    public long[] layerCounts() {
        long[] counts = new long[sizeY];
        byte[] scratch = new byte[SECTION_CELLS];
        for (int index = 0; index < sections.length; index++) {
            Section section = sections[index];
            if (section == null) {
                continue;
            }
            section.decode(scratch);
            int sy = (index / sectionsZ) % sectionsY;
            for (int ly = 0; ly < SECTION; ly++) {
                int gy = sy * SECTION + ly - offY;
                if (gy < 0 || gy >= sizeY) {
                    continue;
                }
                int count = 0;
                for (int i = ly << 8, end = i + 256; i < end; i++) {
                    if (scratch[i] != 0) {
                        count++;
                    }
                }
                counts[gy] += count;
            }
        }
        return counts;
    }

    /**
     * An estimate of the heap the store holds: its section table, and each section's palette and packed
     * cells with their object headers.
     *
     * @return bytes
     */
    public long memoryBytes() {
        long bytes = 16L + 8L * sections.length;
        for (Section section : sections) {
            if (section != null) {
                bytes += 32L + 16L + section.palette.length
                        + (section.data == null ? 0 : 16L + 8L * section.data.length);
            }
        }
        return bytes;
    }

    private int sectionIndex(int worldSectionX, int worldSectionY, int worldSectionZ) {
        int sx = worldSectionX - baseSectionX;
        int sy = worldSectionY - baseSectionY;
        int sz = worldSectionZ - baseSectionZ;
        if (sx < 0 || sy < 0 || sz < 0 || sx >= sectionsX || sy >= sectionsY || sz >= sectionsZ) {
            throw new IllegalArgumentException("section " + worldSectionX + "," + worldSectionY + ","
                    + worldSectionZ + " is outside " + extent);
        }
        return (sx * sectionsY + sy) * sectionsZ + sz;
    }

    /**
     * @param x a cell's x within its section, 0 to 15
     * @param y its y
     * @param z its z
     * @return its index in a section's codes
     */
    public static int localIndex(int x, int y, int z) {
        return (y << 8) | (z << 4) | x;
    }

    /** One section's cells: a sorted palette of the codes it holds, and each cell's index into it. */
    private static final class Section {

        private final byte[] palette;
        private final int bits;
        private final int shift;
        private final long[] data;
        private final int count;

        private Section(byte[] palette, int bits, long[] data, int count) {
            this.palette = palette;
            this.bits = bits;
            this.shift = bits == 1 ? 0 : bits == 2 ? 1 : 2;
            this.data = data;
            this.count = count;
        }

        /** @return the canonical encoding of the codes, or null when every one is nothing */
        static Section encode(byte[] codes) {
            int present = 0;
            int count = 0;
            for (byte code : codes) {
                present |= 1 << code;
                if (code != 0) {
                    count++;
                }
            }
            if (count == 0) {
                return null;
            }
            int distinct = Integer.bitCount(present);
            byte[] palette = new byte[distinct];
            byte[] slot = new byte[CODES];
            int at = 0;
            for (int code = 0; code < CODES; code++) {
                if ((present & (1 << code)) != 0) {
                    slot[code] = (byte) at;
                    palette[at++] = (byte) code;
                }
            }
            if (distinct == 1) {
                return new Section(palette, 0, null, count);
            }
            int bits = distinct <= 2 ? 1 : distinct <= 4 ? 2 : 4;
            int perLong = 64 / bits;
            long[] data = new long[SECTION_CELLS / perLong];
            for (int i = 0; i < SECTION_CELLS; i++) {
                data[i / perLong] |= (long) slot[codes[i]] << ((i % perLong) * bits);
            }
            return new Section(palette, bits, data, count);
        }

        int get(int index) {
            if (bits == 0) {
                return palette[0];
            }
            long word = data[index >>> (6 - shift)];
            int offset = (index & ((64 >>> shift) - 1)) << shift;
            return palette[(int) (word >>> offset) & ((1 << bits) - 1)];
        }

        void decode(byte[] out) {
            if (bits == 0) {
                Arrays.fill(out, 0, SECTION_CELLS, palette[0]);
                return;
            }
            int perLong = 64 / bits;
            int mask = (1 << bits) - 1;
            int i = 0;
            for (long word : data) {
                for (int k = 0; k < perLong; k++) {
                    out[i++] = palette[(int) (word >>> (k * bits)) & mask];
                }
            }
        }
    }
}
