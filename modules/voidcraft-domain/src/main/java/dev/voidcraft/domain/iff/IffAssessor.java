package dev.voidcraft.domain.iff;

import dev.voidcraft.domain.damage.DamageSubmitObserver;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.RelationSource;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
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
 *   <li><b>Hostile</b> — the target's crew hit the observer's ship within the attack memory (a
 *       damage request the engine accepted, whose provenance names the target as its source), or
 *       holds a fire-control lock on it that is held or degraded: a lock that can guide a weapon.
 *   <li><b>Suspect</b> — the target's crew has the observer's ship designated, or is acquiring a
 *       lock on it. Aiming at a hull without yet being able to guide anything onto it is behaving
 *       like a threat without being one.
 *   <li><b>Neutral</b> — none of the above.
 * </ul>
 *
 * <p><b>Inside a match the side decides allegiance</b> (Issue #314, ADR-0120 D5). When a match owns either ship, the
 * scoreboard is not read for the pair: two ships the match put on one side are friendly whoever is seated, or nobody;
 * two ships it put on opposite sides are hostile from the start, before either fires or locks; and a match ship is
 * never friendly by scoreboard team to a ship no match owns, whose relation conduct decides as before. Conduct
 * decides everything else, and a hit one ship lands on another of its own side is not remembered as an
 * attack: protection refuses it as friendly fire, and it must not turn an ally hostile for return fire. Outside a
 * match nothing here changes.
 *
 * <p>The answer is per observer <em>ship</em>, not per seat, so the Science and Tactical officers
 * on one bridge never disagree about who is shooting at them. Disclosure stays where it was:
 * {@code TruthReduction} withholds the relation below the tier the matrix grants it, so a contact
 * the observer has merely detected reads as unknown however hostile it has been.
 *
 * <p><b>Bounded.</b> The lock, designation and allegiance views are rebuilt from the live
 * registries on every {@link #refresh}, which is O(online players + observers + locks + expired
 * attacks); nothing accumulates in them. Attack memory is the one thing that persists between
 * ticks, and it is capped by {@link IffTuning#maxRememberedAttacks} and expired by
 * {@link IffTuning#attackMemoryTicks}. A pair assessment is a handful of hash lookups.
 *
 * <p><b>What the observer's ship is told.</b> A lock and a designation are another crew's fire-control
 * state, and nothing in the sensor model emits them. Disclosing them as a relation is a deliberate
 * game rule — a fire-control warning receiver, ADR-0053 D2 — and the one this class adds. It is
 * disclosed only as one of four coarse buckets, only to the targeted ship, and only once that ship has
 * classified the contact.
 */
@CalledOn(ThreadRole.GAME)
public final class IffAssessor implements RelationSource, DamageSubmitObserver {

    private final KnowledgeLedger ledger;
    private final LockRegistry locks;
    private final TargetDesignationRegistry designations;
    private final ActorTeams teams;
    private final MatchSides sides;
    private final IffTuning tuning;

    /** Last tick each attacker hit each victim, oldest first so the cap forgets the stalest. */
    private final LinkedHashMap<ShipPair, Long> attacks = new LinkedHashMap<>();

    /** Holder ship to every ship it holds a guiding lock on. Rebuilt each refresh. */
    private final Map<ShipKey, Set<ShipKey>> painting = new HashMap<>();

    /** Holder ship to every ship its crew has designated or is acquiring. Rebuilt each refresh. */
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
        this(ledger, locks, designations, teams, MatchSides.NONE, tuning);
    }

    /**
     * @param ledger the seated observers, which say who crews which ship
     * @param locks every live fire-control lock
     * @param designations what each seat has designated
     * @param teams the scoreboard team of each actor, read only for ships no match owns
     * @param sides the side of every match ship (Issue #314)
     * @param tuning how long and how many attacks are remembered
     */
    public IffAssessor(
            KnowledgeLedger ledger,
            LockRegistry locks,
            TargetDesignationRegistry designations,
            ActorTeams teams,
            MatchSides sides,
            IffTuning tuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.teams = Objects.requireNonNull(teams, "teams");
        this.sides = Objects.requireNonNull(sides, "sides");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Remembers that one ship fired on another.
     *
     * <p>A request with no provenance names no shooter and is not remembered, nor is a hull's own
     * round landing on itself, nor a round one match ship fires on another of her own side. A collision is not
     * remembered unless {@link IffTuning#collisionsAreAttacks} says so (Issue #680): two hulls touching is not a
     * crew's decision to fire.
     */
    @Override
    public void onDamageSubmitted(DamageRequest request, TickStamp tick) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(tick, "tick");
        Optional<DamageProvenance> provenance = request.provenance();
        if (provenance.isEmpty()) {
            return;
        }
        if (provenance.orElseThrow().contact().isPresent() && !tuning.collisionsAreAttacks()) {
            return;
        }
        Optional<ShipKey> source = provenance.orElseThrow().sourceShip();
        if (source.isEmpty()) {
            return;
        }
        ShipKey attacker = source.orElseThrow();
        ShipKey victim = request.ship().ship();
        if (attacker.equals(victim) || sides.sameSide(attacker, victim)) {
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
     * One ship's last hit on another, as the attack memory holds it (ADR-0106).
     *
     * @param attacker the ship whose crew fired
     * @param victim the ship it hit
     * @param tick the last tick it hit
     */
    public record Attack(ShipKey attacker, ShipKey victim, long tick) {
        public Attack {
            Objects.requireNonNull(attacker, "attacker");
            Objects.requireNonNull(victim, "victim");
        }
    }

    /**
     * Every remembered hit at or after a tick, oldest first: what return fire answers (ADR-0106). Bounded by
     * {@link IffTuning#maxRememberedAttacks}.
     *
     * @param sinceTick the earliest tick to report
     * @return the hits
     */
    public List<Attack> attacksSince(long sinceTick) {
        List<Attack> recent = new ArrayList<>();
        for (Map.Entry<ShipPair, Long> attack : attacks.entrySet()) {
            if (attack.getValue() >= sinceTick) {
                recent.add(new Attack(attack.getKey().from(), attack.getKey().to(), attack.getValue()));
            }
        }
        return List.copyOf(recent);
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
        // Insertion order is attack order (a renewed attack is re-put at the young end), so the
        // expired ones are a prefix and the walk stops at the first attack still remembered.
        Iterator<Long> oldest = attacks.values().iterator();
        while (oldest.hasNext() && oldest.next() < horizon) {
            oldest.remove();
        }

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
                // Only a designation the designating crew can still see: one resolved against a
                // track they have lost aims at nothing, and would tell the target it was being
                // aimed at by someone who cannot currently see it.
                Optional<ContactRecord> designated = knowledge.byToken(designation.orElseThrow().contact())
                        .filter(record -> record.state().plotted());
                designated.ifPresent(record ->
                        designating.computeIfAbsent(ship, key -> new HashSet<>()).add(record.target()));
            }
        }
        for (LockRecord lock : locks.all()) {
            Map<ShipKey, Set<ShipKey>> view = switch (lock.cycle().state()) {
                case LOCKED, DEGRADED -> painting;
                case ACQUIRING -> designating;
                // A broken lock is retained only so a reacquisition is cheaper; it emits nothing.
                case BROKEN, UNLOCKED, RELEASED -> null;
            };
            if (view == null) {
                continue;
            }
            Optional<ObserverKnowledge> holder = ledger.knowledgeOf(lock.observer());
            holder.ifPresent(knowledge -> view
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
        if (sides.owns(target) || sides.owns(observerShip)) {
            // Issue #314: inside a match the side is the allegiance, and the scoreboard is only its mirror.
            if (sides.sameSide(target, observerShip)) {
                return IffRelation.FRIENDLY;
            }
            if (sides.owns(target) && sides.owns(observerShip)) {
                // ADR-0123 D2: the other side of the match is the enemy from the start, before it fires or locks.
                return IffRelation.HOSTILE;
            }
        } else if (sharesTeam(target, observerShip)) {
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

    private record ShipPair(ShipKey from, ShipKey to) {
    }
}
