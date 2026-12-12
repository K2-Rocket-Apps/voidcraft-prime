package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.planet.PlanetTransition.Target;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #41, ADR-0170 D2: orbital insertion from a body's rendezvous range. A body moves through
 * {@code voidcraft:space} faster than a hull holds station (Earth about 0.78 km/s), so a production approach does not
 * ask a pilot to match it: a hull inside the rendezvous range asks to enter orbit and is inserted into upper orbit
 * above the chart point beneath her (or an explicit target), with ADR-0163 D4's assistance policy unchanged: her own
 * velocity rotated into the chart, none of the body's orbital or spin carry, her attitude to the local vertical kept.
 * Pure; it loads nothing and moves nothing.
 */
public final class PlanetInsertion {
    /** The chart height a hull is inserted at: inside upper orbit, 2.4 km under the capture line. */
    public static final double INSERTION_HEIGHT = 44_000;
    /** The least rendezvous range, for a small body. */
    public static final double MIN_RENDEZVOUS_HEIGHT = 100_000;

    private PlanetInsertion() { }

    /** @return where a captured hull is put: Earth's 44,000 m, scaled by R like the bands (ADR-0176 D5) */
    public static double insertionHeight(PlanetBinding binding) {
        Objects.requireNonNull(binding, "binding");
        return INSERTION_HEIGHT * binding.radiusMetres() / PlanetApproach.EARTH_RADIUS;
    }

    /**
     * How far above a body's face (Chebyshev height, in the binding's surface metres) a hull may ask to be inserted:
     * at least 100 km, else 2R, measured in space. A body drawn smaller in space than on its surface (ADR-0176 D5a,
     * Luna) keeps the same reach in space, so the range in surface metres is that divided by its space scale;
     * otherwise a 1 km Moon moving at orbital speed leaves a parked ship's range within seconds.
     */
    public static double rendezvousHeight(PlanetBinding binding) {
        Objects.requireNonNull(binding, "binding");
        double scale = PlanetTransforms.spaceScale(binding);
        return Math.max(MIN_RENDEZVOUS_HEIGHT, 2 * binding.radiusMetres() * scale) / scale;
    }

    /** A body-relative point's height above the nominal cube face. */
    public static double heightOf(PlanetBinding binding, WorldVector bodyPoint) {
        return Math.max(Math.abs(bodyPoint.x()), Math.max(Math.abs(bodyPoint.y()), Math.abs(bodyPoint.z())))
                - binding.radiusMetres();
    }

    /** True when the target lies on the binding's closed chart. */
    public static boolean onChart(PlanetBinding binding, Target target) {
        return Math.abs(target.u()) <= binding.radiusMetres() && Math.abs(target.v()) <= binding.radiusMetres();
    }

    /**
     * The insertion pose: the capture projection of the pilot's motion at this body tick, then placed at
     * {@link #INSERTION_HEIGHT} (or lower, when she is already deeper) above the point beneath her or the target.
     *
     * @throws IllegalArgumentException when the hull is outside the rendezvous range or the target is off the chart
     */
    public static SurfaceMotion insert(PlanetBinding binding, BodyFrame body, Motion pilot, Optional<Target> target) {
        return place(binding, body, pilot, target, true);
    }

    /**
     * The same placement without the range and chart checks, for the native move's own tick: the request was judged
     * when it was surveyed, and the body has moved since (a hull near the edge of the range can be past it by the
     * move). A durable intent is never refused for that.
     */
    public static SurfaceMotion insertAtMove(PlanetBinding binding, BodyFrame body, Motion pilot,
            Optional<Target> target) {
        return place(binding, body, pilot, target, false);
    }

    private static SurfaceMotion place(PlanetBinding binding, BodyFrame body, Motion pilot, Optional<Target> target,
            boolean checked) {
        Objects.requireNonNull(target, "target");
        SurfaceMotion captured = PlanetTransforms.captureAssisted(binding, body, pilot, false);
        if (checked && captured.height() > rendezvousHeight(binding)) {
            throw new IllegalArgumentException("hull is outside the rendezvous range");
        }
        PlanetAddress address = captured.address();
        if (target.isPresent()) {
            Target chart = target.orElseThrow();
            if (checked && !onChart(binding, chart)) {
                throw new IllegalArgumentException("target is outside the chart");
            }
            address = new PlanetAddress(binding.body(), binding.revision(), chart.face(), chart.u(), chart.v());
        }
        double height = Math.min(captured.height(), insertionHeight(binding));
        if (height <= PlanetApproach.lowOrbitHeight(binding) + PlanetApproach.HYSTERESIS) {
            // A hull already deep in the body's bands is still inserted into upper orbit: the surface leg is flown.
            height = insertionHeight(binding);
        }
        return new SurfaceMotion(address, height, captured.modelAnchor(), captured.rotation(),
                captured.linearVelocity(), captured.angularVelocity(), VelocityPolicy.ASSISTED_PILOT);
    }
}
