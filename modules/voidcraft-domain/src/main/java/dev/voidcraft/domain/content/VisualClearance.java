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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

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
            if (otherIsAncestor && self.parent().equals(Optional.of(other.body().key()))) {
                if (self.orbitRadius() - extent - otherExtent <= 0.0) {
                    return Optional.of("its parent " + other.body().key() + ", which it orbits");
                }
                continue;
            }
            if (selfIsAncestor && other.parent().equals(Optional.of(self.body().key()))) {
                if (other.orbitRadius() - extent - otherExtent <= 0.0) {
                    return Optional.of("its moon " + other.body().key());
                }
                continue;
            }
            // Any other pair, a grandparent and its grandchild included: their sweeps about the root must not touch.
            if (self.minimum() - extent <= other.maximum() + otherExtent
                    && other.minimum() - otherExtent <= self.maximum() + extent) {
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

    private static double plainExtent(Sweep sweep) {
        return (double) sweep.body().radiusMetres() / sweep.compression();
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
