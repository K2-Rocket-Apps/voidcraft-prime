package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.ContactLifecycle;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * One observer's contact set: bounded, versioned, and aged by deadline rather than by sweep.
 *
 * <p>Ageing is indexed. Every contact knows the earliest tick at which something about it changes —
 * the next lifecycle threshold or the next tier it sheds — and only contacts due at the current
 * tick are touched. A sweep over every contact of every observer every tick would have been the
 * whole-set-per-tick work the architecture rules forbid, and at the fleet tier it is 6,144 records
 * a tick to discover that almost none of them changed.
 *
 * <p>The set is capped by {@link KnowledgeBudget}. When it is full, the least valuable contact is
 * evicted rather than the newest refused: an observer who has filled their set with stale memories
 * should still see the frigate that just decloaked in front of them.
 */
@CalledOn(ThreadRole.GAME)
public final class ObserverKnowledge {

    private final ObserverContext context;
    private final KnowledgeBudget budget;
    private final DecayPolicy policy;
    private final Map<ShipKey, ContactRecord> contacts = new LinkedHashMap<>();
    private final Map<ContactToken, ShipKey> byToken = new LinkedHashMap<>();
    private final Map<ShipKey, Long> changedAt = new LinkedHashMap<>();
    private final NavigableMap<Long, Set<ShipKey>> deadlines = new TreeMap<>();
    private final Map<ShipKey, Long> scheduledKeys = new LinkedHashMap<>();
    private long version;
    private long nextToken = 1L;

    /**
     * @param context who this observer is
     * @param budget the tier's per-observer ceiling
     * @param policy how fast knowledge goes bad
     */
    public ObserverKnowledge(ObserverContext context, KnowledgeBudget budget, DecayPolicy policy) {
        this(context, budget, policy, 0L);
    }

    /**
     * @param context who this observer is
     * @param budget the tier's per-observer ceiling
     * @param policy how fast knowledge goes bad
     * @param initialVersion the version to continue from, non-negative
     *
     * <p>A replacement set continues the observer's version rather than restarting it. A version
     * that goes backwards is worse than useless: {@code ContactProjector.delta} short-circuits when
     * the current version is no newer than the acknowledged one, so a reseat or a reconnect that
     * reset the counter would leave a client holding contacts the server had already dropped, with
     * no delta to withdraw them.
     */
    public ObserverKnowledge(
            ObserverContext context, KnowledgeBudget budget, DecayPolicy policy,
            long initialVersion) {
        this.context = Objects.requireNonNull(context, "context");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.policy = Objects.requireNonNull(policy, "policy");
        if (initialVersion < 0L) {
            throw new IllegalArgumentException(
                    "initial version must not be negative, got " + initialVersion);
        }
        this.version = initialVersion;
    }

    /** @return who this observer is */
    public ObserverContext context() {
        return context;
    }

    /** @return the tier ceiling this set is held to */
    public KnowledgeBudget budget() {
        return budget;
    }

    /** @return the monotonic version of this set */
    public long version() {
        return version;
    }

    /** @return every held contact, in acquisition order */
    public Collection<ContactRecord> contacts() {
        return List.copyOf(contacts.values());
    }

    /** @return how many contacts are held */
    public int size() {
        return contacts.size();
    }

    /**
     * The contact for one target.
     *
     * @param target the ship
     * @return the record, empty when not held
     */
    public Optional<ContactRecord> of(ShipKey target) {
        Objects.requireNonNull(target, "target");
        return Optional.ofNullable(contacts.get(target));
    }

    /**
     * The contact behind one wire token.
     *
     * @param token the token
     * @return the record, empty when this observer holds no such token
     */
    public Optional<ContactRecord> byToken(ContactToken token) {
        Objects.requireNonNull(token, "token");
        ShipKey target = byToken.get(token);
        return target == null ? Optional.empty() : Optional.ofNullable(contacts.get(target));
    }

    /**
     * Mints the next token for this observer.
     *
     * <p>Per observer, so two observers holding the same hull hold unrelated tokens and neither
     * can correlate with the other. Sequential within one observer, which discloses only how many
     * contacts that observer has itself acquired.
     *
     * @return the token
     */
    public ContactToken mintToken() {
        ContactToken token = new ContactToken(nextToken);
        nextToken = Math.addExact(nextToken, 1L);
        return token;
    }

