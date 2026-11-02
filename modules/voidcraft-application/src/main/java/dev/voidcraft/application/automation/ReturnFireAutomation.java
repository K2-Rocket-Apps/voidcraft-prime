package dev.voidcraft.application.automation;

import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.firecontrol.WeaponBankIndex;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.helm.WaypointGeometry;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * RETURN FIRE (ADR-0106): a ship that is shot at answers, on her own, whoever is shooting at her.
 *
 * <p><b>When.</b> Every {@value #EVALUATE_EVERY_TICKS} ticks it reads the IFF attack memory: which ships hit which
 * within the last {@value #CEASE_TICKS} ticks. A ship that was hit answers when nobody else is fighting her: ENGAGE
 * ALL is not running on her, no crew member holds her Tactical console, and she carries a weapon. A friendly
 * attacker is never answered.
 *
 * <p><b>How.</b> Exactly as ENGAGE ALL fights, through the same station commands a crew presses. It opens one
 * server seat at her lowest-numbered Tactical console ({@link StationAccessMode#SERVER}, so nothing it knows is
 * shown to a player), designates the nearest attacker, tracks every attacker so each is locked, and presses a
 * {@link AimMode#TRACKED} bank fire for every energy family she carries every {@value #FIRE_EVERY_TICKS} ticks, and
 * a torpedo salvo every {@value #SALVO_EVERY_TICKS} ticks while any attacker's lock guides well. It never touches
 * the Helm: she does not fly.
 *
 * <p><b>Until.</b> An attacker that has not hit her for {@value #CEASE_TICKS} ticks, has been destroyed, or has gone
 * from her sensors is no longer answered; with none left the seat stands down. A crew member who sits down at the
 * console, presses one of its controls, or orders ENGAGE ALL takes it ({@link LeaseYield}).
 *
 * <p><b>Cost.</b> Per evaluation, one pass over the attack memory, which {@code IffTuning.maxRememberedAttacks}
 * bounds. Per answering ship per tick, one seat renewal and one lease read; per evaluation, one lookup per attacker
 * in the seat's own knowledge. No scan.
 */
@CalledOn(ThreadRole.GAME)
public final class ReturnFireAutomation implements LeaseYield {

    /** How often the attack memory is read, and each answer's attackers looked at again. */
    public static final int EVALUATE_EVERY_TICKS = 20;
    /** How often the energy volley is fired. */
    public static final int FIRE_EVERY_TICKS = 10;
    /** How often the torpedo salvo is pressed while a lock is good. */
    public static final int SALVO_EVERY_TICKS = 40;
    /** How long after an attacker's last hit she stops answering it: it has stopped shooting. */
    public static final int CEASE_TICKS = 200;

    /**
     * Issue #312: a ship her sensors show out of the fight is still answered while it keeps hitting her,
     * within this many ticks of its last hit. Out of the fight means it cannot fight a battle (it may have
     * lost only its drives), not that it cannot shoot.
     */
    public static final int STILL_FIRING_TICKS = 60;
    /**
     * How long a new seat may take to see any of its attackers before it gives up: a seat's first sweeps take
     * several seconds to fill its picture.
     */
    public static final int FIRST_LOOK_TICKS = 200;
    /** How good a guiding lock must be before a torpedo is launched on it. */
    public static final int GOOD_LOCK_PERMILLE = 500;
    /** The most ships answering at once. */
    public static final int MAX_ANSWERING = 64;
    /** How long a ship whose seat or lease was refused waits before it is tried again. */
    public static final int RETRY_TICKS = 100;

    /** Its seats' session ids: clear of ENGAGE ALL's, the course keeper's, the scenario crews' and every player's. */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 22);

    /** Its actors, one per ship, clear of the course keeper's, the scenario crews' and every player's. */
    public static final long ACTOR_BASE = 5_000_000_000_000_000_000L;

    private static final Set<ContactState> SEEN =
            EnumSet.of(ContactState.ACQUIRING, ContactState.TRACKED, ContactState.DEGRADED);

    private final Ports ports;
    private final Map<ShipKey, Answer> answering = new LinkedHashMap<>();
    private final Map<ShipKey, Long> refusedUntil = new LinkedHashMap<>();
    private final Map<ShipKey, String> lastEnded = new LinkedHashMap<>();
    /** The last hit each ship had already answered, or found nothing to answer, when it stood down. */
    private final Map<ShipKey, Long> answeredUpTo = new LinkedHashMap<>();
    private long nextSlot;
    private int nextIncarnation = 1;
    private long lastEvaluated = Long.MIN_VALUE / 2;

    /**
     * What it reads and acts through.
     *
     * @param gateway the station boundary every seat and command goes through
     * @param stations which consoles each ship has
     * @param directory which ships are active
     * @param state each ship's frame, for which attacker is nearest
     * @param knowledge each seat's own sensor knowledge
     * @param locks each seat's locks
     * @param designations each seat's designation and track list
     * @param banks each ship's weapon banks
     * @param attacks the IFF attack memory: who hit whom, and when
     * @param engageAll ENGAGE ALL, which outranks it on any ship it fights
     * @param barred why a ship may not return fire at all (ADR-0146 D5/D7): her crew switched it off at an Automation
     *     Console, or a Fleet Battle holds her; empty when she may
     */
    public record Ports(
            StationGateway gateway,
            StationRegistry stations,
            ShipDirectory directory,
            ShipStatePort state,
            KnowledgeLedger knowledge,
            LockRegistry locks,
            TargetDesignationRegistry designations,
            WeaponBankIndex banks,
            IffAssessor attacks,
            EngageAllAutomation engageAll,
            java.util.function.Function<ShipKey, Optional<String>> barred) {

        /**
         * Ports under which every ship may return fire: the shape before ADR-0146.
         *
         * @param gateway the station boundary
         * @param stations which consoles each ship has
         * @param directory which ships are active
         * @param state each ship's frame
         * @param knowledge each seat's own sensor knowledge
         * @param locks each seat's locks
         * @param designations each seat's designation and track list
         * @param banks each ship's weapon banks
         * @param attacks the IFF attack memory
         * @param engageAll ENGAGE ALL
         */
        public Ports(StationGateway gateway, StationRegistry stations, ShipDirectory directory, ShipStatePort state,
                KnowledgeLedger knowledge, LockRegistry locks, TargetDesignationRegistry designations,
                WeaponBankIndex banks, IffAssessor attacks, EngageAllAutomation engageAll) {
            this(gateway, stations, directory, state, knowledge, locks, designations, banks, attacks, engageAll,
                    ship -> Optional.empty());
        }

        public Ports {
            Objects.requireNonNull(barred, "barred");
            Objects.requireNonNull(gateway, "gateway");
            Objects.requireNonNull(stations, "stations");
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(knowledge, "knowledge");
            Objects.requireNonNull(locks, "locks");
            Objects.requireNonNull(designations, "designations");
            Objects.requireNonNull(banks, "banks");
            Objects.requireNonNull(attacks, "attacks");
            Objects.requireNonNull(engageAll, "engageAll");
        }
    }

    /**
     * @param ports what it reads and acts through
     */
    public ReturnFireAutomation(Ports ports) {
        this.ports = Objects.requireNonNull(ports, "ports");
    }

    /** The actor a ship's return fire acts under. */
    static ActorKey actorOf(ShipKey ship) {
        return new ActorKey(ACTOR_BASE + Math.floorMod(ship.value(), 900_000_000_000_000_000L));
    }

    /**
     * One tick, in P3 after the station drain and after ENGAGE ALL: start answering ships that were hit, and fight
     * on, or stand down, for every ship already answering. What it submits drains next tick.
     *
     * @param now the tick
     */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        Map<ShipKey, Map<ShipKey, Long>> hitBy = null;
        if (now.tick() - lastEvaluated >= EVALUATE_EVERY_TICKS) {
            lastEvaluated = now.tick();
            hitBy = recentAttacks(now);
            refusedUntil.values().removeIf(until -> until <= now.tick());
            answeredUpTo.values().removeIf(tick -> tick < now.tick() - CEASE_TICKS);
            for (Map.Entry<ShipKey, Map<ShipKey, Long>> hit : hitBy.entrySet()) {
                ShipKey ship = hit.getKey();
                if (answering.containsKey(ship) || refusedUntil.containsKey(ship)) {
                    continue;
                }
                // Only a hit newer than the last she stood down from, by a ship that still exists: a destroyed
                // attacker's hits stay in the attack memory for CEASE_TICKS and must not seat her again and again.
                long newest = hit.getValue().values().stream().mapToLong(Long::longValue).max().orElse(Long.MIN_VALUE);
                boolean alive = hit.getValue().keySet().stream()
                        .anyMatch(attacker -> ports.directory().resolve(attacker).isAvailable());
                if (alive && newest > answeredUpTo.getOrDefault(ship, Long.MIN_VALUE)) {
                    start(ship, now, newest);
                }
            }
        }
        for (Answer answer : List.copyOf(answering.values())) {
            step(answer, hitBy, now);
        }
    }

    /** Victim to attacker to last hit, over the last {@value #CEASE_TICKS} ticks. */
    private Map<ShipKey, Map<ShipKey, Long>> recentAttacks(TickStamp now) {
        Map<ShipKey, Map<ShipKey, Long>> hitBy = new LinkedHashMap<>();
        for (IffAssessor.Attack attack : ports.attacks().attacksSince(now.tick() - CEASE_TICKS)) {
            hitBy.computeIfAbsent(attack.victim(), key -> new LinkedHashMap<>())
                    .merge(attack.attacker(), attack.tick(), Math::max);
        }
        return hitBy;
    }

    private void start(ShipKey ship, TickStamp now, long newestHit) {
        Optional<String> barred = ports.barred().apply(ship);
        if (barred.isPresent()) {
            // ADR-0146: switched off by her crew, or held by a Fleet Battle. The hit is counted as answered so the
            // same hit does not seat her the moment the switch comes back on.
            answeredUpTo.put(ship, newestHit);
            if (!lastEnded.containsKey(ship) || !lastEnded.get(ship).endsWith(barred.orElseThrow())) {
                remember(ship, String.format(Locale.ROOT, "did not answer a hit at tick %d: %s", now.tick(),
                        barred.orElseThrow()));
            }
            return;
        }
        if (answering.size() >= MAX_ANSWERING || ports.engageAll().view(ship).phase().active()
                || ports.banks().counts(ship).isEmpty()) {
            return;
        }
        var resolved = ports.directory().resolve(ship);
        var state = ports.directory().stateOf(ship);
        if (!resolved.isAvailable() || !state.isAvailable() || state.orElseThrow() != ShipLifecycleState.ACTIVE) {
            return;
        }
        List<StationDescriptor> consoles = ports.stations().stationsOf(ship, StationRoles.TACTICAL);
        Optional<StationDescriptor> tactical = consoles.stream()
                .min(Comparator.comparingLong(station -> station.id().value()));
        // Tactical is a role, not a console (ADR-0100): a crew member at any of her Tactical consoles is fighting her.
        if (tactical.isEmpty() || consoles.stream().anyMatch(console -> crewed(console.id())) || claimed(ship)) {
            refusedUntil.put(ship, now.tick() + RETRY_TICKS);
            return;
        }
        ShipHandle handle = resolved.orElseThrow();
        long slot = nextSlot;
        nextSlot = (nextSlot + 1) % (1L << 20);
        SessionKey seat = new SessionKey(SESSION_BASE + slot, nextIncarnation++);
        StationResult<StationSession> opened = ports.gateway().openSession(
                seat, actorOf(ship), handle, tactical.orElseThrow().id(), StationAccessMode.SERVER, now);
        if (!opened.isAvailable()) {
            refusedUntil.put(ship, now.tick() + RETRY_TICKS);
            return;
        }
        Answer answer = new Answer(handle, tactical.orElseThrow().id(), seat, now.tick());
        answer.lastHit = newestHit;
        // Registered before its lease is taken, so its own acquisition is recognised as its own.
        answering.put(ship, answer);
        // A crew member who holds the console keeps it: the protocol refuses this seat, and nothing yields to it.
        StationResult<ControlLease> lease = ports.gateway().acquire(seat, now);
        if (!lease.isAvailable()) {
            answering.remove(ship);
            ports.gateway().closeSession(seat, now);
            refusedUntil.put(ship, now.tick() + RETRY_TICKS);
            return;
        }
        Map<BankFamily, Boolean> families = new java.util.EnumMap<>(BankFamily.class);
        for (Map.Entry<WeaponBank, Integer> bank : ports.banks().counts(ship).entrySet()) {
            if (bank.getValue() > 0) {
                families.put(bank.getKey().family(), Boolean.TRUE);
            }
        }
        answer.launchers = families.containsKey(BankFamily.LAUNCHER);
        families.remove(BankFamily.LAUNCHER);
        answer.energyFamilies = List.copyOf(families.keySet());
        lastEnded.remove(ship);
    }

    private void step(Answer answer, Map<ShipKey, Map<ShipKey, Long>> hitBy, TickStamp now) {
        ShipKey ship = answer.ship.ship();
        if (!current(answer.ship)) {
            standDown(answer, now, "the ship left the active set");
            return;
        }
        if (ports.engageAll().view(ship).phase().active()) {
            standDown(answer, now, "ENGAGE ALL took the ship");
            return;
        }
        Optional<String> barred = ports.barred().apply(ship);
        if (barred.isPresent()) {
            standDown(answer, now, barred.orElseThrow());
            return;
        }
        ports.gateway().touch(answer.seat, now);
        if (ports.gateway().leaseOf(answer.seat).isEmpty()) {
            standDown(answer, now, "its lease ended");
            return;
        }
        if (ports.stations().stationsOf(ship, StationRoles.TACTICAL).stream()
                .anyMatch(console -> crewed(console.id()))) {
            standDown(answer, now, "a crew member holds another of her Tactical consoles");
            return;
        }
        Optional<ObserverKnowledge> knowledge = ports.knowledge().knowledgeOf(observerOf(answer.seat))
                .filter(held -> held.context().ship().equals(ship));
        if (knowledge.isEmpty()) {
            // Its seat becomes an observer at the next sensor sync.
            return;
        }
        if (hitBy != null) {
            evaluate(answer, knowledge.orElseThrow(), hitBy.getOrDefault(ship, Map.of()), now);
            if (!answering.containsKey(ship)) {
                return;
            }
        }
        if (answer.attackers.isEmpty()) {
            return;
        }
        ObserverId observer = observerOf(answer.seat);
        boolean designated = ports.designations().of(observer).map(TargetDesignation::contact)
                .filter(contact -> contact.value() == answer.attackers.get(0)).isPresent();
        if (!designated) {
            if (now.tick() - answer.lastDesignated >= EVALUATE_EVERY_TICKS) {
                answer.lastDesignated = now.tick();
                submit(answer, StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                        new CommandPayload.TargetSelectionPayload(answer.attackers.get(0), OptionalInt.empty()), now);
            }
            return;
        }
        if (!answer.energyFamilies.isEmpty() && now.tick() - answer.lastFired >= FIRE_EVERY_TICKS) {
            answer.lastFired = now.tick();
            answer.volleys++;
            for (BankFamily family : answer.energyFamilies) {
                submit(answer, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, new CommandTarget.OnShip(ship),
                        new CommandPayload.BankFirePayload(new BankSelector.Family(family), AimMode.TRACKED), now);
            }
        }
        if (answer.launchers && now.tick() - answer.lastSalvo >= SALVO_EVERY_TICKS && goodLock(answer, observer)) {
            answer.lastSalvo = now.tick();
            answer.salvos++;
            submit(answer, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, new CommandTarget.OnShip(ship),
                    new CommandPayload.BankFirePayload(new BankSelector.Family(BankFamily.LAUNCHER), AimMode.TRACKED),
                    now);
        }
    }

    /** Which of the ships that hit her she still answers, nearest first, and her track list set to them. */
    private void evaluate(Answer answer, ObserverKnowledge knowledge, Map<ShipKey, Long> attackers, TickStamp now) {
        for (long hit : attackers.values()) {
            answer.lastHit = Math.max(answer.lastHit, hit);
        }
        List<ContactRecord> answered = new ArrayList<>();
        for (ShipKey attacker : attackers.keySet()) {
            if (!ports.directory().resolve(attacker).isAvailable()) {
                continue;
            }
            Optional<ContactRecord> record = knowledge.of(attacker);
            if (record.isEmpty() || !SEEN.contains(record.orElseThrow().state())
                    || relationOf(record.orElseThrow()).filter(relation -> relation == IffRelation.FRIENDLY)
                            .isPresent()
                    || (outOfTheFight(record.orElseThrow())
                            && now.tick() - attackers.get(attacker) > STILL_FIRING_TICKS)) {
                // Issue #312: a ship her sensors show out of the fight is answered only while it is still hitting
                // her; a wreck that has stopped is left alone.
                continue;
            }
            answered.add(record.orElseThrow());
        }
        if (answered.isEmpty()) {
            boolean anyLeft = attackers.keySet().stream().anyMatch(ship -> ports.directory().resolve(ship)
                    .isAvailable());
            if (!anyLeft || answer.everSaw || now.tick() - answer.since >= FIRST_LOOK_TICKS) {
                standDown(answer, now, anyLeft ? "no ship shooting at her is in her sensors"
                        : "every ship that shot at her has stopped or is destroyed");
            }
            return;
        }
        answer.everSaw = true;
        ShipResult<ShipFrame> frame = ports.state().frameOf(answer.ship);
        if (frame.isAvailable()) {
            WorldPoint here = WaypointGeometry.shipPosition(frame.orElseThrow());
            answered.sort(Comparator.comparingDouble((ContactRecord record) ->
                    record.estimate().position().distanceTo(here)).thenComparingLong(record -> record.token().value()));
        }
        List<Long> tokens = new ArrayList<>();
        for (ContactRecord record : answered) {
            if (tokens.size() >= CommandPayload.TargetTracksPayload.MAX_TRACKS) {
                break;
            }
            tokens.add(record.token().value());
        }
        answer.attackers = List.copyOf(tokens);
        boolean held = ports.designations().tracks(observerOf(answer.seat)).stream()
                .map(token -> token.value()).toList().equals(tokens);
        if (!held) {
            submit(answer, StationCommandKinds.TARGETING_SET_TRACKS, CommandTarget.NONE,
                    new CommandPayload.TargetTracksPayload(tokens), now);
        }
    }

    /** Whether any lock guides well on an attacker past a torpedo's arming run: a round launched there arms. */
    private boolean goodLock(Answer answer, ObserverId observer) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(answer.ship);
        if (!frame.isAvailable()) {
            return false;
        }
        WorldPoint here = WaypointGeometry.shipPosition(frame.orElseThrow());
        for (LockRecord lock : ports.locks().allOf(observer)) {
            if (EngageAllAutomation.goodLockPastArmingRun(lock, here)) {
                return true;
            }
        }
        return false;
    }

    private void standDown(Answer answer, TickStamp now, String reason) {
        ShipKey ship = answer.ship.ship();
        if (answering.get(ship) != answer) {
            return;
        }
        answering.remove(ship);
        answeredUpTo.put(ship, answer.lastHit);
        ports.gateway().release(answer.seat, now);
        ports.gateway().closeSession(answer.seat, now);
        remember(ship, String.format(Locale.ROOT, "stood down at tick %d after %d volley(s) and %d salvo(s): %s",
                now.tick(), answer.volleys, answer.salvos, reason));
    }

    private void remember(ShipKey ship, String line) {
        lastEnded.remove(ship);
        lastEnded.put(ship, line);
        while (lastEnded.size() > MAX_ANSWERING * 4) {
            lastEnded.remove(lastEnded.keySet().iterator().next());
        }
    }

    private void submit(Answer answer, StationCommandKind kind, CommandTarget target, CommandPayload payload,
            TickStamp now) {
        ports.gateway().submit(new CommandEnvelope(answer.seat, answer.nextSequence++, kind, answer.ship,
                answer.station, target, payload), now);
    }

    /**
     * Whether a crew member holds a console's lease: anyone but return fire's own seats and the seats that give
     * their console up when claimed — a crew actor's (ADR-0112 D5) yields to return fire's claim, so it does not
     * keep return fire from answering.
     */
    private boolean crewed(StationId station) {
        return ports.gateway().leasesAt(station).stream().anyMatch(lease -> !ownsSession(lease.holder())
                && !ports.gateway().yieldingSeat(lease.holder()));
    }

    /**
     * Whether Tactical's controls are held by a claim: the Captain's from the command chair, or the ship computer's
     * carrying out a crew member's order (ADR-0132, ADR-0141 D2). The crew's order outranks the ship's automation, so
     * return fire does not seat itself over it, which would hand the claim back.
     */
    private boolean claimed(ShipKey ship) {
        return ports.gateway().claimsOn(ship).stream().anyMatch(claim -> claim.console().equals(StationRoles.TACTICAL)
                && !ownsSession(claim.holder()));
    }

    private boolean current(ShipHandle ship) {
        var resolved = ports.directory().resolve(ship.ship());
        var state = ports.directory().stateOf(ship.ship());
        return resolved.isAvailable() && resolved.orElseThrow().equals(ship)
                && state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE;
    }

    // -----------------------------------------------------------------
    // The crew outranks it
    // -----------------------------------------------------------------

    /**
     * A crew seat, or ENGAGE ALL's, claims the Tactical console return fire holds: it stands down and the console is
     * free for them. A claim at another console of the ship needs nothing from it.
     */
    @Override
    public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(claimant, "claimant");
        for (Answer answer : List.copyOf(answering.values())) {
            if (answer.seat.equals(claimant)) {
                return false;
            }
            // At any of her Tactical consoles (ADR-0100): the crew outranks it wherever they sit.
            boolean hers = ports.gateway().descriptor(station)
                    .filter(claimed -> claimed.ship().equals(answer.ship.ship())
                            && claimed.role().equals(StationRoles.TACTICAL))
                    .isPresent();
            if (hers) {
                standDown(answer, tick, "the crew took a Tactical console");
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean ownsSession(SessionKey session) {
        Objects.requireNonNull(session, "session");
        for (Answer answer : answering.values()) {
            if (answer.seat.equals(session)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a ship is returning fire.
     *
     * @param ship the ship
     * @return true while its seat answers an attacker
     */
    public boolean answering(ShipKey ship) {
        return answering.containsKey(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * What return fire is doing for one ship, for {@code inspect combat}.
     *
     * @param ship the ship
     * @return one line, empty when it has never answered for her
     */
    public Optional<String> describe(ShipKey ship) {
        Answer answer = answering.get(Objects.requireNonNull(ship, "ship"));
        if (answer != null) {
            return Optional.of(String.format(Locale.ROOT, "return fire since tick %d at %s: answering %d attacker(s)"
                    + " (%s), %d volley(s), %d salvo(s)", answer.since, answer.station, answer.attackers.size(),
                    answer.attackers.stream().map(token -> "#" + token)
                            .collect(java.util.stream.Collectors.joining(" ")), answer.volleys, answer.salvos));
        }
        return Optional.ofNullable(lastEnded.get(ship)).map(line -> "return fire " + line);
    }

    private static ObserverId observerOf(SessionKey session) {
        return new ObserverId(session.session());
    }

    /** Whether the seat's own sensors show a contact out of the fight (Issue #312). */
    private static boolean outOfTheFight(ContactRecord record) {
        for (BelievedField believed : record.believed()) {
            if (believed.field() == KnowledgeField.COMBAT_STATUS && ShipCombatStatus.disclosesOut(believed.value())) {
                return true;
            }
        }
        return false;
    }

    private static Optional<IffRelation> relationOf(ContactRecord record) {
        for (BelievedField believed : record.believed()) {
            if (believed.field() == KnowledgeField.IFF_RELATION
                    && believed.value() instanceof DisclosedValue.Bucket bucket) {
                return IffRelation.of(bucket);
            }
        }
        return Optional.empty();
    }

    /** One ship answering the ships shooting at her. */
    private static final class Answer {
        final ShipHandle ship;
        final StationId station;
        final SessionKey seat;
        final long since;
        List<BankFamily> energyFamilies = List.of();
        boolean launchers;
        /** Her attackers' tokens, as her seat holds them, nearest first; the first is designated. */
        List<Long> attackers = List.of();
        boolean everSaw;
        /** The newest hit on her it has seen. */
        long lastHit = Long.MIN_VALUE;
        long nextSequence = 1;
        long lastDesignated = Long.MIN_VALUE / 2;
        long lastFired = Long.MIN_VALUE / 2;
        long lastSalvo = Long.MIN_VALUE / 2;
        int volleys;
        int salvos;

        Answer(ShipHandle ship, StationId station, SessionKey seat, long since) {
            this.ship = ship;
            this.station = station;
            this.seat = seat;
            this.since = since;
        }
    }
}
