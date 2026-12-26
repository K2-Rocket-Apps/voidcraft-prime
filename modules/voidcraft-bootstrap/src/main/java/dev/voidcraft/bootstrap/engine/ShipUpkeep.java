package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * What the composition root does to keep the ships in step with the server: the calls it makes every tick, in tick
 * order, and what it installs once at start. No other class needs this. Server thread only.
 */
public interface ShipUpkeep {

    /**
     * Starts a tick, before anything else asks about a ship in it.
     *
     * @param serverTick the Voidcraft tick
     */
    void beginTick(long serverTick);

    /** Phase P0: brings Voidcraft's records in line with the ships the engine has loaded now. */
    void reconcileLifecycle();

    /**
     * Sets which dimensions' contacts are recorded.
     *
     * @param dimensions those dimensions
     */
    void watchCollisions(Set<CollisionDimension> dimensions);

    /**
     * Installs the rule that lets a ship become active: her indexes are built. Before the first
     * {@link #reconcileLifecycle}.
     *
     * @param gate whether a ship's indexes are published
     */
    void setIndexPublicationGate(Predicate<ShipHandle> gate);

    /**
     * Installs the same rule for a ship that was moved, which needs evidence that they were rebuilt since.
     *
     * @param gate whether her new incarnation's indexes are ready
     */
    void setTransferIndexPublicationGate(Predicate<ShipHandle> gate);

    /**
     * Installs who hears that one block of a ship was replaced by another.
     *
     * @param listener receives the ship and the cell
     */
    void onBlockReplacement(BiConsumer<ShipKey, BlockCell> listener);

    /**
     * Retires a ship Voidcraft has just deleted now, rather than after the window an unloaded ship is waited for
     * (Issue #315).
     *
     * @param engineId the engine id that was deleted
     * @return whether the ship was tracked and the engine no longer has it
     */
    boolean retireDeleted(long engineId);
}
