package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Pure, bounded approach decisions. Each server sample joins the previous and current body-relative point with a
 * segment, so crossing several bands (including a planet moving across a stationary ship) cannot skip a lifecycle.
 * A caller must sample each simulation tick; this is not a continuous orbit integrator. Events request work, never
 * mutate a ship, load a chunk or declare a destination ready.
 */
public final class PlanetApproach {
    public static final double CAPTURE_HEIGHT = 46_400;
    public static final double LOW_ORBIT_HEIGHT = 23_200;
    public static final double SURFACE_HEIGHT = 512;
    public static final double HYSTERESIS = 128;
    /** Earth's drawn half-extent; the fixed heights above are Earth's and scale with a body's R (ADR-0176 D5). */
    public static final double EARTH_RADIUS = 145_000;
    public static final double FACE_HYSTERESIS = 1;

    private PlanetApproach() { }

    public enum Kind { CAPTURE, RELEASE, REGION, CANCEL_PREPARATION }

    public record Sample(PlanetBinding binding, BodyFrame body, DimensionKey dimension, WorldPoint position,
            boolean admitted) {
        public Sample {
            Objects.requireNonNull(binding, "binding");
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(position, "position");
            if (!binding.body().equals(body.body()) || binding.surface().equals(body.dimension())) {
                throw new IllegalArgumentException("approach body frame does not belong to this binding");
            }
        }
    }

    public record State(Optional<Sample> previous, PlanetRegion region, Optional<CubeFace> heldFace,
            Optional<PlanetAddress> address) {
        public State {
            Objects.requireNonNull(previous, "previous");
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(heldFace, "heldFace");
            Objects.requireNonNull(address, "address");
            if ((region != PlanetRegion.SPACE) != heldFace.isPresent()
                    || (region != PlanetRegion.SPACE) != address.isPresent()
                    || previous.isEmpty() && region != PlanetRegion.SPACE) {
                throw new IllegalArgumentException("inconsistent approach state");
            }
        }

        public static State idle() {
            return new State(Optional.empty(), PlanetRegion.SPACE, Optional.empty(), Optional.empty());
        }

        public boolean assisted() { return region != PlanetRegion.SPACE; }
    }

    /** fraction locates a crossing on the sampled segment; cancellation names the old preparation face. */
    public record Event(Kind kind, PlanetRegion region, Optional<CubeFace> face, double fraction) { }

    public record Step(State state, List<Event> events) {
        public Step {
            Objects.requireNonNull(state, "state");
            events = List.copyOf(events);
        }
    }

