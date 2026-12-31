package dev.voidcraft.adapter.fabric.persist;

/**
 * What runs after every world save (autosave, {@code /save-all}, the stop's own save), on the server thread
 * (chasestage, 2026-12-30): the stores written on threads of their own are flushed then, so a world saved is a world
 * whose Voidcraft files are on disk too.
 */
public final class WorldSaves {

    private static volatile Runnable listener;

    private WorldSaves() {
    }

    /** @param after what runs after each world save; null for nothing */
    public static void listen(Runnable after) {
        listener = after;
    }

    /** Called by the save hook once the world's chunks are saved. */
    public static void saved() {
        Runnable after = listener;
        if (after != null) {
            after.run();
        }
    }
}
