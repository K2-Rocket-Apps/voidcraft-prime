package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentFault;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
    private final Map<ShipKey, ComponentSpatialIndex> spatialByShip = new LinkedHashMap<>();
    private final Map<ShipKey, Map<CapabilityId, LinkedHashSet<ComponentKey>>> capabilityByShip =
            new LinkedHashMap<>();
    private final Set<ShipKey> dirtyShips = new LinkedHashSet<>();
    private final Map<ShipKey, Long> dirtyGeneration = new LinkedHashMap<>();
    private final List<ComponentListener> listeners = new ArrayList<>();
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
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(typeId, "typeId");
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
        ComponentResult<Optional<ComponentExtension>> validated = validateExtension(descriptor.get(), extension);
        if (!validated.isAvailable()) {
            return ComponentResult.unavailable(validated.fault().orElseThrow());
        }
        ComponentKey key = mint();
        ComponentRecord record = new ComponentRecord(
                key,
                ship,
                typeId,
                placement,
                health,
                operatingState,
                new ComponentRevision(1L),
                validated.orElseThrow(),
                tick,
                cause);
        index(record);
        try {
            publish(new ComponentEvent.Registered(record, tick, cause));
        } catch (RuntimeException thrown) {
            unindex(record);
            throw thrown;
        }
        markDirty(ship);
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
                before.placement(),
                health,
                operatingState,
                before.revision().next(),
                validated.orElseThrow(),
                tick,
                cause);
        byId.put(after.key(), after);
        try {
            publish(new ComponentEvent.Updated(before, after, tick, cause));
        } catch (RuntimeException thrown) {
            byId.put(before.key(), before);
            throw thrown;
        }
        markDirty(ship);
        return ComponentResult.of(after);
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
                placement,
                before.health(),
                before.operatingState(),
                before.revision().next(),
                before.extension(),
                tick,
                cause);
        byId.put(after.key(), after);
        spatialOf(ship).put(after.key(), placement.cell());
        try {
            publish(new ComponentEvent.Updated(before, after, tick, cause));
        } catch (RuntimeException thrown) {
            byId.put(before.key(), before);
            spatialOf(ship).put(before.key(), before.placement().cell());
            throw thrown;
        }
        markDirty(ship);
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
        try {
            publish(new ComponentEvent.Removed(record, tick, cause));
        } catch (RuntimeException thrown) {
            index(record);
            throw thrown;
        }
        markDirty(ship);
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
        dirtyShips.remove(ship);
        dirtyGeneration.remove(ship);
        return records;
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
                    ship, dirtyGeneration.getOrDefault(ship, 0L), recordsOf(ship)));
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
            }
        }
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
        byId.clear();
        byShip.clear();
        spatialByShip.clear();
        capabilityByShip.clear();
        dirtyShips.clear();
        dirtyGeneration.clear();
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
        byId.put(record.key(), record);
        byShip.computeIfAbsent(record.ship(), ignored -> new LinkedHashSet<>()).add(record.key());
        spatialOf(record.ship()).put(record.key(), record.placement().cell());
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
        byId.remove(record.key());
        LinkedHashSet<ComponentKey> shipKeys = byShip.get(record.ship());
        if (shipKeys != null) {
            shipKeys.remove(record.key());
            if (shipKeys.isEmpty()) {
                byShip.remove(record.ship());
            }
        }
        ComponentSpatialIndex spatial = spatialByShip.get(record.ship());
        if (spatial != null) {
            spatial.remove(record.key());
            if (spatial.size() == 0) {
                spatialByShip.remove(record.ship());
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
            }
        }
    }

    private ComponentSpatialIndex spatialOf(ShipKey ship) {
        return spatialByShip.computeIfAbsent(ship, ignored -> new ComponentSpatialIndex());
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
}
