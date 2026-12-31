package dev.voidcraft.adapter.vs;

import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ChunkMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

/**
 * How many chunks nobody holds any more the engine takes up, and saves, in one server tick (ADR-0030, Issue #473). Each
 * level has its own.
 *
 * <p><b>What the engine does by itself.</b> It takes up at least 200 such chunks a tick into a queue, and saves them in
 * what time the tick has left over. A tick that starts late has none, so on a slow server the queue fills. From
 * {@value #MOST_WAITING} on, it saves everything above that in the same tick, however long that takes: a reset that
 * gave back 1,350 chunks at once stalled a server for 1,573 ms.
 *
 * <p><b>What it does with this.</b> It takes up no more than there is room for in that queue. The rest waits where it
 * is, still loaded, and costs nothing if somebody wants it back. And every tick saves a small share of all that waits,
 * late or not, so that it goes on shrinking on a server that never catches up. An autosave leaves all of it to that.
 *
 * <p><b>What it does not promise.</b> The queue can still grow past the engine's limit, and the next tick then saves
 * the excess at once, as the engine alone would. That happens when many chunks that were taken up while they were still
 * being made are finished together, or were finished during {@code /save-off}, when the engine saves nothing. And what
 * waits has no limit: on a server that is always late it settles near {@value #LATE_TICKS_TO_SAVE_ALL} times what is
 * let go of in a tick, all of it still loaded, and it drains once less is let go of. A flush has to save all of it at
 * once, so there it takes longer than with the engine alone.
 */
public final class ChunkUnloadPace {

    /** The most chunks the engine leaves waiting to be saved. */
    public static final int MOST_WAITING = 2_000;

    /** A late tick saves one in this many of the chunks that wait. A chunk takes 0.4 ms, on a slow machine 1 ms. */
    private static final int LATE_TICKS_TO_SAVE_ALL = 200;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/chunk-unload");

    private int savesAtStart;
    private int takenUpAtStart;

    /**
     * Whether the engine unloads chunks here in the way this was written for: not if another mod has replaced
     * {@code ChunkMap.processUnloads}. Then there is no pace, and one line in the log says so.
     *
     * @return whether a tick may have a pace
     */
    public static boolean fitsTheEngine() {
        return Engine.FITS;
    }

    /** Looked at once, when the first level ticks. */
    private static final class Engine {
        private static final boolean FITS = look();

        private static boolean look() {
            String replacedBy;
            try {
                String name = FabricLoader.getInstance().getMappingResolver().mapMethodName("intermediary",
                        "net.minecraft.class_3898", "method_20605", "(Ljava/util/function/BooleanSupplier;)V");
                // Mixin puts this on every method it takes from a mod.
                MixinMerged merged = ChunkMap.class.getDeclaredMethod(name, BooleanSupplier.class)
                        .getAnnotation(MixinMerged.class);
                if (merged == null) {
                    return true;
                }
                replacedBy = merged.mixin() + " has replaced the engine's";
            } catch (ReflectiveOperationException | LinkageError unknown) {
                replacedBy = "the engine's cannot be looked at: " + unknown;
            }
            LOGGER.warn("Voidcraft does not pace the unloading of chunks: {}", replacedBy);
            return false;
        }
    }

    /**
     * Starts a tick.
     *
     * @param saves how many saves are ready to be run. Some may be for chunks that somebody wanted back meanwhile: such
     *     a save does nothing, but the engine counts it like any other
     * @param takenUp how many chunks have been taken up and are not saved yet. More than there are saves, if some are
     *     still being made
     */
    public void startTick(int saves, int takenUp) {
        savesAtStart = saves;
        takenUpAtStart = takenUp;
    }

    /**
     * Whether one more chunk may be taken up this tick.
     *
     * @param takenUp how many chunks have been taken up by now and are not saved yet
     * @return whether there is room for it
     */
    public boolean hasRoom(int takenUp) {
        return waiting(takenUp) < MOST_WAITING;
    }

    /**
     * How many chunks are saved this tick even if it has no time left.
     *
     * @param takenUp how many chunks have been taken up by now and are not saved yet
     * @param held how many more nobody holds, which have not been taken up
     * @return how many
     */
    public int savedWhateverTheTime(int takenUp, int held) {
        int waiting = waiting(takenUp);
        int share = (waiting + held + LATE_TICKS_TO_SAVE_ALL - 1) / LATE_TICKS_TO_SAVE_ALL;
        return Math.min(waiting, share);
    }

    /**
     * What may wait to be saved after this tick: the saves that were ready, and what this tick took up. A chunk from an
     * earlier tick without a save is still being made. It counts for nothing here, or enough of them would keep every
     * finished chunk from being taken up for as long as nobody makes them.
     */
    private int waiting(int takenUp) {
        return savesAtStart + takenUp - takenUpAtStart;
    }
}
