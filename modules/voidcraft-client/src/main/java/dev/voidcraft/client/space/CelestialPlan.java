package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * What to do with each presented body this frame, before any of it is drawn (Issue #40): where it is drawn, how
 * many pixels across it is, which {@link BodyDetail} it gets, how far its drawing reaches, and whether
 * {@link BodyCulling} spares it.
 *
 * <p>Pure, and bounded: one pass over the presented bodies (at most {@code BodyPresentation#MAX_PER_SKY} a sky) and a
 * quadratic occlusion test over them. The renderer then emits exactly what this says, and records it in
 * {@link SkyDiagnostics}, so the picture and the diagnostics are one decision, not two.
 */
public final class CelestialPlan {

    /** How far past a cube's inscribed radius its corners reach on screen, with room for the turn. */
    public static final double CORNER = 1.8;

    /** A drawing that reaches wider than this many radians is drawn on a box round the camera, not a square. */
    public static final double BOX_ABOVE = 1.0;

    /** One body's decision.
     *
     * @param body the body
     * @param pose where it is drawn this frame, glided
     * @param diameterPixels how many pixels across its disc is
     * @param detail the tier it is drawn at
     * @param reachRadians how far its drawing reaches from its centre
     * @param culling whether it is drawn at all
     */
    public record Decision(SkyDraw.Celestial body, SkySmoother.Pose pose, double diameterPixels, BodyDetail detail,
            double reachRadians, BodyCulling.Reason culling) {

        /** @return whether the body is to be drawn */
        public boolean drawn() {
            return culling == BodyCulling.Reason.VISIBLE;
        }
    }

    private CelestialPlan() {
    }

    /**
     * @param bodies the frame's presented bodies in draw order
     * @param posing where each is drawn this frame (the glide)
     * @param settings this frame's settings
     * @param cone what the camera sees, if known
     * @param cap the best detail any body may have
     * @param tiers each body's tier last frame; updated, and bodies not in this frame are dropped
     * @return a decision for each body, in the same order
     */
    public static List<Decision> plan(List<SkyDraw.Celestial> bodies,
            Function<SkyDraw.Celestial, SkySmoother.Pose> posing, SkySettings settings, Optional<ViewCone> cone,
            BodyDetail cap, Map<CelestialKey, BodyDetail> tiers) {
        Objects.requireNonNull(bodies, "bodies");
        Objects.requireNonNull(posing, "posing");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(cone, "cone");
        Objects.requireNonNull(cap, "cap");
        Objects.requireNonNull(tiers, "tiers");
        List<SkySmoother.Pose> poses = new ArrayList<>(bodies.size());
        List<BodyDetail> details = new ArrayList<>(bodies.size());
        List<Double> reaches = new ArrayList<>(bodies.size());
        List<Double> diameters = new ArrayList<>(bodies.size());
        List<BodyCulling.Candidate> candidates = new ArrayList<>(bodies.size());
        Set<CelestialKey> present = new HashSet<>();
        for (SkyDraw.Celestial body : bodies) {
            SkySmoother.Pose pose = posing.apply(body);
            double diameter = 2.0 * pose.angularRadius() / settings.pixelAngleRadians();
            // A star is always drawn whole: its glare is what makes a far one read as bright, and it costs little.
            BodyDetail detail = body.star() ? BodyDetail.FULL
                    : BodyDetail.choose(diameter, tiers.get(body.key()), cap);
            tiers.put(body.key(), detail);
            present.add(body.key());
            double reach = reachRadians(body, pose.angularRadius(), settings.pixelAngleRadians());
            poses.add(pose);
            details.add(detail);
            reaches.add(reach);
            diameters.add(diameter);
            candidates.add(new BodyCulling.Candidate(body.key(), pose.direction(),
                    cullReachRadians(body, pose.angularRadius(), reach), body.star() ? 0.0 : pose.angularRadius(),
                    body.presentation().depthRank()));
        }
        tiers.keySet().retainAll(present);
        Map<CelestialKey, BodyCulling.Reason> culled = BodyCulling.cull(candidates, cone);
        List<Decision> decisions = new ArrayList<>(bodies.size());
        for (int i = 0; i < bodies.size(); i++) {
            SkyDraw.Celestial body = bodies.get(i);
            decisions.add(new Decision(body, poses.get(i), diameters.get(i), details.get(i), reaches.get(i),
                    culled.get(body.key())));
        }
        return decisions;
    }

    /**
     * How far a body's drawing may be on screen from its centre, for culling: never less than where a pixel of it can
     * be, so a culled body is never one a player could have seen.
     *
     * <p>Two cases are not the {@link #reachRadians} of the cone it is measured in:
     * <ul>
     *   <li>a drawing that reaches past {@link #BOX_ABOVE}, or a cube whose corners (and air) could contain the
     *       camera, is drawn on a box round the camera and fills pixels in every direction, the overcast of being
     *       inside it included, so it is never off screen and never hidden: {@code π};</li>
     *   <li>otherwise it is a square on the sky shell that holds the drawing's reach, and its corner is farther
     *       out than that reach: {@code atan(√2 tan reach)}.</li>
     * </ul>
     *
     * @param body the body
     * @param angularRadius its drawn apparent radius (inscribed)
     * @param reach its {@link #reachRadians}
     * @return the reach to cull by
     */
    public static double cullReachRadians(SkyDraw.Celestial body, double angularRadius, double reach) {
        double half = Math.tan(Math.min(angularRadius, 1.5));
        double air = body.star() ? 0.0 : body.presentation().atmosphereFraction();
        if (reach > BOX_ABOVE || Math.sqrt(3.0) * half * (1.0 + air) >= 1.0) {
            return Math.PI;
        }
        return Math.atan(Math.sqrt(2.0) * Math.tan(reach));
    }

    /**
     * How far a body's drawing reaches from its centre, in radians: the cube's corners, its atmosphere and its
     * ring, or for a star its corona and glare.
     *
     * @param body the body
     * @param angularRadius its drawn apparent radius (inscribed)
     * @param pixelAngleRadians the angle one pixel subtends
     * @return the reach
     */
    public static double reachRadians(SkyDraw.Celestial body, double angularRadius, double pixelAngleRadians) {
        BodyPresentation look = body.presentation();
        double half = Math.tan(Math.min(angularRadius, 1.5));
        if (body.star()) {
            return Math.max(Math.atan(half * (1.0 + 3.0 * look.atmosphereFraction()) * CORNER * 2.5),
                    Math.max(pixelAngleRadians * 4.0 * 7.0, Math.atan(half) * 9.0));
        }
        double ring = look.hasRing() ? look.ringOuter() / 50.0 : 0.0;
        double square = Math.atan(half * Math.max(1.0 + look.atmosphereFraction() * 1.3, ring) * CORNER);
        // The square must hold a turning cube, and its air's, at any angle: the sphere that circumscribes them, which
        // a fixed factor stops holding once a body is wider than about 18 degrees (its corner was clipped at some
        // spins). A sphere that reaches the camera is the box case.
        double sphere = Math.sqrt(3.0) * half * (1.0 + look.atmosphereFraction());
        return Math.max(square, sphere >= 1.0 ? Math.PI / 2.0 : Math.asin(sphere));
    }
}
