package dev.voidcraft.client.farhull;

import java.util.HashMap;
import java.util.Map;

/**
 * Who draws a hull: the engine's own ship renderer (near) or the far-hull pass (far). One answer per ship each frame,
 * shared by every view of this client (the main view, viewscreens and other secondary views draw the same hulls), so a
 * hull is never drawn by both and, while either can draw her, never by neither.
 *
 * <ul>
 *   <li>{@link Owner#NEAR} once the engine holds her and at least {@link #NEAR_COVERAGE} of her shipyard chunks have
 *       arrived, and has for {@link #NEAR_HOLD_SECONDS}: her blocks are there to draw;</li>
 *   <li>otherwise {@link Owner#FAR} while the far hull is drawable (a fresh update and a level held): she is not yet
 *       loaded, or is loaded with holes;</li>
 *   <li>otherwise {@link Owner#NEAR} if the engine holds her at all (whatever it has is better than nothing);</li>
 *   <li>otherwise {@link Owner#NONE}: nothing is known that could draw her.</li>
 * </ul>
 * When she is {@link Owner#FAR} while the engine holds her, the caller hides the engine's partial copy.
 */
public final class FarHullOwnership {
    /** The share of her chunks the engine must have before it draws her. */
    public static final double NEAR_COVERAGE = 0.9;
    /** How long that share must hold first, so a hull arriving chunk by chunk hands over once. */
    public static final double NEAR_HOLD_SECONDS = 0.3;

    /** Who draws a hull. */
    public enum Owner {
        /** The engine's ship renderer. */
        NEAR,
        /** The far-hull pass. */
        FAR,
        /** Nobody: nothing is known that could draw her. */
        NONE
    }

    private final Map<Long, Double> coveredSince = new HashMap<>();
    private final Map<Long, Owner> last = new HashMap<>();

    /**
     * @param id her engine id
     * @param nearLoaded whether the engine holds her on this client
     * @param nearCoverage the share of her shipyard chunks this client has, 0 to 1
     * @param farDrawable whether the far hull could draw her (fresh motion and a level held)
     * @param now the client's seconds
     * @return who draws her this frame
     */
    public Owner decide(long id, boolean nearLoaded, double nearCoverage, boolean farDrawable, double now) {
        Owner owner;
        if (nearLoaded && nearCoverage >= NEAR_COVERAGE) {
            Double since = coveredSince.putIfAbsent(id, now);
            boolean held = since != null && now - since >= NEAR_HOLD_SECONDS;
            owner = held || !farDrawable ? Owner.NEAR : Owner.FAR;
        } else {
            coveredSince.remove(id);
            owner = farDrawable ? Owner.FAR : nearLoaded ? Owner.NEAR : Owner.NONE;
        }
        last.put(id, owner);
        return owner;
    }

    /** @return what was decided for her last, or {@link Owner#NONE} */
    public Owner last(long id) {
        return last.getOrDefault(id, Owner.NONE);
    }

    /** Forgets a hull: she was deleted or left. */
    public void forget(long id) {
        coveredSince.remove(id);
        last.remove(id);
    }

    /** Forgets everything: a dimension change or a disconnect. */
    public void clear() {
        coveredSince.clear();
        last.clear();
    }
}
