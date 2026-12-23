package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.LongFunction;

/**
 * The hulls that were just fired away and still stand here (ADR-0171 Amendment 9). The server moves a ship and says so
 * in one tick, but the engine takes her hull off a client later, seconds later for a large one, and until then she
 * would be seen whole in the middle of her own shot. The event names no ship, so she is known by her box: of the hulls
 * near the shot that are as large as the one that went, the nearest.
 *
 * <p>She is hidden while she stands there, and never for longer than the picture of her going.
 */
public final class ShotAwayHulls {

    /** How far a hull's half box may be from what the server said, in blocks: a rounding, or a block just lost. */
    private static final double SAME = 1.5;

    /**
     * A hull this client has, by its box.
     *
     * @param ship its engine id
     * @param x the middle of its box in the world
     * @param y the same
     * @param z the same
     * @param halfX half its box across, in blocks
     * @param halfY half its box up
     * @param halfZ half its box along
     */
    public record Hull(long ship, double x, double y, double z, double halfX, double halfY, double halfZ) { }

    private record Shot(double x, double y, double z, double reach, long at) {

        double away(Hull hull) {
            return Math.sqrt((hull.x() - x) * (hull.x() - x) + (hull.y() - y) * (hull.y() - y)
                    + (hull.z() - z) * (hull.z() - z));
        }
    }

    private final Map<Long, Shot> hidden = new HashMap<>();

    /**
     * Takes one of the server's events: a departure hides the hull that made it.
     *
     * @param event the event
     * @param now the clock, nanoseconds
     * @param standing the hulls this client has near there, at the least
     * @return whether a hull was found and is hidden from now on
     */
    public boolean shot(Warp.Event event, long now, Collection<Hull> standing) {
        if (event.kind() != Warp.EventKind.DEPART) {
            return false;
        }
        Warp.Sighting went = event.ship();
        Shot shot = new Shot(went.x(), went.y(), went.z(), went.radius(), now);
        Hull hers = null;
        for (Hull hull : standing) {
            if (Math.abs(hull.halfX() - went.halfBeam()) <= SAME && Math.abs(hull.halfY() - went.halfHeight()) <= SAME
                    && Math.abs(hull.halfZ() - went.halfLength()) <= SAME && shot.away(hull) <= shot.reach()
                    && (hers == null || shot.away(hull) < shot.away(hers))) {
                hers = hull;
            }
        }
        if (hers == null) {
            return false;
        }
        hidden.put(hers.ship(), shot);
        return true;
    }

    /**
     * @param ship a ship's engine id
     * @return whether her blocks, and all there is on her, are left out of the picture
     */
    public boolean hides(long ship) {
        return hidden.containsKey(ship);
    }

    /** @return whether any hull is hidden */
    public boolean any() {
        return !hidden.isEmpty();
    }

    /**
     * Lets go of the hulls the engine has taken, of those that are somewhere else now, and of those whose picture is
     * over.
     *
     * @param now the clock
     * @param where a hull this client has, by its engine id; null when it has it no more
     * @return whether one of them is to be seen again
     */
    public boolean tick(long now, LongFunction<Hull> where) {
        boolean back = false;
        for (Iterator<Map.Entry<Long, Shot>> each = hidden.entrySet().iterator(); each.hasNext();) {
            Map.Entry<Long, Shot> entry = each.next();
            Hull hull = where.apply(entry.getKey());
            Shot shot = entry.getValue();
            if (hull == null || shot.away(hull) > shot.reach()
                    || now - shot.at() >= WarpOutsideConductor.DEPART_NANOS) {
                each.remove();
                back |= hull != null;
            }
        }
        return back;
    }

    /** Forgets every hull: a disconnect. */
    public void clear() {
        hidden.clear();
    }
}
