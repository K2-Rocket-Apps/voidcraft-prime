package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentFault;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The authoritative live set of ship components, indexed by identity, capability, and ship-local
 * region.
 *
 * <p>Mutations emit {@link ComponentEvent}s, mark the owning ship dirty, and refuse duplicate ids,
 * wrong-ship references, stale revisions, unknown types, and extension payloads this catalog
 * cannot name. Queries never scan the whole registry: identity is a map, capability is a per-ship
 * index, and spatial lookup walks occupied 16-cell cubes.
 *
 * <p>Not thread-safe. Game thread only. Structural mutations (register, relocate, remove) are
 * legal in P2 and P8; health, operating state, and extension updates are legal in P8 alone,
 * matching ADR-0002's freeze of component existence from P3 through P7.
 */
@CalledOn(ThreadRole.GAME)
public final class ComponentRegistry {

    /**
     * Default maximum number of components a single region query may return. Above the mega-class
     * component count (6,000), so a whole-ship query of any declared class succeeds, and below a
     * size that would make an unbounded dump the default.
     */
    public static final int DEFAULT_REGION_LIMIT = 8_192;

    private final ComponentTypeCatalog catalog;
    private final int regionLimit;
    private final Map<ComponentKey, ComponentRecord> byId = new LinkedHashMap<>();
    private final Map<ShipKey, LinkedHashSet<ComponentKey>> byShip = new LinkedHashMap<>();
    private final Map<ShipKey, NavigableSet<ComponentKey>> orderedByShip = new LinkedHashMap<>();
    private final Map<ShipKey, NavigableSet<ComponentKey>> physicalOrderedByShip =
            new LinkedHashMap<>();
    private final Map<ShipKey, ComponentSpatialIndex> spatialByShip = new LinkedHashMap<>();
    private final Map<ShipKey, ComponentSpatialIndex> physicalSpatialByShip = new LinkedHashMap<>();
    private final Map<ShipKey, Map<CapabilityId, LinkedHashSet<ComponentKey>>> capabilityByShip =
            new LinkedHashMap<>();
    /**
     * Each ship's live components that are impaired: not {@link ComponentOperatingState#OPERATIONAL}, or with no
     * health left ({@link dev.voidcraft.model.component.ComponentHealth#isIntact}). Kept by {@link #putLive} and
     * {@link #removeLive}, the only writers of {@link #byId}, so it always names exactly the impaired records
     * {@link #byId} holds and {@link #countImpairedByCapability} need not read the rest.
     */
    private final Map<ShipKey, Set<ComponentKey>> impairedByShip = new HashMap<>();
    /**
     * The last list {@link #byCapability} built for each ship and capability, with the ship's {@link #changeStamp} it
     * was built at. Every write of {@link #byId} moves that stamp on, so an entry whose stamp is still the ship's
     * holds exactly the records a fresh build would, in the same order.
     */
    private final Map<ShipKey, Map<CapabilityId, CapabilityList>> capabilityLists = new HashMap<>();
    /** Each ship's last change, as a number that only grows: see {@link #changeStamp}. */
    private final Map<ShipKey, Long> changedAt = new HashMap<>();
    private long changes;
    /** {@link #changes} when live state was last abandoned, which changes every ship. */
    private long abandonedAt;
    private final Set<ShipKey> dirtyShips = new LinkedHashSet<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    private final Map<ShipKey, Long> dirtyGeneration = new LinkedHashMap<>();
    private final List<ComponentListener> listeners = new ArrayList<>();
    private final List<ComponentListener> commitListeners = new ArrayList<>();
    private final List<ComponentLiveIndex> liveIndexes = new ArrayList<>();
    private long nextKeyValue;
    private boolean catalogDirty;
    private long catalogGeneration;

    /**
     * @param catalog the types this registry can construct; not copied, later registrations are
     *     visible
     */
    public ComponentRegistry(ComponentTypeCatalog catalog) {
        this(catalog, 1L, DEFAULT_REGION_LIMIT);
    }

