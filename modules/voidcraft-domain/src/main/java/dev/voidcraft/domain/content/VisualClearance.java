package dev.voidcraft.domain.content;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Whether a body's drawn extent can ever reach something it must not (ADR-0126 D1).
 *
 * <p>A visual radius is larger than the true one, often by thousands of times, so content that
 * was clear of a planet can be inside it once the planet is drawn at its visual size. A sky that
 * shows one planet through another, or a station sitting inside Earth, is exactly the
 * inconsistency the visual radius must never cause, so a look is admitted only when its body's
 * extent, atmosphere and ring included, stays clear <b>at every orbital phase</b> of:
 * <ul>
 *   <li>every other body of its system, each at its own admitted extent;
 *   <li>its parent (a moon must orbit outside its planet) and every further ancestor, whose sweep it must not
 *       touch;
 *   <li>every content region, curated object, and any place the caller names (the match arena).
 * </ul>
 *
 * <p>The test is conservative and needs no time: each body sweeps an annulus of distances from
 * its system's root over its orbit (a moon's around its planet's), and two annuli that touch are
 * refused even when the bodies would never meet in phase. A refused look is dropped, so the body is
 * drawn at its true radius, and the refusal names what it would have reached.
 *
 * <p>Pure and deterministic: bodies are judged in registry order (never the looks map's, whose order a
 * copy may not keep), and a look admitted earlier is the extent a later one is judged against. Bodies of
 * other systems are kept apart conservatively: each stays inside a ball about its own root.
 */
public final class VisualClearance {

    private VisualClearance() {
    }

    /**
     * A place that must stay outside every drawn body.
     *
     * @param name what it is, for the refusal
     * @param centre where it is in the space dimension
     * @param radiusMetres how far it reaches
     */
    public record KeepClear(String name, WorldPoint centre, double radiusMetres) {

        public KeepClear {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(centre, "centre");
            if (!(radiusMetres >= 0.0)) {
                throw new IllegalArgumentException("radius must not be negative");
            }
        }
    }

    /**
     * What was admitted, and what was refused with its reason.
     *
     * @param looks the looks that stay clear
     * @param refusals one per dropped look
     */
    public record Admission(Map<CelestialKey, BodyLook> looks, List<ContentCatalog.Refusal> refusals) {

        public Admission {
            looks = Map.copyOf(looks);
            refusals = List.copyOf(refusals);
        }
    }

    /** A body's sweep: its distances from its system's root, and how far its drawn self reaches. */
    private record Sweep(CelestialBody body, double minimum, double maximum, double orbitRadius,
            Optional<CelestialKey> parent, WorldPoint root, double compression) {
    }

    /**
     * @param looks the looks content declares
     * @param registry the registry those bodies are loaded in
     * @param layout the sector lattice
     * @param regions content regions
     * @param curated hand-placed objects
     * @param extra any other place to keep clear
     * @return what is admitted
     */
    public static Admission admit(Map<CelestialKey, BodyLook> looks, CelestialRegistry registry, SectorLayout layout,
            List<DiscRegion> regions, List<CuratedObject> curated, List<KeepClear> extra) {
        Objects.requireNonNull(looks, "looks");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(layout, "layout");
        Map<CelestialKey, Sweep> sweeps = new LinkedHashMap<>();
        for (CelestialBody body : registry.bodies()) {
            sweep(body, registry, layout, sweeps);
        }
        List<KeepClear> places = new ArrayList<>(extra);
        for (DiscRegion region : regions) {
            places.add(new KeepClear("region " + region.key(),
                    new WorldPoint(region.centreX(), 0.0, region.centreZ()), region.radiusMetres()));
        }
        for (CuratedObject object : curated) {
            places.add(new KeepClear("curated object " + object.key(),
                    new WorldPoint(object.x(), object.y(), object.z()), object.radiusMetres()));
        }

        Map<CelestialKey, Double> extents = new HashMap<>();
        for (Sweep sweep : sweeps.values()) {
            extents.put(sweep.body().key(), plainExtent(sweep));
        }
        Map<CelestialKey, BodyLook> admitted = new LinkedHashMap<>();
        List<ContentCatalog.Refusal> refusals = new ArrayList<>();
        // Judged in registry order, never the map's: a look admitted earlier is what a later one is judged against,
        // so the order decides which of two conflicting looks is kept, and it must be the same on every boot.
        for (CelestialBody body : registry.bodies()) {
            BodyLook look = looks.get(body.key());
            Sweep self = sweeps.get(body.key());
            if (look == null || self == null) {
                continue;
            }
            double extent = (double) look.outerExtentMetres(self.body().radiusMetres()) / self.compression();
            Optional<String> reached = reaches(self, extent, sweeps, extents, places);
            if (reached.isPresent()) {
                refusals.add(new ContentCatalog.Refusal("look", body.key(), SpaceFaultCode.VISUAL_OVERLAP,
                        "its drawn extent of " + Math.round(extent) + " m could reach " + reached.get()
                                + "; it is drawn at its true radius"));
            } else {
                admitted.put(body.key(), look);
                extents.put(body.key(), extent);
            }
        }
        return new Admission(admitted, refusals);
    }

