package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;

/**
 * Keeps a distant transport destination loaded (plan section 7, "Keeping a distant destination loaded"): from
 * {@code LOCKED} until the operation completes or is cancelled, {@link TransportOperations} renews a hold over the
 * world around the destination slot every tick, so a ship beyond view distance does not unload and end the transport
 * {@code TARGET_NOT_READY}. The adapter places a bounded, timed chunk ticket (at most
 * {@value #MAX_CHUNKS_PER_HOLD} chunks a hold and {@value #MAX_CHUNKS_PER_SERVER} a server); a ticket that is not
 * renewed lapses by itself, so a crash or a missed release leaves nothing loaded.
 */
@CalledOn(ThreadRole.GAME)
public interface TransportLoadHold {

    /** At most this many chunks are held for one operation: the 3 by 3 around the destination slot. */
    int MAX_CHUNKS_PER_HOLD = 9;
    /** At most this many chunks are held for transports on the whole server. */
    int MAX_CHUNKS_PER_SERVER = 64;
    /** A hold is renewed every tick for this many ticks ahead; one not renewed lapses after it. */
    int RENEW_TICKS = 40;

    /** Holds nothing: the default, and every in-process rig that has no world to load. */
    TransportLoadHold NONE = new TransportLoadHold() {
        @Override
        public boolean holdLoaded(Key key, DimensionKey dimension, WorldPoint anchor, long untilTick) {
            return false;
        }

        @Override
        public void release(Key key) {
        }
    };

    /**
     * One installation's hold.
     *
     * @param ship the installation's ship
     * @param core its core
     */
    record Key(ShipKey ship, ComponentKey core) {
        public Key {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(core, "core");
        }
    }

    /**
     * Holds (or renews the hold on) the chunks around a destination.
     *
     * @param key the installation
     * @param dimension the destination's dimension
     * @param anchor the destination slot, world space
     * @param untilTick the tick the hold lapses at unless renewed
     * @return whether the destination is held; false when the server's bound is spent
     */
    boolean holdLoaded(Key key, DimensionKey dimension, WorldPoint anchor, long untilTick);

    /**
     * Lets an installation's hold go now.
     *
     * @param key the installation
     */
    void release(Key key);
}