    /**
     * Stores a record, replacing any record for the same target, and reschedules its deadline.
     *
     * @param record the record
     * @param now the current tick
     */
    public void put(ContactRecord record, TickStamp now) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(now, "now");
        ContactRecord previous = contacts.put(record.target(), record);
        if (previous != null) {
            byToken.remove(previous.token());
        }
        unschedule(record.target());
        byToken.put(record.token(), record.target());
        schedule(record, now);
        version = Math.addExact(version, 1L);
        changedAt.put(record.target(), version);
    }

    /**
     * Reschedules a contact's deadline without treating it as a change.
     *
     * <p>Ageing pops a deadline bucket whether or not the contact actually moved. A contact that
     * shed nothing still needs its next deadline, and routing that through {@link #put} would
     * advance the version and make every observer look dirty on a tick where nothing happened.
     *
     * @param record the held record
     * @param now the current tick
     */
    public void reschedule(ContactRecord record, TickStamp now) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(now, "now");
        unschedule(record.target());
        schedule(record, now);
    }

    /**
     * Removes a target's contact.
     *
     * @param target the ship
     * @param now the current tick
     * @return the removed record, empty when nothing was held
     */
    public Optional<ContactRecord> remove(ShipKey target, TickStamp now) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(now, "now");
        ContactRecord removed = contacts.remove(target);
        if (removed == null) {
            return Optional.empty();
        }
        byToken.remove(removed.token());
        unschedule(target);
        changedAt.remove(target);
        version = Math.addExact(version, 1L);
        return Optional.of(removed);
    }

    /**
     * The set version at which one contact last changed.
     *
     * <p>This is what makes a delta a delta. Age and confidence are derived from the current tick,
     * so comparing projections field by field would mark every contact changed on every tick and
     * turn a coalescing stream into a full snapshot twenty times a second. A contact is in a delta
     * because its authoritative record moved, not because time passed.
     *
     * @param target the ship
     * @return the version, or zero when the contact is not held
     */
    public long versionOf(ShipKey target) {
        Objects.requireNonNull(target, "target");
        return changedAt.getOrDefault(target, 0L);
    }

    /** @return true when the set is at its cap */
    public boolean full() {
        return contacts.size() >= budget.maximumContacts();
    }

    /**
     * How many held contacts are at {@link ScanTier#DEEP}.
     *
     * @return the count
     */
    public int deepContacts() {
        int deep = 0;
        for (ContactRecord record : contacts.values()) {
            if (record.tier() == ScanTier.DEEP) {
                deep++;
            }
        }
        return deep;
    }

    /**
     * The contact worth least, for eviction.
     *
     * @return the least valuable record, empty when nothing is held
     */
    public Optional<ContactRecord> leastValuable() {
        return contacts.values().stream().min(ContactValue.byValue());
    }

    /**
     * Every contact whose deadline has arrived.
     *
     * @param now the current tick
     * @return the due targets, in deadline order
     */
    public List<ShipKey> due(TickStamp now) {
        Objects.requireNonNull(now, "now");
        List<ShipKey> due = new ArrayList<>();
        for (Map.Entry<Long, Set<ShipKey>> entry : deadlines.headMap(now.tick(), true).entrySet()) {
            due.addAll(entry.getValue());
        }
        return due;
    }

    /**
     * The tick at which this contact next changes without an observation.
     *
     * @param record the contact
     * @return the deadline tick, empty when nothing further will happen
     */
    public Optional<Long> deadlineOf(ContactRecord record) {
        Objects.requireNonNull(record, "record");
        if (record.state() == ContactState.DROPPED) {
            return Optional.empty();
        }
        long base = record.lastObserved().tick();
        Long stateDeadline = switch (record.state()) {
            case ACQUIRING, TRACKED -> base + policy.degradeAfterTicks();
            case DEGRADED -> base + policy.staleAfterTicks();
            case STALE -> base + policy.loseAfterTicks();
            case LOST -> base + policy.forgetAfterTicks();
            case UNDETECTED, DROPPED -> null;
        };
        Long tierDeadline = null;
        if (record.tier() != ScanTier.NONE) {
            int stepsTaken = record.observedTier().ordinal() - record.tier().ordinal();
            tierDeadline = base + (long) policy.tierDropTicks() * (stepsTaken + 1);
        }
        if (stateDeadline == null) {
            return Optional.ofNullable(tierDeadline);
        }
        if (tierDeadline == null) {
            return Optional.of(stateDeadline);
        }
        return Optional.of(Math.min(stateDeadline, tierDeadline));
    }

    /**
     * Indexes a contact at its next deadline, remembering the key it was filed under.
     *
     * <p>The key is stored rather than recomputed. A deadline already in the past — a shared
     * contact carrying the sharer's observation tick, a restored one, or any write after a missed
     * sweep — is filed at the current tick, so recomputing it later from a different "now" looks
     * up a bucket the entry was never in and orphans it. That leaks index entries and makes a
     * contact due twice.
     */
    private void schedule(ContactRecord record, TickStamp now) {
        deadlineOf(record).ifPresent(deadline -> {
            long key = Math.max(deadline, now.tick());
            deadlines.computeIfAbsent(key, unused -> new LinkedHashSet<>()).add(record.target());
            scheduledKeys.put(record.target(), key);
        });
    }

    private void unschedule(ShipKey target) {
        Long key = scheduledKeys.remove(target);
        if (key == null) {
            return;
        }
        Set<ShipKey> targets = deadlines.get(key);
        if (targets != null) {
            targets.remove(target);
            if (targets.isEmpty()) {
                deadlines.remove(key);
            }
        }
    }

    /**
     * Drops a deadline bucket that has been processed.
     *
     * @param now the current tick
     */
    public void clearDue(TickStamp now) {
        Objects.requireNonNull(now, "now");
        for (Set<ShipKey> targets : deadlines.headMap(now.tick(), true).values()) {
            targets.forEach(scheduledKeys::remove);
        }
        deadlines.headMap(now.tick(), true).clear();
    }

    /**
     * How many contacts are currently indexed for a future deadline.
     *
     * <p>Exposed so a test can assert that ageing is indexed rather than swept: a full sweep and a
     * deadline index produce the same states, and the only observable difference is how many
     * records were examined to get there.
     *
     * @return the index size
     */
    public int scheduledContacts() {
        return scheduledKeys.size();
    }

    /**
     * Applies a cause to one held contact, moving it through {@link ContactLifecycle}.
     *
     * @param target the ship
     * @param cause why it is changing
     * @param now the current tick
     * @return the new state, empty when the contact is not held or the cause is not legal
     */
    public Optional<ContactState> apply(ShipKey target, ContactCause cause, TickStamp now) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(now, "now");
        ContactRecord record = contacts.get(target);
        if (record == null) {
            return Optional.empty();
        }
        Optional<ContactState> next = ContactLifecycle.next(record.state(), cause);
        if (next.isEmpty()) {
            return Optional.empty();
        }
        if (next.get() == ContactState.DROPPED) {
            remove(target, now);
            return next;
        }
        put(record.inState(next.get()), now);
        return next;
    }
}
