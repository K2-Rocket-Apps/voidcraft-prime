package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.Blueprints;
import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Activation, realization and the tickets that hold them (ADR-0109 D6, D7): which objects near a player or a
 * hull are made real, how many may be, and what holds their chunks.
 *
 * <p><b>Triggers.</b> A player within the object's activation range of its <i>edge</i>, or a hull anchor
 * within the hull range ({@link ActivationPolicy}). Once held, an object is let go only when nothing is within
 * the release range, and then after a grace of {@link ActivationPolicy#GRACE_TICKS}; coming back during either
 * holds it again. An object is one entry however many observers are near it, and carries one job and one set of
 * tickets.
 *
 * <p><b>Protection beats the cap.</b> An object is <i>protected</i> while an observer is within its activation
 * range. A protected object is never evicted. At the cap a new demand is deferred, nearest first and then by
 * key; only an object held by hysteresis or grace may be evicted to make room for a protected demand, the one
 * unprotected the longest first and then by key, and only if evicting them makes room at all. Every deferral and
 * eviction is an {@link ActivationEvent} with its cause, and a deferral is one event, not one a pass.
 *
 * <p><b>Realization.</b> Admitting an object records the geometry it is built at ({@link ObjectStateTable}),
 * queues a {@link PlacementJob} through the {@link BudgetedPlacer}, and renews a ticket on each chunk of its
 * footprint about once a second; releasing an object just stops renewing, and the tickets lapse. An object whose
 * record says it was realized in an earlier run is verified once, air only, the first time it is held after a
 * boot (a crash can lose chunks the file says were built). One a player touched is not verified, because air only
 * cannot tell a block a player mined from one a crash lost, but its chunks are checked: a chunk of it with none of
 * the blocks its blueprint wants standing is one the crash lost, and is refilled; anything else is the player's.
 *
 * <p>The geometry of a tracked or recorded object is always its record's, so an edit to a type's radius range
 * cannot move or resize what stands.
 *
 * <p><b>One object never stops the others.</b> Whatever can say no (the cap, the record cap, a radius the class
 * cannot be built at) and whatever can throw (making the blueprint) is settled before a record is begun, an
 * object evicted or an entry registered; an object that cannot be admitted is {@code DEFERRED} with
 * {@link ActivationCause#ADMISSION_REFUSED} and its reason, once, and the pass goes on. {@link #tick} runs the
 * placer and the ticket renewals even when the pass threw.
 *
 * <p>Thread ownership: the server game thread.
 */
public final class ActivationManager implements RealizationView {

    private static final String OCCUPIED_DETAIL =
            "a player or hull is where its next blocks go; waiting for them to move";
    private static final int MAX_SUPPRESSED_FAILURES = 8;
    private static final int RECENT_EVENTS = 64;
    private static final int UNDRAINED_EVENTS = 1_024;

    /** The farthest an object's edge can be from an observer and still matter: a hull's release range. */
    private static final long MAX_REACH = (long) ContentLimits.CEILING_ACTIVATION_RANGE_METRES
            + ActivationPolicy.HULL_MARGIN_METRES + ActivationPolicy.HYSTERESIS_METRES;

    private static final class Entry {

        final SpaceObject object;
        final ContentType type;
        ActivationState state;
        ActivationCause cause;
        String detail = "";
        long since;
        long unprotectedSince = -1L;
        long releaseAt = -1L;
        int chunks;
        int residentChunks;
        long lastRenewed = -1L;
        boolean working;
        boolean verifying;
        boolean repairing;
        boolean occupiedToldThisBuild;
        ActivationCause trigger = ActivationCause.PLAYER_RANGE;
        BudgetedPlacer.JobStatus jobStatus = BudgetedPlacer.JobStatus.RUNNING;
        boolean protectedNow;
        double nearestEdge = Double.MAX_VALUE;

        Entry(SpaceObject object, ContentType type) {
            this.object = object;
            this.type = type;
        }

        boolean held() {
            return state == ActivationState.ACTIVATING || state == ActivationState.ACTIVE
                    || state == ActivationState.RELEASING;
        }
    }

    /** How near the observers are to one object. */
    private record Proximity(boolean inRange, boolean holding, ActivationCause source, double nearest) {
    }

    /** An object a transporter has chosen as its destination, held until a tick (ADR-0152 Amendment 22). */
    private record Destination(SpaceObject object, long until) {
    }

    private final Map<CelestialKey, Destination> destinations = new LinkedHashMap<>();

    /** An object that is wanted: something is within its activation range and it is not held. */
    private record Demand(SpaceObject object, ContentType type, Proximity proximity, Entry deferred) {
    }

    private final ObjectIndex index;
    private final ObjectStateTable table;
    private final BlueprintFactory blueprints;
    private final BudgetedPlacer placer;
    private final Map<CelestialKey, Entry> entries = new HashMap<>();
    private final Set<CelestialKey> verified = new HashSet<>();
    /** For an object whose repair was cut short: the chunks it had found lost and not finished refilling. */
    private final Map<CelestialKey, Set<Long>> pendingRepairs = new HashMap<>();
    /** Objects whose build threw, with why: not admitted again until a reload. */
    private final Map<CelestialKey, String> failedBuilds = new HashMap<>();
    private final Map<ActivationCause, Long> counters = new EnumMap<>(ActivationCause.class);
    private final Deque<ActivationEvent> recent = new ArrayDeque<>();
    private final List<ActivationEvent> undrained = new ArrayList<>();
    /** What the placer is told each tick: who to serve first, and where players and hulls are. */
    private final class Serving implements BudgetedPlacer.Policy {

        /**
         * Who the placer serves first: an object an observer is within range of before one held only by hysteresis
         * or grace, then the nearer, then the lower key, so a small object a player has just come to is not left
         * behind a huge one that was queued first. A pure function of what the passes recorded, hence
         * deterministic.
         */
        @Override
        public Comparator<CelestialKey> order() {
            return (first, second) -> {
                Entry a = entries.get(first);
                Entry b = entries.get(second);
                if (a == null || b == null) {
                    return Boolean.compare(a == null, b == null);
                }
                if (a.protectedNow != b.protectedNow) {
                    return a.protectedNow ? -1 : 1;
                }
                int byDistance = Double.compare(a.nearestEdge, b.nearestEdge);
                return byDistance != 0 ? byDistance : first.toString().compareTo(second.toString());
            };
        }

        @Override
        public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            return keepOut.within(minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    private final BudgetedPlacer.Policy servingOrder = new Serving();

    /** Where no block is placed: round each player and hull, as of the positions this tick was given. */
    private KeepOut keepOut = KeepOut.of(List.of(), List.of());
    private ContentCatalog catalog = ContentCatalog.empty();
    private Set<CelestialKey> simulated = Set.of();
    private long simulatedVersion;
    private long renewalSets;
    private long lastTick;
    private long lastPass = Long.MIN_VALUE;
    private boolean passFailing;
    /** The held objects whose last ticket renewal threw, until one works or the object is let go. */
    private final Set<CelestialKey> renewalFailing = new HashSet<>();

    /**
     * @param index finds the objects near a point
     * @param table the durable records, which this manager begins, completes and touches
     * @param blueprints makes what an object is built to
     */
    public ActivationManager(ObjectIndex index, ObjectStateTable table, BlueprintFactory blueprints) {
        this.index = Objects.requireNonNull(index, "index");
        this.table = Objects.requireNonNull(table, "table");
        this.blueprints = Objects.requireNonNull(blueprints, "blueprints");
        this.placer = new BudgetedPlacer(ContentLimits.standard().realizationBlocksPerTick());
    }

    /**
     * Take the content's caps and types, now and after every reload. A lowered cap takes effect at the next
     * pass, by evicting objects nothing protects.
     *
     * @param newCatalog the admitted content
     */
    public void install(ContentCatalog newCatalog) {
        this.catalog = Objects.requireNonNull(newCatalog, "newCatalog");
        failedBuilds.clear();
        ContentLimits limits = newCatalog.limits();
        placer.setBlocksPerTick(limits.realizationBlocksPerTick());
        table.setCapacity(limits.durableStateRecords());
    }

    @Override
    public SpaceObject effective(SpaceObject planned) {
        return table.effective(planned);
    }

    @Override
    public boolean simulated(CelestialKey key) {
        return simulated.contains(key);
    }

    @Override
    public long version() {
        // What a sky shows of an object is whether it is SIMULATED and where it stands. A record begun, finished or
        // touched changes neither (a finished one changes the simulated set, which is counted there), so none of
        // them makes every observer's sky be sent again (review M5).
        return simulatedVersion + table.geometryVersion();
    }

    /**
     * One server tick of activation: an activation pass every {@link ActivationPolicy#PASS_INTERVAL_TICKS}
     * ticks, then, every tick, the ticket renewals and the placer. The second half runs even when the pass threw,
     * so a failure in deciding what to hold never stops the objects already held from being kept and built.
     *
     * @param tick the server tick
     * @param players the authoritative positions of the observers: the players whose sky the service tracks, which
     *     is what activates and holds objects
     * @param hulls the authoritative anchors of the hulls in the dimension
     * @param everyone the position of every player in the dimension this tick, tracked or not: a player whose sky
     *     threw, or who is outside the envelope, is not an observer for a while, and is not to be built into all the
     *     same
     * @param world the world to keep resident and to write to
     */
    public void tick(long tick, List<WorldPoint> players, List<WorldPoint> hulls, List<WorldPoint> everyone,
            RealizationWorld world) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(everyone, "everyone");
        // Where nobody may be built into is as fresh as the positions this tick was given, not as old as the last
        // pass: a player can walk into an unbuilt object between two passes. It is made here, once, and handed to the
        // half of the tick that writes.
        KeepOut notBuiltInto = KeepOut.of(everyone, hulls);
        RuntimeException failure = null;
        if (lastPass == Long.MIN_VALUE || tick - lastPass >= ActivationPolicy.PASS_INTERVAL_TICKS) {
            lastPass = tick;
            try {
                update(tick, players, hulls, world);
                passFailing = false;
            } catch (RuntimeException thrown) {
                passFailing = true;
                failure = thrown;
            }
        }
        // Whatever the pass did, the placer and the ticket renewals run: a failure in deciding what to hold never
        // stops the objects already held from being kept and built.
        try {
            advance(tick, notBuiltInto, world);
        } catch (RuntimeException thrown) {
            if (failure == null) {
                failure = thrown;
            } else {
                failure.addSuppressed(thrown);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * @return whether something that threw has not worked since: the last activation pass, or the last ticket renewal
     *     of any held object. A source recovers only when it works itself (a pass at the next pass, a renewal at its
     *     next try, which comes the next tick), never because an ordinary tick between did not throw, so whoever
     *     reports a failure can say it once until all of it works again and not at every tick or pass that throws
     *     (reviews m1, m-g)
     */
    public boolean failing() {
        return passFailing || !renewalFailing.isEmpty();
    }

    /**
     * One activation pass: who is near what, what to hold, what to let go, what to defer.
     *
     * @param tick the server tick
     * @param players the authoritative positions of the players in the dimension
     * @param hulls the authoritative anchors of the hulls in the dimension
     * @param world the world, asked once whether it holds the catalog's band (ADR-0113 D3)
     */
    void update(long tick, List<WorldPoint> players, List<WorldPoint> hulls, RealizationWorld world) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(hulls, "hulls");
        Objects.requireNonNull(world, "world");
        lastTick = tick;
        ContentLimits limits = catalog.limits();
        boolean bandHeld = world.holdsBand(catalog.band());

        destinations.values().removeIf(destination -> destination.until() < tick);
        Map<CelestialKey, SpaceObject> candidates = new LinkedHashMap<>();
        for (Destination destination : destinations.values()) {
            candidates.putIfAbsent(destination.object().key(), destination.object());
        }
        for (List<WorldPoint> group : List.of(players, hulls)) {
            for (WorldPoint observer : group) {
                for (SpaceObject object : index.near(observer, MAX_REACH)) {
                    candidates.putIfAbsent(object.key(), object);
                }
            }
        }

        List<Demand> demands = new ArrayList<>();
        for (Entry entry : sorted(entries.values())) {
            Proximity proximity = proximity(entry.object, entry.type, players, hulls, limits);
            followObservers(entry, proximity, tick, demands);
        }
        enforceCaps(tick, limits);
        for (SpaceObject planned : candidates.values()) {
            if (entries.containsKey(planned.key())) {
                continue;
            }
            Optional<ContentType> type = catalog.type(planned.type());
            if (type.isEmpty() || !type.get().contentClass().blockBuilt()) {
                // An anomaly is not blocks: it is never held, recorded or handed to a blueprint.
                continue;
            }
            SpaceObject effective = table.effective(planned);
            Proximity proximity = proximity(effective, type.get(), players, hulls, limits);
            if (proximity.inRange()) {
                demands.add(new Demand(effective, type.get(), proximity, null));
            }
        }
        demands.sort(Comparator.<Demand>comparingDouble(demand -> demand.proximity().nearest())
                .thenComparing(demand -> demand.object().key().toString()));
        for (Demand demand : demands) {
            try {
                admit(demand, tick, limits, bandHeld);
            } catch (RuntimeException failure) {
                // One object that cannot be admitted must never stop the others, or the placer and the tickets
                // that every held object depends on (review I1): it is refused, visibly, and the pass goes on.
                defer(demand, ActivationCause.ADMISSION_REFUSED, "admission failed: "
                        + failure.getClass().getSimpleName() + ": " + failure.getMessage(), tick);
            }
        }
        updateSimulated();
    }

    /**
     * Everything that happens every tick: renew the tickets that are due, run the placer, and finish what it
     * completed.
     *
     * @param tick the server tick
     * @param notBuiltInto where no block is placed this tick: round each player and hull as this tick has them
     * @param world the world to keep resident and to write to
     */
    void advance(long tick, KeepOut notBuiltInto, RealizationWorld world) {
        Objects.requireNonNull(notBuiltInto, "notBuiltInto");
        Objects.requireNonNull(world, "world");
        lastTick = tick;
        keepOut = notBuiltInto;
        RuntimeException renewalFailure = null;
        for (Entry entry : sorted(entries.values())) {
            if (!entry.held()) {
                continue;
            }
            long phase = Math.floorMod(ContentRandom.fnv1a(entry.object.key().toString()),
                    (long) ActivationPolicy.TICKET_RENEW_TICKS);
            if (entry.lastRenewed < 0 || Math.floorMod(tick, (long) ActivationPolicy.TICKET_RENEW_TICKS) == phase) {
                ChunkRect rect = ChunkRect.of(entry.object);
                int resident = 0;
                RuntimeException failed = null;
                for (int cx = rect.minX(); cx <= rect.maxX(); cx++) {
                    for (int cz = rect.minZ(); cz <= rect.maxZ(); cz++) {
                        // One chunk the world cannot keep must not skip the rest of the object's chunks, let alone
                        // another object's or the placer (review m-g).
                        try {
                            // Counted before the renewal, so it says what the earlier tickets kept and not what
                            // this call is about to ask for.
                            if (world.isResident(cx, cz)) {
                                resident++;
                            }
                            world.keepResident(cx, cz);
                        } catch (RuntimeException thrown) {
                            failed = firstOf(failed, thrown);
                        }
                    }
                }
                entry.residentChunks = resident;
                if (failed == null) {
                    entry.lastRenewed = tick;
                    renewalSets++;
                    renewalFailing.remove(entry.object.key());
                } else {
                    // Tried again at the next tick and not a second from now: the tickets lapse after three.
                    entry.lastRenewed = -1L;
                    renewalFailing.add(entry.object.key());
                    renewalFailure = firstOf(renewalFailure, failed);
                }
            }
        }
        BudgetedPlacer.TickReport report = placer.run(world, servingOrder);
        for (Map.Entry<CelestialKey, BudgetedPlacer.JobStatus> status : report.statuses().entrySet()) {
            Entry entry = entries.get(status.getKey());
            if (entry != null) {
                entry.jobStatus = status.getValue();
            }
        }
        for (Map.Entry<CelestialKey, RuntimeException> failure : report.failures().entrySet()) {
            Entry entry = entries.get(failure.getKey());
            if (entry != null) {
                failBuild(entry, failure.getValue(), tick);
            }
        }
        for (CelestialKey done : report.completed()) {
            Entry entry = entries.get(done);
            if (entry != null) {
                finish(entry, tick);
            }
        }
        for (Entry entry : entries.values()) {
            if (entry.state == ActivationState.ACTIVATING && entry.working) {
                if (entry.jobStatus == BudgetedPlacer.JobStatus.BLOCKED_CHUNKS) {
                    entry.cause = ActivationCause.CHUNKS_NOT_RESIDENT;
                    entry.detail = "waiting for a chunk of its footprint to load";
                    count(ActivationCause.CHUNKS_NOT_RESIDENT);
                } else if (entry.jobStatus == BudgetedPlacer.JobStatus.WAITING_BUDGET) {
                    entry.cause = ActivationCause.BUDGET_BACKLOG;
                    entry.detail = "waiting for the placer's budget";
                    count(ActivationCause.BUDGET_BACKLOG);
                } else if (entry.jobStatus == BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED) {
                    // The listing says who it waits for on every tick it waits; only the event is once per build,
                    // however often an occupant steps out and back and it sweeps again (review m-a).
                    entry.detail = OCCUPIED_DETAIL;
                    if (!entry.occupiedToldThisBuild) {
                        entry.occupiedToldThisBuild = true;
                        record(new ActivationEvent(tick, entry.object.key(), ActivationState.ACTIVATING,
                                ActivationState.ACTIVATING, ActivationCause.OCCUPIED, entry.detail));
                    }
                    entry.cause = ActivationCause.OCCUPIED;
                    count(ActivationCause.OCCUPIED);
                } else {
                    entry.cause = entry.verifying ? ActivationCause.RESTORED_FROM_SAVE
                            : entry.protectedNow ? entry.trigger : ActivationCause.HYSTERESIS;
                    // What it is doing now, not what it was waiting for a moment ago.
                    entry.detail = entry.repairing ? "a player touched it: checking its chunks for ones a crash lost"
                            : entry.verifying ? "verifying what an earlier run built" : "realizing";
                }
            }
        }
        updateSimulated();
        // An object let go is no longer a source that can recover or fail.
        renewalFailing.removeIf(key -> {
            Entry entry = entries.get(key);
            return entry == null || !entry.held();
        });
        if (renewalFailure != null) {
            throw renewalFailure;
        }
    }

    /** @return {@code first}, or {@code next} when there is none yet, with the others added to it (a few) */
    private static RuntimeException firstOf(RuntimeException first, RuntimeException next) {
        if (first == null) {
            return next;
        }
        if (first.getSuppressed().length < MAX_SUPPRESSED_FAILURES) {
            first.addSuppressed(next);
        }
        return first;
    }

    /**
     * A player changed a block. If it is inside the footprint of an object that has begun, and that object was
     * untouched, it is marked modified.
     *
     * <p>The footprint is the object's cube of its radius about its centre block, grown by one block: a superset
     * of what its blueprint fills, so that a player's block placed against it counts. An object is found
     * through the objects held now and through the index, which looks a slab's height beyond the block, so that
     * an object whose height an edit to its type's radius range has since changed is still found by the
     * geometry its record holds. An object an operator moved sideways in a file is not: it stays where it was
     * built and is no longer offered there.
     *
     * @param x the block's {@code x}
     * @param y the block's {@code y}
     * @param z the block's {@code z}
     * @return the objects newly marked, in key order
     */
    public List<CelestialKey> touch(int x, int y, int z) {
        WorldPoint at = new WorldPoint(x + 0.5, y + 0.5, z + 0.5);
        Map<CelestialKey, SpaceObject> near = new LinkedHashMap<>();
        for (Entry entry : entries.values()) {
            near.put(entry.object.key(), entry.object);
        }
        SlabBand band = catalog.band();
        for (SpaceObject planned : index.near(at, band.maxObjectRadiusMetres() + 2 + band.height())) {
            near.putIfAbsent(planned.key(), planned);
        }
        List<CelestialKey> marked = new ArrayList<>();
        for (SpaceObject candidate : near.values()) {
            Optional<ObjectState> record = table.get(candidate.key());
            if (record.isEmpty() || record.get().modified()) {
                continue;
            }
            ObjectState state = record.get();
            long reach = state.radiusMetres() + 1;
            if (Math.abs((long) x - state.centreX()) <= reach && Math.abs((long) y - state.centreY()) <= reach
                    && Math.abs((long) z - state.centreZ()) <= reach && table.touch(state.key())) {
                marked.add(state.key());
            }
        }
        marked.sort(Comparator.comparing(CelestialKey::toString));
        return marked;
    }

    /** @return what diagnostics report */
    public ActivationSnapshot snapshot() {
        List<ActivationSnapshot.EntryView> views = new ArrayList<>();
        int held = 0;
        int deferred = 0;
        int chunks = 0;
        for (Entry entry : sorted(entries.values())) {
            if (entry.held()) {
                held++;
                chunks += entry.chunks;
            } else {
                deferred++;
            }
            Optional<ObjectState> record = table.get(entry.object.key());
            views.add(new ActivationSnapshot.EntryView(entry.object.key(), entry.object.contentClass(), entry.state,
                    entry.cause, entry.detail, entry.since, entry.chunks, entry.residentChunks,
                    placer.progress(entry.object.key()), record.map(ObjectState::realized).orElse(false),
                    record.map(ObjectState::modified).orElse(false)));
        }
        ContentLimits limits = catalog.limits();
        Map<ActivationCause, Long> counts = new EnumMap<>(ActivationCause.class);
        counts.putAll(counters);
        return new ActivationSnapshot(lastTick, views, counts, limits.maxActiveObjects(), held, deferred, chunks,
                limits.ticketedChunks(), placer.backlog(), placer.blocksPerTick(), placer.maxPlacedInOneTick(),
                placer.totalPlaced(), placer.totalExamined(), table.size(), table.capacity(), table.realized(),
                table.modified(), table.unappliedGenerations(), renewalSets, List.copyOf(recent));
    }

    /** @return every event since the last call, oldest first; the next call starts empty */
    public List<ActivationEvent> drainEvents() {
        List<ActivationEvent> drained = List.copyOf(undrained);
        undrained.clear();
        return drained;
    }

    // ---------------------------------------------------------------------------------------------

    private Proximity proximity(SpaceObject object, ContentType type, List<WorldPoint> players,
            List<WorldPoint> hulls, ContentLimits limits) {
        long playerRange = ActivationPolicy.playerRange(type, limits);
        long release = ActivationPolicy.releaseRange(type, limits);
        long hullRange = ActivationPolicy.hullRange(type, limits);
        long hullRelease = ActivationPolicy.hullReleaseRange(type, limits);
        boolean playerIn = false;
        boolean playerHold = false;
        boolean hullIn = false;
        boolean hullHold = false;
        double nearest = Double.MAX_VALUE;
        for (WorldPoint player : players) {
            double edge = player.distanceTo(object.position()) - object.radiusMetres();
            nearest = Math.min(nearest, edge);
            playerIn |= edge <= playerRange;
            playerHold |= edge <= release;
        }
        for (WorldPoint hull : hulls) {
            double edge = hull.distanceTo(object.position()) - object.radiusMetres();
            nearest = Math.min(nearest, edge);
            hullIn |= edge <= hullRange;
            hullHold |= edge <= hullRelease;
        }
        Destination destination = destinations.get(object.key());
        boolean destined = destination != null && destination.until() >= lastTick;
        if (destined) {
            // A transporter's destination is wanted as if something stood at its edge.
            nearest = Math.min(nearest, 0.0);
        }
        ActivationCause source = playerIn ? ActivationCause.PLAYER_RANGE
                : hullIn ? ActivationCause.HULL_RANGE : destined ? ActivationCause.TRANSPORT_DESTINATION : null;
        return new Proximity(playerIn || hullIn || destined, playerHold || hullHold || destined, source, nearest);
    }

    /**
     * Holds an object realized because a transporter has chosen it as its destination (ADR-0152 Amendment 22): from
     * the next activation pass until {@code untilTick}, it is in range as a hull in range would make it, its cause
     * {@link ActivationCause#TRANSPORT_DESTINATION}. Asked again each tick while chosen, it never lapses; let go, it
     * passes into the grace as any object nothing is near.
     *
     * @param object the object, as the planner or the record table gives it
     * @param untilTick the last tick it is wanted for
     */
    public void demandDestination(SpaceObject object, long untilTick) {
        Objects.requireNonNull(object, "object");
        destinations.put(object.key(), new Destination(object, untilTick));
    }

    /**
     * @param key an object
     * @return whether it is built and held now: ACTIVE or in its grace, no placer job, its record realized and every
     *     chunk of it resident when its tickets were last renewed; what a transport into it needs (T15)
     */
    public boolean ready(CelestialKey key) {
        Entry entry = entries.get(Objects.requireNonNull(key, "key"));
        return entry != null && (entry.state == ActivationState.ACTIVE || entry.state == ActivationState.RELEASING)
                && !entry.working && entry.chunks > 0 && entry.residentChunks >= entry.chunks
                && table.get(key).map(ObjectState::realized).orElse(false);
    }

    /** Move one tracked entry according to who is near it now. */
    private void followObservers(Entry entry, Proximity proximity, long tick, List<Demand> demands) {
        entry.protectedNow = proximity.inRange();
        entry.nearestEdge = proximity.nearest();
        if (proximity.source() != null) {
            entry.trigger = proximity.source();
        }
        switch (entry.state) {
            case ACTIVATING, ACTIVE -> {
                if (proximity.inRange()) {
                    entry.unprotectedSince = -1L;
                    if (entry.state == ActivationState.ACTIVE) {
                        entry.cause = proximity.source();
                    }
                } else if (proximity.holding()) {
                    if (entry.unprotectedSince < 0) {
                        entry.unprotectedSince = tick;
                        count(ActivationCause.HYSTERESIS);
                    }
                    if (entry.state == ActivationState.ACTIVE) {
                        entry.cause = ActivationCause.HYSTERESIS;
                    }
                } else {
                    if (entry.unprotectedSince < 0) {
                        entry.unprotectedSince = tick;
                    }
                    entry.releaseAt = tick + ActivationPolicy.GRACE_TICKS;
                    decide(entry, entry.state, ActivationState.RELEASING, ActivationCause.GRACE,
                            "nothing within the release range", tick);
                }
            }
            case RELEASING -> {
                if (proximity.inRange() || proximity.holding()) {
                    // Unprotected is a span, not a moment: coming back from the grace into the hysteresis band
                    // keeps the time already spent unprotected, so the eviction order stays "longest first".
                    entry.unprotectedSince = proximity.inRange() ? -1L
                            : (entry.unprotectedSince >= 0 ? entry.unprotectedSince : tick);
                    ActivationCause cause = proximity.inRange() ? proximity.source() : ActivationCause.HYSTERESIS;
                    transition(entry, entry.working ? ActivationState.ACTIVATING : ActivationState.ACTIVE, cause,
                            "something came back", tick);
                } else if (tick >= entry.releaseAt) {
                    release(entry, ActivationCause.GRACE, "the grace ended", tick);
                }
            }
            case DEFERRED -> {
                if (proximity.inRange()) {
                    demands.add(new Demand(entry.object, entry.type, proximity, entry));
                } else if (!proximity.holding()) {
                    // Hysteresis applies to a wait as it does to a hold: an observer hovering at the edge of the
                    // range does not end the episode, only nothing within the release range does, so a deferral
                    // is one event (and one warning) per episode, not one per crossing.
                    entries.remove(entry.object.key());
                    record(new ActivationEvent(tick, entry.object.key(), ActivationState.DEFERRED,
                            ActivationState.DISTANT, entry.cause, "no longer wanted"));
                }
            }
            default -> throw new IllegalStateException("a tracked entry is never " + entry.state);
        }
    }

    /** Evict what nothing protects until the held objects are within both caps, as a lowered cap requires. */
    private void enforceCaps(long tick, ContentLimits limits) {
        while (heldCount() > limits.maxActiveObjects() || heldChunks() > limits.ticketedChunks()) {
            List<Entry> evictable = evictable();
            if (evictable.isEmpty()) {
                return;
            }
            release(evictable.get(0), ActivationCause.CAP_EVICTED, "the cap was lowered", tick);
        }
    }

    private void admit(Demand demand, long tick, ContentLimits limits, boolean bandHeld) {
        if (!bandHeld) {
            defer(demand, ActivationCause.BAND_NOT_IN_DIMENSION,
                    catalog.band().describe() + " is not inside the dimension this server runs", tick);
            return;
        }
        SpaceObject object = demand.object();
        Optional<ObjectState> record = table.get(object.key());
        // Everything that can say no, and everything that can throw, comes before anything is changed: a record
        // begun, an object evicted or an entry registered for an object that then cannot be built would be a
        // stall for every other object (review I1).
        SpaceObject built = table.effective(object);
        String failedBefore = failedBuilds.get(object.key());
        if (failedBefore != null) {
            defer(demand, ActivationCause.ADMISSION_REFUSED, failedBefore, tick);
            return;
        }
        Optional<String> refusal = Blueprints.refusal(demand.type().contentClass(), built.radiusMetres());
        if (refusal.isPresent()) {
            defer(demand, ActivationCause.ADMISSION_REFUSED, refusal.get(), tick);
            return;
        }
        if (record.isEmpty() && !table.canCreate()) {
            defer(demand, ActivationCause.STATE_CAP, "the durable state holds " + table.size() + " of "
                    + table.capacity() + " records", tick);
            return;
        }
        int chunks = ChunkRect.of(object).count();
        List<Entry> plan = List.of();
        if (!fits(chunks, limits)) {
            plan = evictionPlan(chunks, limits);
            if (plan == null) {
                defer(demand, ActivationCause.CAP_DEFERRED, "needs 1 of " + limits.maxActiveObjects() + " object slots"
                        + " and " + chunks + " chunks of " + limits.ticketedChunks() + "; "
                        + heldCount() + " objects and " + heldChunks() + " chunks are held by protected objects",
                        tick);
                return;
            }
        }
        StructureBlueprint blueprint = blueprints.make(demand.type().contentClass(), built.key(), built.seed(),
                built.radiusMetres());
        for (Entry victim : plan) {
            release(victim, ActivationCause.CAP_EVICTED, "to admit " + object.key(), tick);
        }
        ObjectState state = record.orElseGet(() -> table.begin(object));
        Entry entry = demand.deferred() != null ? demand.deferred() : new Entry(object, demand.type());
        ActivationState from = demand.deferred() != null ? ActivationState.DEFERRED : ActivationState.DISTANT;
        entry.chunks = chunks;
        entry.trigger = demand.proximity().source();
        entry.unprotectedSince = -1L;
        entry.protectedNow = true;
        entry.nearestEdge = demand.proximity().nearest();
        entry.lastRenewed = -1L;
        entries.put(object.key(), entry);
        boolean verify = state.realized();
        if (verify && verified.contains(object.key())) {
            entry.working = false;
            decide(entry, from, ActivationState.ACTIVE, entry.trigger, "already verified this run", tick);
            return;
        }
        entry.working = true;
        // A new build: a deferred entry reused after its build failed has been told about nothing of this one.
        entry.occupiedToldThisBuild = false;
        entry.verifying = verify;
        entry.repairing = verify && state.modified();
        // A touched object that was finished is not verified (air only cannot tell a block a player mined from one a
        // crash lost) but its chunks are checked: a chunk with none of its blocks standing is one the crash lost
        // and is refilled, and a chunk with any left is the player's and is left exactly as it is (review I2).
        // A record that cannot be kept means the object is rebuilt, air only, after every restart: its loot would be
        // new every boot (a chest a player emptied would come back full), so none is placed (review M8).
        PlacementJob.Mode mode = !state.modified() ? (table.durable() ? PlacementJob.Mode.BUILD
                : PlacementJob.Mode.BUILD_WITHOUT_LOOT)
                : verify ? PlacementJob.Mode.REPAIR_LOST_CHUNKS : PlacementJob.Mode.BUILD_WITHOUT_LOOT;
        placer.enqueue(new PlacementJob(object.key(), state.centreX(), state.centreY(), state.centreZ(), blueprint,
                mode, catalog.band()));
        Set<Long> unfinished = pendingRepairs.get(object.key());
        if (unfinished != null && mode == PlacementJob.Mode.REPAIR_LOST_CHUNKS) {
            placer.seedLostChunks(object.key(), unfinished);
        }
        decide(entry, from, ActivationState.ACTIVATING,
                verify ? ActivationCause.RESTORED_FROM_SAVE : entry.trigger,
                entry.repairing ? "a player touched it: checking its chunks for ones a crash lost"
                        : verify ? "verifying what an earlier run built" : "realizing", tick);
    }

    private void defer(Demand demand, ActivationCause cause, String detail, long tick) {
        Entry entry = demand.deferred();
        if (entry == null) {
            entry = new Entry(demand.object(), demand.type());
            entry.chunks = 0;
            entries.put(demand.object().key(), entry);
            decide(entry, ActivationState.DISTANT, ActivationState.DEFERRED, cause, detail, tick);
        } else if (entry.cause != cause) {
            decide(entry, ActivationState.DEFERRED, ActivationState.DEFERRED, cause, detail, tick);
        }
        entry.detail = detail;
    }

    private boolean fits(int chunks, ContentLimits limits) {
        return heldCount() < limits.maxActiveObjects() && heldChunks() + chunks <= limits.ticketedChunks();
    }

    /**
     * Who to evict to make room for a demand: the held objects nothing protects, the one unprotected the
     * longest first and then by key, as few as make room; or null when evicting every one of them still would not.
     */
    private List<Entry> evictionPlan(int chunks, ContentLimits limits) {
        int count = heldCount();
        int held = heldChunks();
        List<Entry> plan = new ArrayList<>();
        for (Entry candidate : evictable()) {
            if (count < limits.maxActiveObjects() && held + chunks <= limits.ticketedChunks()) {
                break;
            }
            plan.add(candidate);
            count--;
            held -= candidate.chunks;
        }
        return count < limits.maxActiveObjects() && held + chunks <= limits.ticketedChunks() ? plan : null;
    }

    private List<Entry> evictable() {
        List<Entry> list = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.held() && !entry.protectedNow) {
                list.add(entry);
            }
        }
        list.sort(Comparator.<Entry>comparingLong(entry -> entry.unprotectedSince)
                .thenComparing(entry -> entry.object.key().toString()));
        return list;
    }

    /** Let an entry go: its job is cancelled, its tickets are no longer renewed, and it is no longer tracked. */
    private void release(Entry entry, ActivationCause cause, String detail, long tick) {
        // A repair cut short half way through a lost chunk must not leave it looking like the player's work: what it
        // had found lost and not finished is handed to the next repair of this object.
        Set<Long> unfinished = placer.unfinishedLostChunks(entry.object.key());
        if (unfinished.isEmpty()) {
            pendingRepairs.remove(entry.object.key());
        } else {
            pendingRepairs.put(entry.object.key(), unfinished);
        }
        placer.cancel(entry.object.key());
        entries.remove(entry.object.key());
        record(new ActivationEvent(tick, entry.object.key(), entry.state, ActivationState.DISTANT, cause, detail));
        if (cause == ActivationCause.CAP_EVICTED) {
            count(cause);
        }
    }

    /**
     * The placer dropped an object's job because it threw. The object stops being held, is deferred with the reason,
     * and is not tried again until a reload: a build that throws would otherwise throw again at every pass.
     */
    private void failBuild(Entry entry, RuntimeException failure, long tick) {
        String reason = "its build failed: " + failure.getClass().getSimpleName() + ": " + failure.getMessage();
        failedBuilds.put(entry.object.key(), reason);
        pendingRepairs.remove(entry.object.key());
        entry.working = false;
        entry.verifying = false;
        entry.repairing = false;
        entry.chunks = 0;
        // The one event of the episode carries what was thrown, so the log shows where; the refusals that follow at
        // every pass until a reload say only the reason (review m-f).
        move(entry, entry.state, ActivationState.DEFERRED, ActivationCause.ADMISSION_REFUSED, reason, tick, failure);
        count(ActivationCause.ADMISSION_REFUSED);
    }

    private void finish(Entry entry, long tick) {
        boolean repaired = entry.repairing;
        entry.working = false;
        entry.verifying = false;
        entry.repairing = false;
        table.complete(entry.object.key());
        verified.add(entry.object.key());
        pendingRepairs.remove(entry.object.key());
        if (entry.state == ActivationState.ACTIVATING) {
            ActivationCause cause = entry.unprotectedSince < 0 ? entry.trigger : ActivationCause.HYSTERESIS;
            transition(entry, ActivationState.ACTIVE, cause, repaired
                    ? "a player touched it: only chunks a crash lost were refilled" : "its blocks are in the world",
                    tick);
        }
    }

    /** A change of state that is not a new decision (a return from the grace, a finished build): not counted. */
    private void transition(Entry entry, ActivationState to, ActivationCause cause, String detail, long tick) {
        move(entry, entry.state, to, cause, detail, tick);
    }

    /** A change of state that is a decision (an activation, a deferral, a start of the grace): counted by cause. */
    private void decide(Entry entry, ActivationState from, ActivationState to, ActivationCause cause,
            String detail, long tick) {
        move(entry, from, to, cause, detail, tick);
        count(cause);
    }

    private void move(Entry entry, ActivationState from, ActivationState to, ActivationCause cause,
            String detail, long tick) {
        move(entry, from, to, cause, detail, tick, null);
    }

    private void move(Entry entry, ActivationState from, ActivationState to, ActivationCause cause,
            String detail, long tick, RuntimeException failure) {
        entry.state = to;
        entry.cause = cause;
        entry.detail = detail;
        entry.since = tick;
        record(new ActivationEvent(tick, entry.object.key(), from, to, cause, detail, failure));
    }

    private void record(ActivationEvent event) {
        recent.addLast(event);
        while (recent.size() > RECENT_EVENTS) {
            recent.removeFirst();
        }
        undrained.add(event);
        while (undrained.size() > UNDRAINED_EVENTS) {
            undrained.remove(0);
        }
    }

    private void count(ActivationCause cause) {
        counters.merge(cause, 1L, Long::sum);
    }

    private int heldCount() {
        int count = 0;
        for (Entry entry : entries.values()) {
            if (entry.held()) {
                count++;
            }
        }
        return count;
    }

    private int heldChunks() {
        int chunks = 0;
        for (Entry entry : entries.values()) {
            if (entry.held()) {
                chunks += entry.chunks;
            }
        }
        return chunks;
    }

    private void updateSimulated() {
        Set<CelestialKey> now = new HashSet<>();
        for (Entry entry : entries.values()) {
            // Realized by the record and not being worked on: a verification pass after a restart can still be
            // refilling blocks a crash lost, and SIMULATED says the blocks are there (review M10).
            if (entry.held() && !entry.working
                    && table.get(entry.object.key()).map(ObjectState::realized).orElse(false)) {
                now.add(entry.object.key());
            }
        }
        if (!now.equals(simulated)) {
            simulated = now;
            simulatedVersion++;
        }
    }

    private static List<Entry> sorted(java.util.Collection<Entry> source) {
        List<Entry> list = new ArrayList<>(source);
        list.sort(Comparator.comparing(entry -> entry.object.key().toString()));
        return list;
    }
}
