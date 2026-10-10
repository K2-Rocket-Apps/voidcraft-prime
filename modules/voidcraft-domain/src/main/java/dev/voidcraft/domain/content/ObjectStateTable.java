package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * The durable state of every object the server has begun to build (ADR-0109 D7, D8), in memory, with its cap.
 *
 * <p>A record is made when realization begins, carrying the geometry it began with, and the table's answer to
 * {@link #effective} is what keeps an object where its blocks are whatever the planner says later. The cap
 * is on <i>new</i> records: a table that holds more than its capacity (the cap was lowered, or a file written
 * under a larger one was loaded) keeps every record, never applies a limit by dropping one, and simply
 * admits no more.
 *
 * <p>{@link #version} grows on every change, which is how the runtime knows a snapshot is worth taking. A
 * restore counts as a change; the runtime notes the version it restored at as already persisted.
 * {@link #geometryVersion} grows only when an object's effective geometry could have changed.
 *
 * <p>Thread ownership: the server game thread. {@link #snapshot} is immutable and may be handed to another.
 */
public final class ObjectStateTable {

    /** Kept in key order, so a snapshot is a copy and not a sort: it is taken on the server thread. */
    private final Map<CelestialKey, ObjectState> states = new TreeMap<>(CelestialKey.TEXT_ORDER);
    private final RecordCap cap;
    private boolean durable = true;
    private long version;
    private long geometryVersion;

    /**
     * A table with a cap of its own.
     *
     * @param capacity the most records a new realization may bring the table to; at least one
     */
    public ObjectStateTable(int capacity) {
        this(new RecordCap(capacity));
    }

    /**
     * A table that shares its cap with the other kinds of durable record (ADR-0109 D8, D12): discoveries and vessel
     * bindings count against the same {@code durable_state_records}, so a new realization defers when they have
     * filled it.
     *
     * @param cap the shared cap; the table registers its own size with it
     */
    public ObjectStateTable(RecordCap cap) {
        this.cap = Objects.requireNonNull(cap, "cap");
        cap.add(states::size);
    }

    /**
     * @param newCapacity the new cap on records, at least one; no record is dropped when it is lowered. It is the
     *     shared cap's, so it moves for every kind of record.
     */
    public void setCapacity(int newCapacity) {
        cap.setCapacity(newCapacity);
    }

    /**
     * @param durable whether snapshots of this table will be written to disk; false when the file cannot be used,
     *     in which case what is realized this run is remembered in memory only
     */
    public void setDurable(boolean durable) {
        this.durable = durable;
    }

    /** @return whether a record made now will survive a restart */
    public boolean durable() {
        return durable;
    }

    /** @return the cap on records */
    public int capacity() {
        return cap.capacity();
    }

    /**
     * Replace the table with what a file held, every record kept.
     *
     * @param saved the records, at most one per key
     */
    public void restore(Collection<ObjectState> saved) {
        Objects.requireNonNull(saved, "saved");
        Map<CelestialKey, ObjectState> restored = new TreeMap<>(CelestialKey.TEXT_ORDER);
        for (ObjectState state : saved) {
            if (restored.putIfAbsent(state.key(), state) != null) {
                throw new IllegalArgumentException("two records for one object: " + state.key());
            }
        }
        states.clear();
        states.putAll(restored);
        version++;
        geometryVersion++;
    }

    /**
     * @param key an object's key
     * @return its record, if realization has begun
     */
    public Optional<ObjectState> get(CelestialKey key) {
        return Optional.ofNullable(states.get(Objects.requireNonNull(key, "key")));
    }

    /** @return whether a new record may be made: every kind of record together is under the cap */
    public boolean canCreate() {
        return cap.hasRoom();
    }

    /**
     * Begin an object: record the geometry it will be built at.
     *
     * @param object the object as it stands, whose centre block, radius and seed are recorded
     * @return the new record, unrealized and untouched
     * @throws IllegalStateException when the object already has a record or the table is at its capacity
     */
    public ObjectState begin(SpaceObject object) {
        Objects.requireNonNull(object, "object");
        if (states.containsKey(object.key())) {
            throw new IllegalStateException("already begun: " + object.key());
        }
        if (!canCreate()) {
            throw new IllegalStateException("the table is at its capacity of " + cap.capacity());
        }
        WorldPoint at = object.position();
        ObjectState state = new ObjectState(object.key(), false, false, object.radiusMetres(), object.seed(),
                (int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
        states.put(object.key(), state);
        version++;
        return state;
    }

    /**
     * Record that every block of an object is placed.
     *
     * @param key an object that has begun
     * @return whether the record changed
     * @throws IllegalStateException when the object has no record
     */
    public boolean complete(CelestialKey key) {
        ObjectState state = states.get(Objects.requireNonNull(key, "key"));
        if (state == null) {
            throw new IllegalStateException("no record for " + key);
        }
        return replace(state, state.asRealized());
    }

    /**
     * Record that a player touched an object.
     *
     * @param key an object's key
     * @return whether a record changed: false when there is none, or it was already touched
     */
    public boolean touch(CelestialKey key) {
        ObjectState state = states.get(Objects.requireNonNull(key, "key"));
        return state != null && replace(state, state.asModified());
    }

    private boolean replace(ObjectState before, ObjectState after) {
        if (after == before) {
            return false;
        }
        states.put(before.key(), after);
        version++;
        return true;
    }

    /**
     * @param planned an object as the planner or the author places it
     * @return the same object with the centre, radius and seed of its record when it has one, so that an
     *     edit to a type's radius range cannot move or resize what already stands; otherwise {@code planned}
     */
    public SpaceObject effective(SpaceObject planned) {
        ObjectState state = states.get(planned.key());
        if (state == null) {
            return planned;
        }
        return new SpaceObject(planned.key(), planned.type(), planned.contentClass(),
                new WorldPoint(state.centreX() + 0.5, state.centreY() + 0.5, state.centreZ() + 0.5),
                state.radiusMetres(), state.seed(), planned.generation());
    }

    /**
     * @return an immutable copy of every record, in the order of the keys' text: what a write persists. It is a
     *     linear copy of what is already in order, so it costs the server thread a few milliseconds at the
     *     default cap of 65,536 records and not the tens a sort by key text did
     */
    public List<ObjectState> snapshot() {
        return List.copyOf(states.values());
    }

    /** @return a number that grows with every change to any record */
    public long version() {
        return version;
    }

    /**
     * @return a number that changes only when what {@link #effective} answers could: a restore. Beginning a record
     *     keeps the geometry the object had, and a touch or a finished build changes no geometry, so none of them
     *     moves this; it is what a sky coalesces on, where {@link #version} is what a save waits for
     */
    public long geometryVersion() {
        return geometryVersion;
    }

    /** @return how many records there are */
    public int size() {
        return states.size();
    }

    /** @return how many records are for objects whose blocks are all placed */
    public int realized() {
        return (int) states.values().stream().filter(ObjectState::realized).count();
    }

    /** @return how many records are for objects a player has touched */
    public int modified() {
        return (int) states.values().stream().filter(ObjectState::modified).count();
    }

    /**
     * @return how many records are for a generation this build does not implement: kept in the file, never
     *     applied, and reported so they are not forgotten
     */
    public int unappliedGenerations() {
        int count = 0;
        for (ObjectState state : states.values()) {
            OptionalInt generation = ObjectGeneration.generationOf(state.key());
            if (generation.isPresent() && !ObjectGeneration.isSupported(generation.getAsInt())) {
                count++;
            }
        }
        return count;
    }
}
