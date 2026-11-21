package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Which presented bodies need not be drawn this frame, and why (Issue #40's culling).
 *
 * <p>Two reasons, both conservative, so a culled body is never one a player could have seen:
 * <ul>
 *   <li>{@link Reason#OFF_SCREEN}: the whole of its drawing, atmosphere and ring included, lies outside the camera's
 *       {@link ViewCone};</li>
 *   <li>{@link Reason#OCCLUDED}: a nearer opaque body's disc covers the whole of its drawing. This is a moon behind
 *       its planet, a planet behind a nearer one, the far side of an eclipse.</li>
 * </ul>
 *
 * <p>"Nearer" is the depth rank the server sends: a rank is an order, not a distance, so this adds nothing to what
 * the sky discloses (ADR-0126 D2). A body's solid is the disc of its <i>inscribed</i> radius, the size the server
 * reports; a cube's silhouette is never smaller than that, so occlusion by it is never claimed falsely.
 *
 * <p>Pure: no Minecraft type, and the same answer for the same input.
 */
public final class BodyCulling {

    /** Why a body is, or is not, drawn. */
    public enum Reason {
        /** Drawn. */
        VISIBLE,
        /** Outside the camera's view. */
        OFF_SCREEN,
        /** Wholly behind a nearer body. */
        OCCLUDED
    }

    /**
     * One body as culling sees it.
     *
     * @param key the body
     * @param direction its drawn direction, a unit vector
     * @param reachRadians how far its drawing reaches from its centre: atmosphere, ring and glare included
     * @param solidRadians the radius of the opaque disc it presents: the inscribed radius, zero for a star
     * @param depthRank the server's order, 0 the farthest
     */
    public record Candidate(CelestialKey key, WorldVector direction, double reachRadians, double solidRadians,
            int depthRank) {

        public Candidate {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(direction, "direction");
        }
    }

    private BodyCulling() {
    }

    /**
     * @param candidates every body that would be drawn, in any order
     * @param cone what the camera sees, or empty when it is not known (nothing is then culled for being off screen)
     * @return the reason for each body, every one present
     */
    public static Map<CelestialKey, Reason> cull(List<Candidate> candidates, Optional<ViewCone> cone) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(cone, "cone");
        Map<CelestialKey, Reason> reasons = new HashMap<>();
        for (Candidate body : candidates) {
            Reason reason = Reason.VISIBLE;
            if (cone.isPresent() && cone.get().excludes(body.direction(), body.reachRadians())) {
                reason = Reason.OFF_SCREEN;
            } else {
                for (Candidate nearer : candidates) {
                    if (nearer != body && nearer.depthRank() > body.depthRank() && covers(nearer, body)) {
                        reason = Reason.OCCLUDED;
                        break;
                    }
                }
            }
            reasons.put(body.key(), reason);
        }
        return reasons;
    }

    /** Whether {@code front}'s opaque disc holds all of {@code back}'s drawing. */
    private static boolean covers(Candidate front, Candidate back) {
        if (!(front.solidRadians() > 0.0)) {
            return false;
        }
        double separation = Math.acos(Math.max(-1.0, Math.min(1.0, front.direction().dot(back.direction()))));
        return separation + back.reachRadians() <= front.solidRadians();
    }
}