    private static Optional<String> reaches(Sweep self, double extent, Map<CelestialKey, Sweep> sweeps,
            Map<CelestialKey, Double> extents, List<KeepClear> places) {
        for (Sweep other : sweeps.values()) {
            if (other == self) {
                continue;
            }
            double otherExtent = extents.get(other.body().key());
            if (!other.root().equals(self.root())) {
                // Another system: each body stays inside a ball about its own root, and two balls apart are clear.
                double apart = other.root().minus(self.root()).length();
                if (apart <= self.maximum() + extent + other.maximum() + otherExtent) {
                    return Optional.of("the bodies of the system round " + other.body().system()
                            + ", whose sweep it could cross");
                }
                continue;
            }
            boolean otherIsAncestor = isAncestor(other, self, sweeps);
            boolean selfIsAncestor = isAncestor(self, other, sweeps);
            // Both bodies' sweeps about the nearest body they share: a parent and its moon, two moons of one planet,
            // a moon's moon and its grandparent planet, and two planets round their star are all this one test.
            CelestialKey common = commonAncestor(self, other, sweeps);
            double[] mine = about(self, common, sweeps);
            double[] theirs = about(other, common, sweeps);
            if (mine[0] - extent <= theirs[1] + otherExtent && theirs[0] - otherExtent <= mine[1] + extent) {
                if (self.parent().equals(Optional.of(other.body().key()))) {
                    return Optional.of("its parent " + other.body().key() + ", which it orbits");
                }
                if (other.parent().equals(Optional.of(self.body().key()))) {
                    return Optional.of("its moon " + other.body().key());
                }
                return Optional.of(otherIsAncestor || selfIsAncestor
                        ? "its " + (otherIsAncestor ? "ancestor " : "descendant ") + other.body().key()
                        : "the orbit of " + other.body().key());
            }
        }
        for (KeepClear place : places) {
            double distance = place.centre().minus(self.root()).length();
            double near = distance - place.radiusMetres();
            double far = distance + place.radiusMetres();
            if (self.minimum() - extent <= far && near <= self.maximum() + extent) {
                return Optional.of(place.name());
            }
        }
        return Optional.empty();
    }

    private static boolean isAncestor(Sweep candidate, Sweep of, Map<CelestialKey, Sweep> sweeps) {
        Optional<CelestialKey> parent = of.parent();
        int guard = 0;
        while (parent.isPresent() && guard++ < 64) {
            if (parent.get().equals(candidate.body().key())) {
                return true;
            }
            Sweep next = sweeps.get(parent.get());
            parent = next == null ? Optional.empty() : next.parent();
        }
        return false;
    }

