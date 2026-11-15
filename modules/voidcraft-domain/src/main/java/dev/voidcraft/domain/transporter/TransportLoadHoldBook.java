package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The accounting behind a {@link TransportLoadHold} (plan section 7): which installation holds which chunk centre,
 * until when, within the bounds of {@value TransportLoadHold#MAX_CHUNKS_PER_HOLD} chunks a hold and
 * {@value TransportLoadHold#MAX_CHUNKS_PER_SERVER} a server. The adapter places and lifts the tickets this decides;
 * a hold not renewed lapses here as its ticket lapses in the world.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportLoadHoldBook {

    /** The most holds at once: the server's chunk bound over each hold's own. */
    public static final int MAX_HOLDS = TransportLoadHold.MAX_CHUNKS_PER_SERVER / TransportLoadHold.MAX_CHUNKS_PER_HOLD;

    /**
     * The chunk a hold is centred on; its ticket loads the 3 by 3 around it.
     *
     * @param dimension the dimension
     * @param chunkX the chunk's x
     * @param chunkZ the chunk's z
     */
    public record Centre(DimensionKey dimension, int chunkX, int chunkZ) {
        public Centre {
            Objects.requireNonNull(dimension, "dimension");
        }

        /**
         * @param dimension the dimension
         * @param point a world point
         * @return the chunk it is in
         */
        public static Centre of(DimensionKey dimension, WorldPoint point) {
            return new Centre(dimension, Math.floorDiv((int) Math.floor(point.x()), 16),
                    Math.floorDiv((int) Math.floor(point.z()), 16));
        }
    }

    /**
     * What to do in the world for one renewal.
     *
     * @param held whether the destination is held
     * @param place the centre to place (or renew) a ticket on, when held
     * @param lift a centre whose ticket to lift: the hold moved off it
     */
    public record Decision(boolean held, Optional<Centre> place, Optional<Centre> lift) {
    }

    private record Held(Centre centre, long until) {
    }

    private final Map<TransportLoadHold.Key, Held> holds = new HashMap<>();

    /**
     * Holds or renews an installation's destination.
     *
     * @param key the installation
     * @param dimension the destination's dimension
     * @param anchor the destination slot
     * @param untilTick when it lapses unless renewed
     * @return what to place and lift
     */
    public Decision hold(TransportLoadHold.Key key, DimensionKey dimension, WorldPoint anchor, long untilTick) {
        Objects.requireNonNull(key, "key");
        Centre centre = Centre.of(dimension, anchor);
        Held old = holds.get(key);
        if (old == null && holds.size() >= MAX_HOLDS) {
            return new Decision(false, Optional.empty(), Optional.empty());
        }
        holds.put(key, new Held(centre, untilTick));
        Optional<Centre> lift = old != null && !old.centre().equals(centre) && !centreHeld(old.centre())
                ? Optional.of(old.centre()) : Optional.empty();
        return new Decision(true, Optional.of(centre), lift);
    }

    /**
     * Lets an installation's hold go.
     *
     * @param key the installation
     * @return the centre whose ticket to lift, empty when it held none or another hold still needs it
     */
    public Optional<Centre> release(TransportLoadHold.Key key) {
        Held old = holds.remove(key);
        return old == null || centreHeld(old.centre()) ? Optional.empty() : Optional.of(old.centre());
    }

    /**
     * Takes out every hold not renewed in time.
     *
     * @param tick the tick now
     * @return the centres whose tickets to lift
     */
    public List<Centre> lapse(long tick) {
        List<Centre> lapsed = new ArrayList<>();
        for (Iterator<Held> each = holds.values().iterator(); each.hasNext();) {
            Held held = each.next();
            if (tick > held.until()) {
                each.remove();
                lapsed.add(held.centre());
            }
        }
        lapsed.removeIf(this::centreHeld);
        return lapsed;
    }

    /** @return how many chunks the holds load, at most {@value TransportLoadHold#MAX_CHUNKS_PER_SERVER} */
    public int chunksHeld() {
        return holds.size() * TransportLoadHold.MAX_CHUNKS_PER_HOLD;
    }

    /** @return how many installations hold a destination */
    public int holds() {
        return holds.size();
    }

    private boolean centreHeld(Centre centre) {
        return holds.values().stream().anyMatch(held -> held.centre().equals(centre));
    }
}
