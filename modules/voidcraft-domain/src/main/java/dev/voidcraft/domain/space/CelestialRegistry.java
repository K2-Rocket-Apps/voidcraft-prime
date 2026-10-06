package dev.voidcraft.domain.space;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialEphemeris;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFault;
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
 * The server-authoritative record of what exists in space and where (ADR-0025 D5).
 *
 * <p>It holds systems, bodies, and orbits. It holds no loaded chunks, no per-tick state, and no
 * client-supplied anything: a client never adds, moves, or names a body, which is what makes
 * "clients render projections and cannot choose coordinates" structural rather than a convention.
 *
 * <p><b>Validation happens on the way in.</b> An orbit whose parent is missing, in another system,
 * deeper than the configured chain, or wide enough to leave the registry bound is refused at
 * {@link #addBody}, not discovered during an evaluation. Requiring the parent to be admitted first
 * also makes the graph acyclic by construction, which is what lets {@link #positionOf} be a
 * bounded walk with no cycle check in the hot path.
 *
 * <p><b>Thread ownership.</b> Server game thread, like every other authoritative registry in this
 * repository. The per-tick memo below would be a data race under any other rule.
 */
public final class CelestialRegistry {

    private final RegistryLimits limits;
    private final Map<CelestialKey, SystemDescriptor> systems = new LinkedHashMap<>();
    private final Map<CelestialKey, CelestialBody> bodies = new LinkedHashMap<>();
    private final Map<CelestialKey, List<CelestialKey>> bodiesBySystem = new LinkedHashMap<>();
    /**
     * Bodies that failed validation at load, with the reason and — the part that matters — the
     * body itself.
     *
     * <p>An earlier revision kept only the key and the fault. A review pointed out that the body
     * was then absent from every structure a snapshot is built from, so the first save after a
     * quarantining load wrote it out of existence: the "kept, so an operator can repair it"
     * promise held exactly until the world next saved. The record is held here so a snapshot can
     * carry it back out.
     */
    private final Map<CelestialKey, QuarantinedBody> quarantine = new LinkedHashMap<>();

    /**
     * Systems a load refused, held for the same reason {@link #quarantine} holds bodies: a save
     * is built from what the registry holds, and a system it did not hold would be written out
     * of existence on the first save after the load that refused it.
     */
    private final List<SystemDescriptor> refusedSystemDescriptors = new ArrayList<>();

    /** A body that could not be admitted, and why. */
    public record QuarantinedBody(CelestialBody body, SpaceFault fault) {
        public QuarantinedBody {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(fault, "fault");
        }
    }

    /**
     * Systems indexed by the sector they are anchored in.
     *
     * <p>Without this, answering "which systems are in this neighbourhood?" is a scan of every
     * system in the registry, and per-observer interest cost grows with content the observer
     * cannot see. The benchmark in {@code SpaceInterestManagerTest} measured exactly that before
     * this index existed: 201 systems, of which two were visible, cost 140 us a call.
     */
    private final Map<SectorIndex, List<CelestialKey>> systemsBySector = new LinkedHashMap<>();

    /**
     * One tick's evaluated positions.
     *
     * <p>A system's bodies are read once per observer per refresh, and every observer in a system
     * reads the same bodies. Memoising within a tick turns that from O(observers x bodies x depth)
     * transcendentals into O(bodies x depth), and it cannot go stale because it is discarded the
     * moment the tick changes. It is not a cache with an eviction policy; it is one tick's answer.
     */
    private final Map<CelestialKey, CelestialPoint> memo = new HashMap<>();
    private boolean memoValid;
    private long memoTick;

    private long revision;

    /**
     * A registry with the given bounds.
     *
     * @param limits the bounds
     */
    public CelestialRegistry(RegistryLimits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /**
     * Register a system.
     *
     * @param descriptor the system
     * @return the system, or {@link SpaceFaultCode#DUPLICATE_KEY} or
     *     {@link SpaceFaultCode#REGISTRY_FULL}
     */
    public SpaceResult<SystemDescriptor> defineSystem(SystemDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        if (!descriptor.key().isReplicable()) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.KEY_NOT_REPLICABLE, descriptor.key().toString());
        }
        if (systems.containsKey(descriptor.key())) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.DUPLICATE_KEY, descriptor.key().toString());
        }
        if (systems.size() >= limits.maxSystems()) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.REGISTRY_FULL, "systems=" + systems.size());
        }
        systems.put(descriptor.key(), descriptor);
        bodiesBySystem.put(descriptor.key(), new ArrayList<>());
        systemsBySector
                .computeIfAbsent(descriptor.anchorSector(), unused -> new ArrayList<>())
                .add(descriptor.key());
        revision++;
        invalidateMemo();
        return SpaceResult.of(descriptor);
    }

    /**
     * Register a body.
     *
     * @param body the body
     * @return the body, or the named reason it was refused
     */
    public SpaceResult<CelestialBody> addBody(CelestialBody body) {
        Objects.requireNonNull(body, "body");
        SpaceResult<CelestialBody> refusal = validate(body);
        if (refusal != null) {
            return refusal;
        }
        bodies.put(body.key(), body);
        bodiesBySystem.get(body.system()).add(body.key());
        quarantine.remove(body.key());
        revision++;
        invalidateMemo();
        return SpaceResult.of(body);
    }

    /**
     * Load a persisted registry, quarantining bodies whose references no longer resolve.
     *
     * <p>Systems are admitted first, then bodies in as many passes as it takes for parents to be
     * present before their children — a file is not required to be in dependency order, and one
     * that is not must not lose its leaves. A pass that admits nothing ends the loop, and whatever
     * is left is quarantined with the reason it was refused.
     *
     * @param loadedSystems the systems from the file
     * @param loadedBodies the bodies from the file
     * @return what was admitted and what was not
     */
    public RegistryLoadReport load(
            Iterable<SystemDescriptor> loadedSystems, Iterable<CelestialBody> loadedBodies) {
        Objects.requireNonNull(loadedSystems, "loadedSystems");
        Objects.requireNonNull(loadedBodies, "loadedBodies");
        int systemsAccepted = 0;
        Map<CelestialKey, SpaceFault> refusedSystems = new LinkedHashMap<>();
        for (SystemDescriptor descriptor : loadedSystems) {
            SpaceResult<SystemDescriptor> outcome = defineSystem(descriptor);
            if (outcome.isAvailable()) {
                systemsAccepted++;
            } else {
                refusedSystems.put(descriptor.key(), outcome.fault().orElseThrow());
                refusedSystemDescriptors.add(descriptor);
            }
        }
        List<CelestialBody> pending = new ArrayList<>();
        for (CelestialBody body : loadedBodies) {
            pending.add(body);
        }
        int bodiesAccepted = 0;
        boolean progress = true;
        while (progress && !pending.isEmpty()) {
            progress = false;
            List<CelestialBody> deferred = new ArrayList<>();
            for (CelestialBody body : pending) {
                if (addBody(body).isAvailable()) {
                    bodiesAccepted++;
                    progress = true;
                } else {
                    deferred.add(body);
                }
            }
            pending = deferred;
        }
        Map<CelestialKey, SpaceFault> refused = new LinkedHashMap<>();
        for (CelestialBody body : pending) {
            // The loop above only exits after a pass that admitted nothing, and validate is a pure
            // function of unchanged state, so every remaining body has a fault.
            SpaceFault fault = validate(body).fault().orElseThrow();
            refused.put(body.key(), fault);
            quarantine.put(body.key(), new QuarantinedBody(body, fault));
        }
        return new RegistryLoadReport(
                systemsAccepted, bodiesAccepted, refused, refusedSystems);
    }

    /**
     * Replace everything this registry holds, then load new content with the quarantine semantics of
     * {@link #load}.
     *
     * <p>This is how a content reload and a pack applied over a saved registry reach a running
     * registry (ADR-0108 D3). The revision only ever grows across it, so a sky built before the reload
     * can never be mistaken for one built after, and the per-tick memo is discarded.
     *
     * @param newSystems the systems to hold
     * @param newBodies the bodies to hold
     * @return what was admitted and what was not
     */
    public RegistryLoadReport reload(
            Iterable<SystemDescriptor> newSystems, Iterable<CelestialBody> newBodies) {
        Objects.requireNonNull(newSystems, "newSystems");
        Objects.requireNonNull(newBodies, "newBodies");
        systems.clear();
        bodies.clear();
        bodiesBySystem.clear();
        systemsBySector.clear();
        quarantine.clear();
        refusedSystemDescriptors.clear();
        revision++;
        invalidateMemo();
        return load(newSystems, newBodies);
    }

    /**
     * Where a body is at a tick.
     *
     * @param key the body
     * @param tick the server tick
     * @return the registry position, or {@link SpaceFaultCode#UNKNOWN_BODY}
     */
    public SpaceResult<CelestialPoint> positionOf(CelestialKey key, long tick) {
        Objects.requireNonNull(key, "key");
        if (!bodies.containsKey(key)) {
            return SpaceResult.unavailable(SpaceFaultCode.UNKNOWN_BODY, key.toString());
        }
        useTick(tick);
        return SpaceResult.of(evaluate(key, tick));
    }

    /**
     * Where a body is in the space dimension at a tick.
     *
     * @param key the body
     * @param tick the server tick
     * @param layout the sector layout
     * @return the world point, or the reason there is not one
     */
    public SpaceResult<WorldPoint> worldPositionOf(
            CelestialKey key, long tick, SectorLayout layout) {
        Objects.requireNonNull(layout, "layout");
        SpaceResult<CelestialPoint> position = positionOf(key, tick);
        if (!position.isAvailable()) {
            return SpaceResult.unavailable(position.fault().orElseThrow());
        }
        CelestialBody body = bodies.get(key);
        SystemDescriptor system = systems.get(body.system());
        return system.worldPointOf(position.orElseThrow(), layout);
    }

    /**
     * A system's bodies, in registration order.
     *
     * @param system the system's root key
     * @return the bodies, or {@link SpaceFaultCode#UNKNOWN_SYSTEM}
     */
    public SpaceResult<List<CelestialKey>> bodiesOf(CelestialKey system) {
        Objects.requireNonNull(system, "system");
        List<CelestialKey> keys = bodiesBySystem.get(system);
        if (keys == null) {
            return SpaceResult.unavailable(SpaceFaultCode.UNKNOWN_SYSTEM, system.toString());
        }
        return SpaceResult.of(List.copyOf(keys));
    }

    /**
     * Look one body up.
     *
     * @param key the body
     * @return the body, or empty
     */
    public Optional<CelestialBody> body(CelestialKey key) {
        return Optional.ofNullable(bodies.get(Objects.requireNonNull(key, "key")));
    }

    /**
     * Look one system up.
     *
     * @param key the system's root key
     * @return the descriptor, or empty
     */
    public Optional<SystemDescriptor> system(CelestialKey key) {
        return Optional.ofNullable(systems.get(Objects.requireNonNull(key, "key")));
    }

    /**
     * The systems anchored in one sector, in registration order.
     *
     * <p>This is the lookup per-observer interest is built on, and it is why interest cost depends
     * on the observer's neighbourhood rather than on how much content the server has.
     *
     * @param sector the sector
     * @return the system keys, empty when none is anchored there
     */
    public List<CelestialKey> systemsAnchoredIn(SectorIndex sector) {
        List<CelestialKey> anchored =
                systemsBySector.get(Objects.requireNonNull(sector, "sector"));
        return anchored == null ? List.of() : List.copyOf(anchored);
    }

    /** @return the bodies that failed validation at load, with the reason each was refused */
    public Map<CelestialKey, SpaceFault> quarantined() {
        Map<CelestialKey, SpaceFault> faults = new LinkedHashMap<>();
        quarantine.forEach((key, held) -> faults.put(key, held.fault()));
        return Map.copyOf(faults);
    }

    /**
     * The quarantined bodies themselves, so a snapshot can write back what it could not admit.
     *
     * @return the held bodies, in quarantine order
     */
    public List<CelestialBody> quarantinedBodies() {
        return quarantine.values().stream().map(QuarantinedBody::body).toList();
    }

    /**
     * The admitted systems, so a save can write them back.
     *
     * @return a copy, in admission order
     */
    public List<SystemDescriptor> systems() {
        return List.copyOf(systems.values());
    }

    /**
     * The admitted bodies, so a save can write them back. Quarantined bodies are not among them; a
     * save adds {@link #quarantinedBodies()} itself, which is what keeps them in the file.
     *
     * @return a copy, in admission order
     */
    public List<CelestialBody> bodies() {
        return List.copyOf(bodies.values());
    }

    /**
     * The systems a load refused, so a snapshot can write back what it could not admit.
     *
     * @return the held systems, in refusal order
     */
    public List<SystemDescriptor> refusedSystems() {
        return List.copyOf(refusedSystemDescriptors);
    }

    /** @return how many bodies are admitted */
    public int bodyCount() {
        return bodies.size();
    }

    /** @return how many systems are admitted */
    public int systemCount() {
        return systems.size();
    }

    /** @return a counter that changes whenever an admitted system or body changes */
    public long revision() {
        return revision;
    }

    /**
     * Returns the fault to report, or null when the body may be admitted.
     *
     * <p>Returning null for "valid" rather than an {@code Optional} keeps {@link #addBody} and
     * {@link #load} reading the same way; both are the only callers.
     */
    private SpaceResult<CelestialBody> validate(CelestialBody body) {
        if (!body.key().isReplicable()) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.KEY_NOT_REPLICABLE, body.key().toString());
        }
        if (!systems.containsKey(body.system())) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.UNKNOWN_SYSTEM, body.system().toString());
        }
        if (bodies.containsKey(body.key())) {
            return SpaceResult.unavailable(SpaceFaultCode.DUPLICATE_KEY, body.key().toString());
        }
        if (body.isAnchored()) {
            return capacityRefusal();
        }
        OrbitElements orbit = body.orbit().orElseThrow();
        CelestialBody parent = bodies.get(orbit.parent());
        if (parent == null) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.ORBIT_PARENT_MISSING, orbit.parent().toString());
        }
        if (!parent.system().equals(body.system())) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.ORBIT_PARENT_MISSING,
                    orbit.parent() + " is in " + parent.system());
        }
        // No cycle check, and that is a decision rather than an omission. A parent must already
        // be admitted before its child is, so the graph is acyclic by construction: the walk below
        // terminates at an anchored root because every link in it passed this same gate. A cycle
        // in a persisted file therefore presents as a set of bodies whose parents never resolve,
        // and load quarantines all of them. The only thing left to establish is depth.
        int depth = 1;
        CelestialBody walk = parent;
        while (true) {
            depth++;
            if (depth > limits.maxOrbitDepth()) {
                return SpaceResult.unavailable(
                        SpaceFaultCode.ORBIT_TOO_DEEP, body.key() + " at depth " + depth);
            }
            if (walk.isAnchored()) {
                break;
            }
            walk = bodies.get(walk.orbit().orElseThrow().parent());
        }
        SpaceResult<CelestialBody> outOfBounds = boundsRefusal(body, orbit);
        return outOfBounds != null ? outOfBounds : capacityRefusal();
    }

    /**
     * Capacity is checked <b>after</b> the reference checks, deliberately.
     *
     * <p>A review found the opposite order: a body with a dangling parent, offered to a full
     * registry, was quarantined as {@code REGISTRY_FULL}. An operator raising the cap to fix the
     * report would find it still refused, now for the real reason. The reference error is the
     * actionable fact, so it wins.
     */
    private SpaceResult<CelestialBody> capacityRefusal() {
        if (bodies.size() >= limits.maxBodies()) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.REGISTRY_FULL, "bodies=" + bodies.size());
        }
        return null;
    }

    /**
     * Refuses an orbit whose furthest reach would leave {@link CelestialPoint}'s bound.
     *
     * <p>Checked here so that {@link CelestialEphemeris} never has to throw in a hot path: an
     * orbit that cannot overflow is an orbit that will not.
     */
    private SpaceResult<CelestialBody> boundsRefusal(CelestialBody body, OrbitElements orbit) {
        long reach = orbit.radiusMetres();
        CelestialBody walk = bodies.get(orbit.parent());
        while (!walk.isAnchored()) {
            reach += walk.orbit().orElseThrow().radiusMetres();
            walk = bodies.get(walk.orbit().orElseThrow().parent());
        }
        CelestialPoint root = walk.fixedPosition().orElseThrow();
        long worst = Math.max(Math.abs(root.x()), Math.max(Math.abs(root.y()), Math.abs(root.z())));
        if (worst + reach > CelestialPoint.MAX_METRES) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.SYSTEM_EXTENT_EXCEEDED, body.key().toString());
        }
        return null;
    }

    private CelestialPoint evaluate(CelestialKey key, long tick) {
        CelestialPoint cached = memo.get(key);
        if (cached != null) {
            return cached;
        }
        CelestialBody body = bodies.get(key);
        CelestialPoint position;
        if (body.isAnchored()) {
            position = body.fixedPosition().orElseThrow();
        } else {
            OrbitElements orbit = body.orbit().orElseThrow();
            position = CelestialEphemeris.positionAt(evaluate(orbit.parent(), tick), orbit, tick);
        }
        memo.put(key, position);
        return position;
    }

    private void useTick(long tick) {
        if (!memoValid || memoTick != tick) {
            memo.clear();
            memoTick = tick;
            memoValid = true;
        }
    }

    private void invalidateMemo() {
        memo.clear();
        memoValid = false;
    }
}
