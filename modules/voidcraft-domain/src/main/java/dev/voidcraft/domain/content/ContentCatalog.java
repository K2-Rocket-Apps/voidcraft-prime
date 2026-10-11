package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.BlockVocabulary;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The validated, indexed content a server runs on (ADR-0109 D3, D4).
 *
 * <p>A catalog is built once by {@link #admit} and never changes. Admission is element by element: a
 * well-formed element that cannot be admitted (a duplicate, a missing reference, a region outside the
 * envelope, a curated object outside the slab, a distribution that would pass the addressable cap) is
 * <b>refused and reported</b>, and everything else is admitted. That is the same posture ADR-0025 D5
 * takes towards a registry load: one bad element must not take working content down with it.
 *
 * <p>The first of two equal keys wins and the later one is the refusal, so an operator file that is
 * overlaid on a pack decides by order and the report names the loser.
 *
 * <p>Nothing here logs or touches the platform. The caller owns reporting.
 */
public final class ContentCatalog {

    private static final double CELL_AREA = (double) Distribution.CELL_METRES * Distribution.CELL_METRES;

    /**
     * An element that was not admitted, and why.
     *
     * @param kind {@code type}, {@code region}, {@code distribution} or {@code curated}
     * @param key the element's key
     * @param code the reason
     * @param detail a human-readable specific, never empty
     */
    public record Refusal(String kind, CelestialKey key, SpaceFaultCode code, String detail) {

        public Refusal {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /**
     * What admission produced.
     *
     * @param catalog the admitted content
     * @param refusals everything that was not admitted, in the order it was met
     */
    public record Admission(ContentCatalog catalog, List<Refusal> refusals) {

        public Admission {
            Objects.requireNonNull(catalog, "catalog");
            refusals = List.copyOf(refusals);
        }
    }

    private final SlabBand band;
    private final ContentLimits limits;
    private final int densityMultiplierPermille;
    private final Set<CelestialKey> disabled;
    private final Map<CelestialKey, ContentType> types;
    private final Map<CelestialKey, DiscRegion> regions;
    private final List<Distribution> distributions;
    private final Map<CelestialKey, List<Distribution>> distributionsByRegion;
    private final List<CuratedObject> curated;
    private final List<VesselDeclaration> vessels;
    private final Map<CelestialKey, VesselDeclaration> vesselsByKey;
    private final Map<CelestialKey, VesselTemplate> templates;
    private final Map<SectorIndex, List<DiscRegion>> regionsBySector;
    private final long addressableObjects;
    private final long fingerprint;

    private ContentCatalog(
            SlabBand band,
            ContentLimits limits,
            int densityMultiplierPermille,
            Set<CelestialKey> disabled,
            Map<CelestialKey, ContentType> types,
            Map<CelestialKey, DiscRegion> regions,
            List<Distribution> distributions,
            List<CuratedObject> curated,
            List<VesselDeclaration> vessels,
            Map<CelestialKey, VesselTemplate> templates,
            Map<SectorIndex, List<DiscRegion>> regionsBySector,
            long addressableObjects) {
        this.band = band;
        this.limits = limits;
        this.densityMultiplierPermille = densityMultiplierPermille;
        this.disabled = Set.copyOf(disabled);
        this.types = Collections.unmodifiableMap(new LinkedHashMap<>(types));
        this.regions = Collections.unmodifiableMap(new LinkedHashMap<>(regions));
        this.distributions = List.copyOf(distributions);
        this.curated = List.copyOf(curated);
        this.vessels = List.copyOf(vessels);
        Map<CelestialKey, VesselDeclaration> byKey = new LinkedHashMap<>();
        this.vessels.forEach(vessel -> byKey.put(vessel.key(), vessel));
        this.vesselsByKey = Collections.unmodifiableMap(byKey);
        this.templates = Collections.unmodifiableMap(new LinkedHashMap<>(templates));
        this.regionsBySector = regionsBySector;
        this.addressableObjects = addressableObjects;
        Map<CelestialKey, List<Distribution>> byRegion = new LinkedHashMap<>();
        for (Distribution distribution : this.distributions) {
            byRegion.computeIfAbsent(distribution.region(), unused -> new ArrayList<>()).add(distribution);
        }
        this.distributionsByRegion = byRegion;
        this.fingerprint = computeFingerprint(types, regions, this.distributions, this.curated, this.vessels,
                this.templates, densityMultiplierPermille, this.disabled);
    }

    /** @return a catalog holding nothing, with the standard limits */
    public static ContentCatalog empty() {
        return new ContentCatalog(SlabBand.narrowest(), ContentLimits.standard(), 1_000, Set.of(), Map.of(), Map.of(),
                List.of(), List.of(), List.of(), Map.of(), Map.of(), 0L);
    }

    /**
     * Admit content.
     *
     * @param contents what a pack and an operator file declared, overlaid
     * @param layout the sector lattice, whose envelope bounds every position
     * @param band the band of the world's pinned generation, which every curated object and type must fit
     * @return the admitted catalog and everything refused
     */
    public static Admission admit(ContentContents contents, SectorLayout layout, SlabBand band) {
        Objects.requireNonNull(contents, "contents");
        return admit(contents, layout, Set.of(), band);
    }

    /**
     * Admit content, reserving the keys of registry bodies the contents do not themselves declare, such
     * as a saved-only body a world kept. A region or a curated object is a sky entry like a body, and two
     * sky entries may not share a key.
     *
     * @param contents what a pack and an operator file declared, overlaid
     * @param layout the sector lattice, whose envelope bounds every position
     * @param registryBodyKeys the keys of every body the registry will hold beyond {@code contents.bodies()}
     * @param band the band of the world's pinned generation
     * @return the admitted catalog and everything refused
     */
    public static Admission admit(ContentContents contents, SectorLayout layout, Set<CelestialKey> registryBodyKeys,
            SlabBand band) {
        return admit(contents, layout, registryBodyKeys, band, type -> true);
    }

    /**
     * Admit content, asking the game which blocks it has (Issue #414): a vessel template that names a block the game
     * lacks is refused, because the engine would build it as air and report success.
     *
     * @param contents what a pack and an operator file declared, overlaid
     * @param layout the sector lattice, whose envelope bounds every position
     * @param registryBodyKeys the keys of every body the registry will hold beyond {@code contents.bodies()}
     * @param band the band of the world's pinned generation
     * @param vocabulary whether the running game has a block
     * @return the admitted catalog and everything refused
     */
    public static Admission admit(ContentContents contents, SectorLayout layout, Set<CelestialKey> registryBodyKeys,
            SlabBand band, BlockVocabulary vocabulary) {
        Objects.requireNonNull(contents, "contents");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(registryBodyKeys, "registryBodyKeys");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(vocabulary, "vocabulary");
        Set<CelestialKey> bodyKeys = new HashSet<>(registryBodyKeys);
        contents.bodies().forEach(body -> bodyKeys.add(body.key()));
        ContentLimits limits = contents.limits();
        int multiplier = contents.tuning().densityMultiplierPermille();
        List<Refusal> refusals = new ArrayList<>();

        Map<CelestialKey, ContentType> types = new LinkedHashMap<>();
        for (ContentType type : contents.types()) {
            if (!type.key().isReplicable()) {
                refuse(refusals, "type", type.key(), SpaceFaultCode.KEY_NOT_REPLICABLE, "key is not replicable");
            } else if (types.containsKey(type.key())) {
                refuse(refusals, "type", type.key(), SpaceFaultCode.DUPLICATE_KEY, "type declared twice");
            } else if (type.maxRadiusMetres() > band.maxObjectRadiusMetres()) {
                refuse(refusals, "type", type.key(), SpaceFaultCode.NOT_IN_SLAB,
                        "radius up to " + type.maxRadiusMetres() + " m is over the " + band.maxObjectRadiusMetres()
                                + " m this world's band allows (" + band.describe() + ")");
            } else if (types.size() >= limits.maxTypes()) {
                refuse(refusals, "type", type.key(), SpaceFaultCode.REGISTRY_FULL,
                        "catalog holds " + types.size() + " types");
            } else {
                types.put(type.key(), type);
            }
        }

        Map<CelestialKey, DiscRegion> regions = new LinkedHashMap<>();
        Map<SectorIndex, List<DiscRegion>> regionsBySector = new LinkedHashMap<>();
        long envelope = layout.envelopeMetres();
        for (DiscRegion region : contents.regions()) {
            if (!region.key().isReplicable()) {
                refuse(refusals, "region", region.key(), SpaceFaultCode.KEY_NOT_REPLICABLE,
                        "key is not replicable");
            } else if (regions.containsKey(region.key())) {
                refuse(refusals, "region", region.key(), SpaceFaultCode.DUPLICATE_KEY, "region declared twice");
            } else if (skyKeyConflict(region.key(), bodyKeys) != null) {
                refuse(refusals, "region", region.key(), SpaceFaultCode.DUPLICATE_KEY,
                        skyKeyConflict(region.key(), bodyKeys));
            } else if (regions.size() >= limits.maxRegions()) {
                refuse(refusals, "region", region.key(), SpaceFaultCode.REGISTRY_FULL,
                        "catalog holds " + regions.size() + " regions");
            } else if (!fits(region.centreX(), region.radiusMetres(), envelope)
                    || !fits(region.centreZ(), region.radiusMetres(), envelope)) {
                refuse(refusals, "region", region.key(), SpaceFaultCode.OUTSIDE_ENVELOPE,
                        "disc at (" + region.centreX() + ", " + region.centreZ() + ") radius "
                                + region.radiusMetres() + " leaves the " + envelope + " m envelope");
            } else {
                SpaceResult<SectorIndex> sector = layout.sectorOf(
                        new WorldPoint(region.centreX(), band.centreY(), region.centreZ()));
                if (!sector.isAvailable()) {
                    refuse(refusals, "region", region.key(), SpaceFaultCode.OUTSIDE_ENVELOPE,
                            "centre has no sector");
                } else {
                    regions.put(region.key(), region);
                    regionsBySector.computeIfAbsent(sector.orElseThrow(), unused -> new ArrayList<>())
                            .add(region);
                }
            }
        }

        List<Distribution> distributions = new ArrayList<>();
        Set<CelestialKey> distributionKeys = new HashSet<>();
        long addressable = 0L;
        for (Distribution distribution : contents.distributions()) {
            CelestialKey key = distribution.key();
            if (!key.isReplicable()) {
                refuse(refusals, "distribution", key, SpaceFaultCode.KEY_NOT_REPLICABLE, "key is not replicable");
            } else if (distributionKeys.contains(key)) {
                refuse(refusals, "distribution", key, SpaceFaultCode.DUPLICATE_KEY, "distribution declared twice");
            } else if (distributions.size() >= limits.maxDistributions()) {
                refuse(refusals, "distribution", key, SpaceFaultCode.REGISTRY_FULL,
                        "catalog holds " + distributions.size() + " distributions");
            } else if (!regions.containsKey(distribution.region())) {
                refuse(refusals, "distribution", key, SpaceFaultCode.UNKNOWN_REGION,
                        "no admitted region " + distribution.region());
            } else if (!types.containsKey(distribution.type())) {
                refuse(refusals, "distribution", key, SpaceFaultCode.UNKNOWN_TYPE,
                        "no admitted type " + distribution.type());
            } else if (!types.get(distribution.type()).contentClass().blockBuilt()) {
                refuse(refusals, "distribution", key, SpaceFaultCode.CLASS_NOT_DISTRIBUTABLE,
                        "type " + distribution.type() + " is a " + types.get(distribution.type()).contentClass()
                                + ", which is not made of blocks and is placed by a curated entry only");
            } else {
                long expected = contents.tuning().disabledTypes().contains(distribution.type())
                        ? 0L
                        : expectedObjects(regions.get(distribution.region()), distribution, multiplier);
                if (addressable + expected > limits.maxAddressableObjects()) {
                    refuse(refusals, "distribution", key, SpaceFaultCode.ADDRESSABLE_OVER_BUDGET,
                            "would expect " + expected + " more than " + addressable + " already, past the cap of "
                                    + limits.maxAddressableObjects());
                } else {
                    addressable += expected;
                    distributionKeys.add(key);
                    distributions.add(distribution);
                }
            }
        }

        List<CuratedObject> curated = new ArrayList<>();
        Set<CelestialKey> curatedKeys = new HashSet<>();
        for (CuratedObject object : contents.curated()) {
            CelestialKey key = object.key();
            long lowestY = band.lowestCentreY(object.radiusMetres());
            long highestY = band.highestCentreY(object.radiusMetres());
            if (!key.isReplicable()) {
                refuse(refusals, "curated", key, SpaceFaultCode.KEY_NOT_REPLICABLE, "key is not replicable");
            } else if (curatedKeys.contains(key)) {
                refuse(refusals, "curated", key, SpaceFaultCode.DUPLICATE_KEY, "object declared twice");
            } else if (regions.containsKey(key)) {
                refuse(refusals, "curated", key, SpaceFaultCode.DUPLICATE_KEY, "key already names a region");
            } else if (skyKeyConflict(key, bodyKeys) != null) {
                refuse(refusals, "curated", key, SpaceFaultCode.DUPLICATE_KEY, skyKeyConflict(key, bodyKeys));
            } else if (curated.size() >= limits.maxCurated()) {
                refuse(refusals, "curated", key, SpaceFaultCode.REGISTRY_FULL,
                        "catalog holds " + curated.size() + " curated objects");
            } else if (!types.containsKey(object.type())) {
                refuse(refusals, "curated", key, SpaceFaultCode.UNKNOWN_TYPE, "no admitted type " + object.type());
            } else if (object.radiusMetres() < types.get(object.type()).contentClass().minimumRadiusMetres()) {
                refuse(refusals, "curated", key, SpaceFaultCode.RADIUS_BELOW_CLASS_MINIMUM,
                        "radius " + object.radiusMetres() + " is below the " + types.get(object.type()).contentClass()
                                + " minimum of " + types.get(object.type()).contentClass().minimumRadiusMetres());
            } else if (object.radiusMetres() > band.maxObjectRadiusMetres()) {
                // A generation 1 world admits exactly what slice 1 admitted: nothing over 128 m, whatever the class.
                refuse(refusals, "curated", key, SpaceFaultCode.NOT_IN_SLAB,
                        "radius " + object.radiusMetres() + " is over the " + band.maxObjectRadiusMetres()
                                + " m this world's band allows (" + band.describe() + ")");
            } else if (!inside(object.x(), envelope) || !inside(object.z(), envelope)) {
                refuse(refusals, "curated", key, SpaceFaultCode.OUTSIDE_ENVELOPE,
                        "position (" + object.x() + ", " + object.z() + ") is outside the envelope");
            } else if (types.get(object.type()).contentClass().blockBuilt()
                    && (object.y() < lowestY || object.y() > highestY)) {
                refuse(refusals, "curated", key, SpaceFaultCode.NOT_IN_SLAB,
                        "y " + object.y() + " is outside [" + lowestY + ", " + highestY + "] for radius "
                                + object.radiusMetres() + " in " + band.describe());
            } else if (!types.get(object.type()).contentClass().blockBuilt() && !inside(object.y(), envelope)) {
                // Not blocks, so not confined to the slab, but still inside the lattice every position must be in.
                refuse(refusals, "curated", key, SpaceFaultCode.OUTSIDE_ENVELOPE,
                        "y " + object.y() + " is outside the envelope");
            } else {
                curatedKeys.add(key);
                curated.add(object);
            }
        }

        List<VesselDeclaration> vessels = new ArrayList<>();
        Set<CelestialKey> vesselKeys = new HashSet<>();
        Map<CelestialKey, VesselTemplate> templates = new LinkedHashMap<>();
        Map<CelestialKey, VesselTemplate> available = new LinkedHashMap<>();
        contents.templates().forEach(template -> available.putIfAbsent(template.key(), template));
        List<VesselSite> sites = new ArrayList<>();
        for (VesselDeclaration vessel : contents.vessels()) {
            CelestialKey key = vessel.key();
            if (!key.isReplicable()) {
                refuse(refusals, "vessel", key, SpaceFaultCode.KEY_NOT_REPLICABLE, "key is not replicable");
            } else if (vesselKeys.contains(key)) {
                refuse(refusals, "vessel", key, SpaceFaultCode.DUPLICATE_KEY, "vessel declared twice");
            } else if (regions.containsKey(key)) {
                refuse(refusals, "vessel", key, SpaceFaultCode.DUPLICATE_KEY, "key already names a region");
            } else if (curatedKeys.contains(key)) {
                refuse(refusals, "vessel", key, SpaceFaultCode.DUPLICATE_KEY, "key already names a curated object");
            } else if (skyKeyConflict(key, bodyKeys) != null) {
                refuse(refusals, "vessel", key, SpaceFaultCode.DUPLICATE_KEY, skyKeyConflict(key, bodyKeys));
            } else if (vessels.size() >= limits.maxVessels()) {
                refuse(refusals, "vessel", key, SpaceFaultCode.REGISTRY_FULL,
                        "catalog holds " + vessels.size() + " vessels");
            } else if (vessel.spawn().isPresent()) {
                Optional<Refusal> refused = admitSpawn(vessel, available, sites, curated, types, limits, envelope,
                        new Span((long) band.minY() + band.edgeMarginMetres(),
                                (long) band.maxYExclusive() - 1L - band.edgeMarginMetres(),
                                "y " + band.minY() + " to " + (band.maxYExclusive() - 1) + ", " + band.describe()),
                        vocabulary);
                if (refused.isPresent()) {
                    refusals.add(refused.get());
                } else {
                    VesselSpawn spawn = vessel.spawn().get();
                    VesselTemplate template = available.get(spawn.template());
                    templates.putIfAbsent(spawn.template(), template);
                    sites.add(new VesselSite(key, hullBox(spawn, template)));
                    vesselKeys.add(key);
                    vessels.add(vessel);
                }
            } else {
                vesselKeys.add(key);
                vessels.add(vessel);
            }
        }

        ContentCatalog catalog = new ContentCatalog(band, limits, multiplier, contents.tuning().disabledTypes(), types,
                regions, distributions, curated, vessels, templates, immutableIndex(regionsBySector), addressable);
        return new Admission(catalog, refusals);
    }

    /** @return the band this catalog was admitted under: the pinned generation's, which placement and interest read */
    public SlabBand band() {
        return band;
    }

    /**
     * A volume of the world, in whole blocks, inclusive: what a vessel that asks to be built occupies (its turned
     * hull), or what must be clear of content (that hull and the margin round it).
     *
     * @param minX the lowest {@code x}
     * @param minY the lowest {@code y}
     * @param minZ the lowest {@code z}
     * @param maxX the highest {@code x}
     * @param maxY the highest {@code y}
     * @param maxZ the highest {@code z}
     */
    public record SiteBox(long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {

        public SiteBox grown(long metres) {
            return new SiteBox(minX - metres, minY - metres, minZ - metres, maxX + metres, maxY + metres,
                    maxZ + metres);
        }

        public boolean meets(SiteBox other) {
            return minX <= other.maxX && other.minX <= maxX && minY <= other.maxY && other.minY <= maxY
                    && minZ <= other.maxZ && other.minZ <= maxZ;
        }

        /** Whether a sphere about a point reaches into this box. */
        public boolean reachedBy(long x, long y, long z, long radius) {
            double dx = Math.max(Math.max(minX - x, 0L), x - maxX);
            double dy = Math.max(Math.max(minY - y, 0L), y - maxY);
            double dz = Math.max(Math.max(minZ - z, 0L), z - maxZ);
            return dx * dx + dy * dy + dz * dz <= (double) radius * radius;
        }
    }

    private record VesselSite(CelestialKey vessel, SiteBox hull) {
    }

    /** The heights a hull may span in the world's band, margins already kept, and how to say where they come from. */
    private record Span(long lowest, long highest, String where) {
    }

    /** The clear metres kept round a vessel's hull, from every curated object and every other vessel. */
    private static final long SITE_MARGIN_METRES = 8L;

    private static SiteBox hullBox(VesselSpawn spawn, VesselTemplate template) {
        BlockRegion bounds = template.turnedBowToward(spawn.bow()).bounds();
        return new SiteBox(spawn.x() + bounds.min().x(), spawn.y() + bounds.min().y(), spawn.z() + bounds.min().z(),
                spawn.x() + bounds.max().x(), spawn.y() + bounds.max().y(), spawn.z() + bounds.max().z());
    }

    /**
     * Whether a vessel that asks to be built can be, before anything is built (ADR-0111 D9): its template is held, is
     * not too large, names only blocks the game has, and its turned hull lies inside the envelope and the world's band
     * and clear of every curated block-built object and every vessel admitted before it.
     *
     * @return the refusal, or empty when it can be built
     */
    private static Optional<Refusal> admitSpawn(
            VesselDeclaration vessel,
            Map<CelestialKey, VesselTemplate> available,
            List<VesselSite> sites,
            List<CuratedObject> curated,
            Map<CelestialKey, ContentType> types,
            ContentLimits limits,
            long envelope,
            Span heights,
            BlockVocabulary vocabulary) {
        CelestialKey key = vessel.key();
        VesselSpawn spawn = vessel.spawn().orElseThrow();
        long spawned = sites.size();
        if (spawned >= limits.maxSpawnedVessels()) {
            return Optional.of(new Refusal("vessel", key, SpaceFaultCode.REGISTRY_FULL,
                    "catalog holds " + spawned + " vessels that are built from a template"));
        }
        VesselTemplate template = available.get(spawn.template());
        if (template == null) {
            return Optional.of(new Refusal("vessel", key, SpaceFaultCode.UNKNOWN_TYPE,
                    "no template " + spawn.template()));
        }
        if (template.blockCount() > limits.maxVesselBlocks()) {
            return Optional.of(new Refusal("vessel", key, SpaceFaultCode.VESSEL_TOO_LARGE,
                    "template " + spawn.template() + " places " + template.blockCount() + " blocks, over the "
                            + limits.maxVesselBlocks() + " a vessel may have"));
        }
        List<String> unknown = template.blocks().stream().map(VesselTemplate.Block::type).distinct()
                .filter(type -> !vocabulary.knows(type)).map(Object::toString).sorted().limit(3).toList();
        if (!unknown.isEmpty()) {
            return Optional.of(new Refusal("vessel", key, SpaceFaultCode.UNKNOWN_BLOCK,
                    "template " + spawn.template() + " names " + String.join(", ", unknown)
                            + (unknown.size() == 3 ? " and perhaps more" : "")
                            + ", which the game does not have and would build as air"));
        }
        SiteBox hull = hullBox(spawn, template);
        if (!inside(hull.minX(), envelope) || !inside(hull.maxX(), envelope) || !inside(hull.minZ(), envelope)
                || !inside(hull.maxZ(), envelope) || !inside(hull.minY(), envelope) || !inside(hull.maxY(), envelope)) {
            return Optional.of(new Refusal("vessel", key, SpaceFaultCode.OUTSIDE_ENVELOPE,
                    "the hull at (" + spawn.x() + ", " + spawn.y() + ", " + spawn.z() + ") leaves the envelope of "
                            + envelope + " m"));
        }
        if (hull.minY() < heights.lowest() || hull.maxY() > heights.highest()) {
            return Optional.of(new Refusal("vessel", key, SpaceFaultCode.NOT_IN_SLAB,
                    "the hull spans y " + hull.minY() + " to " + hull.maxY() + ", outside [" + heights.lowest() + ", "
                            + heights.highest() + "] (" + heights.where() + ", with the clear margin)"));
        }
        SiteBox margin = hull.grown(SITE_MARGIN_METRES);
        for (CuratedObject object : curated) {
            ContentType type = types.get(object.type());
            if (type != null && type.contentClass().blockBuilt()
                    && margin.reachedBy(object.x(), object.y(), object.z(), object.radiusMetres())) {
                return Optional.of(new Refusal("vessel", key, SpaceFaultCode.SITE_OVERLAPS_CONTENT,
                        "the hull and its " + SITE_MARGIN_METRES + " m margin reach curated object " + object.key()));
            }
        }
        for (VesselSite other : sites) {
            if (margin.meets(other.hull())) {
                return Optional.of(new Refusal("vessel", key, SpaceFaultCode.SITE_OVERLAPS_CONTENT,
                        "the hull and its " + SITE_MARGIN_METRES + " m margin reach vessel " + other.vessel()));
            }
        }
        return Optional.empty();
    }

    /**
     * What must be clear of content for a vessel to be built (ADR-0111 D9): its turned hull and the margin round it.
     * Admission checks the curated objects and the other vessels against it; the planned objects depend on the world's
     * seed and generation, which a catalog does not know, so {@link ObjectPlanner#blockBuiltReaching} checks those.
     *
     * @param vessel a vessel's key
     * @return the volume, or empty when the vessel is not declared with a spawn or its spawn was refused
     */
    public Optional<SiteBox> site(CelestialKey vessel) {
        Objects.requireNonNull(vessel, "vessel");
        for (VesselDeclaration declared : vessels) {
            if (declared.key().equals(vessel) && declared.spawn().isPresent()) {
                VesselTemplate template = templates.get(declared.spawn().get().template());
                return template == null ? Optional.empty()
                        : Optional.of(hullBox(declared.spawn().get(), template).grown(SITE_MARGIN_METRES));
            }
        }
        return Optional.empty();
    }

    /**
     * @param templateKey a template's key
     * @return the template of an admitted vessel that asks to be built, or empty when none uses it
     */
    public Optional<VesselTemplate> template(CelestialKey templateKey) {
        return Optional.ofNullable(templates.get(Objects.requireNonNull(templateKey, "templateKey")));
    }

    /**
     * @param key a type's key
     * @return the type, or empty when it was not admitted
     */
    public Optional<ContentType> type(CelestialKey key) {
        return Optional.ofNullable(types.get(Objects.requireNonNull(key, "key")));
    }

    /**
     * @param key a region's key
     * @return the region, or empty when it was not admitted
     */
    public Optional<DiscRegion> region(CelestialKey key) {
        return Optional.ofNullable(regions.get(Objects.requireNonNull(key, "key")));
    }

    /** @return the admitted types, in admission order */
    public List<ContentType> types() {
        return List.copyOf(types.values());
    }

    /** @return the admitted regions, in admission order */
    public List<DiscRegion> regions() {
        return List.copyOf(regions.values());
    }

    /** @return the admitted distributions, in admission order */
    public List<Distribution> distributions() {
        return distributions;
    }

    /** @return the admitted curated objects, in admission order */
    public List<CuratedObject> curated() {
        return curated;
    }

    /** @return the admitted vessel declarations, in admission order */
    public List<VesselDeclaration> vessels() {
        return vessels;
    }

    /**
     * @param key a vessel's key
     * @return the declaration, or empty when it was not admitted
     */
    public Optional<VesselDeclaration> vessel(CelestialKey key) {
        return Optional.ofNullable(vesselsByKey.get(Objects.requireNonNull(key, "key")));
    }

    /**
     * @param region a region's key
     * @return its admitted distributions, in admission order, or none for an unknown region
     */
    public List<Distribution> distributionsOf(CelestialKey region) {
        return distributionsByRegion.getOrDefault(Objects.requireNonNull(region, "region"), List.of());
    }

    /**
     * The regions whose centre lies in a sector, which is how interest finds nearby content without
     * scanning every region.
     *
     * @param sector a sector
     * @return the regions, in admission order, or none
     */
    public List<DiscRegion> regionsAnchoredIn(SectorIndex sector) {
        return regionsBySector.getOrDefault(Objects.requireNonNull(sector, "sector"), List.of());
    }

    /**
     * @param type a type's key
     * @return whether an operator switched this type off
     */
    public boolean isDisabled(CelestialKey type) {
        return disabled.contains(Objects.requireNonNull(type, "type"));
    }

    /** @return the operator's density multiplier in thousandths */
    public int densityMultiplierPermille() {
        return densityMultiplierPermille;
    }

    /**
     * The objects all admitted distributions together are expected to place: the sum, over each, of
     * its region's area in cells times its density times the multiplier, rounded down per
     * distribution. A disabled type contributes nothing.
     *
     * @return the expected object count
     */
    public long addressableObjects() {
        return addressableObjects;
    }

    /**
     * A stable 64-bit digest of everything admitted and of the tuning that shapes placement. It is
     * identical across JVMs and runs, independent of the order content was declared in, and changes
     * when any admitted field does. Refused elements and the limits are not part of it.
     *
     * @return the fingerprint
     */
    public long fingerprint() {
        return fingerprint;
    }

    /** @return the caps this catalog was admitted under */
    public ContentLimits limits() {
        return limits;
    }

    private static void refuse(List<Refusal> refusals, String kind, CelestialKey key, SpaceFaultCode code,
            String detail) {
        refusals.add(new Refusal(kind, key, code, detail));
    }

    /** Whether {@code centre +/- radius} lies inside {@code [-envelope, envelope]}, without overflowing. */
    private static boolean fits(long centre, long radius, long envelope) {
        try {
            return Math.subtractExact(centre, radius) >= -envelope && Math.addExact(centre, radius) <= envelope;
        } catch (ArithmeticException overflow) {
            return false;
        }
    }

    /** Whether a coordinate lies in the lattice's half-open range {@code [-envelope, envelope)}. */
    private static boolean inside(long coordinate, long envelope) {
        return coordinate >= -envelope && coordinate < envelope;
    }

    /**
     * Why a sky entry may not have this key, or null when it may: it names a registry body, or it has the
     * shape reserved for generated objects. Two sky entries under one key would merge two objects'
     * identities as soon as durable state is keyed by it.
     */
    private static String skyKeyConflict(CelestialKey key, Set<CelestialKey> bodyKeys) {
        if (bodyKeys.contains(key)) {
            return "key already names a registry body";
        }
        if (Distribution.isGeneratedPath(key.path())) {
            return "key has the shape reserved for generated objects";
        }
        return null;
    }

    /**
     * What a distribution is expected to place: its region's area in cells times what a cell holds. A
     * cell holds the density, but never more than its slots, because the planner gives each slot at most
     * one object ({@code min(1, density / slots)} each).
     */
    private static long expectedObjects(DiscRegion region, Distribution distribution, int multiplier) {
        double cells = Math.PI * region.radiusMetres() * region.radiusMetres() / CELL_AREA;
        double perCell = Math.min(distribution.slots(),
                distribution.densityMilli() * (double) multiplier / 1_000_000.0);
        return (long) Math.floor(cells * perCell);
    }

    private static Map<SectorIndex, List<DiscRegion>> immutableIndex(Map<SectorIndex, List<DiscRegion>> index) {
        Map<SectorIndex, List<DiscRegion>> copy = new LinkedHashMap<>();
        index.forEach((sector, list) -> copy.put(sector, List.copyOf(list)));
        return Map.copyOf(copy);
    }

    private static long computeFingerprint(
            Map<CelestialKey, ContentType> types,
            Map<CelestialKey, DiscRegion> regions,
            List<Distribution> distributions,
            List<CuratedObject> curated,
            List<VesselDeclaration> vessels,
            Map<CelestialKey, VesselTemplate> templates,
            int multiplier,
            Set<CelestialKey> disabled) {
        long h = ContentRandom.mix(0x766F69642D636F6EL);
        h = fold(h, multiplier);
        for (String key : sortedKeys(disabled)) {
            h = fold(h, key);
        }
        for (ContentType type : sorted(types.values(), ContentType::key)) {
            h = fold(fold(fold(fold(fold(fold(h, type.key().toString()), type.contentClass().ordinal()),
                    type.minRadiusMetres()), type.maxRadiusMetres()), type.appearance().ordinal()),
                    type.individualRangeMetres());
            // Folded only when the type names a range, so a type without one fingerprints as it always did.
            if (type.activationRangeMetres().isPresent()) {
                h = fold(h, type.activationRangeMetres().getAsLong());
            }
        }
        for (DiscRegion region : sorted(regions.values(), DiscRegion::key)) {
            h = fold(fold(fold(fold(h, region.key().toString()), region.centreX()), region.centreZ()),
                    region.radiusMetres());
        }
        for (Distribution distribution : sorted(distributions, Distribution::key)) {
            h = fold(fold(fold(fold(fold(fold(h, distribution.key().toString()), distribution.region().toString()),
                    distribution.type().toString()), distribution.densityMilli()), distribution.slots()),
                    distribution.salt());
        }
        for (CuratedObject object : sorted(curated, CuratedObject::key)) {
            h = fold(fold(fold(fold(fold(fold(h, object.key().toString()), object.type().toString()), object.x()),
                    object.y()), object.z()), object.radiusMetres());
        }
        // Folded only when there are vessels, so a catalog without any fingerprints as it did before slice 3.
        for (VesselDeclaration vessel : sorted(vessels, VesselDeclaration::key)) {
            h = fold(fold(h, vessel.key().toString()), vessel.appearance().ordinal());
            // Folded only for a vessel that asks to be built, so a tracked vessel fingerprints as it did in slice 3 and
            // a reload notices an edited place, bow, revision or template (Issue #414).
            if (vessel.spawn().isPresent()) {
                VesselSpawn spawn = vessel.spawn().get();
                h = fold(fold(fold(fold(fold(fold(h, spawn.template().toString()), spawn.revision()), spawn.x()),
                        spawn.y()), spawn.z()), spawn.bow().ordinal());
                VesselTemplate template = templates.get(spawn.template());
                if (template != null) {
                    h = fold(h, template.fingerprint());
                }
            }
        }
        return h;
    }

    private static <T> List<T> sorted(Iterable<T> items, java.util.function.Function<T, CelestialKey> key) {
        List<T> list = new ArrayList<>();
        items.forEach(list::add);
        list.sort(Comparator.comparing(item -> key.apply(item).toString()));
        return list;
    }

    private static List<String> sortedKeys(Set<CelestialKey> keys) {
        return keys.stream().map(CelestialKey::toString).sorted().toList();
    }

    private static long fold(long h, long value) {
        return ContentRandom.mix(h ^ ContentRandom.mix(value));
    }

    private static long fold(long h, String value) {
        return fold(h, ContentRandom.fnv1a(value));
    }
}
