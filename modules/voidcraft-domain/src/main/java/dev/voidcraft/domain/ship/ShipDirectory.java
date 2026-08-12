package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Set;

/**
 * Turns a stable Voidcraft ship identity into a handle for the incarnation that exists right now.
 *
 * <p>This is where a subsystem that persisted a {@link ShipKey} last week gets back something it
 * may call the rest of the Ship API with. Holding a {@link ShipHandle} across a lifecycle
 * transition is not an error — it is how staleness is detected — but using one is, and every other
 * port says so by returning {@code EPOCH_SUPERSEDED}.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipDirectory {

    /**
     * The current incarnation of a ship.
     *
     * @param ship the stable identity
     * @return the handle, or {@code SHIP_UNKNOWN} when nothing has ever been tracked under that
     *     key, or the lifecycle state's own refusal when the ship exists but is not addressable
     */
    ShipResult<ShipHandle> resolve(ShipKey ship);

    /**
     * A ship's lifecycle state.
     *
     * <p>Available for any key Voidcraft has a record of, including states that refuse every other
     * call, because "why can I not talk to this ship?" has to be answerable.
     *
     * @param ship the stable identity
     * @return the state, or {@code SHIP_UNKNOWN}
     */
    ShipResult<ShipLifecycleState> stateOf(ShipKey ship);

    /**
     * Every ship that is currently {@code ACTIVE}.
     *
     * <p>Bounded by the number of active ships rather than by the number the server has ever seen,
     * which is the distinction ADR-0002 drew when it replaced a per-tick walk over every record
     * including tombstones. This is the set a phase iterates; it is not a way to discover ships a
     * player has not encountered, because it is server-side only and never reaches a projection.
     *
     * @return an unmodifiable set, ordered by nothing; a caller that needs determinism sorts it,
     *     which ADR-0002's G7 requires wherever an outcome depends on order
     */
    Set<ShipHandle> activeShips();
}
