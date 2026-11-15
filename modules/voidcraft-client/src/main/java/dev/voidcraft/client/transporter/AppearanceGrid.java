package dev.voidcraft.client.transporter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * A ship's blocks as appearance keys (ADR-0152 Amendment 7, plan sections 6.3 and 6.4): one key per cell, not a
 * schematic family, so the Physical hologram can draw each block's own texture. It answers which faces show, at a
 * level of detail: LOD 0 one block a cell, LOD 1 two, LOD 2 four, a coarse cell taking the key most of its blocks
 * hold. A face shows where its neighbour is empty or see-through and it is not; an enclosed cell shows nothing.
 *
 * <p>Built and read on one thread at a time; {@link #copy} hands a frozen copy to a worker.
 */
public final class AppearanceGrid {

    /** The most cells a grid may hold. */
    public static final int MAX_CELLS = 4_194_304;

    /** The coarsest level of detail. */
    public static final int MAX_LOD = 2;

    private static final int[][] STEPS = {{0, 1, 0}, {0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};

    /** A face's direction. Its ordinal indexes {@link #STEPS}. */
    public enum Face {
        /** +y. */
        UP,
        /** -y. */
        DOWN,
        /** -z. */
        NORTH,
        /** +z. */
        SOUTH,
        /** -x. */
        WEST,
        /** +x. */
        EAST;

        /** @return its step along x */
        public int dx() {
            return STEPS[ordinal()][0];
        }

        /** @return its step along y */
        public int dy() {
            return STEPS[ordinal()][1];
        }

        /** @return its step along z */
        public int dz() {
            return STEPS[ordinal()][2];
        }
    }

    /**
     * One face to draw.
     *
     * @param x the cell's lowest corner, blocks from the grid's origin
     * @param y the corner
     * @param z the corner
     * @param size the cell's edge, blocks
     * @param face its direction
     * @param key the appearance it shows
     */
    public record Quad(int x, int y, int z, int size, Face face, int key) {
    }

    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int[] keys;
    private final BitSet seeThrough;
    private final BitSet models;

    /**
     * @param sizeX cells along x
     * @param sizeY cells along y
     * @param sizeZ cells along z
     */
    public AppearanceGrid(int sizeX, int sizeY, int sizeZ) {
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || (long) sizeX * sizeY * sizeZ > MAX_CELLS) {
            throw new IllegalArgumentException("a grid holds 1 to " + MAX_CELLS + " cells");
        }
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.keys = new int[sizeX * sizeY * sizeZ];
        this.seeThrough = new BitSet();
        this.models = new BitSet();
    }

    private AppearanceGrid(AppearanceGrid from) {
        this.sizeX = from.sizeX;
        this.sizeY = from.sizeY;
        this.sizeZ = from.sizeZ;
        this.keys = from.keys.clone();
        this.seeThrough = (BitSet) from.seeThrough.clone();
        this.models = (BitSet) from.models.clone();
    }

    /** @return a frozen copy, for a worker */
    public AppearanceGrid copy() {
        return new AppearanceGrid(this);
    }

    /**
     * @param x a cell
     * @param y a cell
     * @param z a cell
     * @param key its appearance: 0 for empty, else a positive key
     */
    public void set(int x, int y, int z, int key) {
        if (key < 0) {
            throw new IllegalArgumentException("an appearance key is not negative");
        }
        keys[index(x, y, z)] = key;
    }

    /**
     * @param x a cell
     * @param y a cell
     * @param z a cell
     * @return its key, 0 when empty or outside the grid
     */
    public int get(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return 0;
        }
        return keys[index(x, y, z)];
    }

    /**
     * Marks an appearance as a model block, not a unit cube (plan section 6.4, step 3): the primary technique draws its
     * baked geometry, so its faces are never merged with another's.
     *
     * @param key the appearance
     */
    public void markModel(int key) {
        models.set(key);
    }

    /**
     * @param key an appearance
     * @return whether it is a model block
     */
    public boolean isModel(int key) {
        return models.get(key);
    }

    /** @param key an appearance that light passes, as glass does */
    public void markSeeThrough(int key) {
        seeThrough.set(key);
    }

    /**
     * @param key an appearance
     * @return whether light passes it
     */
    public boolean isSeeThrough(int key) {
        return seeThrough.get(key);
    }

    /** @return cells along x */
    public int sizeX() {
        return sizeX;
    }

    /** @return cells along y */
    public int sizeY() {
        return sizeY;
    }

    /** @return cells along z */
    public int sizeZ() {
        return sizeZ;
    }

    /**
     * @param lod the level of detail, 0 to {@link #MAX_LOD}
     * @param cap the most faces wanted
     * @return the faces to draw, opaque before see-through, or null when there are more than the cap
     */
    public List<Quad> faces(int lod, int cap) {
        if (lod < 0 || lod > MAX_LOD) {
            throw new IllegalArgumentException("lod out of range: " + lod);
        }
        int size = 1 << lod;
        int cx = (sizeX + size - 1) / size;
        int cy = (sizeY + size - 1) / size;
        int cz = (sizeZ + size - 1) / size;
        int[] coarse = lod == 0 ? keys : coarsen(size, cx, cy, cz);
        List<Quad> opaque = new ArrayList<>();
        List<Quad> clear = new ArrayList<>();
        for (int x = 0; x < cx; x++) {
            for (int y = 0; y < cy; y++) {
                for (int z = 0; z < cz; z++) {
                    int key = coarse[(x * cy + y) * cz + z];
                    if (key == 0) {
                        continue;
                    }
                    boolean glass = seeThrough.get(key);
                    for (Face face : Face.values()) {
                        int nx = x + face.dx();
                        int ny = y + face.dy();
                        int nz = z + face.dz();
                        int beside = nx < 0 || ny < 0 || nz < 0 || nx >= cx || ny >= cy || nz >= cz ? 0
                                : coarse[(nx * cy + ny) * cz + nz];
                        // A model block (a slope, a console) does not fill its cell: at LOD 0 the faces behind it show.
                        boolean shows = beside == 0 || (!glass && (seeThrough.get(beside)
                                || lod == 0 && models.get(beside)));
                        if (!shows) {
                            continue;
                        }
                        (glass ? clear : opaque).add(new Quad(x * size, y * size, z * size, size, face, key));
                        if (opaque.size() + clear.size() > cap) {
                            return null;
                        }
                    }
                }
            }
        }
        opaque.addAll(clear);
        return opaque;
    }

    /**
     * @param cap the most faces wanted
     * @return the finest level of detail within the cap, or -1 when even the coarsest is over it
     */
    public int finestWithin(int cap) {
        for (int lod = 0; lod <= MAX_LOD; lod++) {
            if (faces(lod, cap) != null) {
                return lod;
            }
        }
        return -1;
    }

    private int[] coarsen(int size, int cx, int cy, int cz) {
        int[] coarse = new int[cx * cy * cz];
        int[] seen = new int[size * size * size];
        int[] counts = new int[seen.length];
        for (int x = 0; x < cx; x++) {
            for (int y = 0; y < cy; y++) {
                for (int z = 0; z < cz; z++) {
                    int distinct = 0;
                    Arrays.fill(counts, 0);
                    for (int i = 0; i < size; i++) {
                        for (int j = 0; j < size; j++) {
                            for (int k = 0; k < size; k++) {
                                int key = get(x * size + i, y * size + j, z * size + k);
                                if (key == 0) {
                                    continue;
                                }
                                int slot = 0;
                                while (slot < distinct && seen[slot] != key) {
                                    slot++;
                                }
                                if (slot == distinct) {
                                    seen[distinct++] = key;
                                }
                                counts[slot]++;
                            }
                        }
                    }
                    int best = 0;
                    int bestCount = 0;
                    for (int slot = 0; slot < distinct; slot++) {
                        if (counts[slot] > bestCount || counts[slot] == bestCount && seen[slot] < best) {
                            best = seen[slot];
                            bestCount = counts[slot];
                        }
                    }
                    coarse[(x * cy + y) * cz + z] = best;
                }
            }
        }
        return coarse;
    }

    private int index(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            throw new IndexOutOfBoundsException("cell outside the grid: " + x + ", " + y + ", " + z);
        }
        return (x * sizeY + y) * sizeZ + z;
    }
}
