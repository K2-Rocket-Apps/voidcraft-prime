package dev.voidcraft.domain.iff;

import dev.voidcraft.domain.damage.DamageSubmitObserver;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.RelationSource;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Decides what one ship believes another to be, from what its crew could actually know: the
 * server's producer of {@code IFF_RELATION} (Issue #224, ADR-0053).
 *
 * <p>Until this existed the field was a row in the disclosure matrix that nothing filled, so every
 * contact on every display read as unknown. There is still no faction system, and this does not
 * invent one. It uses the two things the server has always had: how a ship has <em>behaved</em>
 * toward the observer's ship, and the scoreboard team its crew are on.
 *
 * <ul>
 *   <li><b>Friendly</b> — a player crewing the target is on the same scoreboard team as a player
 *       crewing the observer's ship. It outranks everything below, as a transponder code does: a
 *       stray friendly round does not turn a wingman into a hostile on every console.
 *   <li><b>Hostile</b> — the target's crew fired on the observer's ship within the attack memory
 *       (a damage request the engine accepted, whose provenance names the target as its source), or
 *       holds a fire-control lock on it that is acquiring, held or degraded. A lock is what a
 *       radar-warning receiver hears, so it is a fact the observer's own ship is entitled to.
 *   <li><b>Suspect</b> — the target's crew has the observer's ship designated. A designation aims
 *       the target's sensors and weapons at the observer's hull without yet painting it, which is
 *       behaving like a threat without being one.
 *   <li><b>Neutral</b> — none of the above.
 * </ul>
 *
 * <p>The answer is per observer <em>ship</em>, not per seat, so the Science and Tactical officers
 * on one bridge never disagree about who is shooting at them. Disclosure stays where it was:
 * {@code TruthReduction} withholds the relation below the tier the matrix grants it, so a contact
 * the observer has merely detected reads as unknown however hostile it has been.
 *
 * <p><b>Bounded.</b> The lock, designation and allegiance views are rebuilt from the live
 * registries on every {@link #refresh}, which is O(observers + locks); nothing accumulates in them.
 * Attack memory is the one thing that persists between ticks, and it is capped by
 * {@link IffTuning#maxRememberedAttacks} and expired by {@link IffTuning#attackMemoryTicks}. A pair
 * assessment is a handful of hash lookups.
 */
@CalledOn(ThreadRole.GAME)
public final class IffAssessor implements RelationSource, DamageSubmitObserver {

    private final KnowledgeLedger ledger;
    private final LockRegistry locks;
    private final TargetDesignationRegistry designations;
    private final ActorTeams teams;
    private final IffTuning tuning;

    /** Last tick each attacker hit each victim, oldest first so the cap forgets the stalest. */
    private final LinkedHashMap<ShipPair, Long> attacks = new LinkedHashMap<>();

    /** Holder ship to every ship it is painting with a live lock. Rebuilt each refresh. */
    private final Map<ShipKey, Set<ShipKey>> painting = new HashMap<>();

    /** Holder ship to every ship its crew has designated. Rebuilt each refresh. */
    private final Map<ShipKey, Set<ShipKey>> designating = new HashMap<>();

    /** Ship to every team its crew are on. Rebuilt each refresh. */
    private final Map<ShipKey, Set<String>> allegiance = new HashMap<>();

    private long now;

    /**
     * @param ledger the seated observers, which say who crews which ship
     * @param locks every live fire-control lock
     * @param designations what each seat has designated
     * @param teams the scoreboard team of each actor
     * @param tuning how long and how many attacks are remembered
     */
    public IffAssessor(
            KnowledgeLedger ledger,
            LockRegistry locks,
            TargetDesignationRegistry designations,
            ActorTeams teams,
            IffTuning tuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.teams = Objects.requireNonNull(teams, "teams");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Remembers that one ship fired on another.
     *
     * <p>A request with no provenance names no shooter and is not remembered, nor is a hull's own
     * round landing on itself.
     */
    @Override
    public void onDamageSubmitted(DamageRequest request, TickStamp tick) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(tick, "tick");
        Optional<DamageProvenance> provenance = request.provenance();
        if (provenance.isEmpty()) {
            return;
        }
        ShipKey attacker = provenance.orElseThrow().sourceShip();
        ShipKey victim = request.ship().ship();
        if (attacker.equals(victim)) {
            return;
        }
        ShipPair pair = new ShipPair(attacker, victim);
        // Removed and re-put so a renewed attack moves to the young end of the insertion order.
        attacks.remove(pair);
        attacks.put(pair, tick.tick());
        while (attacks.size() > tuning.maxRememberedAttacks()) {
            Iterator<ShipPair> oldest = attacks.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    /**
     * Rebuilds the lock, designation and allegiance views from the live registries, and forgets
     * attacks older than the memory.
     *
     * <p>Runs once per tick before the sensor sweep, so every observation this tick is assessed
     * against the same picture.
     *
     * @param tick the current tick
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void refresh(TickStamp tick) {
        now = Objects.requireNonNull(tick, "tick").tick();
        long horizon = now - tuning.attackMemoryTicks();
        attacks.values().removeIf(last -> last < horizon);

        Map<ActorKey, String> teamOf = teams.teams();
        painting.clear();
        designating.clear();
        allegiance.clear();
        for (ObserverKnowledge knowledge : ledger.all()) {
            ShipKey ship = knowledge.context().ship();
            String team = teamOf.get(knowledge.context().actor());
            if (team != null) {
                allegiance.computeIfAbsent(ship, key -> new HashSet<>()).add(team);
            }
            Optional<TargetDesignation> designation = designations.of(knowledge.context().id());
            if (designation.isPresent()) {
                Optional<ContactRecord> designated = knowledge.byToken(designation.orElseThrow().contact());
                designated.ifPresent(record ->
                        designating.computeIfAbsent(ship, key -> new HashSet<>()).add(record.target()));
            }
        }
        for (LockRecord lock : locks.all()) {
            if (!painting(lock.cycle().state())) {
                continue;
            }
            Optional<ObserverKnowledge> holder = ledger.knowledgeOf(lock.observer());
            holder.ifPresent(knowledge -> painting
                    .computeIfAbsent(knowledge.context().ship(), key -> new HashSet<>())
                    .add(lock.target()));
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Always answers: an assessed pair with nothing to go on is {@link IffRelation#NEUTRAL}, and
     * whether the observer may <em>hold</em> that answer is the reduction's decision, not this one's.
     */
    @Override
    public Optional<IffRelation> relationOf(ShipKey target, ShipKey observerShip) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(observerShip, "observerShip");
        return Optional.of(assess(target, observerShip));
    }

    /**
     * The relation one ship holds toward another, from the last refresh.
     *
     * @param target the observed ship
     * @param observerShip the observing ship
     * @return the relation
     */
    public IffRelation assess(ShipKey target, ShipKey observerShip) {
        if (sharesTeam(target, observerShip)) {
            return IffRelation.FRIENDLY;
        }
        Long lastAttack = attacks.get(new ShipPair(target, observerShip));
        if (lastAttack != null && lastAttack >= now - tuning.attackMemoryTicks()) {
            return IffRelation.HOSTILE;
        }
        if (painting.getOrDefault(target, Set.of()).contains(observerShip)) {
            return IffRelation.HOSTILE;
        }
        if (designating.getOrDefault(target, Set.of()).contains(observerShip)) {
            return IffRelation.SUSPECT;
        }
        return IffRelation.NEUTRAL;
    }

    /** @return how many attacker-and-victim pairs are remembered, never above the tuning's cap */
    public int rememberedAttacks() {
        return attacks.size();
    }

    private boolean sharesTeam(ShipKey target, ShipKey observerShip) {
        Set<String> theirs = allegiance.get(target);
        Set<String> ours = allegiance.get(observerShip);
        if (theirs == null || ours == null) {
            return false;
        }
        for (String team : theirs) {
            if (ours.contains(team)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a lock in this state is painting its target: acquiring, held or degraded. A broken
     * lock is retained only for a cheaper reacquisition and is emitting nothing.
     */
    private static boolean painting(LockState state) {
        return state == LockState.ACQUIRING || state == LockState.LOCKED || state == LockState.DEGRADED;
    }

    private record ShipPair(ShipKey from, ShipKey to) {
    }
}