    /** A body with no admitted look is still drawn as a turning cube at its true radius, so its corners count too. */
    private static double plainExtent(Sweep sweep) {
        return Math.sqrt(3.0) * sweep.body().radiusMetres() / sweep.compression();
    }

    /** The nearest body both are, or orbit (one of them, when one is the other's ancestor); else the system's root. */
    private static CelestialKey commonAncestor(Sweep a, Sweep b, Map<CelestialKey, Sweep> sweeps) {
        Set<CelestialKey> lineage = new HashSet<>();
        Sweep at = a;
        int guard = 0;
        while (at != null && guard++ < 64) {
            lineage.add(at.body().key());
            at = at.parent().map(sweeps::get).orElse(null);
        }
        at = b;
        guard = 0;
        while (at != null && guard++ < 64) {
            if (lineage.contains(at.body().key())) {
                return at.body().key();
            }
            at = at.parent().map(sweeps::get).orElse(null);
        }
        return a.body().system();
    }

    /**
     * The nearest and farthest a body can be from one of its ancestors (or itself), by the orbits between them: the
     * top orbit plus or minus every orbit below it. A body with no orbit chain to the ancestor is judged by its sweep
     * about the system's root.
     */
    private static double[] about(Sweep body, CelestialKey ancestor, Map<CelestialKey, Sweep> sweeps) {
        if (body.body().key().equals(ancestor)) {
            return new double[] {0.0, 0.0};
        }
        double below = 0.0;
        Sweep at = body;
        int guard = 0;
        while (at != null && guard++ < 64) {
            Optional<CelestialKey> parent = at.parent();
            if (parent.isEmpty()) {
                break;
            }
            if (parent.get().equals(ancestor)) {
                return new double[] {Math.max(0.0, at.orbitRadius() - below), at.orbitRadius() + below};
            }
            below += at.orbitRadius();
            at = sweeps.get(parent.get());
        }
        return new double[] {body.minimum(), body.maximum()};
    }

    private static Optional<Sweep> sweep(CelestialBody body, CelestialRegistry registry, SectorLayout layout,
            Map<CelestialKey, Sweep> sweeps) {
        Sweep known = sweeps.get(body.key());
        if (known != null) {
            return Optional.of(known);
        }
        Optional<SystemDescriptor> system = registry.system(body.system());
        if (system.isEmpty()) {
            return Optional.empty();
        }
        double compression = system.get().metresPerWorldMetre();
        SpaceResult<WorldPoint> rootAt = registry.worldPositionOf(body.system(), 0L, layout);
        if (!rootAt.isAvailable()) {
            return Optional.empty();
        }
        WorldPoint root = rootAt.orElseThrow();
        Sweep made;
        if (body.key().equals(body.system())) {
            made = new Sweep(body, 0.0, 0.0, 0.0, Optional.empty(), root, compression);
        } else if (body.isAnchored()) {
            SpaceResult<WorldPoint> at = registry.worldPositionOf(body.key(), 0L, layout);
            if (!at.isAvailable()) {
                return Optional.empty();
            }
            double distance = at.orElseThrow().minus(root).length();
            made = new Sweep(body, distance, distance, 0.0, Optional.empty(), root, compression);
        } else {
            CelestialKey parentKey = body.orbit().orElseThrow().parent();
            Optional<CelestialBody> parentBody = registry.body(parentKey);
            if (parentBody.isEmpty()) {
                return Optional.empty();
            }
            Optional<Sweep> parent = sweep(parentBody.get(), registry, layout, sweeps);
            if (parent.isEmpty()) {
                return Optional.empty();
            }
            double radius = (double) body.orbit().orElseThrow().radiusMetres() / compression;
            double nearest = Math.max(0.0, Math.max(parent.get().minimum() - radius, radius - parent.get().maximum()));
            made = new Sweep(body, nearest, parent.get().maximum() + radius, radius, Optional.of(parentKey), root,
                    compression);
        }
        sweeps.put(body.key(), made);
        return Optional.of(made);
    }
}
