package dev.voidcraft.adapter.vs.client.camera;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;

/**
 * Which ships a client crosshair pick may hit, judged by where each ship is drawn (ADR-0064 Amendment 1).
 *
 * <p>Valkyrien Skies 2.4.11's {@code clipIncludeShips} casts the pick into each ship's space through her
 * <i>render</i> transform, but first keeps only the ships whose <i>world</i> box, built from her newest network
 * transform, meets the ray. On a client the two differ by her speed times the interpolation delay. Flying a long hull
 * forward the box still overlaps; flying the Endeavour straight up at 110 m/s it slid metres clear of a ray aimed at
 * her deck from 1.6 m above it, the pick missed, and the click became a use in the air: live, five of ten placements
 * at 110 m/s never reached the server. {@code RaycastRenderBoundsMixin} makes both filters agree with the cast; these
 * are its rules, typed so that no Valkyrien Skies type crosses this class's public surface.
 *
 * <p>A ship with no drawn box (every server ship, and a client ship not yet drawn) is judged as before.
 */
public final class VsPickBounds {

    /** How far, in metres, beyond the pick's own box a client ship is looked for before her drawn box is judged. */
    public static final double SEARCH_MARGIN_METRES = 256.0;

    private VsPickBounds() {
    }

    /**
     * The box a pick judges a ship by.
     *
     * @param drawn her drawn box on a client, or null where there is none
     * @param world her world box, as Valkyrien Skies would use it
     * @return the drawn box when there is one, the world box otherwise
     */
    public static AABBdc boundsFor(AABBdc drawn, AABBdc world) {
        return drawn != null ? drawn : world;
    }

    /**
     * The box to search a client's ships in so that a ship drawn across the pick is found even when her newest world
     * box has moved on.
     *
     * @param pick the pick's own box
     * @return the pick's box grown by {@link #SEARCH_MARGIN_METRES}
     */
    public static AABBdc searchBox(AABBdc pick) {
        double m = SEARCH_MARGIN_METRES;
        return new AABBd(pick.minX() - m, pick.minY() - m, pick.minZ() - m,
                pick.maxX() + m, pick.maxY() + m, pick.maxZ() + m);
    }

    /**
     * The ships a pick tries: every ship Valkyrien Skies found, and every ship near it whose drawn box meets the pick's
     * box, each once and in that order.
     *
     * @param found what Valkyrien Skies' own world-box query found
     * @param nearby the ships within {@link #searchBox}
     * @param drawn each ship's drawn box, or null where there is none
     * @param pick the pick's own box
     * @param <S> the ship type
     * @return the ships to try
     */
    public static <S> List<S> candidates(Iterable<? extends S> found, Iterable<? extends S> nearby,
            Function<? super S, AABBdc> drawn, AABBdc pick) {
        Objects.requireNonNull(drawn, "drawn");
        Objects.requireNonNull(pick, "pick");
        Set<S> ships = new LinkedHashSet<>();
        for (S ship : found) {
            ships.add(ship);
        }
        for (S ship : nearby) {
            AABBdc box = drawn.apply(ship);
            if (box != null && meets(box, pick)) {
                ships.add(ship);
            }
        }
        return new ArrayList<>(ships);
    }

    /**
     * Whether two boxes share any point, faces included.
     *
     * @param a one box
     * @param b the other
     * @return whether they meet
     */
    public static boolean meets(AABBdc a, AABBdc b) {
        return a.minX() <= b.maxX() && a.maxX() >= b.minX()
                && a.minY() <= b.maxY() && a.maxY() >= b.minY()
                && a.minZ() <= b.maxZ() && a.maxZ() >= b.minZ();
    }
}
