package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceStates;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import dev.voidcraft.model.appearance.ChunkCellKey;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What this client was told about restyled blocks, and the one question the chunk mesher asks of it: what to draw
 * at a cell instead of the block that is there.
 *
 * <p>Each chunk column's records are an immutable view, replaced whole when the server sends a change, so the
 * mesher's worker threads read a consistent column without a lock while the main thread swaps in the next one. A
 * column with no restyled cell has no view, and a mesh built while this client knows of no restyled cell at all and
 * shows no preview asks nothing per block.
 *
 * <p>The preview is this client's own: cells the open panel would change, drawn as they would look, until the
 * panel closes. It never reaches the server.
 */
public final class ClientAppearances {

    /** One restyled cell as the client holds it. */
    static final class Cell {
        private final Block original;
        private final BlockState appearance;
        /** The last real state drawn and what it was drawn as, published together: mesher threads share a cell. */
        private volatile Drawn last;

        Cell(Block original, BlockState appearance) {
            this.original = original;
            this.appearance = appearance;
        }

        Block original() {
            return original;
        }

        BlockState appearance() {
            return appearance;
        }

        /**
         * @param real the block the cell holds
         * @return what to draw: the appearance following the block's own state, or the block itself when this
         *     record was made for a different block
         */
        BlockState drawn(BlockState real) {
            if (real.getBlock() != original) {
                return real;
            }
            Drawn cached = last;
            if (cached != null && cached.real() == real) {
                return cached.merged();
            }
            BlockState merged = AppearanceStates.merged(appearance, real);
            last = new Drawn(real, merged);
            return merged;
        }
    }

    /** A real state and the state it is drawn as. */
    private record Drawn(BlockState real, BlockState merged) {
    }

    /** A column's records: immutable once published. */
    static final class ChunkView {
        private final Int2ObjectOpenHashMap<Cell> cells;

        ChunkView(Int2ObjectOpenHashMap<Cell> cells) {
            this.cells = cells;
        }

        Cell get(int key) {
            return cells.get(key);
        }

        int size() {
            return cells.size();
        }
    }

    /** The preview's cells, keyed by {@link BlockPos#asLong}; a null appearance shows the block's own look. */
    record Preview(Long2ObjectOpenHashMap<BlockState> cells) {
    }

    private static final Map<Long, ChunkView> CHUNKS = new ConcurrentHashMap<>();
    private static volatile Preview preview;

    private ClientAppearances() {
    }

    /**
     * What to draw at a cell.
     *
     * @param pos the cell
     * @param real the block it holds
     * @param view the cell's column's view, or null when it has none
     * @param shown the preview, or null
     * @return the state the mesher should draw
     */
    static BlockState drawn(BlockPos pos, BlockState real, ChunkView view, Preview shown) {
        if (shown != null) {
            long packed = BlockPos.asLong(pos.getX(), pos.getY(), pos.getZ());
            if (shown.cells().containsKey(packed)) {
                BlockState wanted = shown.cells().get(packed);
                return wanted == null ? real : AppearanceStates.merged(wanted, real);
            }
        }
        if (view == null) {
            return real;
        }
        Cell cell = view.get(ChunkCellKey.of(pos.getX(), pos.getY(), pos.getZ()));
        return cell == null ? real : cell.drawn(real);
    }