    public static Step advance(State previous, Sample sample, long tick) {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(sample, "sample");
        if (sample.body().tick() != tick) {
            throw new IllegalArgumentException("approach requires the body's current tick");
        }
        Sample old = previous.previous().orElse(null);
        if (old != null && tick <= old.body().tick()) {
            if (tick == old.body().tick() && old.equals(sample)) {
                return new Step(previous, List.of());
            }
            throw new IllegalArgumentException("stale or conflicting approach sample");
        }
        if (previous.assisted() && !old.binding().equals(sample.binding())) {
            throw new IllegalArgumentException("an active approach cannot change its frozen binding");
        }
        List<Event> events = new ArrayList<>();
        if (!sample.admitted() || !sample.dimension().equals(sample.body().dimension())) {
            if (previous.assisted()) {
                events.add(new Event(Kind.CANCEL_PREPARATION, previous.region(), previous.heldFace(), 1));
                events.add(new Event(Kind.RELEASE, PlanetRegion.SPACE, previous.heldFace(), 1));
            }
            return new Step(new State(Optional.of(sample), PlanetRegion.SPACE, Optional.empty(), Optional.empty()),
                    events);
        }
        Bands bands = bands(sample.binding());
        WorldVector end = PlanetTransforms.bodyPoint(sample.binding(), sample.body(), sample.position());
        PlanetAddress canonical = PlanetTransforms.addressOf(sample.binding(), end);
        WorldVector start = end;
        if (old != null && old.admitted() && old.binding().equals(sample.binding())
                && old.dimension().equals(sample.dimension())) {
            start = PlanetTransforms.bodyPoint(old.binding(), old.body(), old.position());
        }
        List<Double> cuts = cuts(start, end, sample.binding().radiusMetres(), bands);
        int region = bands.regions().indexOf(previous.region());
        if (region < 0) {
            throw new IllegalArgumentException("previous region does not exist in this approach's bands");
        }
        for (int i = 0; i < cuts.size(); i++) {
            double fraction = cuts.get(i);
            region = classify(region, height(at(start, end, fraction), sample.binding()), fraction, bands, events);
            if (i + 1 < cuts.size()) {
                // Sampling each open interval also handles a crossing whose computed endpoint rounded outside.
                double midpoint = fraction + (cuts.get(i + 1) - fraction) / 2;
                region = classify(region, height(at(start, end, midpoint), sample.binding()), fraction, bands, events);
            }
        }
        PlanetRegion finalRegion = bands.regions().get(region);
        Optional<CubeFace> held = Optional.empty();
        Optional<PlanetAddress> address = Optional.empty();
        if (region > 0) {
            CubeFace selected = canonical.face();
            if (previous.heldFace().isPresent()) {
                CubeFace prior = previous.heldFace().orElseThrow();
                if (end.dot(selected.normal()) - end.dot(prior.normal()) < FACE_HYSTERESIS) {
                    selected = prior;
                } else if (prior != selected) {
                    events.add(new Event(Kind.CANCEL_PREPARATION, finalRegion, Optional.of(prior), 1));
                }
            }
            held = Optional.of(selected);
            address = Optional.of(canonical);
        } else if (previous.heldFace().isPresent()) {
            events.add(new Event(Kind.CANCEL_PREPARATION, finalRegion, previous.heldFace(), 1));
        }
        return new Step(new State(Optional.of(sample), finalRegion, held, address), events);
    }

    private static int classify(int region, double height, double fraction, Bands bands, List<Event> events) {
        // The region ordering runs inward. Thresholds are descending, so these loops each visit at most four bands.
        while (region < bands.thresholds().length && height <= bands.thresholds()[region]) {
            if (region == 0) {
                events.add(new Event(Kind.CAPTURE, PlanetRegion.UPPER_ORBIT, Optional.empty(), fraction));
            }
            region++;
            events.add(new Event(Kind.REGION, bands.regions().get(region), Optional.empty(), fraction));
        }
        while (region > 0 && height >= bands.thresholds()[region - 1] + HYSTERESIS) {
            region--;
            events.add(new Event(Kind.REGION, bands.regions().get(region), Optional.empty(), fraction));
            if (region == 0) {
                events.add(new Event(Kind.RELEASE, PlanetRegion.SPACE, Optional.empty(), fraction));
            }
        }
        return region;
    }

    private static List<Double> cuts(WorldVector start, WorldVector end, double radius, Bands bands) {
        TreeSet<Double> cuts = new TreeSet<>();
        cuts.add(0.0);
        cuts.add(1.0);
        double[] a = {start.x(), start.y(), start.z()};
        double[] b = {end.x(), end.y(), end.z()};
        for (double boundary : bands.thresholds()) {
            for (double hysteresis : new double[] {0, HYSTERESIS}) {
                double extent = radius + boundary + hysteresis;
                for (int axis = 0; axis < 3; axis++) {
                    if (a[axis] == b[axis]) {
                        continue;
                    }
                    for (int sign : new int[] {-1, 1}) {
                        double t = (sign * extent - a[axis]) / (b[axis] - a[axis]);
                        if (t > 0 && t < 1) {
                            cuts.add(t);
                        }
                    }
                }
            }
        }
        return List.copyOf(cuts); // At most 50 cuts: four bands, two thresholds, six cube planes, two endpoints.
    }

    private static WorldVector at(WorldVector start, WorldVector end, double fraction) {
        if (fraction == 0) { return start; }
        if (fraction == 1) { return end; }
        return start.plus(end.minus(start).scaled(fraction));
    }

