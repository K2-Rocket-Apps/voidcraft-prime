package dev.voidcraft.client.terrain;

import dev.voidcraft.contract.terrain.TerrainPageWire;
import dev.voidcraft.contract.terrain.TerrainPageWire.Page;
import dev.voidcraft.contract.terrain.TerrainPageWire.PageKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A client's copy of the server's distant-terrain pages (Issue #1002): which it holds, which it asked for, what a
 * column reads as between their samples, and which chunks changed since the pass last looked. Every method is
 * synchronized: the pass's worker samples while the client thread accepts pages.
 *
 * <p>A page is accepted only while it is outstanding, so a page sent for a request this store has since forgotten (a
 * new dimension's info cleared it) is dropped rather than drawn in the wrong world.
 */
public final class RemoteTerrainPages {
    /** Pages held at once; the oldest used goes first. */
    public static final int CAPACITY = 1024;
    /** Requests in flight at once; the server's own queue per player is 96. */
    public static final int MAX_OUTSTANDING = 96;
    /** A request unanswered this long may be asked again. */
    public static final long RETRY_NS = 10_000_000_000L;
    /** Changed chunks remembered for the pass; older changes read as an overflow. */
    public static final int HISTORY_CHUNKS = 1024;

    /**
     * One column between samples.
     *
     * @param height the interpolated surface height, NaN when no sample around it is known
     * @param material its material's index in {@link TerrainPageWire#MATERIALS}, or {@link TerrainPageWire#UNKNOWN}
     * @param biome its biome's id, as the server named it
     */
    public record Column(float height, int material, String biome) {
        /** @return whether the server had no surface here */
        public boolean unknown() {
            return material == TerrainPageWire.UNKNOWN;
        }
    }

    /**
     * What changed after a sequence.
     *
     * @param sequence the current sequence
     * @param chunks each changed chunk as {x, z}
     * @param overflow whether more changed than is remembered, so the caller must treat everything as changed
     */
    public record Changes(long sequence, List<int[]> chunks, boolean overflow) { }

    private record Entry(long sequence, int[] chunk) { }

    private final int capacity;
    private final Map<PageKey, Page> pages;
    private final Map<PageKey, Long> outstanding = new LinkedHashMap<>();
    private final Set<PageKey> wanted = new LinkedHashSet<>();
    private final ArrayDeque<Entry> history = new ArrayDeque<>();
    private long sequence;
    private long floor;
    private long accepted;
    private long dropped;

    /** A store of {@link #CAPACITY} pages. */
    public RemoteTerrainPages() {
        this(CAPACITY);
    }

    RemoteTerrainPages(int capacity) {
        this.capacity = capacity;
        this.pages = new LinkedHashMap<>(64, 0.75f, true);
    }

    /**
     * The level a tile is built from: a tile's cells are an eighth of it, so the coarsest level whose spacing is no
     * wider than a cell, and level 2 at the widest.
     *
     * @param tileBlocks the tile's edge, blocks
     * @return 0, 1 or 2
     */
    public static int levelFor(int tileBlocks) {
        if (tileBlocks <= 128) {
            return 0;
        }
        return tileBlocks <= 256 ? 1 : 2;
    }

    /**
     * The pages a square of columns needs at a level. Its far edge is read from the last sample of the page before,
     * so it does not need the next page.
     *
     * @return the keys, west to east then north to south
     */
    public static List<PageKey> covering(int x, int z, int blocks, int level) {
        int x0 = Math.floorDiv(x, TerrainPageWire.PAGE_BLOCKS);
        int z0 = Math.floorDiv(z, TerrainPageWire.PAGE_BLOCKS);
        int x1 = Math.floorDiv(x + Math.max(1, blocks) - 1, TerrainPageWire.PAGE_BLOCKS);
        int z1 = Math.floorDiv(z + Math.max(1, blocks) - 1, TerrainPageWire.PAGE_BLOCKS);
        List<PageKey> keys = new ArrayList<>((x1 - x0 + 1) * (z1 - z0 + 1));
        for (int pz = z0; pz <= z1; pz++) {
            for (int px = x0; px <= x1; px++) {
                keys.add(new PageKey(px, pz, level));
            }
        }
        return keys;
    }

    /**
     * Whether a tile's pages have all arrived; asks for those that have not.
     *
     * @param now {@link System#nanoTime()}
     */
    public synchronized boolean ready(int x, int z, int blocks, long now) {
        boolean all = true;
        for (PageKey key : covering(x, z, blocks, levelFor(blocks))) {
            if (!pages.containsKey(key)) {
                all = false;
                want(key, now);
            }
        }
        return all;
    }

    private void want(PageKey key, long now) {
        Long asked = outstanding.get(key);
        if (asked != null && now - asked < RETRY_NS) {
            return;
        }
        outstanding.remove(key);
        wanted.add(key);
    }

    /**
     * The next requests to send, at most {@code max}, never more than {@link #MAX_OUTSTANDING} in flight.
     *
     * @param now {@link System#nanoTime()}
     */
    public synchronized List<PageKey> takeRequests(long now, int max) {
        outstanding.values().removeIf(asked -> now - asked >= RETRY_NS);
        List<PageKey> out = new ArrayList<>();
        for (Iterator<PageKey> it = wanted.iterator(); it.hasNext() && out.size() < max
                && outstanding.size() < MAX_OUTSTANDING; ) {
            PageKey key = it.next();
            it.remove();
            if (pages.containsKey(key) || outstanding.containsKey(key)) {
                continue;
            }
            outstanding.put(key, now);
            out.add(key);
        }
        return out;
    }

    /**
     * Takes a page the server sent.
     *
     * @return whether it was asked for and is now held
     */
    public synchronized boolean accept(Page page) {
        if (outstanding.remove(page.key()) == null) {
            dropped++;
            return false;
        }
        wanted.remove(page.key());
        pages.put(page.key(), page);
        while (pages.size() > capacity) {
            Iterator<PageKey> oldest = pages.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        accepted++;
        record(null);
        return true;
    }

    /**
     * Forgets the pages a changed chunk is part of, at every level, and remembers the chunk for the pass. A chunk at a
     * page's west or north edge is also the last sample of the page before it.
     */
    public synchronized void invalidate(int chunkX, int chunkZ) {
        int x = chunkX * 16;
        int z = chunkZ * 16;
        for (int level = 0; level <= 2; level++) {
            PageKey key = PageKey.containing(x, z, level);
            boolean west = Math.floorMod(x, TerrainPageWire.PAGE_BLOCKS) == 0;
            boolean north = Math.floorMod(z, TerrainPageWire.PAGE_BLOCKS) == 0;
            forget(key);
            if (west) {
                forget(new PageKey(key.pageX() - 1, key.pageZ(), level));
            }
            if (north) {
                forget(new PageKey(key.pageX(), key.pageZ() - 1, level));
            }
            if (west && north) {
                forget(new PageKey(key.pageX() - 1, key.pageZ() - 1, level));
            }
        }
        record(new int[] {chunkX, chunkZ});
    }

    private void forget(PageKey key) {
        pages.remove(key);
        outstanding.remove(key);
    }

    /** Forgets every page and request: a new dimension, or the store is done. */
    public synchronized void clear() {
        pages.clear();
        outstanding.clear();
        wanted.clear();
        history.clear();
        sequence++;
        floor = sequence;
    }

    private void record(int[] chunk) {
        sequence++;
        if (chunk == null) {
            return;
        }
        history.addLast(new Entry(sequence, chunk));
        while (history.size() > HISTORY_CHUNKS) {
            floor = history.removeFirst().sequence();
        }
    }

    /** @return the current sequence: it moves on with each page taken, chunk changed and clear */
    public synchronized long sequence() {
        return sequence;
    }

    /** @return what changed after {@code since} */
    public synchronized Changes changesAfter(long since) {
        if (since < floor) {
            return new Changes(sequence, List.of(), true);
        }
        List<int[]> chunks = new ArrayList<>();
        for (Entry entry : history) {
            if (entry.sequence() > since) {
                chunks.add(entry.chunk().clone());
            }
        }
        return new Changes(sequence, chunks, false);
    }

    /**
     * Reads a column at a level, or the nearest level that holds it: finer first, then coarser.
     *
     * @return the column, or null when no level's page holds it
     */
    public synchronized Column column(int x, int z, int level) {
        Column read = at(x, z, level);
        for (int finer = level - 1; read == null && finer >= 0; finer--) {
            read = at(x, z, finer);
        }
        for (int coarser = level + 1; read == null && coarser <= 2; coarser++) {
            read = at(x, z, coarser);
        }
        return read;
    }

    private Column at(int x, int z, int level) {
        int px = Math.floorDiv(x, TerrainPageWire.PAGE_BLOCKS);
        int pz = Math.floorDiv(z, TerrainPageWire.PAGE_BLOCKS);
        int lx = x - px * TerrainPageWire.PAGE_BLOCKS;
        int lz = z - pz * TerrainPageWire.PAGE_BLOCKS;
        Column read = at(px, pz, lx, lz, level);
        if (read == null && lx == 0) {
            read = at(px - 1, pz, TerrainPageWire.PAGE_BLOCKS, lz, level);
        }
        if (read == null && lz == 0) {
            read = at(px, pz - 1, lx, TerrainPageWire.PAGE_BLOCKS, level);
        }
        if (read == null && lx == 0 && lz == 0) {
            read = at(px - 1, pz - 1, TerrainPageWire.PAGE_BLOCKS, TerrainPageWire.PAGE_BLOCKS, level);
        }
        return read;
    }

    /** Bilinear over the four samples around a point of one page; {@code lx}, {@code lz} are 0 to 512. */
    private Column at(int px, int pz, int lx, int lz, int level) {
        Page page = pages.get(new PageKey(px, pz, level));
        if (page == null) {
            return null;
        }
        int spacing = TerrainPageWire.spacing(level);
        int side = TerrainPageWire.side(level);
        double fx = (double) lx / spacing;
        double fz = (double) lz / spacing;
        int i0 = Math.min((int) Math.floor(fx), side - 2);
        int j0 = Math.min((int) Math.floor(fz), side - 2);
        double tx = fx - i0;
        double tz = fz - j0;
        double weight = 0;
        double height = 0;
        int best = -1;
        double bestWeight = -1;
        for (int dj = 0; dj <= 1; dj++) {
            for (int di = 0; di <= 1; di++) {
                int index = page.index(i0 + di, j0 + dj);
                double w = (di == 0 ? 1 - tx : tx) * (dj == 0 ? 1 - tz : tz);
                boolean known = (page.materials()[index] & 0xff) != TerrainPageWire.UNKNOWN;
                if (known) {
                    weight += w;
                    height += w * page.heights()[index];
                }
                // The nearest known sample names the material and biome; an unknown one only when none is known.
                double rank = known ? w + 2 : w;
                if (rank > bestWeight) {
                    bestWeight = rank;
                    best = index;
                }
            }
        }
        String biome = page.palette().get(page.biomes()[best] & 0xff);
        if (weight <= 0) {
            return new Column(Float.NaN, TerrainPageWire.UNKNOWN, biome);
        }
        return new Column((float) (height / weight), page.materials()[best] & 0xff, biome);
    }

    /** @return how many pages are held */
    public synchronized int size() {
        return pages.size();
    }

    /** @return how many requests are in flight */
    public synchronized int outstanding() {
        return outstanding.size();
    }

    /** @return whether a page is held */
    public synchronized boolean holds(PageKey key) {
        return pages.containsKey(key);
    }

    /** @return the counters, for the log and {@code /voidcraftdev terrain}'s client line */
    public synchronized String describe() {
        return "pages=" + pages.size() + "/" + capacity + " outstanding=" + outstanding.size() + " wanted="
                + wanted.size() + " accepted=" + accepted + " dropped=" + dropped + " sequence=" + sequence;
    }
}
