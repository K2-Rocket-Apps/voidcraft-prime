package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.ContactLifecycle;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The server's authoritative per-observer knowledge store.
 *
 * <p>Everything an observer knows enters here through {@link #observe}, ages here through
 * {@link #tick}, and leaves here through {@link #targetGone}, {@link #reseat}, or eviction. No
 * other path exists, and the ledger never reads a ship: it is handed reduced observations. That is
 * the shape that makes the confidentiality boundary provable — a leak would have to be introduced
 * upstream in {@link TruthReduction}, which is a pure function with its own tests, rather than
 * anywhere in this class.
 *
 * <p>Sharing is a deliberate second step rather than a side effect of observing. An observation
 * updates exactly one observer; {@link #share} then copies what policy permits to crewmates and
 * allies, marking the copies with the {@link Provenance} that says where they came from and
 * capping their depth at what the sharing observer actually holds. Folding the two together would
 * have made every observation a fan-out whose cost nobody could bound.
 */
@CalledOn(ThreadRole.GAME)
public final class KnowledgeLedger {

    /**
     * Fields computed from where the observer was standing rather than from the target, and
     * therefore meaningless to an observer on another hull.
     */
    private static final Set<KnowledgeField> OBSERVER_RELATIVE =
            EnumSet.of(KnowledgeField.BEARING, KnowledgeField.RANGE_BAND);

    private final KnowledgeBudget budget;
    private final DecayPolicy policy;
    private final Map<ObserverId, ObserverKnowledge> observers = new LinkedHashMap<>();

    /**
     * @param budget the scale tier's per-observer ceiling
     * @param policy how fast knowledge goes bad
     */
    public KnowledgeLedger(KnowledgeBudget budget, DecayPolicy policy) {
        this.budget = Objects.requireNonNull(budget, "budget");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /**
     * Registers an observer.
     *
     * @param context who they are
     * @return their empty knowledge
     */
    public ObserverKnowledge register(ObserverContext context) {
        Objects.requireNonNull(context, "context");
        ObserverKnowledge existing = observers.get(context.id());
        if (existing == null) {
            ObserverKnowledge created = new ObserverKnowledge(context, budget, policy);
            observers.put(context.id(), created);
            return created;
        }
        if (!existing.context().equals(context)) {
            throw new IllegalArgumentException(
                    "observer " + context.id() + " is already registered in a different seat;"
                            + " a seat change is a reseat, not a re-registration");
        }
        return existing;
    }

    /**
     * Forgets an observer entirely: a disconnect that is not expected to reconnect, or a session
     * that ended.
     *
     * @param observer the observer
     */
    public void unregister(ObserverId observer) {
        observers.remove(Objects.requireNonNull(observer, "observer"));
    }

    /** @return how fast this ledger's knowledge goes bad when nobody refreshes it */
    public DecayPolicy decayPolicy() {
        return policy;
    }

    /**
     * One observer's knowledge.
     *
     * @param observer the observer
     * @return their knowledge, empty when not registered
     */
    public Optional<ObserverKnowledge> knowledgeOf(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        return Optional.ofNullable(observers.get(observer));
    }

    /** @return every registered observer's knowledge */
    public Collection<ObserverKnowledge> all() {
        return List.copyOf(observers.values());
    }

    /**
     * Applies one sensor return.
     *
     * @param observer whose sensors returned it
     * @param observation the reduced return
     * @return what the ledger did
     */
    public KnowledgeOutcome observe(ObserverId observer, Observation observation) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(observation, "observation");
        ObserverKnowledge knowledge = observers.get(observer);
        if (knowledge == null) {
            return KnowledgeOutcome.refused(KnowledgeRefusal.NO_SUCH_OBSERVER);
        }
        Optional<ContactRecord> held = knowledge.of(observation.target());
        if (held.isEmpty()) {
            return acquire(knowledge, observation);
        }
        ContactRecord record = held.get();
        ContactCause cause = switch (record.state()) {
            case ACQUIRING, TRACKED -> ContactCause.REFRESH;
            default -> ContactCause.REACQUISITION;
        };
        // Every state a contact can be held in accepts one of these two causes, so an empty
        // result here would mean the lifecycle table and ContactState had drifted apart.
        ContactState next = ContactLifecycle.next(record.state(), cause).orElseThrow(
                () -> new IllegalStateException(
                        "no " + cause + " transition from " + record.state()));
        ScanTier tier = cappedTier(knowledge, observation.tier(), record.tier());
        int heldTicks = cause == ContactCause.REFRESH
                ? saturatingSum(record.heldTicks(),
                        Math.max(0L, observation.at().tick() - record.lastObserved().tick()))
                : 0;
        knowledge.put(merged(record, observation, next, tier, heldTicks), observation.at());
        return KnowledgeOutcome.applied(next, cause);
    }

    /**
     * Ages every observer's due contacts.
     *
     * <p>Only contacts whose deadline has arrived are touched, so the cost is the number of
     * contacts that actually changed rather than the number held.
     *
     * @param now the current tick
     * @return how many contacts changed
     */
    public int tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        int changed = 0;
        for (ObserverKnowledge knowledge : observers.values()) {
            List<ShipKey> due = knowledge.due(now);
            knowledge.clearDue(now);
            for (ShipKey target : due) {
                Optional<ContactRecord> held = knowledge.of(target);
                if (held.isEmpty()) {
                    continue;
                }
                if (age(knowledge, held.get(), now)) {
                    changed++;
                }
            }
        }
        return changed;
    }

    /**
     * Copies what sharing policy permits from every observer to every eligible peer.
     *
     * <p>A shared contact is never deeper than the sharer's own, is marked with a shared
     * provenance, and is refused when the receiver's set is full and holds nothing less valuable —
     * an ally cannot flood a crewmate's contact budget by sharing.
     *
     * @param now the current tick
     * @return how many contacts were contributed
     */
    public int share(TickStamp now, int maximumContributions) {
        Objects.requireNonNull(now, "now");
        if (maximumContributions < 0) {
            throw new IllegalArgumentException(
                    "share budget must not be negative, got " + maximumContributions);
        }
        Map<ShipKey, List<ObserverKnowledge>> byShip = new LinkedHashMap<>();
        Map<Long, List<ObserverKnowledge>> byAlliance = new LinkedHashMap<>();
        for (ObserverKnowledge knowledge : observers.values()) {
            byShip.computeIfAbsent(knowledge.context().ship(), key -> new ArrayList<>())
                    .add(knowledge);
            long alliance = knowledge.context().alliance();
            if (alliance != 0L) {
                byAlliance.computeIfAbsent(alliance, key -> new ArrayList<>()).add(knowledge);
            }
        }
        int contributed = 0;
        for (ObserverKnowledge source : List.copyOf(observers.values())) {
            for (ContactRecord record : source.contacts()) {
                if (!shareable(record)) {
                    continue;
                }
                for (ObserverKnowledge receiver : receivers(source, record.share(), byShip,
                        byAlliance)) {
                    if (contributed >= maximumContributions) {
                        return contributed;
                    }
                    if (contribute(receiver, source, record, now)) {
                        contributed++;
                    }
                }
            }
        }
        return contributed;
    }

    /**
     * Only first-hand knowledge is shared onward, and never a decoy.
     *
     * <p>A decoy is deliberately indistinguishable from a real contact everywhere a crew can look,
     * and sharing is the one place that has to know the difference. Every bound a decoy has —
     * how many one emitter may place, how many one seat may hold, whether this particular operator
     * was good enough to see through it — is per observer. Letting one fooled seat hand its decoy
     * to the rest of the bridge would put the deception on seats that were never targeted, past
     * caps that were never checked, and past a discrimination test they never had to pass. One
     * emitter would fool a whole crew for the price of fooling its worst operator.
     *
     * <p>Refusing here is invisible: sharing is server-side, and a seat that does not receive a
     * contact cannot tell a decoy that was not shared from a hull nobody else can see.
     *
     * <p>A contact an observer received from someone else is not re-shared. That is what makes one
     * share step terminate: without it, an alliance of three ships would pass the same contact
     * round forever, each hop resetting its provenance and none of them adding information.
     */
    private static boolean shareable(ContactRecord record) {
        return record.share() != SharePolicy.PRIVATE
                && record.state().plotted()
                && record.provenance() == Provenance.OWN_SENSORS
                && !DecoyIdentity.isDecoy(record.target());
    }

    private static List<ObserverKnowledge> receivers(
            ObserverKnowledge source,
            SharePolicy share,
            Map<ShipKey, List<ObserverKnowledge>> byShip,
            Map<Long, List<ObserverKnowledge>> byAlliance) {
        List<ObserverKnowledge> candidates = new ArrayList<>(
                byShip.getOrDefault(source.context().ship(), List.of()));
        if (share == SharePolicy.ALLIANCE && source.context().alliance() != 0L) {
            for (ObserverKnowledge allied
                    : byAlliance.getOrDefault(source.context().alliance(), List.of())) {
                if (!candidates.contains(allied)) {
                    candidates.add(allied);
                }
            }
        }
        candidates.remove(source);
        return candidates;
    }

    /**
     * Marks a target as gone for every observer that holds it.
     *
     * <p>Only holders are told. An observer who never detected the ship learns nothing, which is
     * the difference between a sensor model and a global event feed.
     *
     * @param target the ship
     * @param cause {@link ContactCause#TARGET_UNLOADED} or {@link ContactCause#TARGET_DESTROYED}
     * @param now the current tick
     * @return how many observers were affected
     */
    public int targetGone(ShipKey target, ContactCause cause, TickStamp now) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(now, "now");
        if (cause != ContactCause.TARGET_UNLOADED && cause != ContactCause.TARGET_DESTROYED) {
            throw new IllegalArgumentException("a target only goes away by unload or destruction");
        }
        int affected = 0;
        for (ObserverKnowledge knowledge : observers.values()) {
            if (knowledge.apply(target, cause, now).isPresent()) {
                affected++;
            }
        }
        return affected;
    }

    /**
     * Moves an observer to a new seat, ship, role, or alliance.
     *
     * <p>What survives depends on what changed. A role or alliance change is a
     * {@link ContactCause#PERMISSION_CHANGE} and a ship change is a
     * {@link ContactCause#OBSERVER_TRANSFER}; both drop the contact set, because knowledge belongs
     * to the observer-in-a-seat and carrying it across would let a player launder deep intelligence
     * into a role that never earned it.
     *
     * @param observer the observer
     * @param context their new context
     * @param now the current tick
     * @return the new knowledge, empty when the observer was not registered
     */
    public Optional<ObserverKnowledge> reseat(
            ObserverId observer, ObserverContext context, TickStamp now) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(now, "now");
        if (!context.id().equals(observer)) {
            throw new IllegalArgumentException("a reseat cannot change the observer's identity");
        }
        ObserverKnowledge existing = observers.get(observer);
        if (existing == null) {
            return Optional.empty();
        }
        ContactCause cause = existing.context().ship().equals(context.ship())
                ? ContactCause.PERMISSION_CHANGE
                : ContactCause.OBSERVER_TRANSFER;
        for (ContactRecord record : existing.contacts()) {
            existing.apply(record.target(), cause, now);
        }
        ObserverKnowledge replacement =
                new ObserverKnowledge(context, budget, policy, existing.version());
        observers.put(observer, replacement);
        return Optional.of(replacement);
    }

    /**
     * Resolves a wire token to the target behind it, for one observer only.
     *
     * @param observer the observer that sent the token
     * @param token the token
     * @return the record, empty when this observer holds no such contact
     */
    public Optional<ContactRecord> resolve(ObserverId observer, ContactToken token) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(token, "token");
        return knowledgeOf(observer).flatMap(knowledge -> knowledge.byToken(token));
    }

    private KnowledgeOutcome acquire(ObserverKnowledge knowledge, Observation observation) {
        if (knowledge.full() && !evictFor(knowledge, observation)) {
            return KnowledgeOutcome.refused(KnowledgeRefusal.CONTACT_BUDGET_FULL);
        }
        ScanTier tier = cappedTier(knowledge, observation.tier(), ScanTier.NONE);
        ContactState next = ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.DETECTION)
                .orElseThrow(() -> new IllegalStateException("detection must acquire"));
        ContactRecord record = new ContactRecord(
                knowledge.mintToken(),
                observation.target(),
                next,
                tier,
                tier,
                observation.confidence(),
                observation.at(),
                observation.provenance(),
                knowledge.context().share(),
                observation.estimate(),
                believedWithinTier(observation.believed(), tier),
                0,
                observation.spoofed());
        knowledge.put(record, observation.at());
        return KnowledgeOutcome.applied(next, ContactCause.DETECTION);
    }

    /**
     * Deep contacts are capped separately from contacts.
     *
     * <p>A deep analysis costs an order of magnitude more to replicate than a track, so an
     * observer that could hold 256 of them would blow the ADR-0003 sensor-knowledge share on its
     * own. A return that would exceed the cap is admitted one tier shallower rather than refused:
     * losing the analysis is better than losing the contact.
     */
    private static ScanTier cappedTier(
            ObserverKnowledge knowledge, ScanTier observed, ScanTier current) {
        if (observed != ScanTier.DEEP || current == ScanTier.DEEP) {
            return observed;
        }
        return knowledge.deepContacts() >= knowledge.budget().maximumDeepContacts()
                ? ScanTier.BETTER
                : ScanTier.DEEP;
    }

    private ContactRecord merged(
            ContactRecord record,
            Observation observation,
            ContactState state,
            ScanTier tier,
            int heldTicks) {
        return new ContactRecord(
                record.token(),
                record.target(),
                state,
                tier,
                tier,
                observation.confidence(),
                observation.at(),
                observation.provenance(),
                record.share(),
                observation.estimate(),
                believedWithinTier(observation.believed(), tier),
                heldTicks,
                observation.spoofed());
    }

    private boolean evictFor(ObserverKnowledge knowledge, Observation observation) {
        Optional<ContactRecord> victim = knowledge.leastValuable();
        if (victim.isEmpty()) {
            return false;
        }
        ContactRecord record = victim.get();
        if (record.state().plotted() && record.tier().atLeast(observation.tier())) {
            return false;
        }
        return knowledge.apply(record.target(), ContactCause.EVICTED, observation.at()).isPresent();
    }

    private boolean contribute(
            ObserverKnowledge receiver, ObserverKnowledge source, ContactRecord record,
            TickStamp now) {
        Provenance provenance = source.context().sameCrew(receiver.context())
                ? Provenance.CREW_SHARED
                : Provenance.ALLY_SHARED;
        Optional<ContactRecord> existing = receiver.of(record.target());
        if (existing.isPresent()) {
            ContactRecord current = existing.get();
            if (current.provenance() == Provenance.OWN_SENSORS
                    || current.lastObserved().tick() >= record.lastObserved().tick()) {
                return false;
            }
            Optional<ContactState> next =
                    ContactLifecycle.next(current.state(), ContactCause.SHARED);
            if (next.isEmpty()) {
                return false;
            }
            receiver.put(shared(receiver, current.token(), record, next.get(), provenance,
                    current.tier()), now);
            return true;
        }
        if (receiver.full()) {
            return false;
        }
        Optional<ContactState> next =
                ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.SHARED);
        if (next.isEmpty()) {
            return false;
        }
        receiver.put(shared(receiver, receiver.mintToken(), record, next.get(), provenance,
                ScanTier.NONE), now);
        return true;
    }

    /**
     * Builds the receiving observer's copy of a shared contact.
     *
     * <p>Three things are re-decided for the receiver rather than copied. The tier goes through
     * {@link #cappedTier}, so an ally cannot fill a crewmate's deep-contact budget by sharing
     * — the deep cap is a replication cost and it applies however a contact arrives. The believed
     * values are filtered against the <em>receiver's</em> role grants, because a Science officer's
     * analysis is not a Tactical officer's to hold; the projector would refuse to disclose it
     * anyway, but ADR-0031 D3's property is that the store itself holds nothing unearned, and a
     * store that quietly accumulates other people's intelligence is one careless consumer away
     * from a leak. And the observer-relative fields are dropped when the receiver is on another
     * hull, because a bearing and a range band measured from the sharer's position are simply
     * wrong from anywhere else — a plotted contact pointing the wrong way is a bug before it is a
     * disclosure question.
     */
    private ContactRecord shared(
            ObserverKnowledge receiver,
            ContactToken token,
            ContactRecord source,
            ContactState state,
            Provenance provenance,
            ScanTier currentTier) {
        ScanTier tier = cappedTier(receiver, source.tier(), currentTier);
        boolean sameHull = provenance == Provenance.CREW_SHARED;
        return new ContactRecord(
                token,
                source.target(),
                state,
                tier,
                tier,
                source.confidence(),
                source.lastObserved(),
                provenance,
                SharePolicy.PRIVATE,
                source.estimate(),
                shareable(source.believed(), tier, receiver.context().grants(), sameHull),
                0,
                source.spoofed());
    }

    private static List<BelievedField> shareable(
            List<BelievedField> believed,
            ScanTier tier,
            Set<CommandDomain> grants,
            boolean sameHull) {
        List<BelievedField> kept = new ArrayList<>(believed.size());
        for (BelievedField field : believed) {
            // Each gunner earns the current facing on their own direct sweep.
            if (!field.survivesAt(tier) || field.field() == KnowledgeField.SHIELD_ASPECT
                    || field.field() == KnowledgeField.HULL_POLARIZATION) {
                continue;
            }
            // A network label indexes just the originating seat's own discovery. A peer earns its own
            // labels on the next analysis, even when the reports draw identical subsystem cells.
            if (field.field() == KnowledgeField.POWER_TOPOLOGY
                    && PowerNetworkReading.decode(field.value()).isPresent()) {
                continue;
            }
            if (!sameHull && OBSERVER_RELATIVE.contains(field.field())) {
                continue;
            }
            if (!DisclosureMatrix.INSTANCE.row(field.field()).admits(grants)) {
                continue;
            }
            kept.add(field);
        }
        return List.copyOf(kept);
    }

    private static List<BelievedField> believedWithinTier(
            List<BelievedField> believed, ScanTier tier) {
        List<BelievedField> kept = new ArrayList<>(believed.size());
        for (BelievedField field : believed) {
            if (field.survivesAt(tier)) {
                kept.add(field);
            }
        }
        return List.copyOf(kept);
    }

    private boolean age(ObserverKnowledge knowledge, ContactRecord record, TickStamp now) {
        int age = record.ageTicks(now);
        ScanTier survivingTier = policy.tierAfter(record.observedTier(), age);
        ContactState decayed = policy.stateAfter(age);
        ContactRecord updated = record;
        boolean changed = false;
        if (survivingTier != record.tier()) {
            updated = updated.shedTo(survivingTier).unheld();
            changed = true;
        }
        while (rank(decayed) > rank(ContactState.TRACKED)
                && rank(updated.state()) < rank(decayed)) {
            ContactCause cause = updated.state() == ContactState.LOST
                    ? ContactCause.EXPIRED
                    : ContactCause.DECAY;
            Optional<ContactState> next = ContactLifecycle.next(updated.state(), cause);
            if (next.isEmpty()) {
                break;
            }
            if (next.get() == ContactState.DROPPED) {
                knowledge.remove(record.target(), now);
                return true;
            }
            updated = updated.inState(next.get()).unheld();
            changed = true;
        }
        if (changed) {
            knowledge.put(updated, now);
        } else {
            knowledge.reschedule(updated, now);
        }
        return changed;
    }

    private static int rank(ContactState state) {
        return state.ordinal();
    }

    private static int saturatingSum(int held, long elapsed) {
        return (int) Math.min(Integer.MAX_VALUE, (long) held + elapsed);
    }
}