    private static double height(WorldVector point, PlanetBinding binding) {
        return Math.max(Math.abs(point.x()), Math.max(Math.abs(point.y()), Math.abs(point.z())))
                - binding.radiusMetres();
    }

    /**
     * The same bands and hysteresis as {@link #advance}, for a hull already moved into the surface world: its height
     * is its chart height ({@code y - PlanetBinding.SURFACE_DATUM_Y}). {@link PlanetRegion#SPACE} means the hull has
     * climbed past the release height and belongs back in space. Pure; no event is implied by the result.
     *
     * @param binding the frozen binding
     * @param previous the region the hull was last classified in, never SPACE while it is on the surface side
     * @param height the hull's chart height in metres
     * @return the region now
     */
    public static PlanetRegion surfaceRegion(PlanetBinding binding, PlanetRegion previous, double height) {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(previous, "previous");
        if (!Double.isFinite(height)) {
            throw new IllegalArgumentException("surface height must be finite");
        }
        Bands bands = bands(binding);
        int region = bands.regions().indexOf(previous);
        if (region <= 0) {
            throw new IllegalArgumentException("a surface-side hull is never classified from space");
        }
        while (region < bands.thresholds().length && height <= bands.thresholds()[region]) {
            region++;
        }
        while (region > 0 && height >= bands.thresholds()[region - 1] + HYSTERESIS) {
            region--;
        }
        return bands.regions().get(region);
    }

    private record Bands(List<PlanetRegion> regions, double[] thresholds) { }

    /** A body-relative point's height above the nominal cube face (Chebyshev), in the binding's surface metres. */
    public static double faceHeight(PlanetBinding binding, WorldVector bodyPoint) {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(bodyPoint, "bodyPoint");
        return height(bodyPoint, binding);
    }

    /** @return the capture height above this binding's faces: Earth's 46,400 m, scaled by R (ADR-0176 D5) */
    public static double captureHeight(PlanetBinding binding) {
        return CAPTURE_HEIGHT * binding.radiusMetres() / EARTH_RADIUS;
    }

    /** @return the low-orbit boundary: Earth's 23,200 m, scaled by R */
    public static double lowOrbitHeight(PlanetBinding binding) {
        return LOW_ORBIT_HEIGHT * binding.radiusMetres() / EARTH_RADIUS;
    }

    /**
     * @return the surface band's top: Earth's 512 m, or the body's highest terrain plus the hysteresis if that is
     *     higher, so a hull parked on Olympus Mons is still on the surface (ADR-0176 D5)
     */
    public static double surfaceHeight(PlanetBinding binding) {
        double terrain = dev.voidcraft.model.planet.PlanetProfiles.byBody(binding.body())
                .map(p -> p.reliefCeilingBlocks() + HYSTERESIS).orElse(0.0);
        return Math.max(SURFACE_HEIGHT, terrain);
    }

    private static Bands bands(PlanetBinding binding) {
        double capture = captureHeight(binding);
        double low = lowOrbitHeight(binding);
        double surface = surfaceHeight(binding);
        if (!(surface < low)) {
            throw new IllegalArgumentException("this body's terrain reaches its low-orbit band");
        }
        if (binding.atmosphereMetres() == 0) {
            return new Bands(List.of(PlanetRegion.SPACE, PlanetRegion.UPPER_ORBIT, PlanetRegion.LOW_ORBIT,
                    PlanetRegion.SURFACE), new double[] {capture, low, surface});
        }
        if (binding.atmosphereMetres() <= surface || binding.atmosphereMetres() >= low) {
            throw new IllegalArgumentException("atmosphere does not fit the prototype's ordered flight bands");
        }
        return new Bands(List.of(PlanetRegion.SPACE, PlanetRegion.UPPER_ORBIT, PlanetRegion.LOW_ORBIT,
                PlanetRegion.ATMOSPHERE, PlanetRegion.SURFACE),
                new double[] {capture, low, binding.atmosphereMetres(), surface});
    }
}
