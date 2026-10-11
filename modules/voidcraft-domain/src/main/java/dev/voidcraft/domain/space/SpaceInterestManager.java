package dev.voidcraft.domain.space;

import dev.voidcraft.domain.content.AppearanceTable;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.Visibility;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What one observer is told about the sky (ADR-0025 D6).
 *
 * <p>The work is bounded three times over, which is what makes "a system is visible" affordable:
 * the candidate systems are the ones anchored inside a capped sector neighbourhood; each
 * candidate's bodies are evaluated through the registry's per-tick memo; and the result is
 * truncated to {@link LodPolicy#maxProjectedBodies()} after sorting by apparent size. Nothing
 * scales with how much content the server has outside that neighbourhood.
 *
 * <p><b>The observer's position comes from the server.</b> This class takes a {@link WorldPoint}
 * because the caller has just read it from the authoritative session, not because a client sent
 * one. What comes back carries directions and angles and no registry coordinate at all, so a
 * client cannot turn a projection into a destination.
 */
public final class SpaceInterestManager {

    private final CelestialRegistry registry;
    private final SectorLayout layout;
    private final LodPolicy lod;
    private final ContentInterest content;
    private final AppearanceTable appearances;

    /**
     * An interest manager over one registry and no content: the celestial sky, each body with the
     * default look for its kind.
     *
     * @param registry the authoritative registry
     * @param layout the sector lattice
     * @param lod the detail thresholds and the projection cap
     */
    public SpaceInterestManager(
            CelestialRegistry registry, SectorLayout layout, LodPolicy lod) {
        this(registry, layout, lod, new ContentInterest(layout, lod), new AppearanceTable());
    }

    /**
     * An interest manager over one registry and the content layered on it (ADR-0109 D5).
     *
     * @param registry the authoritative registry
     * @param layout the sector lattice
     * @param lod the detail thresholds and the projection cap
     * @param content the content interest, whose entries are merged with the celestial ones and whose
     *     installed catalog's {@code projectedPerObserver} further caps the list
     * @param appearances the look of each celestial body that is not its kind's default
     */
    public SpaceInterestManager(
            CelestialRegistry registry,
            SectorLayout layout,
            LodPolicy lod,
            ContentInterest content,
            AppearanceTable appearances) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.layout = Objects.requireNonNull(layout, "layout");
        this.lod = Objects.requireNonNull(lod, "lod");
        this.content = Objects.requireNonNull(content, "content");
        this.appearances = Objects.requireNonNull(appearances, "appearances");
    }

    /**
     * The sky for one observer.
     *
     * <p>Ordering is by descending apparent size and then by key, so the truncation keeps the
     * largest objects and two servers produce the same list in the same order.
     *
     * @param observer the observer's authoritative world position
     * @param radiusSectors how many sectors out to consider
     * @param tick the server tick
     * @return the interest set, or the reason there is none
     */
    public SpaceResult<InterestSet> project(
            WorldPoint observer, int radiusSectors, long tick) {
        return project(observer, radiusSectors, tick, Visibility.NONE);
    }

    /**
     * The sky for one observer, given what the server has decided they may see (ADR-0109 D9): an anomaly they have
     * not discovered is never built for them, and the ship they are aboard is never projected to them.
     *
     * @param observer the observer's authoritative world position
     * @param radiusSectors how many sectors out to consider
     * @param tick the server tick
     * @param visibility this observer's discoveries and the ship they are aboard
     * @return the interest set, or the reason there is none
     */
    public SpaceResult<InterestSet> project(
            WorldPoint observer, int radiusSectors, long tick, Visibility visibility) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(visibility, "visibility");
        SpaceResult<SectorIndex> located = layout.sectorOf(observer);
        if (!located.isAvailable()) {
            return SpaceResult.unavailable(located.fault().orElseThrow());
        }
        SpaceResult<List<SectorIndex>> around =
                layout.neighbourhood(located.orElseThrow(), radiusSectors);
        if (!around.isAvailable()) {
            return SpaceResult.unavailable(around.fault().orElseThrow());
        }
        List<CelestialProjection> projections = new ArrayList<>();
        for (SectorIndex sector : around.orElseThrow()) {
            for (CelestialKey systemKey : registry.systemsAnchoredIn(sector)) {
                for (CelestialKey bodyKey : registry.bodiesOf(systemKey).orElseThrow()) {
                    projectBody(bodyKey, observer, tick).ifPresent(projections::add);
                }
            }
        }
        projections.addAll(content.project(observer, radiusSectors, visibility).entries());
        projections.sort(Comparator
                .comparingDouble(CelestialProjection::angularRadiusRadians).reversed()
                .thenComparing(projection -> projection.key().toString()));
        int visible = projections.size();
        int cap = Math.min(lod.maxProjectedBodies(), content.projectedPerObserver());
        if (visible > cap) {
            projections = new ArrayList<>(projections.subList(0, cap));
        }
        return SpaceResult.of(new InterestSet(projections, visible));
    }

    private Optional<CelestialProjection> projectBody(
            CelestialKey bodyKey, WorldPoint observer, long tick) {
        SpaceResult<WorldPoint> located = registry.worldPositionOf(bodyKey, tick, layout);
        if (!located.isAvailable()) {
            // A body whose projection leaves the envelope is not drawable, and saying so by
            // omission is correct: the alternative is a direction towards a place that is not in
            // the dimension.
            return Optional.empty();
        }
        WorldPoint at = located.orElseThrow();
        WorldVector separation = at.minus(observer);
        double distance = separation.length();
        if (distance <= 0.0) {
            return Optional.empty();
        }
        CelestialBody body = registry.body(bodyKey).orElseThrow();
        SystemDescriptor system = registry.system(body.system()).orElseThrow();
        // The body's own radius is in registry metres and has to be compressed by the same factor
        // its position was, or a star would render at its true size inside a shrunken system.
        double worldRadius = (double) body.radiusMetres() / (double) system.metresPerWorldMetre();
        if (worldRadius <= 0.0) {
            return Optional.empty();
        }
        double angularRadius = Math.atan2(worldRadius, distance);
        Optional<SpaceLod> level = lod.lodFor(angularRadius);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        WorldVector direction = separation.scaled(1.0 / distance);
        return Optional.of(new CelestialProjection(
                bodyKey, body.kind(), unit(direction), angularRadius, level.get(),
                appearances.of(bodyKey, body.kind())));
    }

    /**
     * Renormalises a direction that is already close to unit length.
     *
     * <p>Dividing by the length leaves a result up to an ulp or two off unit, and
     * {@link CelestialProjection} refuses anything more than 1e-9 out. One extra normalisation is
     * cheaper than a projection that throws at the far end of a long observer distance.
     */
    private static WorldVector unit(WorldVector vector) {
        double length = vector.length();
        if (length == 1.0 || length == 0.0) {
            return vector;
        }
        return vector.scaled(1.0 / length);
    }

}