    /**
     * @param chunkX a column's x
     * @param chunkZ a column's z
     * @return its view, or null when no cell of it is restyled
     */
    static ChunkView view(int chunkX, int chunkZ) {
        return CHUNKS.isEmpty() ? null : CHUNKS.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** @return the preview showing now, or null */
    static Preview preview() {
        return preview;
    }

    /** @return whether a mesh could need to ask about any cell at all */
    static boolean anything() {
        return !CHUNKS.isEmpty() || preview != null;
    }

    /**
     * The record this client holds for a cell, for the panel's count.
     *
     * @param pos the cell
     * @return the appearance the cell wears now, or null when it wears its own
     */
    public static BlockState wornAt(BlockPos pos) {
        ChunkView view = view(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (view == null) {
            return null;
        }
        Cell cell = view.get(ChunkCellKey.of(pos.getX(), pos.getY(), pos.getZ()));
        return cell == null ? null : cell.appearance();
    }

    /**
     * Applies what the server sent and asks for the touched sections to be rebuilt. Main thread.
     *
     * @param payload the payload
     */
    static void apply(AppearanceChunkPayload payload) {
        long column = ChunkPos.asLong(payload.chunkX(), payload.chunkZ());
        ChunkView before = CHUNKS.get(column);
        if (!payload.replace() && before == null && !holdsChunk(payload.chunkX(), payload.chunkZ())) {
            // A change to a column this client was never sent: its snapshot follows the chunk when it is.
            return;
        }
        Int2ObjectOpenHashMap<Cell> cells = payload.replace() || before == null
                ? new Int2ObjectOpenHashMap<>()
                : new Int2ObjectOpenHashMap<>(before.cells);
        LongOpenHashSet dirty = new LongOpenHashSet();
        if (payload.replace() && before != null) {
            before.cells.keySet().forEach((int key) -> touch(dirty, payload, key));
        }
        Cell[] palette = new Cell[payload.originals().length];
        for (int i = 0; i < palette.length; i++) {
            Block original = BuiltInRegistries.BLOCK.byId(payload.original(i));
            BlockState appearance = Block.stateById(payload.appearance(i));
            palette[i] = original == Blocks.AIR || !AppearanceStates.canWear(appearance)
                    ? null
                    : new Cell(original, appearance);
        }
        for (int i = 0; i < payload.size(); i++) {
            int key = payload.cell(i);
            int ref = payload.paletteRef(i);
            Cell cell = ref == 0 ? null : palette[ref - 1];
            if (cell == null) {
                cells.remove(key);
            } else {
                cells.put(key, cell);
            }
            touch(dirty, payload, key);
        }
        if (cells.isEmpty()) {
            CHUNKS.remove(column);
        } else {
            CHUNKS.put(column, new ChunkView(cells));
        }
        markDirty(dirty);
    }

    private static boolean holdsChunk(int chunkX, int chunkZ) {
        Minecraft client = Minecraft.getInstance();
        return client != null && client.level != null
                && client.level.getChunkSource().hasChunk(chunkX, chunkZ);
    }

    private static void touch(LongOpenHashSet dirty, AppearanceChunkPayload payload, int key) {
        touch(dirty, (payload.chunkX() << 4) | ChunkCellKey.localX(key), ChunkCellKey.y(key),
                (payload.chunkZ() << 4) | ChunkCellKey.localZ(key));
    }

    /**
     * Adds the section a changed cell is in, and a neighbouring section when the cell is on the face they share:
     * a changed look changes which faces its neighbours cull.
     */
    private static void touch(LongOpenHashSet dirty, int x, int y, int z) {
        int sx = SectionPos.blockToSectionCoord(x);
        int sy = SectionPos.blockToSectionCoord(y);
        int sz = SectionPos.blockToSectionCoord(z);
        dirty.add(SectionPos.asLong(sx, sy, sz));
        int lx = x & 15;
        int ly = y & 15;
        int lz = z & 15;
        if (lx == 0) {
            dirty.add(SectionPos.asLong(sx - 1, sy, sz));
        } else if (lx == 15) {
            dirty.add(SectionPos.asLong(sx + 1, sy, sz));
        }
        if (ly == 0) {
            dirty.add(SectionPos.asLong(sx, sy - 1, sz));
        } else if (ly == 15) {
            dirty.add(SectionPos.asLong(sx, sy + 1, sz));
        }
        if (lz == 0) {
            dirty.add(SectionPos.asLong(sx, sy, sz - 1));
        } else if (lz == 15) {
            dirty.add(SectionPos.asLong(sx, sy, sz + 1));
        }
    }

    /**
     * Forgets a column, when its chunk is forgotten. Every chunk the server sends is followed by a replacing snapshot
     * of its column, so nothing the client held for an old copy can outlive it.
     *
     * @param chunkX the column's x
     * @param chunkZ the column's z
     */
    static void forget(int chunkX, int chunkZ) {
        CHUNKS.remove(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** Forgets everything, when the client leaves a world or changes level. */
    static void clear() {
        CHUNKS.clear();
        preview = null;
    }

    /**
     * Shows a preview in place of the last one.
     *
     * @param cells the cells to draw differently, keyed by {@link BlockPos#asLong}; null values show the block's own
     *     look; null or empty to show none
     */
    static void showPreview(Long2ObjectOpenHashMap<BlockState> cells) {
        Preview before = preview;
        preview = cells == null || cells.isEmpty() ? null : new Preview(cells);
        LongOpenHashSet dirty = new LongOpenHashSet();
        if (before != null) {
            before.cells().keySet().forEach((long packed) -> touch(dirty, BlockPos.getX(packed),
                    BlockPos.getY(packed), BlockPos.getZ(packed)));
        }
        if (cells != null) {
            cells.keySet().forEach((long packed) -> touch(dirty, BlockPos.getX(packed), BlockPos.getY(packed),
                    BlockPos.getZ(packed)));
        }
        markDirty(dirty);
    }

    /** @return how many columns hold restyled cells, for diagnostics */
    static int columns() {
        return CHUNKS.size();
    }

    private static void markDirty(LongOpenHashSet sections) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.levelRenderer == null || sections.isEmpty()) {
            return;
        }
        sections.forEach((long section) -> client.levelRenderer.setSectionDirty(
                SectionPos.x(section), SectionPos.y(section), SectionPos.z(section)));
        // No block changed, so nothing else tells the model that is kept of a ship for her warp.
        sections.forEach((long section) -> WarpClient.sectionChanged(section));
    }
}
