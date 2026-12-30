package dev.voidcraft.adapter.fabric.tractor;

import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Gives every tractor emitter in a loaded chunk the block entity it gained in tractor v2 (picture plan P1).
 *
 * <p>A world or ship saved before v2 holds emitters with no block entity, and vanilla makes one only on placement.
 * So each chunk is looked at once as it loads: a section whose palette holds no emitter is skipped without reading a
 * cell (the palette answers that), and in a section that may hold one each emitter without a block entity gets one,
 * and the chunk is marked for saving. Ship hulls are chunks of the shipyard, so they are covered by the same event.
 * The chunk's own packet then carries the new entity to every client that loads it.
 */
public final class TractorEmitterBlockEntityUpgrade {

    private static final Predicate<BlockState> EMITTER = state -> state.getBlock() instanceof TractorEmitterBlock;

    private static volatile boolean listening;

    private TractorEmitterBlockEntityUpgrade() {
    }

    /** The cells of one chunk, as the upgrade reads them; a seam so the rule is testable without a world. */
    public interface Chunk {
        /** @return how many 16-high sections the chunk has */
        int sectionCount();

        /** @return false only when the section certainly holds no state the predicate accepts */
        boolean mayHold(int section, Predicate<BlockState> wanted);

        /** @return the state at a cell of a section, 0..15 on each axis */
        BlockState state(int section, int x, int y, int z);

        /** Makes the cell's block entity if it has none; @return whether one was made */
        boolean ensureBlockEntity(int section, int x, int y, int z);
    }

    /** Listens for chunk loads; called once from {@link TractorRegistrations#registerAll()}. */
    static synchronized void register() {
        if (listening) {
            return;
        }
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> upgrade(chunk));
        listening = true;
    }

    /** @return whether the chunk-load listener is registered */
    public static boolean listening() {
        return listening;
    }

    /**
     * @param chunk a chunk that has just loaded on the server thread
     * @return how many block entities were made
     */
    public static int upgrade(LevelChunk chunk) {
        int made = upgrade(new Loaded(chunk));
        if (made > 0) {
            chunk.setUnsaved(true);
        }
        return made;
    }

    /**
     * @param chunk the cells to look at
     * @return how many block entities were made
     */
    public static int upgrade(Chunk chunk) {
        int made = 0;
        for (int section = 0; section < chunk.sectionCount(); section++) {
            if (!chunk.mayHold(section, EMITTER)) {
                continue;
            }
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (EMITTER.test(chunk.state(section, x, y, z))
                                && chunk.ensureBlockEntity(section, x, y, z)) {
                            made++;
                        }
                    }
                }
            }
        }
        return made;
    }

    /** A loaded chunk, read through its sections. */
    private record Loaded(LevelChunk chunk) implements Chunk {

        @Override
        public int sectionCount() {
            return chunk.getSections().length;
        }

        @Override
        public boolean mayHold(int section, Predicate<BlockState> wanted) {
            LevelChunkSection cells = chunk.getSection(section);
            return !cells.hasOnlyAir() && cells.maybeHas(wanted);
        }

        @Override
        public BlockState state(int section, int x, int y, int z) {
            return chunk.getSection(section).getBlockState(x, y, z);
        }

        @Override
        public boolean ensureBlockEntity(int section, int x, int y, int z) {
            BlockPos pos = new BlockPos(
                    chunk.getPos().getMinBlockX() + x,
                    SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(section)) + y,
                    chunk.getPos().getMinBlockZ() + z);
            if (chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) != null) {
                return false;
            }
            return chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE) != null;
        }
    }
}
