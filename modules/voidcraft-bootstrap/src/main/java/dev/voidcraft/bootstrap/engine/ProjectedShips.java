package dev.voidcraft.bootstrap.engine;

/** The Ship API plus the one way to repaint a ship's block without that counting as an edit of her structure. */
public interface ProjectedShips extends ShipApi {

    /**
     * Runs a block-state change that only shows what the simulation already decided, such as a door standing open or a
     * lamp lit. The component's own event has already told every system that needs to know, so the change must not come
     * back as an authored edit and send her topology round again.
     *
     * @param mutation the game-thread block-state change
     */
    void runProjectedStateMutation(Runnable mutation);
}