    /**
     * @param catalog the types this registry can construct
     * @param nextKeyValue the next {@link ComponentKey} this registry will mint; must be positive
     * @param regionLimit the maximum result size of {@link #inRegion(ShipKey, BlockRegion)}
     */
    public ComponentRegistry(ComponentTypeCatalog catalog, long nextKeyValue, int regionLimit) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        if (nextKeyValue <= 0L) {
            throw new IllegalArgumentException("next key value must be positive, got " + nextKeyValue);
        }
        if (regionLimit < 1) {
            throw new IllegalArgumentException("region limit must be at least 1, got " + regionLimit);
        }
        this.nextKeyValue = nextKeyValue;
        this.regionLimit = regionLimit;
    }

    /**
     * The catalog this registry validates types against.
     *
     * @return the catalog
     */
    public ComponentTypeCatalog catalog() {
        return catalog;
    }

    /**
     * The next key that will be minted.
     *
     * @return the counter
     */
    public long nextKeyValue() {
        return nextKeyValue;
    }

    /**
     * Raises the minting counter so it is at least {@code minimum}.
     *
     * <p>Used when rehydrating from a catalog whose counter is ahead of every stored key — a key
     * that was minted, persisted, and later removed must never be handed out again.
     *
     * @param minimum the persisted next-key value
     */
    @CalledIn({
        TickPhase.P0_RECONCILE_LIFECYCLE,
        TickPhase.P2_APPLY_STRUCTURE_EVENTS,
        TickPhase.P8_COMMIT
    })
    public void advanceNextKeyToAtLeast(long minimum) {
        if (minimum <= 0L) {
            throw new IllegalArgumentException("next key value must be positive, got " + minimum);
        }
        if (minimum > nextKeyValue) {
            nextKeyValue = minimum;
            noteCatalogChanged();
        }
    }

    /**
     * Adds a listener. Listeners run synchronously on the committing thread.
     *
     * @param listener the listener
     */
    public void addListener(ComponentListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Adds an observer that runs only after veto-capable listeners and the live commit succeed.
     *
     * <p>Use this for projections that must never observe a mutation that a later veto-capable
     * listener can roll back. The observer itself must remain non-vetoing.
     *
     * @param listener the post-commit observer
     */
    public void addCommitListener(ComponentListener listener) {
        commitListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Seed an index once, then notify it of successful commits and changes to live membership. */
    public void addLiveIndex(ComponentLiveIndex index) {
        Objects.requireNonNull(index, "index");
        byId.values().forEach(index::loaded);
        liveIndexes.add(index);
        addCommitListener(index);
    }

    /**
     * Registers a new component, minting a stable id.
     *
     * @param ship the owning ship
     * @param typeId the catalog type
     * @param placement ship-local placement
     * @param health initial health
     * @param operatingState initial operating state
     * @param extension type-owned extra state, empty when the type has none
     * @param cause why it is being registered
     * @param tick the committing tick
     * @return the live record, or a named fault
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public ComponentResult<ComponentRecord> register(
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        return registerGraded(
                ship,
                typeId,
                ComponentGrade.STANDARD,
                placement,
                health,
                operatingState,
                extension,
                cause,
                tick);
    }

    /**
     * Registers a new component of an explicit class, minting a stable id.
     *
     * <p>Refused with {@link ComponentFaultCode#UNSUPPORTED_GRADE} when the type's descriptor does
     * not list {@code grade} among its {@code supportedGrades()}. {@link #register} is this with
     * {@link ComponentGrade#STANDARD}; the two are named apart so the structural-mutator surface
     * stays one {@code register}, one {@code relocate} and one {@code remove}.
     *
     * @param ship the owning ship
     * @param typeId the catalog type
     * @param grade the class (Issue #271)
     * @param placement ship-local placement
     * @param health initial health
     * @param operatingState initial operating state
     * @param extension type-owned extra state, empty when the type has none
     * @param cause why it is being registered
     * @param tick the committing tick
     * @return the live record, or a named fault
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public ComponentResult<ComponentRecord> registerGraded(
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentGrade grade,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        return registerWithOrigin(
                ship,
                typeId,
                grade,
                ComponentOrigin.EXPLICIT,
                placement,
                health,
                operatingState,
                extension,
                cause,
                tick);
    }

    /** Registers a component whose identity is durably backed by a physical block. */
    ComponentResult<ComponentRecord> registerPhysical(
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        return registerPhysical(
                ship,
                typeId,
                ComponentGrade.STANDARD,
                placement,
                health,
                operatingState,
                extension,
                cause,
                tick);
    }

    /** Registers a physically backed component in the class its block names. */
    ComponentResult<ComponentRecord> registerPhysical(
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentGrade grade,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        return registerWithOrigin(
                ship,
                typeId,
                grade,
                ComponentOrigin.PHYSICAL,
                placement,
                health,
                operatingState,
                extension,
                cause,
                tick);
    }

    private ComponentResult<ComponentRecord> registerWithOrigin(
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentGrade grade,
            ComponentOrigin origin,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(operatingState, "operatingState");
        Objects.requireNonNull(extension, "extension");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(tick, "tick");
        Optional<ComponentTypeDescriptor> descriptor = catalog.find(typeId);
        if (descriptor.isEmpty()) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNKNOWN_TYPE, ship));
        }
        if (!descriptor.get().supports(grade)) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNSUPPORTED_GRADE, ship));
        }
        ComponentResult<Optional<ComponentExtension>> validated = validateExtension(descriptor.get(), extension);
        if (!validated.isAvailable()) {
            return ComponentResult.unavailable(validated.fault().orElseThrow());
        }
        ComponentKey key = mint();
        ComponentRecord record = new ComponentRecord(
                key,
                ship,
                typeId,
                origin,
                placement,
                health,
                operatingState,
                new ComponentRevision(1L),
                validated.orElseThrow(),
                tick,
                cause,
                grade);
        index(record);
        ComponentEvent event = new ComponentEvent.Registered(record, tick, cause);
        try {
            publish(event);
        } catch (RuntimeException thrown) {
            unindex(record);
            throw thrown;
        }
        markDirty(ship);
        publishCommitted(event);
        return ComponentResult.of(record);
    }

    /**
     * Replaces health, operating state, and extension on an existing component.
     *
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @param expectedRevision the revision last observed
     * @param health the new health
     * @param operatingState the new operating state
     * @param extension the new extension
     * @param cause why it is changing
     * @param tick the committing tick
     * @return the updated record, or a named fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ComponentResult<ComponentRecord> update(
            ComponentKey key,
            ShipKey ship,
            ComponentRevision expectedRevision,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        ComponentResult<ComponentRecord> live = requireMutable(key, ship, expectedRevision);
        if (!live.isAvailable()) {
            return live;
        }
        ComponentRecord before = live.orElseThrow();
        Optional<ComponentTypeDescriptor> descriptor = catalog.find(before.typeId());
        if (descriptor.isEmpty()) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNKNOWN_TYPE, key, ship));
        }
        ComponentResult<Optional<ComponentExtension>> validated = validateExtension(descriptor.get(), extension);
        if (!validated.isAvailable()) {
            return ComponentResult.unavailable(validated.fault().orElseThrow());
        }
        ComponentRecord after = new ComponentRecord(
                before.key(),
                before.ship(),
                before.typeId(),
                before.origin(),
                before.placement(),
                health,
                operatingState,
                before.revision().next(),
                validated.orElseThrow(),
                tick,
                cause,
                before.grade());
        putLive(after);
        ComponentEvent event = new ComponentEvent.Updated(before, after, tick, cause);
        try {
            publish(event);
        } catch (RuntimeException thrown) {
            putLive(before);
            throw thrown;
        }
        markDirty(ship);
        publishCommitted(event);
        return ComponentResult.of(after);
    }

    /** Applies all CONTACT health changes silently. Publication belongs to the owning transaction. */
    @CalledIn(TickPhase.P8_COMMIT)
    public Optional<List<ComponentEvent.Updated>> applyDamageBatch(
            List<ComponentRecord> expected, List<ComponentStrike> strikes, TickStamp tick) {
        List<ComponentEvent.Updated> events = new ArrayList<>(strikes.size());
        Set<ComponentKey> seen = new LinkedHashSet<>();
        for (int i = 0; i < strikes.size(); i++) {
            ComponentRecord before = expected.get(i);
            ComponentStrike strike = strikes.get(i);
            if (!seen.add(before.key()) || !before.equals(byId.get(before.key()))
                    || before.revision().value() == Long.MAX_VALUE
                    || !before.key().equals(strike.key()) || !before.health().equals(strike.healthBefore())
                    || !before.placement().cell().equals(strike.cell())) {
                return Optional.empty();
            }
            ComponentHealth health = strike.healthAfter();
            ComponentOperatingState operating = before.operatingState();
            if (!health.isIntact()) {
                operating = ComponentOperatingState.DESTROYED;
            } else if (health.current() < before.health().current()
                    && operating == ComponentOperatingState.OPERATIONAL) {
                operating = ComponentOperatingState.DEGRADED;
            }
            var after = new ComponentRecord(before.key(), before.ship(), before.typeId(), before.origin(),
                    before.placement(), health, operating, before.revision().next(), before.extension(), tick,
                    ComponentCause.DAMAGE, before.grade());
            events.add(new ComponentEvent.Updated(before, after, tick, ComponentCause.DAMAGE));
        }
        List<ComponentEvent.Updated> batch = List.copyOf(events);
        batch.forEach(event -> putLive(event.after()));
        return Optional.of(batch);
    }

    /** Restores a batch that has never been published. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void rollbackDamageBatch(List<ComponentEvent.Updated> events) {
        events.forEach(event -> putLive(event.before()));
    }

    /** The transaction is durable in memory. Listener failures are feedback degradation only. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int publishDamageBatch(List<ComponentEvent.Updated> events) {
        if (events.isEmpty()) {
            return 0;
        }
        markDirty(events.get(0).after().ship());
        List<ComponentListener> observers = new ArrayList<>(listeners);
        observers.addAll(commitListeners);
        int failures = 0;
        for (ComponentEvent.Updated event : events) {
            for (ComponentListener observer : observers) {
                try {
                    observer.onComponentEvent(event);
                } catch (RuntimeException failed) {
                    failures++;
                }
            }
        }
        return failures;
    }

    /**
     * Moves a component to a new ship-local cell and orientation.
     *
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @param expectedRevision the revision last observed
     * @param placement the new placement
     * @param cause why it is moving
     * @param tick the committing tick
     * @return the updated record, or a named fault
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public ComponentResult<ComponentRecord> relocate(
            ComponentKey key,
            ShipKey ship,
            ComponentRevision expectedRevision,
            ComponentPlacement placement,
            ComponentCause cause,
            TickStamp tick) {
        Objects.requireNonNull(placement, "placement");
        ComponentResult<ComponentRecord> live = requireMutable(key, ship, expectedRevision);
        if (!live.isAvailable()) {
            return live;
        }
        ComponentRecord before = live.orElseThrow();
        ComponentRecord after = new ComponentRecord(
                before.key(),
                before.ship(),
                before.typeId(),
                before.origin(),
                placement,
                before.health(),
                before.operatingState(),
                before.revision().next(),
                before.extension(),
                tick,
                cause,
                before.grade());
        putLive(after);
        spatialOf(ship).put(after.key(), placement.cell());
        if (after.origin() == ComponentOrigin.PHYSICAL) {
            physicalSpatialOf(ship).put(after.key(), placement.cell());
        }
        ComponentEvent event = new ComponentEvent.Updated(before, after, tick, cause);
        try {
            publish(event);
        } catch (RuntimeException thrown) {
            putLive(before);
            spatialOf(ship).put(before.key(), before.placement().cell());
            if (before.origin() == ComponentOrigin.PHYSICAL) {
                physicalSpatialOf(ship).put(before.key(), before.placement().cell());
            }
            throw thrown;
        }
        markDirty(ship);
        publishCommitted(event);
        return ComponentResult.of(after);
    }

    /**
     * Preserves a component's stable key while assigning it to a reconciled successor ship.
     *
     * <p>This is a structural mutation and therefore commits in P8. Both ship snapshots become
     * dirty. A listener failure restores the old owner and every index before propagating.
     *
     * @param key component to migrate
     * @param from current owner asserted by the reconciliation plan
     * @param expectedRevision revision observed by the plan
     * @param to successor owner
     * @param cause reconciliation cause
     * @param tick committing tick
     * @return migrated record, or a named fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ComponentResult<ComponentRecord> transferOwnership(
            ComponentKey key,
            ShipKey from,
            ComponentRevision expectedRevision,
            ShipKey to,
            ComponentCause cause,
            TickStamp tick) {
        ComponentResult<ComponentRecord> live = requireMutable(key, from, expectedRevision);
        if (!live.isAvailable()) {
            return live;
        }
        return transferOwnership(
                key,
                from,
                expectedRevision,
                to,
                live.orElseThrow().placement(),
                cause,
                tick);
    }

    /**
     * Transfers ownership while explicitly remapping placement into the successor's local frame.
     *
     * @param targetPlacement placement expressed in the target ship's block/model axes
     * @return migrated record, or a named fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ComponentResult<ComponentRecord> transferOwnership(
            ComponentKey key,
            ShipKey from,
            ComponentRevision expectedRevision,
            ShipKey to,
            ComponentPlacement targetPlacement,
            ComponentCause cause,
            TickStamp tick) {
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(targetPlacement, "targetPlacement");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(tick, "tick");
        if (from.equals(to)) {
            throw new IllegalArgumentException("ownership transfer must change the owning ship");
        }
        ComponentResult<ComponentRecord> live = requireMutable(key, from, expectedRevision);
        if (!live.isAvailable()) {
            return live;
        }
        ComponentRecord before = live.orElseThrow();
        ComponentRecord after = new ComponentRecord(
                before.key(),
                to,
                before.typeId(),
                before.origin(),
                targetPlacement,
                before.health(),
                before.operatingState(),
                before.revision().next(),
                before.extension(),
                tick,
                cause,
                before.grade());
        unindex(before);
        index(after);
        ComponentEvent event = new ComponentEvent.OwnershipTransferred(before, after, tick, cause);
        try {
            publish(event);
        } catch (RuntimeException thrown) {
            unindex(after);
            index(before);
            throw thrown;
        }
        markDirty(from);
        markDirty(to);
        publishCommitted(event);
        return ComponentResult.of(after);
    }

    /**
     * Removes a component from the live registry.
     *
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @param expectedRevision the revision last observed
     * @param cause why it is being removed
     * @param tick the committing tick
     * @return the removed record, or a named fault
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public ComponentResult<ComponentRecord> remove(
            ComponentKey key,
            ShipKey ship,
            ComponentRevision expectedRevision,
            ComponentCause cause,
            TickStamp tick) {
        ComponentResult<ComponentRecord> live = requireMutable(key, ship, expectedRevision);
        if (!live.isAvailable()) {
            return live;
        }
        ComponentRecord record = live.orElseThrow();
        unindex(record);
        ComponentEvent event = new ComponentEvent.Removed(record, tick, cause);
        try {
            publish(event);
        } catch (RuntimeException thrown) {
            index(record);
            throw thrown;
        }
        markDirty(ship);
        publishCommitted(event);
        return ComponentResult.of(record);
    }

    /**
     * Looks up a component by identity.
     *
     * @param key the component
     * @return the live record, or {@link ComponentFaultCode#COMPONENT_UNKNOWN}
     */
    public ComponentResult<ComponentRecord> get(ComponentKey key) {
        Objects.requireNonNull(key, "key");
        ComponentRecord record = byId.get(key);
        if (record == null) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.COMPONENT_UNKNOWN));
        }
        return ComponentResult.of(record);
    }

    /**
     * Looks up a component by identity, refusing a wrong-ship reference.
     *
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @return the live record, or a named fault
     */
    public ComponentResult<ComponentRecord> get(ComponentKey key, ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ComponentResult<ComponentRecord> result = get(key);
        if (!result.isAvailable()) {
            return ComponentResult.unavailable(
                    ComponentFault.of(ComponentFaultCode.COMPONENT_UNKNOWN, key, ship));
        }
        ComponentRecord record = result.orElseThrow();
        if (!record.ship().equals(ship)) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.WRONG_SHIP, key, ship));
        }
        return result;
    }

    /**
     * Whether a live component on a ship declares a capability: one lookup in the capability index,
     * for a caller that has a handful of keys and must not walk every holder of the capability.
     *
     * @param ship the ship
     * @param key the component
     * @param capability the capability
     * @return true when the component is live on that ship and declares it
     */
    public boolean hasCapability(ShipKey ship, ComponentKey key, CapabilityId capability) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(capability, "capability");
        Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability = capabilityByShip.get(ship);
        if (byCapability == null) {
            return false;
        }
        LinkedHashSet<ComponentKey> keys = byCapability.get(capability);
        return keys != null && keys.contains(key);
    }

    /**
     * Live records on a ship that declare {@code capability}, in registration order.
     *
     * @param ship the ship
     * @param capability the capability
     * @return matching records; empty when the ship has none, never null
     */
    public List<ComponentRecord> byCapability(ShipKey ship, CapabilityId capability) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(capability, "capability");
        Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability = capabilityByShip.get(ship);
        if (byCapability == null) {
            return List.of();
        }
        LinkedHashSet<ComponentKey> keys = byCapability.get(capability);
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        long stamp = changeStamp(ship);
        Map<CapabilityId, CapabilityList> lists = capabilityLists.computeIfAbsent(ship, ignored -> new HashMap<>());
        CapabilityList cached = lists.get(capability);
        if (cached != null && cached.stamp() == stamp) {
            return cached.records();
        }
        List<ComponentRecord> records = new ArrayList<>(keys.size());
        for (ComponentKey key : keys) {
            ComponentRecord record = byId.get(key);
            if (record != null) {
                records.add(record);
            }
        }
        List<ComponentRecord> built = List.copyOf(records);
        lists.put(capability, new CapabilityList(stamp, built));
        return built;
    }

    private record CapabilityList(long stamp, List<ComponentRecord> records) {
    }

    /**
     * How many of {@link #byCapability} pass a test, without building that list: a console asks every tick.
     *
     * @param ship the ship
     * @param capability the capability
     * @param test which records count
     * @return the count
     */
    public int countByCapability(ShipKey ship, CapabilityId capability, Predicate<ComponentRecord> test) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(test, "test");
        Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability = capabilityByShip.get(ship);
        LinkedHashSet<ComponentKey> keys = byCapability == null ? null : byCapability.get(capability);
        if (keys == null) {
            return 0;
        }
        int count = 0;
        for (ComponentKey key : keys) {
            ComponentRecord record = byId.get(key);
            if (record != null && test.test(record)) {
                count++;
            }
        }
        return count;
    }

    /**
     * How many of {@link #byCapability} are impaired: not {@link ComponentOperatingState#OPERATIONAL}, or with no
     * health left. It is {@link #countByCapability} with that test, but reads only the ship's impaired components,
     * which on an undamaged hull are none: a Helm console asks for her degraded engines every tick.
     *
     * @param ship the ship
     * @param capability the capability
     * @return the count
     */
    public int countImpairedByCapability(ShipKey ship, CapabilityId capability) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(capability, "capability");
        Set<ComponentKey> impaired = impairedByShip.get(ship);
        Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability = capabilityByShip.get(ship);
        LinkedHashSet<ComponentKey> keys = byCapability == null ? null : byCapability.get(capability);
        if (impaired == null || keys == null) {
            return 0;
        }
        int count = 0;
        for (ComponentKey key : impaired) {
            if (keys.contains(key)) {
                count++;
            }
        }
        return count;
    }

    /**
     * A number that is the same at two moments only if no record of this ship was registered, replaced or removed in
     * between: every write of {@link #byId} raises it for the ships it touches, and abandoned live state for all.
     *
     * @param ship the ship
     * @return its change stamp
     */
    public long changeStamp(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Math.max(changedAt.getOrDefault(ship, 0L), abandonedAt);
    }

    /**
     * The first of {@link #byCapability}, without building that list.
     *
     * @param ship the ship
     * @param capability the capability
     * @return the first live record in registration order, or empty
     */
    public Optional<ComponentRecord> firstByCapability(ShipKey ship, CapabilityId capability) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(capability, "capability");
        Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability = capabilityByShip.get(ship);
        LinkedHashSet<ComponentKey> keys = byCapability == null ? null : byCapability.get(capability);
        if (keys != null) {
            for (ComponentKey key : keys) {
                ComponentRecord record = byId.get(key);
                if (record != null) {
                    return Optional.of(record);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Live records on a ship whose cells fall inside {@code region}.
     *
     * <p>Cost is proportional to occupied cubes that intersect the region, not to the region's
     * volume and not to other ships. If more records match than {@link #regionLimit}, the call
     * fails with {@link ComponentFaultCode#REQUEST_TOO_LARGE} rather than truncating.
     *
     * @param ship the ship
     * @param region the inclusive ship-local region
     * @return matching records, or a named fault
     */
    public ComponentResult<List<ComponentRecord>> inRegion(ShipKey ship, BlockRegion region) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        ComponentSpatialIndex index = spatialByShip.get(ship);
        if (index == null) {
            return ComponentResult.of(List.of());
        }
        List<ComponentKey> keys = index.inRegion(region, regionLimit);
        if (keys.size() > regionLimit) {
            return ComponentResult.unavailable(
                    ComponentFault.of(ComponentFaultCode.REQUEST_TOO_LARGE, ship));
        }
        List<ComponentRecord> records = new ArrayList<>(keys.size());
        for (ComponentKey key : keys) {
            ComponentRecord record = byId.get(key);
            if (record != null) {
                records.add(record);
            }
        }
        return ComponentResult.of(List.copyOf(records));
    }

    /**
     * At most {@code limit} physical components in a region after a stable identity cursor.
     *
     * <p>This is the bounded ownership-reconciliation primitive. It never materializes more than
     * one processing call can examine, regardless of the registry's ordinary region result limit.
     */
    ComponentCursorPage physicalInRegionAfter(
            ShipKey ship, BlockRegion region, Optional<ComponentKey> after, int limit) {
        return inRegionAfter(physicalOrderedByShip, ship, region, after, limit);
    }

    /**
     * At most {@code limit} component identities examined in a region after a stable cursor.
     *
     * <p>Ownership migration applies to physical and explicit records alike. The physical-only
     * cursor remains separate for whole-ship discovery cleanup.
     */
    ComponentCursorPage componentsInRegionAfter(
            ShipKey ship, BlockRegion region, Optional<ComponentKey> after, int limit) {
        return inRegionAfter(orderedByShip, ship, region, after, limit);
    }

    private ComponentCursorPage inRegionAfter(
            Map<ShipKey, NavigableSet<ComponentKey>> index,
            ShipKey ship,
            BlockRegion region,
            Optional<ComponentKey> after,
            int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(after, "after");
        if (limit < 1) {
            throw new IllegalArgumentException("component region limit must be positive");
        }
        NavigableSet<ComponentKey> ordered = index.get(ship);
        if (ordered == null || ordered.isEmpty()) {
            return new ComponentCursorPage(List.of(), Optional.empty(), 0, true);
        }
        java.util.Iterator<ComponentKey> candidates = (after.isPresent()
                        ? ordered.tailSet(after.orElseThrow(), false)
                        : ordered)
                .iterator();
        List<ComponentRecord> records = new ArrayList<>();
        ComponentKey lastExamined = null;
        int examined = 0;
        while (candidates.hasNext() && examined < limit) {
            ComponentKey key = candidates.next();
            lastExamined = key;
            examined++;
            ComponentRecord record = byId.get(key);
            if (record != null && region.contains(record.placement().cell())) {
                records.add(record);
            }
        }
        return new ComponentCursorPage(
                records,
                Optional.ofNullable(lastExamined),
                examined,
                !candidates.hasNext());
    }

    /** At most {@code limit} physical records after a stable identity cursor. */
    List<ComponentRecord> physicalAfter(
            ShipKey ship, Optional<ComponentKey> after, int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(after, "after");
        if (limit < 1) {
            throw new IllegalArgumentException("physical cursor limit must be positive");
        }
        NavigableSet<ComponentKey> ordered = physicalOrderedByShip.get(ship);
        if (ordered == null || ordered.isEmpty()) {
            return List.of();
        }
        Iterable<ComponentKey> candidates = after.isPresent()
                ? ordered.tailSet(after.orElseThrow(), false)
                : ordered;
        List<ComponentRecord> records = new ArrayList<>(Math.min(limit, ordered.size()));
        for (ComponentKey key : candidates) {
            ComponentRecord record = byId.get(key);
            if (record != null) {
                records.add(record);
                if (records.size() == limit) {
                    break;
                }
            }
        }
        return List.copyOf(records);
    }

    /**
     * Every live record on a ship, in registration order.
     *
     * @param ship the ship
     * @return the records; empty when none, never null
     */
    public List<ComponentRecord> recordsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        LinkedHashSet<ComponentKey> keys = byShip.get(ship);
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<ComponentRecord> records = new ArrayList<>(keys.size());
        for (ComponentKey key : keys) {
            ComponentRecord record = byId.get(key);
            if (record != null) {
                records.add(record);
            }
        }
        return List.copyOf(records);
    }

    /**
     * At most {@code limit} live records on a ship, without copying the rest of the ship's set.
     *
     * @param ship the ship
     * @param limit maximum returned records, positive
     * @return bounded records in registration order
     */
    public List<ComponentRecord> recordsOf(ShipKey ship, int limit) {
        Objects.requireNonNull(ship, "ship");
        if (limit < 1) {
            throw new IllegalArgumentException("record limit must be positive");
        }
        LinkedHashSet<ComponentKey> keys = byShip.get(ship);
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<ComponentRecord> records = new ArrayList<>(Math.min(keys.size(), limit));
        for (ComponentKey key : keys) {
            ComponentRecord record = byId.get(key);
            if (record != null) {
                records.add(record);
                if (records.size() == limit) {
                    break;
                }
            }
        }
        return List.copyOf(records);
    }

    /** Number of live records on one ship, available from the identity index in constant time. */
    public int countOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Set<ComponentKey> keys = byShip.get(ship);
        return keys == null ? 0 : keys.size();
    }

    /**
     * The capabilities the catalog declares for a live record's type.
     *
     * @param record the record
     * @return the capabilities; empty if the type has since been removed from the catalog
     */
    public Set<CapabilityId> capabilitiesOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return catalog.find(record.typeId())
                .map(ComponentTypeDescriptor::capabilities)
                .orElse(Set.of());
    }

    /**
     * Restores previously persisted records onto a ship that currently has none.
     *
     * <p>Atomic: if any record is rejected, none are inserted. Restored records keep their keys
     * and revisions. The minting counter advances past every restored key. No events are emitted —
     * this is rehydration, not a gameplay mutation.
     *
     * @param ship the ship
     * @param records the records to restore; every record's ship must equal {@code ship}
     * @return the restored records, or a named fault
     */
    @CalledIn({
        TickPhase.P0_RECONCILE_LIFECYCLE,
        TickPhase.P2_APPLY_STRUCTURE_EVENTS,
        TickPhase.P8_COMMIT
    })
    public ComponentResult<List<ComponentRecord>> restoreShip(ShipKey ship, List<ComponentRecord> records) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(records, "records");
        if (byShip.containsKey(ship) && !byShip.get(ship).isEmpty()) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.DUPLICATE_ID, ship));
        }
        List<ComponentRecord> incoming = List.copyOf(records);
        Set<ComponentKey> seen = new LinkedHashSet<>();
        for (ComponentRecord record : incoming) {
            if (!seen.add(record.key())) {
                return ComponentResult.unavailable(
                        ComponentFault.of(ComponentFaultCode.DUPLICATE_ID, record.key(), ship));
            }
            if (!record.ship().equals(ship)) {
                return ComponentResult.unavailable(
                        ComponentFault.of(ComponentFaultCode.WRONG_SHIP, record.key(), ship));
            }
            if (byId.containsKey(record.key())) {
                return ComponentResult.unavailable(
                        ComponentFault.of(ComponentFaultCode.DUPLICATE_ID, record.key(), ship));
            }
            Optional<ComponentTypeDescriptor> descriptor = catalog.find(record.typeId());
            if (descriptor.isEmpty()) {
                return ComponentResult.unavailable(
                        ComponentFault.of(ComponentFaultCode.UNKNOWN_TYPE, record.key(), ship));
            }
            if (!descriptor.get().supports(record.grade())) {
                return ComponentResult.unavailable(
                        ComponentFault.of(ComponentFaultCode.UNSUPPORTED_GRADE, record.key(), ship));
            }
            ComponentResult<Optional<ComponentExtension>> validated =
                    validateExtension(descriptor.get(), record.extension());
            if (!validated.isAvailable()) {
                return ComponentResult.unavailable(validated.fault().orElseThrow());
            }
        }
        for (ComponentRecord record : incoming) {
            index(record);
            if (record.key().value() >= nextKeyValue) {
                if (record.key().value() == Long.MAX_VALUE) {
                    throw new IllegalStateException("component key space exhausted");
                }
                nextKeyValue = record.key().value() + 1L;
                noteCatalogChanged();
            }
        }
        retiredShips.remove(ship);
        for (ComponentLiveIndex index : liveIndexes) {
            incoming.forEach(index::loaded);
        }
        return ComponentResult.of(incoming);
    }

    /**
     * Drops every live record for a ship without emitting remove events.
     *
     * <p>Used around a persistence round-trip: the caller already holds the snapshot that will be
     * written or has already written it. The ship's dirty bit is cleared because the live set no
     * longer differs from what the caller is persisting.
     *
     * @param ship the ship
     * @return the records that were dropped
     */
    @CalledIn({
        TickPhase.P0_RECONCILE_LIFECYCLE,
        TickPhase.P2_APPLY_STRUCTURE_EVENTS,
        TickPhase.P8_COMMIT
    })
    public List<ComponentRecord> dropLiveState(ShipKey ship) {
        List<ComponentRecord> records = recordsOf(ship);
        for (ComponentRecord record : records) {
            unindex(record);
        }
        liveIndexes.forEach(index -> index.unloaded(ship));
        dirtyShips.remove(ship);
        dirtyGeneration.remove(ship);
        retiredShips.remove(ship);
        return records;
    }

    /**
     * Removes a tombstoned ship from live indexes and queues deletion of its durable ship file.
     */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT})
    public void retireShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<ComponentRecord> records = recordsOf(ship);
        for (ComponentRecord record : records) {
            unindex(record);
        }
        liveIndexes.forEach(index -> index.unloaded(ship));
        retiredShips.add(ship);
        markDirty(ship);
    }

    /**
     * Ships whose live component set has changed since they were last marked clean.
     *
     * @return a copy of the dirty set, not cleared
     */
    public Set<ShipKey> dirtyShips() {
        return Set.copyOf(dirtyShips);
    }

    /**
     * Whether the minting counter has changed since the last acknowledged catalog persist.
     *
     * @return true when {@code catalog.dat} needs rewriting
     */
    public boolean catalogDirty() {
        return catalogDirty;
    }

    /**
     * An immutable copy of dirty catalog and ship state for a later writer.
     *
     * <p>Does not clear dirty bits. {@link #acknowledge(ComponentPersistBatch)} does that after a
     * successful write, and only for generations that have not moved.
     *
     * @return empty when nothing changed
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public Optional<ComponentPersistBatch> snapshotDirty() {
        if (!catalogDirty && dirtyShips.isEmpty()) {
            return Optional.empty();
        }
        List<ComponentShipPersist> ships = new ArrayList<>(dirtyShips.size());
        for (ShipKey ship : dirtyShips) {
            ships.add(new ComponentShipPersist(
                    ship,
                    dirtyGeneration.getOrDefault(ship, 0L),
                    retiredShips.contains(ship),
                    retiredShips.contains(ship)
                            ? List.of()
                            : List.of(new ComponentRecordChunk(recordsOf(ship)))));
        }
        return Optional.of(new ComponentPersistBatch(catalogGeneration, catalogDirty, nextKeyValue, ships));
    }

    /**
     * Clears dirty bits that still match {@code batch}'s generations after a successful persist.
     *
     * @param batch the snapshot that was written
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void acknowledge(ComponentPersistBatch batch) {
        Objects.requireNonNull(batch, "batch");
        if (batch.catalogDirty() && batch.catalogGeneration() == catalogGeneration) {
            catalogDirty = false;
        }
        for (ComponentShipPersist entry : batch.ships()) {
            if (dirtyGeneration.getOrDefault(entry.ship(), 0L) == entry.generation()) {
                dirtyShips.remove(entry.ship());
                dirtyGeneration.remove(entry.ship());
                retiredShips.remove(entry.ship());
            }
        }
    }

    /** Selects one dirty ship without copying its records or the dirty set. */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public Optional<ComponentPersistTarget> nextDirtyPersistenceTarget(
            Optional<ShipKey> after) {
        Objects.requireNonNull(after, "after");
        ComponentPersistTarget first = null;
        boolean returnNext = after.isEmpty();
        for (ShipKey ship : dirtyShips) {
            ComponentPersistTarget target = new ComponentPersistTarget(
                    ship,
                    dirtyGeneration.getOrDefault(ship, 0L),
                    retiredShips.contains(ship));
            if (first == null) {
                first = target;
            }
            if (returnNext) {
                return Optional.of(target);
            }
            if (after.filter(ship::equals).isPresent()) {
                returnNext = true;
            }
        }
        return Optional.ofNullable(first);
    }

    /** Returns the current persistence state for one ship without copying its records. */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public Optional<ComponentPersistTarget> persistenceTarget(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!dirtyShips.contains(ship)) {
            return Optional.empty();
        }
        return Optional.of(new ComponentPersistTarget(
                ship,
                dirtyGeneration.getOrDefault(ship, 0L),
                retiredShips.contains(ship)));
    }

    /** Captures at most {@code limit} immutable records after a stable key cursor. */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public ComponentCursorPage snapshotRecordsAfter(
            ShipKey ship, Optional<ComponentKey> after, int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(after, "after");
        if (limit < 1) {
            throw new IllegalArgumentException("snapshot record limit must be positive");
        }
        NavigableSet<ComponentKey> ordered = orderedByShip.get(ship);
        if (ordered == null || ordered.isEmpty()) {
            return new ComponentCursorPage(List.of(), Optional.empty(), 0, true);
        }
        java.util.Iterator<ComponentKey> candidates = (after.isPresent()
                        ? ordered.tailSet(after.orElseThrow(), false)
                        : ordered)
                .iterator();
        List<ComponentRecord> records = new ArrayList<>(Math.min(limit, ordered.size()));
        ComponentKey last = null;
        while (candidates.hasNext() && records.size() < limit) {
            ComponentKey key = candidates.next();
            last = key;
            ComponentRecord record = byId.get(key);
            if (record != null) {
                records.add(record);
            }
        }
        return new ComponentCursorPage(
                records, Optional.ofNullable(last), records.size(), !candidates.hasNext());
    }

    /** Wraps already bounded ship chunks with the current constant-size catalog snapshot. */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public ComponentPersistBatch persistenceBatch(List<ComponentShipPersist> ships) {
        return new ComponentPersistBatch(
                catalogGeneration,
                catalogDirty,
                nextKeyValue,
                Objects.requireNonNull(ships, "ships"));
    }

    /**
     * Drops every live record and resets the minting counter. Used to roll back a failed
     * {@code loadAll} so a half-restored registry is never left live.
     *
     * @param resumeAt the minting counter to restore; must be positive
     */
    @CalledIn(TickPhase.P0_RECONCILE_LIFECYCLE)
    public void abandonLiveState(long resumeAt) {
        if (resumeAt <= 0L) {
            throw new IllegalArgumentException("next key value must be positive, got " + resumeAt);
        }
        liveIndexes.forEach(ComponentLiveIndex::abandoned);
        byId.clear();
        impairedByShip.clear();
        abandonedAt = ++changes;
        byShip.clear();
        orderedByShip.clear();
        physicalOrderedByShip.clear();
        spatialByShip.clear();
        physicalSpatialByShip.clear();
        capabilityByShip.clear();
        capabilityLists.clear();
        dirtyShips.clear();
        dirtyGeneration.clear();
        retiredShips.clear();
        catalogDirty = false;
        catalogGeneration = 0L;
        nextKeyValue = resumeAt;
    }

    /**
     * Clears the catalog dirty bit after a load whose minting counter already matches disk.
     */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P10_PERSIST_AND_PUBLISH})
    public void markCatalogClean() {
        catalogDirty = false;
    }

    /**
     * Marks a ship dirty. Used to re-queue a persist that failed after a snapshot was taken.
     *
     * @param ship the ship
     */
    public void markDirty(ShipKey ship) {
        dirtyShips.add(Objects.requireNonNull(ship, "ship"));
        dirtyGeneration.merge(ship, 1L, Long::sum);
    }

    /**
     * Clears a ship's dirty bit after a successful persist of its current live set.
     *
     * @param ship the ship
     */
    public void markClean(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        dirtyShips.remove(ship);
        dirtyGeneration.remove(ship);
        retiredShips.remove(ship);
    }

    /**
     * The number of live components across every ship.
     *
     * @return the live count
     */
    public int size() {
        return byId.size();
    }

    private ComponentResult<ComponentRecord> requireMutable(
            ComponentKey key, ShipKey ship, ComponentRevision expectedRevision) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(expectedRevision, "expectedRevision");
        ComponentRecord record = byId.get(key);
        if (record == null) {
            return ComponentResult.unavailable(
                    ComponentFault.of(ComponentFaultCode.COMPONENT_UNKNOWN, key, ship));
        }
        if (!record.ship().equals(ship)) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.WRONG_SHIP, key, ship));
        }
        if (!record.revision().equals(expectedRevision)) {
            return ComponentResult.unavailable(
                    ComponentFault.of(ComponentFaultCode.STALE_REVISION, key, ship));
        }
        return ComponentResult.of(record);
    }

    private ComponentResult<Optional<ComponentExtension>> validateExtension(
            ComponentTypeDescriptor descriptor, Optional<ComponentExtension> extension) {
        if (descriptor.extensionRequired() && extension.isEmpty()) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNSUPPORTED_EXTENSION));
        }
        if (extension.isEmpty()) {
            return ComponentResult.of(Optional.empty());
        }
        ComponentExtension payload = extension.get();
        if (!payload.typeId().equals(descriptor.typeId())) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNSUPPORTED_EXTENSION));
        }
        Optional<ComponentExtensionCodec> codec = descriptor.extensionCodec();
        if (codec.isEmpty()) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNSUPPORTED_EXTENSION));
        }
        if (payload.schemaVersion() != codec.get().schemaVersion()) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNSUPPORTED_EXTENSION));
        }
        try {
            codec.get().encode(payload);
        } catch (IllegalArgumentException refused) {
            return ComponentResult.unavailable(ComponentFault.of(ComponentFaultCode.UNSUPPORTED_EXTENSION));
        }
        return ComponentResult.of(extension);
    }

    private void index(ComponentRecord record) {
        putLive(record);
        byShip.computeIfAbsent(record.ship(), ignored -> new LinkedHashSet<>()).add(record.key());
        orderedByShip
                .computeIfAbsent(record.ship(), ignored -> new TreeSet<>(
                        java.util.Comparator.comparingLong(ComponentKey::value)))
                .add(record.key());
        spatialOf(record.ship()).put(record.key(), record.placement().cell());
        if (record.origin() == ComponentOrigin.PHYSICAL) {
            physicalOrderedByShip
                    .computeIfAbsent(record.ship(), ignored -> new TreeSet<>(
                            java.util.Comparator.comparingLong(ComponentKey::value)))
                    .add(record.key());
            physicalSpatialOf(record.ship()).put(record.key(), record.placement().cell());
        }
        Set<CapabilityId> capabilities = catalog.find(record.typeId())
                .map(ComponentTypeDescriptor::capabilities)
                .orElse(Set.of());
        if (!capabilities.isEmpty()) {
            Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability =
                    capabilityByShip.computeIfAbsent(record.ship(), ignored -> new LinkedHashMap<>());
            for (CapabilityId capability : capabilities) {
                byCapability.computeIfAbsent(capability, ignored -> new LinkedHashSet<>()).add(record.key());
            }
        }
    }

    private void unindex(ComponentRecord record) {
        removeLive(record.key());
        LinkedHashSet<ComponentKey> shipKeys = byShip.get(record.ship());
        if (shipKeys != null) {
            shipKeys.remove(record.key());
            if (shipKeys.isEmpty()) {
                byShip.remove(record.ship());
            }
        }
        NavigableSet<ComponentKey> ordered = orderedByShip.get(record.ship());
        if (ordered != null) {
            ordered.remove(record.key());
            if (ordered.isEmpty()) {
                orderedByShip.remove(record.ship());
            }
        }
        ComponentSpatialIndex spatial = spatialByShip.get(record.ship());
        if (spatial != null) {
            spatial.remove(record.key());
            if (spatial.size() == 0) {
                spatialByShip.remove(record.ship());
            }
        }
        ComponentSpatialIndex physical = physicalSpatialByShip.get(record.ship());
        if (physical != null) {
            physical.remove(record.key());
            if (physical.size() == 0) {
                physicalSpatialByShip.remove(record.ship());
            }
        }
        NavigableSet<ComponentKey> physicalOrdered = physicalOrderedByShip.get(record.ship());
        if (physicalOrdered != null) {
            physicalOrdered.remove(record.key());
            if (physicalOrdered.isEmpty()) {
                physicalOrderedByShip.remove(record.ship());
            }
        }
        Map<CapabilityId, LinkedHashSet<ComponentKey>> byCapability = capabilityByShip.get(record.ship());
        if (byCapability != null) {
            List<CapabilityId> empty = new ArrayList<>();
            for (Map.Entry<CapabilityId, LinkedHashSet<ComponentKey>> entry : byCapability.entrySet()) {
                entry.getValue().remove(record.key());
                if (entry.getValue().isEmpty()) {
                    empty.add(entry.getKey());
                }
            }
            for (CapabilityId capability : empty) {
                byCapability.remove(capability);
            }
            if (byCapability.isEmpty()) {
                capabilityByShip.remove(record.ship());
                capabilityLists.remove(record.ship());
            }
        }
    }

    /** The one way a record becomes live, or replaces the live record of its key. */
    private void putLive(ComponentRecord record) {
        ComponentRecord previous = byId.put(record.key(), record);
        changed(record.ship());
        if (previous != null) {
            changed(previous.ship());
            forgetImpaired(previous);
        }
        if (impaired(record)) {
            impairedByShip.computeIfAbsent(record.ship(), ignored -> new HashSet<>()).add(record.key());
        }
    }

    /** The one way a key stops being live. */
    private void removeLive(ComponentKey key) {
        ComponentRecord previous = byId.remove(key);
        if (previous != null) {
            changed(previous.ship());
            forgetImpaired(previous);
        }
    }

    private void changed(ShipKey ship) {
        changedAt.put(ship, ++changes);
    }

    private void forgetImpaired(ComponentRecord record) {
        Set<ComponentKey> keys = impairedByShip.get(record.ship());
        if (keys != null && keys.remove(record.key()) && keys.isEmpty()) {
            impairedByShip.remove(record.ship());
        }
    }

    private static boolean impaired(ComponentRecord record) {
        return record.operatingState() != ComponentOperatingState.OPERATIONAL || !record.health().isIntact();
    }

    private ComponentSpatialIndex spatialOf(ShipKey ship) {
        return spatialByShip.computeIfAbsent(ship, ignored -> new ComponentSpatialIndex());
    }

    private ComponentSpatialIndex physicalSpatialOf(ShipKey ship) {
        return physicalSpatialByShip.computeIfAbsent(ship, ignored -> new ComponentSpatialIndex());
    }

    private ComponentKey mint() {
        if (nextKeyValue == Long.MAX_VALUE) {
            throw new IllegalStateException("component key space exhausted");
        }
        ComponentKey key = new ComponentKey(nextKeyValue++);
        noteCatalogChanged();
        return key;
    }

    private void noteCatalogChanged() {
        catalogDirty = true;
        catalogGeneration++;
    }

    private void publish(ComponentEvent event) {
        List<ComponentListener> snapshot = List.copyOf(listeners);
        for (ComponentListener listener : snapshot) {
            listener.onComponentEvent(event);
        }
    }

    private void publishCommitted(ComponentEvent event) {
        List<ComponentListener> snapshot = List.copyOf(commitListeners);
        for (ComponentListener listener : snapshot) {
            listener.onComponentEvent(event);
        }
    }
}
