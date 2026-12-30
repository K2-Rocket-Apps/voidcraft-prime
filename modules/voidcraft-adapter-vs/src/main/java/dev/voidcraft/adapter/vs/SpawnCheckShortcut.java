package dev.voidcraft.adapter.vs;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Which chunks the game's per-chunk spawning check ({@code ChunkMap.anyPlayerCloseEnoughForSpawning}) can be answered
 * for without Valkyrien Skies' conversion of the chunk to world coordinates, and the check that they were answered
 * the same ({@code -Dvoidcraft.spawnCheck=verify}). The mixin, {@code ChunkMapSpawnCheckMixin}, has the reasons.
 */
public final class SpawnCheckShortcut {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/spawn-check");

    /** How the shortcut runs: {@code on} (the default), {@code verify} or {@code off}. */
    public enum Mode { ON, VERIFY, OFF }

    /** What is known about one chunk before the method runs. */
    public enum Known {
        /** In the shipyard and claimed by a loaded ship: Valkyrien Skies answers true whatever else holds. */
        LOADED_SHIP,
        /** Outside the shipyard: the conversion is the identity, so the game's own answer is the answer. */
        OUTSIDE_SHIPYARD,
        /** In the shipyard and no loaded ship's: the conversion moves the chunk, so the method answers. */
        LEFT_TO_THE_METHOD
    }

    /** Read once: a check made 1,450 times a tick. */
    public static final Mode MODE = mode(System.getProperty("voidcraft.spawnCheck", "on"));

    private static final AtomicLong COMPARED = new AtomicLong();
    private static final AtomicLong DIFFERED = new AtomicLong();
    private static final long REPORT_EVERY = 100_000L;

    private SpawnCheckShortcut() {
    }

    static Mode mode(String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "verify" -> Mode.VERIFY;
            case "off", "false" -> Mode.OFF;
            default -> Mode.ON;
        };
    }

    /**
     * @param level the level the chunk is in
     * @param chunkX the chunk's x
     * @param chunkZ the chunk's z
     * @return what is known about it
     */
    public static Known classify(ServerLevel level, int chunkX, int chunkZ) {
        if (!ValkyrienSkies.api().isChunkInShipyard(level, chunkX, chunkZ)) {
            return Known.OUTSIDE_SHIPYARD;
        }
        return classifyShipyard(ValkyrienSkies.api().getServerShipWorld(level.getServer()), chunkX, chunkZ,
                ValkyrienSkies.api().getDimensionId(level));
    }

    static Known classifyShipyard(ServerShipWorld world, int chunkX, int chunkZ, String dimension) {
        return world != null && world.getLoadedShips().getByChunkPos(chunkX, chunkZ, dimension) != null
                ? Known.LOADED_SHIP : Known.LEFT_TO_THE_METHOD;
    }

    /**
     * Records one chunk answered both ways in verify mode; logs every difference and, every 100,000 chunks, the tally.
     *
     * @param level the level
     * @param chunkX the chunk's x
     * @param chunkZ the chunk's z
     * @param known what the shortcut knew
     * @param shortcut its answer
     * @param method the method's own answer, which the game is given
     */
    public static void compared(ServerLevel level, int chunkX, int chunkZ, Known known, boolean shortcut,
            boolean method) {
        long count = COMPARED.incrementAndGet();
        if (shortcut != method) {
            long differed = DIFFERED.incrementAndGet();
            LOGGER.warn("spawn check differed at chunk {} {} in {} ({}): shortcut {}, method {} ({} of {})",
                    chunkX, chunkZ, level.dimension().location(), known, shortcut, method, differed, count);
        }
        if (count % REPORT_EVERY == 0) {
            LOGGER.info("spawn check verified {} chunks, {} differed", count, DIFFERED.get());
        }
    }

    /** @return how many chunks verify mode has compared */
    public static long compared() {
        return COMPARED.get();
    }

    /** @return how many of them were answered differently */
    public static long differed() {
        return DIFFERED.get();
    }
}
