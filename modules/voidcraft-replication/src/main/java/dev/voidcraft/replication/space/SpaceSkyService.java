package dev.voidcraft.replication.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.content.ActivationEvent;
import dev.voidcraft.domain.content.ActivationManager;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.domain.content.AppearanceTable;
import dev.voidcraft.domain.content.LookTable;
import dev.voidcraft.domain.content.VisualClearance;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.DiscoveryLedger;
import dev.voidcraft.domain.content.ObjectPlanner;
import dev.voidcraft.domain.content.ObjectStateTable;
import dev.voidcraft.domain.content.PlannedCells;
import dev.voidcraft.domain.content.RecordCap;
import dev.voidcraft.domain.content.RegistryMerge;
import dev.voidcraft.domain.content.StructureAudit;
import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.domain.content.Visibility;
import dev.voidcraft.domain.content.structure.Blueprints;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.RegistryLoadReport;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.SectorTickResult;
import dev.voidcraft.domain.space.ShipRelocationPort;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.domain.space.SpaceTransitionPipeline;
import dev.voidcraft.domain.space.TransitionRecoveryReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.content.BlockVocabulary;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.Discovery;
import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.celestial.OrbitElements;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-0025 bound to a running server (Issue #37): the one object the space dimension's tick drives.
 *
 * <p>It owns the celestial registry, sector residency, per-observer interest, the sky projector and
 * the transition pipeline, and nothing else. The composition root feeds it authoritative positions
 * — each player in the space dimension and each hull there — and sends whatever
 * {@link #observe} returns. A client never supplies a position to it.
 *
 * <p><b>Omission is coalesced here, not in {@link SkyProjector}.</b> The projector returns
 * {@link SkyProjection#omitted()} on every call for an observer it cannot place, which is correct
 * for one call and wrong for a tick loop: a player past the envelope would be sent the same
 * omission twenty times a second. This class sends it once per change of state.
 *
 * <p>Single-threaded: server game thread only, like everything it owns (ADR-0002).
 */
public final class SpaceSkyService {

    /**
     * How often an unchanged sky is refreshed: every two seconds, so orbits keep moving.
     *
     * <p>This interval bounds the mean bandwidth of an observer who is <i>not moving</i>. A review
     * found that at one second the standard policy's worst case — 64 bodies at the longest keys, about
     * 9.7 KB — was more than ADR-0003 D5's whole S-Patrol mean budget of 8 KiB/s on its own. At two
     * seconds it is about 4.8 KB/s, and a real sky (two bodies, ~85 bytes) is ~42 B/s. Anything that
     * changes the sky sooner — a sector crossing, a registry change, a move of
     * {@link SkyProjector#MOVE_RESEND_METRES} — is sent sooner, and a moving observer is bounded by the
     * projector's byte budget, not by this interval.
     */
    public static final long REFRESH_INTERVAL_TICKS = 40L;

    /** How many sectors out an observer's interest reaches: ADR-0025 D6's standard radius. */
    public static final int INTEREST_RADIUS_SECTORS = 2;

    private final SectorLayout layout;
    private final CelestialRegistry registry;
    private final SectorActivity activity;
    private final SkyProjector projector;
    private final SpaceTransitionPipeline transitions;
    private final int radiusSectors;
    private final RegistryLimits registryLimits;
    private final ContentInterest contentInterest;
    private final AppearanceTable appearances = new AppearanceTable();
    private final LookTable looks = new LookTable();
    private List<ContentCatalog.Refusal> lookRefusals = List.of();
    private List<VisualClearance.KeepClear> keepClear = List.of();
    private final LodPolicy lodPolicy;
    private final SpaceInterestManager interest;
    /** One cap for every durable record: object state, discoveries and vessel bindings (ADR-0109 D8). */
    private final RecordCap records = new RecordCap(ContentLimits.standard().durableStateRecords());
    private final ObjectStateTable stateTable = new ObjectStateTable(records);
    private final DiscoveryLedger discoveries = new DiscoveryLedger(records);
    private final VesselRegistry vessels = new VesselRegistry(records);
    private final List<DiscoveryEvent> pendingDiscoveries = new ArrayList<>();
    /**
     * The (player, anomaly) pairs the cap refused and said so about, so it says so once. A player's pairs are dropped
     * when they leave the dimension, so this is bounded by who is connected and not by who ever was.
     */
    private final Set<Discovery> reportedAtCap = new HashSet<>();
    private long refusedPairs;
    private long vesselsOutsideEnvelope;
    private final ActivationManager activation;
    private final Map<ActorKey, WorldPoint> positions = new LinkedHashMap<>();
    private final Map<ShipKey, WorldPoint> anchors = new LinkedHashMap<>();
    private Optional<ContentCatalog> catalog = Optional.empty();
    /** Which blocks the running game has; every block until the runtime says (Issue #414). */
    private BlockVocabulary blockVocabulary = type -> true;
    private Optional<ObjectPlanner> planner = Optional.empty();
    private Optional<PlannedCells> plannedCells = Optional.empty();
    private ObjectsPin pin;
    private final Set<ActorKey> observers = new LinkedHashSet<>();
    private final Set<ActorKey> omitted = new HashSet<>();
    private final Set<ShipKey> ships = new LinkedHashSet<>();
    private boolean booted;

    /**
     * What boot did.
     *
     * @param seeded whether the world had no space data and was given {@link SolSeed}
     * @param load what the registry admitted and quarantined
     * @param recovery which interrupted transitions were rolled back or settled
     */
    public record BootReport(boolean seeded, RegistryLoadReport load, TransitionRecoveryReport recovery) {

        public BootReport {
            Objects.requireNonNull(load, "load");
            Objects.requireNonNull(recovery, "recovery");
        }

        /**
         * Whether boot changed what the file should hold: a seed, a refusal or quarantine whose
         * fault a save should record, or a recovered transition. A clean load is not rewritten.
         *
         * @return whether the contents should be saved now
         */
        public boolean needsSave() {
            return seeded || !load.isClean() || recovery.resolved() > 0;
        }
    }

    /**
     * @param layout the sector lattice
     * @param sectors the residency caps and dormancy grace
     * @param lod the detail thresholds and projection cap
     * @param limits the registry caps
     * @param refreshIntervalTicks how often an unchanged sky is refreshed; positive
     * @param radiusSectors how far an observer's interest reaches
     * @param relocation the engine's hull relocation port
     */
    public SpaceSkyService(
            SectorLayout layout,
            SectorPolicy sectors,
            LodPolicy lod,
            RegistryLimits limits,
            long refreshIntervalTicks,
            int radiusSectors,
            ShipRelocationPort relocation) {
        this.layout = Objects.requireNonNull(layout, "layout");
        this.registryLimits = Objects.requireNonNull(limits, "limits");
        this.registry = new CelestialRegistry(limits);
        this.activity = new SectorActivity(layout, Objects.requireNonNull(sectors, "sectors"));
        this.lodPolicy = Objects.requireNonNull(lod, "lod");
        this.contentInterest = new ContentInterest(layout, lod);
        this.activation = new ActivationManager(contentInterest, stateTable, Blueprints::of);
        this.contentInterest.attach(activation);
        this.contentInterest.attachVessels(vessels);
        this.interest = new SpaceInterestManager(registry, layout, lod, contentInterest, appearances, looks);
        this.projector = new SkyProjector(registry, activity, interest, refreshIntervalTicks,
                contentInterest::coalescingRevision);
        this.transitions = new SpaceTransitionPipeline(layout, activity,
                Objects.requireNonNull(relocation, "relocation"),
                new BoundedCausalJournal(CausalJournalLimits.patrol()));
        if (radiusSectors < 0 || radiusSectors > layout.maxNeighbourhoodRadius()) {
            // Past the lattice's cap the projector would answer omitted() on every call, a path the
            // once-only omission below does not cover.
            throw new IllegalArgumentException("radiusSectors must be in [0, "
                    + layout.maxNeighbourhoodRadius() + "], got " + radiusSectors);
        }
        this.radiusSectors = radiusSectors;
    }

    /**
     * The production configuration. Relocation is {@link ShipRelocationPort#unsupported()}: the
     * qualified Valkyrien Skies release publishes no teleport contract (ADR-0001), so a commit
     * declines and a prepared transition stays rollback-able, exactly as ADR-0025 D7 specifies.
     *
     * @return a service over the standard lattice and policies
     */
    public static SpaceSkyService standard() {
        return new SpaceSkyService(SectorLayout.standard(), SectorPolicy.standard(), LodPolicy.standard(),
                RegistryLimits.standard(), REFRESH_INTERVAL_TICKS, INTEREST_RADIUS_SECTORS,
                ShipRelocationPort.unsupported());
    }

    /**
     * Load a world's space contents, or seed {@link SolSeed} when it has none, then recover any
     * transition that was interrupted.
     *
     * @param saved what the world save held, empty for a world that never saved space
     * @param tick the server tick
     * @return what was loaded, seeded and recovered
     * @throws IllegalStateException when called twice
     */
    public BootReport boot(Optional<SpaceContents> saved, TickStamp tick) {
        Objects.requireNonNull(saved, "saved");
        Objects.requireNonNull(tick, "tick");
        if (booted) {
            throw new IllegalStateException("space is already booted");
        }
        booted = true;
        SpaceContents contents = saved.orElseGet(SolSeed::contents);
        RegistryLoadReport load = registry.load(contents.systems(), contents.bodies());
        transitions.restore(contents.transitions(), tick);
        TransitionRecoveryReport recovery = transitions.recover(tick);
        transitions.pruneTerminal();
        return new BootReport(saved.isEmpty(), load, recovery);
    }

    /**
     * The seed and generation a world is pinned to (ADR-0109 D2). Procedural identity is a pure
     * function of these, so they are fixed when a world first runs content and never recomputed.
     *
     * @param spaceSeed the world's space seed
     * @param generation the placement generation; 0 or one this build lacks disables procedural
     *     placement, and curated content continues
     * @param durable whether the object state will be written to disk: false when {@code space-objects.dat} could
     *     not be used, in which case what is realized is remembered in memory until the server stops, and no loot
     *     is placed, because it would be new on every boot
     */
    public record ObjectsPin(long spaceSeed, int generation, boolean durable) {

        public ObjectsPin {
            if (generation < 0) {
                throw new IllegalArgumentException("generation must not be negative, got " + generation);
            }
        }
    }

    /**
     * What applying or reloading content did.
     *
     * @param applied whether the content was swapped in; false means nothing changed
     * @param refusals every element that was not admitted, and a refusal for an unusable generation
     * @param registry what the registry admitted and quarantined
     * @param addressableObjects the objects the admitted distributions are expected to place
     * @param fingerprint the admitted content's digest
     * @param proceduralEnabled whether procedural objects can be planned
     * @param generation the pinned generation
     */
    public record ContentReport(
            boolean applied,
            List<ContentCatalog.Refusal> refusals,
            RegistryLoadReport registry,
            long addressableObjects,
            long fingerprint,
            boolean proceduralEnabled,
            int generation) {

        public ContentReport {
            refusals = List.copyOf(refusals);
            Objects.requireNonNull(registry, "registry");
        }
    }

    /**
     * What diagnostics report about content: what is admitted, what the planner and its cache have
     * done, and what the last interest query cost.
     *
     * @param types admitted types
     * @param regions admitted regions
     * @param distributions admitted distributions
     * @param curated admitted curated objects
     * @param addressableObjects the objects the distributions are expected to place
     * @param fingerprint the admitted content's digest
     * @param generation the pinned generation
     * @param proceduralEnabled whether procedural objects can be planned
     * @param cachedCells how many planned cells are held
     * @param cacheCapacity the most that will be held, 0 when there is no planner
     * @param cacheHits asks answered from the cache
     * @param cacheMisses asks that planned a cell
     * @param lastCellsVisited cells the last interest query visited
     * @param cellCapHits queries that stopped at the cell cap
     * @param contentRevision how many times content has been installed
     */
    public record ContentStats(
            int types,
            int regions,
            int distributions,
            int curated,
            long addressableObjects,
            long fingerprint,
            int generation,
            boolean proceduralEnabled,
            int cachedCells,
            int cacheCapacity,
            long cacheHits,
            long cacheMisses,
            int lastCellsVisited,
            long cellCapHits,
            long contentRevision) {
    }

    /**
     * Apply a content pack over what boot loaded, with everything {@code space-objects.dat} held (ADR-0109 D8,
     * schema 3): the object state, the discoveries and the vessel bindings. Every record is kept, a binding for a
     * vessel that is no longer declared and a discovery of an object that is no longer declared included; they are
     * inert, counted and reported. Restoring a discovery is not discovering it: nobody is sent anything for it.
     *
     * @param contents what the pack and operator file declare, overlaid
     * @param newPin the world's pinned seed and generation
     * @param states the object state records the world saved, empty for a world with none
     * @param savedDiscoveries the discoveries the world saved
     * @param savedBindings the vessel bindings the world saved
     * @param tick the server tick
     * @return what was admitted, refused and quarantined
     * @throws IllegalStateException when called before {@link #boot} or twice
     */
    public ContentReport applyContent(ContentContents contents, ObjectsPin newPin, List<ObjectState> states,
            List<Discovery> savedDiscoveries, List<VesselBinding> savedBindings, TickStamp tick) {
        Objects.requireNonNull(contents, "contents");
        Objects.requireNonNull(newPin, "newPin");
        Objects.requireNonNull(states, "states");
        Objects.requireNonNull(savedDiscoveries, "savedDiscoveries");
        Objects.requireNonNull(savedBindings, "savedBindings");
        Objects.requireNonNull(tick, "tick");
        requireBooted();
        if (pin != null) {
            throw new IllegalStateException("content is already applied; reload it instead");
        }
        this.pin = newPin;
        stateTable.setDurable(newPin.durable());
        stateTable.restore(states);
        discoveries.restore(savedDiscoveries);
        vessels.restore(savedBindings);
        return install(contents, Optional.empty(), 0);
    }

    /**
     * Replace the content, validated whole before anything live changes.
     *
     * <p>The catalog, the planner and a trial load of the registry are all built first. If what the
     * operator <i>declared</i> contains something and none of it is admitted, the previous content
     * stays, so a typo in an operator file cannot wipe the sky. The test is over the operator's own
     * elements, not over {@code contents}: that is the pack with the operator's file laid over it, and
     * the pack's own elements are always admitted, so a guard that counted them could never fire. A
     * file that declares nothing is not a mistake, and applies, which returns to the pack alone. An
     * element the parser dropped was declared too, and counts as declared and not admitted: a file whose
     * every element was dropped is a mistake, not an empty file.
     * Otherwise the content is swapped in at once, and the content revision and registry revision both
     * grow, so the next {@link #observe} for every observer sends.
     *
     * @param contents what the pack and operator file declare, overlaid
     * @param declared the operator's own elements, a subset of {@code contents}: what the guard counts
     * @param droppedElements how many of the operator's elements the parser dropped before they got here
     * @param tick the server tick
     * @return what was admitted and refused, with {@code applied} false when nothing changed
     * @throws IllegalStateException when content has not been applied yet
     */
    public ContentReport reloadContent(ContentContents contents, ContentContents declared, int droppedElements,
            TickStamp tick) {
        Objects.requireNonNull(contents, "contents");
        Objects.requireNonNull(declared, "declared");
        if (droppedElements < 0) {
            throw new IllegalArgumentException("droppedElements must not be negative, got " + droppedElements);
        }
        Objects.requireNonNull(tick, "tick");
        requireBooted();
        if (pin == null) {
            throw new IllegalStateException("content has not been applied; apply it before reloading");
        }
        return install(contents, Optional.of(declared), droppedElements);
    }

    /**
     * Build everything first, then change what is live. Nothing before {@code contentInterest.install}
     * touches live state, and what follows it only assigns the results of work that has already
     * succeeded, so a failure cannot leave the registry, the appearances, the catalog and the interest
     * out of step with one another.
     */
    private ContentReport install(ContentContents contents, Optional<ContentContents> declared,
            int droppedElements) {
        SpaceContents current = contents();
        RegistryMerge.Merged merged = RegistryMerge.merge(
                current.systems(), current.bodies(), contents.systems(), contents.bodies());
        Set<CelestialKey> bodyKeys = new HashSet<>();
        merged.bodies().forEach(body -> bodyKeys.add(body.key()));
        SlabBand band = SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest);
        ContentCatalog.Admission admission = ContentCatalog.admit(contents, layout, bodyKeys, band,
                blockVocabulary);
        ContentCatalog newCatalog = admission.catalog();
        List<ContentCatalog.Refusal> refusals = new ArrayList<>(admission.refusals());
        SpaceResult<ObjectPlanner> created = ObjectPlanner.create(pin.spaceSeed(), pin.generation(), newCatalog);
        if (!created.isAvailable()) {
            refusals.add(new ContentCatalog.Refusal("generation", new CelestialKey("voidcraft", "g" + pin.generation()),
                    SpaceFaultCode.GENERATION_UNSUPPORTED, "procedural placement is off: "
                            + created.fault().orElseThrow().detail().orElse("unsupported generation")));
        }
        CelestialRegistry trial = new CelestialRegistry(registryLimits);
        RegistryLoadReport trialReport = trial.load(merged.systems(), merged.bodies());
        if (declared.isPresent() && nothingDeclaredWasAdmitted(declared.get(), droppedElements, trial, newCatalog)) {
            return new ContentReport(false, refusals, trialReport, 0L, 0L,
                    plannedCells.isPresent(), pin.generation());
        }
        Optional<ObjectPlanner> newPlanner = created.isAvailable() ? Optional.of(created.orElseThrow())
                : Optional.empty();
        Optional<PlannedCells> cells = newPlanner.map(
                built -> new PlannedCells(built, newCatalog.limits().plannedCellCache()));

        contentInterest.install(newCatalog, cells);
        activation.install(newCatalog);
        vessels.install(newCatalog.vessels());
        RegistryLoadReport loaded = registry.reload(merged.systems(), merged.bodies());
        appearances.replace(contents.appearances());
        VisualClearance.Admission clearance = VisualClearance.admit(contents.looks(), registry, layout,
                newCatalog.regions(), newCatalog.curated(), keepClear);
        looks.replace(clearance.looks());
        lookRefusals = clearance.refusals();
        refusals.addAll(clearance.refusals());
        this.catalog = Optional.of(newCatalog);
        this.planner = newPlanner;
        this.plannedCells = cells;
        return new ContentReport(true, refusals, loaded, newCatalog.addressableObjects(), newCatalog.fingerprint(),
                cells.isPresent(), pin.generation());
    }

    /** Whether the operator declared something and every bit of it was refused. */
    private static boolean nothingDeclaredWasAdmitted(ContentContents declared, int droppedElements,
            CelestialRegistry trial, ContentCatalog admitted) {
        long declaredCount = (long) declared.systems().size() + declared.bodies().size() + declared.types().size()
                + declared.regions().size() + declared.distributions().size() + declared.curated().size()
                + droppedElements;
        if (declaredCount == 0L) {
            return false;
        }
        Set<CelestialKey> distributions = new HashSet<>();
        admitted.distributions().forEach(distribution -> distributions.add(distribution.key()));
        Set<CelestialKey> curated = new HashSet<>();
        admitted.curated().forEach(object -> curated.add(object.key()));
        long admittedCount = declared.systems().stream()
                        .filter(system -> trial.system(system.key()).isPresent()).count()
                + declared.bodies().stream().filter(body -> trial.body(body.key()).isPresent()).count()
                + declared.types().stream().filter(type -> admitted.type(type.key()).isPresent()).count()
                + declared.regions().stream().filter(region -> admitted.region(region.key()).isPresent()).count()
                + declared.distributions().stream().filter(distribution -> distributions.contains(distribution.key()))
                        .count()
                + declared.curated().stream().filter(object -> curated.contains(object.key())).count();
        return admittedCount == 0L;
    }

    /**
     * One object near an observer, as diagnostics show it.
     *
     * @param key the object's key
     * @param kind its class, in lower case
     * @param distanceMetres how far it is from the observer
     * @param angularRadiusRadians how big it looks from there
     * @param lod the level of detail that size earns, empty below the visibility floor
     * @param projected whether the observer's sky holds it right now
     * @param note why it is or is not told to this observer
     */
    public record NearbyObject(
            CelestialKey key,
            String kind,
            double distanceMetres,
            double angularRadiusRadians,
            Optional<SpaceLod> lod,
            boolean projected,
            String note) {

        public NearbyObject {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(lod, "lod");
            Objects.requireNonNull(note, "note");
        }
    }

    /**
     * The content objects around a position, nearest first, with what each looks like from there and
     * whether it is told to an observer standing there (ADR-0109 D5). It reads the same planner, cache
     * and interest a real observer's sky is built from, so it cannot disagree with what is sent.
     *
     * @param at the observer's world position
     * @param radiusMetres how far to look
     * @param limit the most objects to return
     * @param tick the server tick, for the celestial part of the sky it compares against
     * @param asPlayer the player asking, whose discoveries and aboard ship decide what is "told to this observer";
     *     empty for a console, which has discovered nothing and is aboard nothing
     * @param aboard the ship that player is aboard, if any
     * @return the objects and whether the list is incomplete; empty before content is applied
     */
    public NearbyReport objectsNear(WorldPoint at, int radiusMetres, int limit, long tick,
            Optional<ActorKey> asPlayer, Optional<ShipKey> aboard) {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(asPlayer, "asPlayer");
        Objects.requireNonNull(aboard, "aboard");
        Visibility visibility = asPlayer.map(player -> Visibility.of(discoveries, player, aboard))
                .orElse(Visibility.NONE);
        return catalog.map(content -> ContentInspector.objectsNear(inspectionState(), content, at, radiusMetres,
                limit, tick, visibility)).orElse(new NearbyReport(List.of(), false));
    }

    /**
     * The block-built stations and derelicts around a position, nearest first (ADR-0152 Amendment 22): what a
     * transporter may choose to beam to. Each is the effective object, as the record table has it, so a moved or
     * modified one is reported where it stands.
     *
     * @param at where to look from
     * @param radiusMetres how far, to an object's centre
     * @param limit the most to return
     * @return the structures, nearest first; empty before content is applied
     */
    public List<SpaceObject> structuresNear(WorldPoint at, int radiusMetres, int limit) {
        Objects.requireNonNull(at, "at");
        if (catalog.isEmpty() || limit < 1 || radiusMetres < 1) {
            return List.of();
        }
        ContentCatalog content = catalog.orElseThrow();
        List<SpaceObject> found = new ArrayList<>();
        java.util.function.Consumer<SpaceObject> consider = planned -> {
            if (planned.contentClass() != dev.voidcraft.model.content.ContentClass.STATION
                    && planned.contentClass() != dev.voidcraft.model.content.ContentClass.DERELICT) {
                return;
            }
            if (content.isDisabled(planned.type())) {
                return;
            }
            SpaceObject effective = activation.effective(planned);
            if (effective.position().distanceTo(at) <= radiusMetres) {
                found.add(effective);
            }
        };
        contentInterest.proceduralObjectsWithin(at, radiusSectors, radiusMetres).objects().forEach(consider);
        ObjectPlanner.curated(content).forEach(consider);
        found.sort(Comparator.comparingDouble((SpaceObject object) -> object.position().distanceTo(at))
                .thenComparing(object -> object.key().toString()));
        return found.size() > limit ? List.copyOf(found.subList(0, limit)) : List.copyOf(found);
    }

    /**
     * The space objects a ship's survey pass may read near her (plan 8.2, ADR-0184 D1): every class but a vessel,
     * whose ship the sensor sweep reads instead, and none of a disabled type. Bounded twice: the procedural walk by
     * the observers' cell budget, and the answer by {@code limit}.
     *
     * @param at where she is
     * @param radiusMetres her instruments' farthest reach
     * @param limit the most objects to return
     * @return the objects, nearest first
     */
    public List<SpaceObject> surveyCandidates(WorldPoint at, int radiusMetres, int limit) {
        Objects.requireNonNull(at, "at");
        if (catalog.isEmpty() || limit < 1 || radiusMetres < 1) {
            return List.of();
        }
        ContentCatalog content = catalog.orElseThrow();
        List<SpaceObject> found = new ArrayList<>();
        java.util.function.Consumer<SpaceObject> consider = planned -> {
            if (planned.contentClass() == dev.voidcraft.model.content.ContentClass.VESSEL
                    || content.isDisabled(planned.type())) {
                return;
            }
            SpaceObject effective = activation.effective(planned);
            if (effective.position().distanceTo(at) <= radiusMetres) {
                found.add(effective);
            }
        };
        contentInterest.proceduralObjectsWithin(at, radiusSectors, radiusMetres).objects().forEach(consider);
        ObjectPlanner.curated(content).forEach(consider);
        found.sort(Comparator.comparingDouble((SpaceObject object) -> object.position().distanceTo(at))
                .thenComparing(object -> object.key().toString()));
        return found.size() > limit ? List.copyOf(found.subList(0, limit)) : List.copyOf(found);
    }

    /**
     * Holds a structure realized as a transporter's destination (ADR-0152 Amendment 22, cause
     * {@code TRANSPORT_DESTINATION}).
     *
     * @param object the structure
     * @param untilTick the last tick it is wanted for
     */
    public void demandDestination(SpaceObject object, long untilTick) {
        activation.demandDestination(object, untilTick);
    }

    /**
     * @param key a structure
     * @return whether it is built and resident now, so a transport may land in it
     */
    public boolean structureReady(CelestialKey key) {
        return activation.ready(key);
    }

    /**
     * What a look around found.
     *
     * @param objects the objects, nearest first
     * @param incomplete whether the walk ran out of cells before it had seen everything in range, so the
     *     farthest objects are missing
     */
    public record NearbyReport(List<NearbyObject> objects, boolean incomplete) {

        public NearbyReport {
            objects = List.copyOf(objects);
        }
    }

    /**
     * A planet's authoritative body frame in the space dimension at one tick (Issue #39): its world centre, its
     * analytic orbital velocity (never a difference of metre-rounded positions), its spin, and its drawn half-extent
     * and atmosphere in world metres from its admitted look. Empty when the body is unknown, unplaced, or has no
     * anchored ancestor. A moon's velocity includes its planet's (ADR-0176 D5a).
     *
     * @param key the body
     * @param dimension the space dimension the frame is expressed in
     * @param tick the server tick
     * @return the frame and extents
     */
    public Optional<PlanetGeometry> planetGeometry(CelestialKey key, DimensionKey dimension, long tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Optional<CelestialBody> found = registry.body(key);
        if (found.isEmpty() || found.orElseThrow().orbit().isEmpty()) {
            return Optional.empty();
        }
        CelestialBody body = found.orElseThrow();
        OrbitElements orbit = body.orbit().orElseThrow();
        Optional<SystemDescriptor> system = registry.system(body.system());
        SpaceResult<WorldPoint> centre = registry.worldPositionOf(key, tick, layout);
        if (system.isEmpty() || !centre.isAvailable()) {
            return Optional.empty();
        }
        long compression = system.orElseThrow().metresPerWorldMetre();
        BodyLook look = looks.of(key, body.kind());
        double radius = (double) look.drawnRadiusMetres(body.radiusMetres()) / compression;
        double atmosphere = radius * look.atmosphereThicknessPermille() / 1_000.0;
        Optional<WorldVector> velocity = orbitalVelocity(body, tick, compression, 0);
        if (velocity.isEmpty()) {
            return Optional.empty();
        }
        var frame = dev.voidcraft.domain.planet.PlanetTransforms.spinningFrame(
                key, dimension, tick, centre.orElseThrow(), velocity.orElseThrow(), look);
        return Optional.of(new PlanetGeometry(frame, radius, atmosphere));
    }

    /**
     * An upper bound on how fast a body's centre moves through the space dimension, in world metres a second
     * (ADR-0181): the sum of the circular-orbit speeds along its parent chain down to an anchored body. Every orbit is
     * circular, so each term is that orbit's exact speed and their sum bounds the vector sum at every tick. The
     * interception solver steps its scan by this bound, so it can never step over the moment a body reaches a point.
     * Empty for an unknown or unplaced body.
     *
     * @param key the body
     * @return the bound
     */
    public java.util.OptionalDouble centreSpeedBound(CelestialKey key) {
        Objects.requireNonNull(key, "key");
        Optional<CelestialBody> found = registry.body(key);
        double bound = 0;
        for (int depth = 0; found.isPresent() && depth <= 4; depth++) {
            CelestialBody body = found.orElseThrow();
            if (body.isAnchored()) { return java.util.OptionalDouble.of(bound); }
            if (body.orbit().isEmpty()) { return java.util.OptionalDouble.empty(); }
            OrbitElements orbit = body.orbit().orElseThrow();
            Optional<SystemDescriptor> system = registry.system(body.system());
            if (system.isEmpty()) { return java.util.OptionalDouble.empty(); }
            bound += ((double) orbit.radiusMetres() / system.orElseThrow().metresPerWorldMetre())
                    * (2 * StrictMath.PI * 20 / orbit.periodTicks());
            found = registry.body(orbit.parent());
        }
        return java.util.OptionalDouble.empty();
    }

    /**
     * A body's analytic velocity in world metres a second: its own orbit's plus its parent's, down to an anchored body
     * (ADR-0176 D5a: a moon's frame follows its planet). Empty for an unknown or unplaced parent, or a chain deeper
     * than any real system's.
     */
    private Optional<WorldVector> orbitalVelocity(CelestialBody body, long tick, long compression, int depth) {
        if (body.isAnchored()) {
            return Optional.of(new WorldVector(0, 0, 0));
        }
        if (body.orbit().isEmpty() || depth > 4) {
            return Optional.empty();
        }
        OrbitElements orbit = body.orbit().orElseThrow();
        Optional<CelestialBody> parent = registry.body(orbit.parent());
        if (parent.isEmpty()) {
            return Optional.empty();
        }
        return orbitalVelocity(parent.orElseThrow(), tick, compression, depth + 1).map(parentVelocity ->
                dev.voidcraft.domain.planet.PlanetTransforms.orbitVelocity(orbit, tick, compression, parentVelocity));
    }

    /**
     * One body's frame and drawn extents in world metres.
     *
     * @param frame the body frame at the tick
     * @param radiusMetres the drawn cube's half-extent
     * @param atmosphereMetres the drawn atmosphere's thickness above a face
     */
    public record PlanetGeometry(dev.voidcraft.model.planet.PlanetFrames.BodyFrame frame, double radiusMetres,
            double atmosphereMetres) {
        public PlanetGeometry {
            Objects.requireNonNull(frame, "frame");
        }
    }

    /**
     * What the server knows about one key: a region, a type, a curated object, or a procedural object
     * (planned afresh from the pin, never invented), with its distance and level of detail from a
     * position, and an explanation when the key does not name anything.
     *
     * @param key the key to look up
     * @param from where the observer is, for distance and level of detail
     * @param tick the server tick
     * @return display lines; never empty
     */
    public List<String> inspect(CelestialKey key, WorldPoint from, long tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(from, "from");
        return catalog.map(content -> ContentInspector.inspect(inspectionState(), content, key, from))
                .orElse(List.of("space content is not running"));
    }

    /**
     * Every celestial body as the sky draws it (Issue #40's diagnostics), for {@code space bodies}: where it is,
     * how it is turned and at what game time, what it would look like from a position and at which level of detail,
     * and whether its look was admitted or refused, with the reason. It reads the registry and the look table and
     * changes nothing.
     *
     * @param from where the observer is
     * @param tick the server tick
     * @return display lines, one body per line
     */
    public List<String> bodyReport(WorldPoint from, long tick) {
        Objects.requireNonNull(from, "from");
        List<String> lines = new ArrayList<>();
        lines.add("celestial bodies at tick " + tick + ", seen from (" + Math.round(from.x()) + ", "
                + Math.round(from.y()) + ", " + Math.round(from.z()) + "); looks are admitted or refused by "
                + "VisualClearance, and a refused look is drawn at the true radius");
        // What the server would really tell an observer there: the sectors it considers, the visibility floor and the
        // per-sky caps all apply, so this asks the interest manager instead of re-deriving a part of its answer.
        Map<CelestialKey, CelestialProjection> told = new HashMap<>();
        SpaceResult<dev.voidcraft.domain.space.InterestSet> sky = interest.project(from, radiusSectors, tick);
        if (sky.isAvailable()) {
            for (CelestialProjection projection : sky.orElseThrow().bodies()) {
                told.put(projection.key(), projection);
            }
        }
        for (CelestialBody body : registry.bodies()) {
            lines.add(bodyLine(body, from, tick, told.get(body.key())));
        }
        for (ContentCatalog.Refusal refusal : lookRefusals) {
            lines.add("look refused: " + refusal.key() + " " + refusal.code() + ": " + refusal.detail());
        }
        return lines;
    }

    private String bodyLine(CelestialBody body, WorldPoint from, long tick, CelestialProjection sent) {
        BodyLook look = looks.of(body.key(), body.kind());
        String declared = looks.all().containsKey(body.key()) ? "look admitted" : lookRefusals.stream()
                .anyMatch(refusal -> refusal.key().equals(body.key())) ? "look REFUSED, drawn at the true radius"
                : "no look declared, plain";
        StringBuilder line = new StringBuilder(body.key().toString()).append(" ").append(body.kind())
                .append(" ").append(look.category().id()).append(" (").append(declared).append("): ");
        SpaceResult<WorldPoint> at = registry.worldPositionOf(body.key(), tick, layout);
        if (!at.isAvailable()) {
            return line.append("not placeable in the space dimension at this tick").toString();
        }
        WorldPoint centre = at.orElseThrow();
        long compression = registry.system(body.system()).map(SystemDescriptor::metresPerWorldMetre).orElse(1L);
        double radius = (double) look.drawnRadiusMetres(body.radiusMetres()) / compression;
        double distance = centre.minus(from).length();
        line.append(String.format(java.util.Locale.ROOT, "frame centre (%.0f, %.0f, %.0f) m, drawn radius %.0f m",
                centre.x(), centre.y(), centre.z(), radius));
        if (look.rotationPeriodTicks() > 0) {
            double turned = 2.0 * Math.PI * (Math.floorMod(tick + look.rotationPhaseTicks(),
                    look.rotationPeriodTicks()) / (double) look.rotationPeriodTicks());
            line.append(String.format(java.util.Locale.ROOT, ", spin %d ticks a turn, tilt %d mrad, turned %.3f rad",
                    look.rotationPeriodTicks(), look.axialTiltMilliradians(), turned));
        } else {
            line.append(", does not turn");
        }
        // The wire carries the night side in steps of 25 permille, and that is what a client draws.
        line.append(String.format(java.util.Locale.ROOT, ", night %d permille (a client draws %d)",
                look.nightLightPermille(), BodyPresentation.of(look, new WorldVector(0.0, 1.0, 0.0), 0.0, 0.0,
                        Optional.empty(), 0).nightLight() * BodyLook.NIGHT_LIGHT_STEP_PERMILLE));
        if (!(distance > 0.0) || !(radius > 0.0)) {
            return line.append("; coincides with the observer").toString();
        }
        double angular = Math.atan2(radius, distance);
        line.append(String.format(java.util.Locale.ROOT, "; %.2f degrees across from here, ",
                2.0 * Math.toDegrees(angular)));
        if (sent == null) {
            line.append("NOT told to an observer there (outside the sectors the server considers, or below the "
                    + "visibility floor)");
        } else {
            line.append("told as ").append(sent.lod()).append(sent.presentation()
                    .map(presentation -> ", presented (depth rank " + presentation.depthRank() + ")")
                    .orElse(", not presented (a sky presents its seven largest)"));
        }
        return line.toString();
    }

    private ContentInspector.State inspectionState() {
        return new ContentInspector.State(layout, lodPolicy, radiusSectors, interest, contentInterest, planner,
                plannedCells, pin == null ? 0 : pin.generation(), activation, stateTable, vessels, discoveries);
    }

    /**
     * Tells admission which blocks the game has, so a vessel template naming one it lacks is refused rather than built
     * as air (Issue #414). Takes effect at the next {@link #applyContent} or {@link #reloadContent}.
     *
     * @param vocabulary whether the running game has a block
     */
    public void blockVocabulary(BlockVocabulary vocabulary) {
        this.blockVocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
    }

    /**
     * Names places outside content that no drawn body may reach, such as the match arena (ADR-0126 D1). Takes effect
     * at the next {@link #applyContent} or {@link #reloadContent}.
     *
     * @param places the places to keep clear
     */
    public void keepClear(List<VisualClearance.KeepClear> places) {
        this.keepClear = List.copyOf(Objects.requireNonNull(places, "places"));
    }

    /** @return the looks content declared that stay clear of everything, by body */
    public Map<CelestialKey, BodyLook> admittedLooks() {
        return looks.all();
    }

    /** @return the admitted content, empty until {@link #applyContent} */
    public Optional<ContentCatalog> catalog() {
        return catalog;
    }

    /** @return the world's procedural placement, empty until content is installed and when it is off */
    public Optional<ObjectPlanner> planner() {
        return planner;
    }

    /** @return how many times content has been installed: a component of every sky's coalescing key */
    public long contentRevision() {
        return contentInterest.revision();
    }

    /** @return what diagnostics report about content, empty until {@link #applyContent} */
    public Optional<ContentStats> contentStats() {
        if (catalog.isEmpty()) {
            return Optional.empty();
        }
        ContentCatalog admitted = catalog.get();
        return Optional.of(new ContentStats(admitted.types().size(), admitted.regions().size(),
                admitted.distributions().size(), admitted.curated().size(), admitted.addressableObjects(),
                admitted.fingerprint(), pin.generation(), plannedCells.isPresent(),
                plannedCells.map(PlannedCells::size).orElse(0), plannedCells.map(PlannedCells::capacity).orElse(0),
                plannedCells.map(PlannedCells::hits).orElse(0L), plannedCells.map(PlannedCells::misses).orElse(0L),
                contentInterest.lastCellsVisited(), contentInterest.cellCapHits(), contentInterest.revision()));
    }

    /**
     * ADR-0194: which galaxy each observer's sky names, by where they are.
     *
     * @param lookup which galaxy a point is in
     */
    public void useGalaxyAt(SkyProjector.GalaxyLookup lookup) {
        projector.useGalaxyAt(lookup);
    }

    /**
     * Place an observer at their authoritative position and return their sky if it needs sending, decided for
     * them (ADR-0109 D9, D11). The position first earns any discovery (every hidden anomaly whose field holds it),
     * and then the sky is projected for what this player has discovered and without the ship they are aboard, so
     * a hidden entry is never built for a player who has not found it, and a discovery is sent on the tick it is
     * made.
     *
     * @param observer the player
     * @param at where the server holds them
     * @param tick the server tick
     * @param aboard the ship the server holds them aboard, never projected to them
     * @return the sky to send, or empty when they are already up to date
     */
    public Optional<SkyProjection> observe(ActorKey observer, WorldPoint at, TickStamp tick,
            Optional<ShipKey> aboard) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(aboard, "aboard");
        requireBooted();
        observers.add(observer);
        if (!activity.placeObserver(observer, at, tick).isAvailable()) {
            // Outside the envelope: hold no sector rather than the last one, and say so once.
            activity.removeObserver(observer, tick);
            projector.forget(observer);
            positions.remove(observer);
            return omitted.add(observer) ? Optional.of(SkyProjection.omitted()) : Optional.empty();
        }
        omitted.remove(observer);
        positions.put(observer, at);
        discover(observer, at);
        return projector.project(observer, at, radiusSectors, tick.tick(),
                Visibility.of(discoveries, observer, aboard));
    }

    /** Record what a position discovers: every hidden anomaly whose field holds it, once for ever. */
    private void discover(ActorKey observer, WorldPoint at) {
        if (!contentInterest.hasAnomalies()) {
            return;
        }
        for (SpaceObject anomaly : contentInterest.anomaliesContaining(at)) {
            DiscoveryLedger.Outcome outcome = discoveries.record(observer, anomaly.key());
            if (outcome == DiscoveryLedger.Outcome.RECORDED) {
                pendingDiscoveries.add(new DiscoveryEvent(observer, anomaly.key(), outcome));
            } else if (outcome == DiscoveryLedger.Outcome.STATE_CAP
                    && reportedAtCap.add(new Discovery(observer, anomaly.key()))) {
                refusedPairs++;
                pendingDiscoveries.add(new DiscoveryEvent(observer, anomaly.key(), outcome));
            }
        }
    }

    /**
     * A crew member learned of a hidden anomaly from their ship's space sensor (plan 8.9, Q5's default): recorded
     * and announced exactly as a fly-in is, against the same durable cap.
     *
     * @param player the crew member
     * @param anomaly the anomaly the sensor found
     * @return what the ledger did
     */
    public DiscoveryLedger.Outcome discoverBySensor(ActorKey player, CelestialKey anomaly) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(anomaly, "anomaly");
        DiscoveryLedger.Outcome outcome = discoveries.record(player, anomaly);
        if (outcome == DiscoveryLedger.Outcome.RECORDED) {
            pendingDiscoveries.add(new DiscoveryEvent(player, anomaly, outcome));
        } else if (outcome == DiscoveryLedger.Outcome.STATE_CAP && reportedAtCap.add(new Discovery(player, anomaly))) {
            refusedPairs++;
            pendingDiscoveries.add(new DiscoveryEvent(player, anomaly, outcome));
        }
        return outcome;
    }

    /**
     * What a position's discovery did.
     *
     * @param player who was in the field
     * @param object the anomaly
     * @param outcome {@code RECORDED} for a new discovery, {@code STATE_CAP} for one the durable cap refused
     *     (reported once per pair per run, not every tick the player stays)
     */
    public record DiscoveryEvent(ActorKey player, CelestialKey object, DiscoveryLedger.Outcome outcome) {

        public DiscoveryEvent {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(object, "object");
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    /** @return every discovery event since the last call, oldest first */
    public List<DiscoveryEvent> drainDiscoveries() {
        List<DiscoveryEvent> drained = List.copyOf(pendingDiscoveries);
        pendingDiscoveries.clear();
        return drained;
    }

    /**
     * The push of every ion current whose field holds a point, per tick: the one question the server's push asks,
     * decided by the same test discovery uses.
     *
     * @param point a weightless player's position
     * @return the velocity change per tick, in metres per tick, summed over the fields that hold it; zero outside
     *     every field and before content is applied
     */
    public WorldVector ionAccelerationAt(WorldPoint point) {
        Objects.requireNonNull(point, "point");
        if (catalog.isEmpty()) {
            return WorldVector.ZERO;
        }
        WorldVector sum = WorldVector.ZERO;
        for (SpaceObject anomaly : contentInterest.anomaliesContaining(point)) {
            sum = sum.plus(IonCurrent.accelerationPerTick(anomaly.seed()));
        }
        return sum;
    }

    /**
     * Bind a declared vessel to a ship. The caller has checked that the ship exists.
     *
     * @param vessel the vessel's key
     * @param ship the ship's key
     * @return what happened
     */
    public VesselRegistry.Bind bindVessel(CelestialKey vessel, ShipKey ship) {
        return vessels.bind(vessel, ship);
    }

    /**
     * @param vessel the vessel's key
     * @return whether a binding was removed
     */
    public boolean unbindVessel(CelestialKey vessel) {
        return vessels.unbind(vessel);
    }

    /** @return every ship a declared vessel is bound to, which the runtime must try to resolve each pass */
    public Set<ShipKey> boundVessels() {
        return vessels.boundShips();
    }

    /** @return whether any vessel is tracked right now, so an observer's aboard ship is worth asking */
    public boolean trackingVessels() {
        return !vessels.tracked().isEmpty();
    }

    /**
     * The result of this pass's resolution of the bound ships (ADR-0109 D11). A ship outside the sector envelope
     * is not placed and so not tracked: the same rule {@link #trackShip} applies to a hull, and its binding is
     * kept.
     *
     * @param poses each resolving ship's place and extent, read through the Ship API
     * @param tick the server tick
     */
    public void trackVessels(Map<ShipKey, VesselPose> poses, TickStamp tick) {
        Objects.requireNonNull(poses, "poses");
        Objects.requireNonNull(tick, "tick");
        requireBooted();
        Map<ShipKey, VesselPose> placed = new HashMap<>();
        long outside = 0;
        for (Map.Entry<ShipKey, VesselPose> entry : poses.entrySet()) {
            if (layout.sectorOf(entry.getValue().centre()).isAvailable()) {
                placed.put(entry.getKey(), entry.getValue());
            } else {
                outside++;
            }
        }
        this.vesselsOutsideEnvelope = outside;
        vessels.update(placed);
    }

    /** @return how many bound ships the last pass found outside the envelope */
    public long vesselsOutsideEnvelope() {
        return vesselsOutsideEnvelope;
    }

    /** @return each declared vessel and each bound key that is not declared, with what the last pass found */
    public List<VesselRegistry.VesselStatus> vesselStatus() {
        return vessels.status();
    }

    /** @return every discovery, sorted, immutable: what a write persists */
    public List<Discovery> discoverySnapshot() {
        return discoveries.snapshot();
    }

    /** @return every vessel binding, sorted by key, immutable: what a write persists */
    public List<VesselBinding> vesselBindingSnapshot() {
        return vessels.snapshot();
    }

    /**
     * What diagnostics report about discoveries.
     *
     * @param records how many discoveries are recorded
     * @param noLongerDeclared how many are of an object the content no longer declares: inert, and kept
     * @param refusedAtCap how many (player, object) pairs the durable cap has refused since the server started, each
     *     counted once per connection (a player who leaves the dimension and comes back is counted again), and not
     *     once per tick they stay in the field
     * @param durableUsed how many durable records of every kind there are: object state, discoveries and bindings
     * @param durableCapacity the cap they share
     * @param byPlayer each player's discoveries, sorted by player and then key
     */
    public record DiscoveryReport(int records, int noLongerDeclared, long refusedAtCap, int durableUsed,
            int durableCapacity, Map<ActorKey, List<CelestialKey>> byPlayer) {

        public DiscoveryReport {
            byPlayer = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(byPlayer));
        }
    }

    /** @return what is discovered, by whom, and what the cap has refused */
    public DiscoveryReport discoveryReport() {
        Set<CelestialKey> declared = new HashSet<>();
        catalog.ifPresent(content -> content.curated().forEach(object -> declared.add(object.key())));
        int stale = 0;
        for (Discovery discovery : discoveries.snapshot()) {
            if (!declared.contains(discovery.object())) {
                stale++;
            }
        }
        Map<ActorKey, List<CelestialKey>> byPlayer = new java.util.LinkedHashMap<>();
        for (ActorKey player : discoveries.countsByPlayer().keySet()) {
            byPlayer.put(player, discoveries.discoveriesOf(player));
        }
        return new DiscoveryReport(discoveries.size(), stale, refusedPairs, records.used(),
                records.capacity(), byPlayer);
    }

    /**
     * An observer left the space dimension but is still connected. They are owed one omission, so
     * their client stops drawing a sky the server no longer sends; a client resets its sky only on
     * join and disconnect, and a review found a player teleported home still holding space's.
     *
     * @param observer the player
     * @param tick the server tick
     * @return the omission to send, or empty when they were not being observed
     */
    public Optional<SkyProjection> depart(ActorKey observer, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        if (!observers.contains(observer)) {
            return Optional.empty();
        }
        leave(observer, tick);
        return Optional.of(SkyProjection.omitted());
    }

    /**
     * An observer disconnected. Their next {@link #observe} is sent a full sky, which is what a
     * client that lost its state needs.
     *
     * @param observer the player
     * @param tick the server tick
     */
    public void leave(ActorKey observer, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(tick, "tick");
        observers.remove(observer);
        omitted.remove(observer);
        positions.remove(observer);
        reportedAtCap.removeIf(refused -> refused.player().equals(observer));
        activity.removeObserver(observer, tick);
        projector.release(observer);
    }

    /**
     * Record where a hull in the space dimension is. A hull outside the envelope holds no sector.
     *
     * @param ship the hull
     * @param at its world anchor
     * @param tick the server tick
     */
    public void trackShip(ShipKey ship, WorldPoint at, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(tick, "tick");
        requireBooted();
        ships.add(ship);
        if (activity.placeShip(ship, at, tick).isAvailable()) {
            anchors.put(ship, at);
        } else {
            activity.removeShip(ship, tick);
            anchors.remove(ship);
        }
    }

    /**
     * Release every tracked hull that is not in {@code present}: unloaded, destroyed, or moved out
     * of the space dimension.
     *
     * @param present the hulls still in the dimension this tick
     * @param tick the server tick
     */
    public void retainShips(Set<ShipKey> present, TickStamp tick) {
        Objects.requireNonNull(present, "present");
        Objects.requireNonNull(tick, "tick");
        for (ShipKey ship : List.copyOf(ships)) {
            if (!present.contains(ship)) {
                ships.remove(ship);
                anchors.remove(ship);
                activity.removeShip(ship, tick);
            }
        }
    }

    /**
     * Advance sector dormancy.
     *
     * @param tick the server tick
     * @return what activated, what went dormant, and whether a budget was exceeded
     */
    public SectorTickResult tick(TickStamp tick) {
        requireBooted();
        return activity.tick(tick);
    }

    /**
     * Everything activation does each tick (ADR-0109 D6, D7): decide, every few ticks, which objects near a
     * player or a hull to hold, and every tick renew the tickets that are due and run the placer. What is held is
     * decided from the positions {@link #observe} and {@link #trackShip} were last given, so nothing here reads a
     * client; where no block is placed is decided from every player in the dimension, which is not the same set:
     * a player whose sky threw, or who is outside the envelope, is not an observer for a while (review m-e).
     *
     * @param tick the server tick
     * @param world the world to keep resident and write to
     * @param everyone where every player in the space dimension is this tick, whether or not they are observed
     */
    public void contentTick(TickStamp tick, RealizationWorld world, List<WorldPoint> everyone) {
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(everyone, "everyone");
        requireBooted();
        if (catalog.isEmpty()) {
            return;
        }
        activation.tick(tick.tick(), List.copyOf(positions.values()), List.copyOf(anchors.values()),
                List.copyOf(everyone), world);
    }

    /**
     * @return whether something in activation threw and has not worked since (a pass, or a held object's ticket
     *     renewal); see {@link ActivationManager#failing}
     */
    public boolean activationFailing() {
        return activation.failing();
    }

    /**
     * A player changed a block. If it is inside the footprint of an object that has begun and nobody had
     * touched, the object is marked modified.
     *
     * @param x the block's {@code x}
     * @param y the block's {@code y}
     * @param z the block's {@code z}
     * @return the objects newly marked
     */
    public List<CelestialKey> touchBlock(int x, int y, int z) {
        return catalog.isEmpty() ? List.of() : activation.touch(x, y, z);
    }

    /** @return every object state record, sorted by key, immutable: what a write persists */
    public List<ObjectState> stateSnapshot() {
        return stateTable.snapshot();
    }

    /**
     * @return a number that grows with every change to the object state, the discoveries or the bindings, so a
     *     caller knows to write the file
     */
    public long stateVersion() {
        return stateTable.version() + discoveries.version() + vessels.version();
    }

    /** @return what diagnostics report about activation, empty until {@link #applyContent} */
    public Optional<ActivationSnapshot> activity() {
        return catalog.map(unused -> activation.snapshot());
    }

    /** @return every activation event since the last call, oldest first */
    public List<ActivationEvent> drainActivationEvents() {
        return activation.drainEvents();
    }

    /**
     * What an audit of one object found.
     *
     * @param found whether the key names an object in the content
     * @param note what to tell the asker when there is no audit
     * @param record the object's state record, if realization has begun
     * @param audit how much of the object the world holds, when it could be counted
     */
    public record AuditReport(boolean found, String note, Optional<ObjectState> record,
            Optional<StructureAudit.Audit> audit) {

        public AuditReport {
            Objects.requireNonNull(note, "note");
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(audit, "audit");
        }
    }

    /**
     * Compare one object's blueprint with the world, read only (ADR-0109 D7): how many of the blocks it should
     * have are there. It is what lets "its blocks appear" and "a restart keeps it exactly" be decided from the
     * world and not from a flag.
     *
     * @param key the object's key
     * @param world the world to compare with
     * @param maxCells refuse an object whose box has more cells than this
     * @return what was found
     */
    public AuditReport audit(CelestialKey key, RealizationWorld world, long maxCells) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(world, "world");
        if (catalog.isEmpty()) {
            return new AuditReport(false, "space content is not running", Optional.empty(), Optional.empty());
        }
        Optional<SpaceObject> object = ContentInspector.find(inspectionState(), catalog.get(), key);
        if (object.isEmpty()) {
            return new AuditReport(false, "no such object: " + key, Optional.empty(), Optional.empty());
        }
        Optional<ObjectState> record = stateTable.get(key);
        if (record.isEmpty()) {
            return new AuditReport(true, "realization has not begun, so there is nothing to compare",
                    Optional.empty(), Optional.empty());
        }
        if (!world.holdsBand(catalog.get().band())) {
            // Counting would report every cell the dimension cannot hold as missing, which names the wrong problem.
            return new AuditReport(true, "the dimension cannot hold " + catalog.get().band().describe()
                    + ", so none of the object can have been built and there is nothing to compare", record,
                    Optional.empty());
        }
        ContentType type = catalog.get().type(object.get().type()).orElseThrow();
        ObjectState state = record.get();
        Optional<String> cannotBuild = Blueprints.refusal(type.contentClass(), state.radiusMetres());
        if (cannotBuild.isPresent()) {
            return new AuditReport(true, "the object cannot be built, so there is nothing to compare: "
                    + cannotBuild.get(), record, Optional.empty());
        }
        StructureAudit.Audit audit = StructureAudit.audit(
                Blueprints.of(type.contentClass(), key, state.seed(), state.radiusMetres()), state.centreX(),
                state.centreY(), state.centreZ(), world, maxCells, catalog.get().band());
        return new AuditReport(true, audit.refused() ? "the object's box is over the limit of " + maxCells + " cells"
                : "", record, Optional.of(audit));
    }

    /**
     * The celestial registry, for navigation to read (ADR-0169 D2): its catalog is built from it and its routes are
     * planned over its pure ephemeris. Read only, on the server thread; nothing but this service writes it.
     *
     * @return the registry
     */
    public CelestialRegistry registry() {
        requireBooted();
        return registry;
    }

    /** @return what a world save should hold now */
    public SpaceContents contents() {
        requireBooted();
        // Refused systems and quarantined bodies are written back with the admitted ones: a save is
        // built from what the registry holds, and dropping them would delete an operator's content
        // on the first save after the load that refused it (ADR-0025 D8).
        List<SystemDescriptor> systems = new ArrayList<>(registry.systems());
        systems.addAll(registry.refusedSystems());
        List<CelestialBody> bodies = new ArrayList<>(registry.bodies());
        bodies.addAll(registry.quarantinedBodies());
        return new SpaceContents(systems, bodies, transitions.unsettled());
    }

    /**
     * @param observer a player
     * @return the sector the server holds them in, empty when they are outside the envelope or
     *     not observed
     */
    public Optional<SectorIndex> sectorOfObserver(ActorKey observer) {
        return activity.sectorOfObserver(observer);
    }

    /** @return how many players are observed */
    public int observers() {
        return observers.size();
    }

    /** @return how many hulls are tracked */
    public int trackedShips() {
        return ships.size();
    }

    /** @return how many sectors are active */
    public int activeSectors() {
        return activity.activeSectors().size();
    }

    /** @return the registry revision a sky is built from */
    public long registryRevision() {
        return registry.revision();
    }

    /** @return the lattice this service runs under, which a save must match */
    public SectorLayout layout() {
        return layout;
    }

    private void requireBooted() {
        if (!booted) {
            throw new IllegalStateException("space has not been booted");
        }
    }
}
