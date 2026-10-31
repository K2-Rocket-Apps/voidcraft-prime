package dev.voidcraft.adapter.vs.client.ships;

import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0145: a ship removal the client cannot apply, because it never held that ship, is a no-op.
 *
 * <p>Valkyrien Skies 2.4.11's server tells <i>every</i> player to remove a deleted ship, including players who were
 * never sent it, and its client throws on the first id it does not hold and so abandons the rest of that removal. The
 * ships after that id stay on the client: ghosts the server has forgotten, which the player then collides with ("moved
 * while colliding with unloaded ships") and which come back as duplicate creates. A removal means "this client must not
 * hold this ship"; for a ship it does not hold that is already true, so it is skipped and the rest of the removal is
 * applied. The first skip of a session is logged at INFO with the reason, every one at DEBUG, and all are counted.
 */
public final class VsClientShipRemovals {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/vs-ship-sync");
    private static final AtomicLong SKIPPED = new AtomicLong();

    private VsClientShipRemovals() {
    }

    /**
     * Decides one removal.
     *
     * @param shipId the ship the server asked this client to remove
     * @param held whether this client's ship world holds it
     * @return {@code true} to let Valkyrien Skies remove it, {@code false} to skip it
     */
    public static boolean apply(long shipId, boolean held) {
        if (held) {
            return true;
        }
        long skipped = SKIPPED.incrementAndGet();
        if (skipped == 1) {
            LOGGER.info("Valkyrien Skies asked this client to remove ship {}, which it never held (a deleted ship is "
                    + "announced to every player); skipped, and the rest of the removal applied (ADR-0145)", shipId);
        } else {
            LOGGER.debug("skipped removing ship {}, which this client does not hold ({} skipped)", shipId, skipped);
        }
        return false;
    }

    /** @return how many removals of ships this client did not hold were skipped since it started */
    public static long skipped() {
        return SKIPPED.get();
    }
}
