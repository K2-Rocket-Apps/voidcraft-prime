package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.Collection;
import java.util.function.LongFunction;

/**
 * The hulls that were just fired away and still stand here (ADR-0171 Amendment 9). Not written yet: nothing is hidden.
 */
public final class ShotAwayHulls {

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

    /** Takes one of the server's events. */
    public boolean shot(Warp.Event event, long now, Collection<Hull> standing) {
        return false;
    }

    /** Whether a hull's blocks are to be left out of the picture. */
    public boolean hides(long ship) {
        return false;
    }

    /** Whether any hull is hidden. */
    public boolean any() {
        return false;
    }

    /** Lets go of what is over. */
    public boolean tick(long now, LongFunction<Hull> where) {
        return false;
    }

    /** Forgets every hull. */
    public void clear() {
    }
}
