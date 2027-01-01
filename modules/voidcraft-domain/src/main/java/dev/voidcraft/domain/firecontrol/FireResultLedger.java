package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.damage.DamageSubmitObserver;
import dev.voidcraft.domain.projectile.ProjectileDudEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileInterceptEvent;
import dev.voidcraft.domain.projectile.ProjectileMissEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.projectile.ProjectileWorldDudEvent;
import dev.voidcraft.domain.station.BankFireObserver;
import dev.voidcraft.domain.station.FireCommandObserver;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFault;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The server's record of what became of each seat's fire and launch presses (ADR-0067).
 *
 * <p>A Tactical key press passes through five owners before anything happens to a target: the
 * console, which may refuse it before submitting; the station pipeline, whose stages 0 to 9 may
 * refuse it; the weapon or launcher system, which may refuse it at stage 10 or pay for it; the
 * shot's resolution in P7, which decides where its line ended; and the damage pipeline, which
 * decides whether the struck ship's claims let it land and what its shield and hull made of it.
 * Until this ledger existed each of those answered only its own caller, most of them to a debug
 * log, so a press that the damage claims refused, one that missed, and one that struck a shield all
 * looked identical at the console: the mount went to cooldown, and nothing else said anything.
 *
 * <p>This class hears every one of those answers — it is registered with each owner as that
 * owner's own observer — and keeps, per seat, the last {@value #RESULTS_PER_SEAT} results, each
 * correlated by the only identities the pipeline itself carries: the seat's session and the fire
 * command's sequence, then the damage request's struck ship and sequence, or a round's cause
 * reference. It decides nothing: every outcome is a translation of an answer an owner already
 * committed.
 *
 * <p><b>Bounded.</b> Per-seat history is capped, the seat table is capped and least-recently-used,
 * and every correlation still waiting on an answer is capped and expires: a shot the pipeline
 * never answers becomes {@link FireOutcome#UNRESOLVED} rather than a leak. Work per tick is
 * proportional to the answers that arrived, plus one pass over the waiting correlations.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance.
 */
@CalledOn(ThreadRole.GAME)
public final class FireResultLedger implements FireCommandObserver, BankFireObserver, WeaponShotObserver,
        DamageOutcomeObserver, DamageSubmitObserver, ProjectileEffectHook {

    /** How many results each seat keeps, newest last. */
    public static final int RESULTS_PER_SEAT = 4;

    /** How many seats are remembered at once; the least recently touched is forgotten first. */
    static final int MAXIMUM_SEATS = 256;

    /** How many correlations of each kind may wait for an answer at once. */
    static final int MAXIMUM_PENDING = 512;

    /** Ticks an accepted fire or launch may wait for P7 to resolve it. */
    static final long RESOLVE_TIMEOUT_TICKS = 4;

    /** How many of a seat's salvos are kept by sequence: one tick's presses of every bank family, and more. */
    static final int RECENT_SALVOS = 8;

    /** Ticks a submitted hit may wait for the damage pipeline's answer. */
    static final long DAMAGE_TIMEOUT_TICKS = 200;

    /** Ticks a round may be in flight before its end is presumed lost. */
    static final long FLIGHT_TIMEOUT_TICKS = 2_400;

    private static final int TICKS_PER_SECOND = 20;

    /** Console-minted press identities start far above any command sequence a session can reach. */
    private static final long FIRST_PRESS_ID = 1L << 62;

    private final ComponentRegistry components;
    private final SeatContacts contacts;
    private final PowerProbe power;
    private final Map<SessionKey, Seat> seats = new LinkedHashMap<>();
    private final Map<CommandKey, Entry> awaitingResolve = new LinkedHashMap<>();
    private final Map<DamageKey, Entry> awaitingDamage = new LinkedHashMap<>();
    private final Map<String, Entry> inFlight = new LinkedHashMap<>();
    private long nextPressId = FIRST_PRESS_ID;
    private long revision;

    /**
     * @param components the registry mounts are numbered and read from
     * @param contacts what each seat knows of the ships its shots meet
     * @param power whether a mount's capacitor is being fed at all, to tell an empty capacitor that
     *     is charging from one that is not
     */
    public FireResultLedger(ComponentRegistry components, SeatContacts contacts, PowerProbe power) {
        this.components = Objects.requireNonNull(components, "components");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.power = Objects.requireNonNull(power, "power");
    }

    /** Whether a mount's capacitor is being served no power at all. */
    @FunctionalInterface
    public interface PowerProbe {

        /** Reports every mount as fed. */
        PowerProbe NONE = (ship, mount) -> false;

        /**
         * @param ship the hull
         * @param mount the mount
         * @return true when this tick's allocation served it nothing
         */
        boolean unpowered(ShipKey ship, ComponentKey mount);
    }

    // ------------------------------------------------------------------------------ reading

    /**
     * One seat's latest results, newest last.
     *
     * @param seat the seat's session
     * @return its results, empty when it has none
     */
    public List<FireResult> resultsOf(SessionKey seat) {
        Seat held = seats.get(Objects.requireNonNull(seat, "seat"));
        if (held == null) {
            return List.of();
        }
        List<FireResult> results = new ArrayList<>(held.shown.size());
        for (Entry entry : held.shown) {
            results.add(entry.result);
        }
        return List.copyOf(results);
    }

    /** The most recent named bank strike for this seat, separate from its four single-shot answers. */
    public Optional<FireResult> bankImpactOf(SessionKey session) {
        Seat seat = seats.get(Objects.requireNonNull(session, "session"));
        return seat == null ? Optional.empty() : Optional.ofNullable(seat.impact);
    }

    /**
     * A counter that changes whenever any seat's results change, so a publisher can skip an idle
     * tick without comparing anything.
     *
     * @return the ledger's revision
     */
    public long revision() {
        return revision;
    }

    /**
     * Forgets every seat not in {@code open}, so a closed session's history does not outlive it.
     *
     * @param open the sessions still open
     */
    public void retainOnly(Set<SessionKey> open) {
        Objects.requireNonNull(open, "open");
        seats.keySet().removeIf(seat -> !open.contains(seat));
    }

    /** @return how many correlations are waiting for an answer, for bounded diagnostics and tests */
    public int pending() {
        return awaitingResolve.size() + awaitingDamage.size() + inFlight.size();
    }

    // ------------------------------------------------------------------------------ console

    /**
     * The console refused a press before submitting anything: no mount, or nothing designated.
     *
     * @param seat the pressing seat
     * @param ship the seat's ship
     * @param mount which key
     * @param refusal why
     * @param tick the tick
     */
    public void pressRefused(SessionKey seat, ShipKey ship, FireMount mount, FireRefusal refusal, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        int slot = refusal == FireRefusal.NO_MOUNT ? 0 : 1;
        publish(seat, FireResult.refused(nextPressId++, mount, slot, refusal, 0));
    }

    /**
     * The station pipeline refused a submitted press at stages 0 to 3, before it was queued.
     *
     * @param seat the pressing seat
     * @param sequence the press's command sequence
     * @param ship the seat's ship
     * @param mount which key
     * @param code the pipeline's reason
     * @param tick the tick
     */
    public void submitRejected(
            SessionKey seat, long sequence, ShipKey ship, FireMount mount, StationFaultCode code, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        publish(seat, FireResult.refused(sequence, mount, 1, refusalOf(code), 0));
    }

    /**
     * The drain's own answers: every fire or launch the pipeline refused at stages 5 to 9, which the
     * weapon and launcher systems never saw.
     *
     * @param drained what the station drain decided this tick
     * @param tick the tick
     */
    public void observeDrain(List<CommandAcknowledgement> drained, TickStamp tick) {
        Objects.requireNonNull(drained, "drained");
        Objects.requireNonNull(tick, "tick");
        for (CommandAcknowledgement ack : drained) {
            if (ack.kind().equals(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE)) {
                observeBankFireAck(ack, tick);
                continue;
            }
            Optional<FireMount> mount = mountOf(ack.kind());
            if (mount.isEmpty() || ack.status() == CommandStatus.APPLIED || ack.reason().isEmpty()) {
                continue;
            }
            Seat seat = seats.get(ack.session());
            if (seat != null && seat.has(ack.sequence())) {
                // Stage 10 already reported this refusal with its detail.
                continue;
            }
            if (awaiting(ack.session(), ack.sequence())) {
                continue;
            }
            publish(ack.session(), FireResult.refused(ack.sequence(), mount.orElseThrow(), 0,
                    refusalOf(ack.reason().orElseThrow()), 0));
        }
    }

    /**
     * A bank fire the drain refused before its handler planned anything (stages 5 to 9: no lease, not
     * permitted, the wrong ship) is a salvo refused as a whole. One the handler did plan already has its
     * salvo, whatever the drain then said, and keeps it.
     */
    private void observeBankFireAck(CommandAcknowledgement ack, TickStamp tick) {
        if (ack.status() == CommandStatus.APPLIED || ack.reason().isEmpty()) {
            return;
        }
        Seat seat = seats.get(ack.session());
        // Planned already, whether or not a later press from the same seat has been planned since: ENGAGE ALL
        // presses each energy family in one tick, and the first press's answer must not replace the last's.
        if (seat != null && seat.recent(ack.sequence()).isPresent()) {
            return;
        }
        refuseSalvo(ack.session(), ack.sequence(), Optional.empty(), refusalOf(ack.reason().orElseThrow()));
    }

    /**
     * The station pipeline's submit refused a bank fire at stages 0 to 3, before it was queued.
     *
     * @param seat the pressing seat
     * @param sequence the command's sequence
     * @param ship the seat's ship
     * @param selector what the press named
     * @param code the pipeline's reason
     * @param tick the tick
     */
    public void bankFireRejected(
            SessionKey seat, long sequence, ShipKey ship, BankSelector selector, StationFaultCode code,
            TickStamp tick) {
        onBankFireRefused(seat, sequence, ship, Optional.of(selector), refusalOf(code), tick);
    }

    /** Whether any mount of one command is still waiting for P7 to resolve it. */
    private boolean awaiting(SessionKey session, long sequence) {
        for (CommandKey key : awaitingResolve.keySet()) {
            if (key.session().equals(session) && key.sequence() == sequence) {
                return true;
            }
        }
        return false;
    }

    // --------------------------------------------------------------------- stage 10 answers

    @Override
    public void onWeaponFireCommand(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon,
            Optional<WeaponFault> refusal, TickStamp tick) {
        int slot = ArmamentSlots.slotOf(components, ship, FireMount.WEAPON, weapon);
        if (refusal.isPresent()) {
            FireRefusal reason = weaponRefusal(ship, weapon, refusal.orElseThrow());
            int cooldown = reason == FireRefusal.COOLDOWN ? weaponCooldownSeconds(ship, weapon) : 0;
            publish(session, FireResult.refused(sequence, FireMount.WEAPON, slot, reason, cooldown));
            return;
        }
        Entry entry = new Entry(session, ship, FireMount.WEAPON, slot, sequence, weaponRange(ship, weapon));
        entry.deadline = tick.tick() + RESOLVE_TIMEOUT_TICKS;
        putBounded(awaitingResolve, new CommandKey(session, sequence, weapon), entry);
    }

    @Override
    public void onLaunchCommand(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher,
            Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick) {
        int slot = ArmamentSlots.slotOf(components, ship, FireMount.LAUNCHER, launcher);
        if (refusal.isPresent()) {
            FireRefusal reason = launcherRefusal(refusal.orElseThrow());
            int cooldown = reason == FireRefusal.COOLDOWN ? launcherCooldownSeconds(ship, launcher) : 0;
            publish(session, FireResult.refused(sequence, FireMount.LAUNCHER, slot, reason, cooldown));
            return;
        }
        Entry entry = new Entry(session, ship, FireMount.LAUNCHER, slot, sequence, 0);
        entry.target = target.map(TargetRef::ship);
        entry.deadline = tick.tick() + RESOLVE_TIMEOUT_TICKS;
        putBounded(awaitingResolve, new CommandKey(session, sequence, launcher), entry);
    }

    private FireRefusal weaponRefusal(ShipKey ship, ComponentKey weapon, WeaponFault fault) {
        return switch (fault.code()) {
            case WEAPON_UNKNOWN -> FireRefusal.MOUNT_UNAVAILABLE;
            case INOPERATIVE -> FireRefusal.INOPERATIVE;
            case OUT_OF_ARC -> FireRefusal.OUT_OF_ARC;
            case ON_COOLDOWN -> FireRefusal.COOLDOWN;
            case INSUFFICIENT_CHARGE -> power.unpowered(ship, weapon)
                    ? FireRefusal.NO_POWER : FireRefusal.NO_CHARGE;
            case OVERHEATED -> FireRefusal.OVERHEATED;
            case OWN_HULL_IN_LINE -> FireRefusal.OWN_HULL_IN_LINE;
            case CLOAKED -> FireRefusal.CLOAKED;
            case STEALTH_RECOVERY -> FireRefusal.STEALTH_RECOVERY;
        };
    }

    private static FireRefusal launcherRefusal(LauncherFault fault) {
        return switch (fault.code()) {
            case LAUNCHER_UNKNOWN -> fault.detail().startsWith("no magazine")
                    ? FireRefusal.NO_MAGAZINE : FireRefusal.MOUNT_UNAVAILABLE;
            case INOPERATIVE -> FireRefusal.INOPERATIVE;
            case OUT_OF_ARC -> FireRefusal.OUT_OF_ARC;
            case ON_COOLDOWN -> FireRefusal.COOLDOWN;
            case OVERHEATED -> FireRefusal.OVERHEATED;
            case MAGAZINE_EMPTY -> FireRefusal.MAGAZINE_EMPTY;
            case NO_TARGET_FOR_GUIDED_ROUND -> FireRefusal.LOCK_REQUIRED;
            // A class that cannot fire the loaded round (Issue #271). No refusal on the wire
            // names it more precisely, and adding one would be a channel change this issue
            // does not need: the launcher's class is on its own readout.
            case MUNITION_UNSUPPORTED -> FireRefusal.REJECTED;
            // Issue #239: the tube was not served its launch power.
            case UNPOWERED -> FireRefusal.NO_POWER;
            case CLOAKED -> FireRefusal.CLOAKED;
            case STEALTH_RECOVERY -> FireRefusal.STEALTH_RECOVERY;
        };
    }

    // --------------------------------------------------------------------------- bank fire

    /**
     * One seat's last bank fire, counted per bank (ADR-0071).
     *
     * @param seat the seat's session
     * @return its salvo, empty when it has fired none this session
     */
    public Optional<SalvoResult> salvoOf(SessionKey seat) {
        Seat held = seats.get(Objects.requireNonNull(seat, "seat"));
        return held == null || held.salvo == null ? Optional.empty() : Optional.of(held.salvo.result());
    }

    /**
     * One of a seat's recent salvos by its command's sequence: what one press of several in a tick came to.
     *
     * @param seat the pressing seat
     * @param sequence the press's sequence
     * @return its salvo, empty once {@value #RECENT_SALVOS} newer ones have pushed it out
     */
    public Optional<SalvoResult> salvoOf(SessionKey seat, long sequence) {
        Seat held = seats.get(Objects.requireNonNull(seat, "seat"));
        return held == null ? Optional.empty() : held.recent(sequence).map(Salvo::result);
    }

    @Override
    public void onBankFirePlanned(SessionKey session, long sequence, ShipKey ship, BankSelector selector,
            List<BankFireObserver.Planned> refusals, TickStamp tick) {
        Objects.requireNonNull(refusals, "refusals");
        Salvo salvo = new Salvo(sequence, Optional.of(Objects.requireNonNull(selector, "selector")),
                Optional.empty());
        for (BankFireObserver.Planned refused : refusals) {
            FireRefusal reason = refused.refusal() == FireRefusal.NO_CHARGE && power.unpowered(ship, refused.mount())
                    ? FireRefusal.NO_POWER
                    : refused.refusal();
            salvo.add(refused.bank(), SalvoCount.of(reason));
        }
        seatFor(session).hold(salvo);
        revision++;
    }

    @Override
    public void onBankFireRefused(SessionKey session, long sequence, ShipKey ship, Optional<BankSelector> selector,
            FireRefusal refusal, TickStamp tick) {
        refuseSalvo(session, sequence, selector, refusal);
    }

    private void refuseSalvo(SessionKey session, long sequence, Optional<BankSelector> selector, FireRefusal refusal) {
        seatFor(session).hold(new Salvo(sequence, Objects.requireNonNull(selector, "selector"),
                Optional.of(Objects.requireNonNull(refusal, "refusal"))));
        revision++;
    }

    @Override
    public void onBankWeaponShot(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon,
            WeaponBank bank, Optional<WeaponFault> refusal, TickStamp tick) {
        Salvo salvo = salvoFor(session, sequence);
        if (refusal.isPresent()) {
            salvo.add(bank, SalvoCount.of(weaponRefusal(ship, weapon, refusal.orElseThrow())));
            revision++;
            return;
        }
        salvo.add(bank, SalvoCount.FIRED);
        revision++;
        Entry entry = new Entry(session, ship, FireMount.WEAPON,
                ArmamentSlots.slotOf(components, ship, FireMount.WEAPON, weapon), sequence, weaponRange(ship, weapon));
        entry.salvo = salvo;
        entry.bank = bank;
        entry.deadline = tick.tick() + RESOLVE_TIMEOUT_TICKS;
        putBounded(awaitingResolve, new CommandKey(session, sequence, weapon), entry);
    }

    @Override
    public void onBankLaunch(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher,
            WeaponBank bank, Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick) {
        Salvo salvo = salvoFor(session, sequence);
        if (refusal.isPresent()) {
            salvo.add(bank, SalvoCount.of(launcherRefusal(refusal.orElseThrow())));
            revision++;
            return;
        }
        salvo.add(bank, SalvoCount.FIRED);
        revision++;
        Entry entry = new Entry(session, ship, FireMount.LAUNCHER,
                ArmamentSlots.slotOf(components, ship, FireMount.LAUNCHER, launcher), sequence, 0);
        entry.target = target.map(TargetRef::ship);
        entry.salvo = salvo;
        entry.bank = bank;
        entry.deadline = tick.tick() + RESOLVE_TIMEOUT_TICKS;
        putBounded(awaitingResolve, new CommandKey(session, sequence, launcher), entry);
    }

    /** The seat's salvo for one command, begun here if the planner did not begin it. */
    private Salvo salvoFor(SessionKey session, long sequence) {
        Seat seat = seatFor(session);
        Optional<Salvo> held = seat.recent(sequence);
        if (held.isPresent()) {
            return held.orElseThrow();
        }
        seat.hold(new Salvo(sequence, Optional.empty(), Optional.empty()));
        return seat.salvo;
    }

    /** The seat's record, created and moved to most recently touched. */
    private Seat seatFor(SessionKey session) {
        Objects.requireNonNull(session, "session");
        Seat seat = seats.remove(session);
        if (seat == null) {
            seat = new Seat();
            if (seats.size() >= MAXIMUM_SEATS) {
                Iterator<SessionKey> eldest = seats.keySet().iterator();
                eldest.next();
                eldest.remove();
            }
        }
        seats.put(session, seat);
        return seat;
    }

    // ------------------------------------------------------------------------------ P7 shots

    @Override
    public void onShotResolved(Shot shot) {
        Optional<SessionKey> session = shot.provenance().flatMap(provenance -> provenance.stationSession());
        if (session.isEmpty()) {
            // Automation fired it; no seat is waiting to be told.
            return;
        }
        Entry entry = awaitingResolve.remove(
                new CommandKey(session.orElseThrow(), shot.commandSequence(), shot.weapon()));
        if (entry == null) {
            int slot = ArmamentSlots.slotOf(components, shot.source(), FireMount.WEAPON, shot.weapon());
            entry = new Entry(session.orElseThrow(), shot.source(), FireMount.WEAPON, slot, shot.commandSequence(),
                    FireResult.saturate(shot.maxRangeCells()));
        }
        switch (shot.end()) {
            case LOST -> settle(entry, plain(entry, FireOutcome.UNRESOLVED, null));
            case INTERLOCKED -> settle(entry, FireResult.refused(
                    entry.sequence, entry.mount, entry.slot, FireRefusal.OWN_HULL_IN_LINE, 0));
            case MISS -> settle(entry, miss(entry, shot));
            case WORLD_BLOCK -> settle(entry, plain(entry, FireOutcome.HIT_WORLD_BLOCK, null));
            case PERSONNEL -> settle(entry, plain(entry, FireOutcome.HIT_PERSONNEL, null));
            case OWN_HULL -> {
                entry.ownHull = true;
                awaitDamage(entry, shot, plain(entry, FireOutcome.HIT_OWN_HULL, null));
            }
            case FOREIGN_HULL, FOREIGN_FIELD -> {
                entry.sighting = contacts.identify(entry.session, entry.ship, shot.struck().orElseThrow());
                awaitDamage(entry, shot, plain(entry, FireOutcome.FIRED, entry.sighting));
            }
        }
    }

    private void awaitDamage(Entry entry, Shot shot, FireResult interim) {
        Optional<DamageRequest> request = shot.submitted()
                .filter(result -> result.isAvailable())
                .map(result -> result.orElseThrow().request());
        if (request.isEmpty()) {
            // The pipeline would not take the request (a superseded frame, geometry it could not
            // place): the shot was paid for and landed nowhere the damage pipeline can say.
            settle(entry, entry.ownHull ? interim
                    : plain(entry, FireOutcome.UNRESOLVED, entry.sighting));
            return;
        }
        publishEntry(entry, interim);
        entry.deadline = shot.tick().tick() + DAMAGE_TIMEOUT_TICKS;
        putBounded(awaitingDamage, new DamageKey(request.orElseThrow().ship().ship(),
                request.orElseThrow().sequence()), entry);
    }

    private FireResult miss(Entry entry, Shot shot) {
        Optional<ShieldRegion> facing = components.get(shot.weapon(), shot.source()).value()
                .map(record -> facingOf(record.placement().forward()));
        Optional<SeatContacts.Bearing> bearing = shot.muzzleWorld().isPresent() && shot.axisWorld().isPresent()
                ? contacts.designatedBearing(entry.session, entry.ship, shot.muzzleWorld().orElseThrow(),
                        shot.axisWorld().orElseThrow())
                : Optional.empty();
        return new FireResult(entry.sequence, entry.mount, entry.slot, FireOutcome.MISS, Optional.empty(), 0,
                FireTargetRelation.NONE, Optional.empty(), Optional.empty(), 0, false, 0, 0, 0, facing,
                bearing.map(SeatContacts.Bearing::offAxisDegrees).orElse(-1),
                bearing.map(SeatContacts.Bearing::rangeMetres).orElse(-1),
                entry.maxRangeMetres);
    }

    // ---------------------------------------------------------------------------- launches

    /**
     * What {@code LauncherSystem.resolveLaunches} spawned this tick, which is where a paid-for
     * launch becomes a round with an identity of its own.
     *
     * @param spawned the spawn outcomes
     * @param tick the tick
     */
    public void launched(List<ProjectileRegistryResult<ProjectileState>> spawned, TickStamp tick) {
        Objects.requireNonNull(spawned, "spawned");
        Objects.requireNonNull(tick, "tick");
        for (ProjectileRegistryResult<ProjectileState> result : spawned) {
            if (result.isAvailable()) {
                registerLaunched(result.orElseThrow(), tick);
            }
        }
    }

    @Override
    public void onProjectileLaunched(ProjectileState round) {
        Objects.requireNonNull(round, "round");
        registerLaunched(round, round.spawnedAt());
    }

    private void registerLaunched(ProjectileState round, TickStamp tick) {
        Optional<SessionKey> session = round.provenance().flatMap(provenance -> provenance.stationSession());
        if (session.isEmpty()) {
            return;
        }
        Entry entry = awaitingResolve.remove(
                new CommandKey(session.orElseThrow(), round.sequence(), round.sourceLauncher()));
        if (entry == null) {
            return;
        }
        entry.sighting = entry.target
                .map(target -> contacts.identify(entry.session, entry.ship, target))
                .orElse(SeatContacts.Sighting.UNIDENTIFIED);
        publishEntry(entry, plain(entry, FireOutcome.LAUNCHED, entry.sighting));
        entry.deadline = tick.tick() + FLIGHT_TIMEOUT_TICKS;
        putBounded(inFlight, ProjectileSystem.causeRef(round.key()), entry);
    }

    /**
     * Issue #716: a flak shell left the barrel. The seat's fire command becomes a round in flight, keyed by the
     * shell's cause reference exactly as a launched torpedo is, so the burst's damage requests and outcomes settle
     * it, and a burst that reached no hull settles through the projectile system's own miss or world-impact event.
     * A Barrage's later shells have no command of their own to report; only its first shell carries it.
     *
     * @param event the committed shot
     */
    @Override
    public void onFlakShot(dev.voidcraft.domain.projectile.FlakShotEvent event) {
        Objects.requireNonNull(event, "event");
        if (event.barrageIndex() != 0) {
            return;
        }
        Optional<SessionKey> session = event.provenance().flatMap(provenance -> provenance.stationSession());
        if (session.isEmpty()) {
            return;
        }
        Entry entry = awaitingResolve.remove(new CommandKey(session.orElseThrow(), event.commandSequence(),
                event.mount()));
        if (entry == null) {
            return;
        }
        publishEntry(entry, plain(entry, FireOutcome.LAUNCHED, null));
        entry.deadline = event.tick().tick() + FLIGHT_TIMEOUT_TICKS;
        putBounded(inFlight, ProjectileSystem.causeRef(event.key()), entry);
    }

    @Override
    public void onDamageSubmitted(DamageRequest request, TickStamp tick) {
        Entry entry = inFlight.remove(request.causeRef());
        if (entry == null) {
            return;
        }
        entry.sighting = contacts.identify(entry.session, entry.ship, request.ship().ship());
        publishEntry(entry, plain(entry, FireOutcome.FIRED, entry.sighting));
        entry.deadline = tick.tick() + DAMAGE_TIMEOUT_TICKS;
        putBounded(awaitingDamage, new DamageKey(request.ship().ship(), request.sequence()), entry);
    }

    @Override
    public void onImpact(ProjectileImpactEvent event) {
        // The submit observer above has already moved a round whose detonation the pipeline took.
        Entry entry = inFlight.remove(ProjectileSystem.causeRef(event.key()));
        if (entry != null) {
            settle(entry, plain(entry, event.worldBlock() ? FireOutcome.HIT_WORLD_BLOCK : FireOutcome.UNRESOLVED,
                    event.worldBlock() ? null : entry.sighting));
        }
    }

    @Override
    public void onMiss(ProjectileMissEvent event) {
        Entry entry = inFlight.remove(ProjectileSystem.causeRef(event.key()));
        if (entry != null) {
            settle(entry, plain(entry, FireOutcome.EXPIRED, entry.sighting));
        }
    }

    @Override
    public void onIntercept(ProjectileInterceptEvent event) {
        Entry entry = inFlight.remove(ProjectileSystem.causeRef(event.key()));
        if (entry != null) {
            settle(entry, plain(entry, FireOutcome.INTERCEPTED, entry.sighting));
        }
    }

    @Override
    public void onDud(ProjectileDudEvent event) {
        Entry entry = inFlight.remove(ProjectileSystem.causeRef(event.key()));
        if (entry != null) {
            entry.sighting = contacts.identify(entry.session, entry.ship, event.struck());
            settle(entry, plain(entry, FireOutcome.DUD, entry.sighting));
        }
    }

    @Override
    public void onWorldDud(ProjectileWorldDudEvent event) {
        Entry entry = inFlight.remove(ProjectileSystem.causeRef(event.key()));
        if (entry != null) {
            settle(entry, plain(entry, FireOutcome.DUD, null));
        }
    }

    // --------------------------------------------------------------------------- P7/P8 damage

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        DamageRequest request = outcome.queued().request();
        if (request.provenance().flatMap(dev.voidcraft.model.damage.DamageProvenance::contact).isPresent()) {
            return;
        }
        Entry entry = awaitingDamage.remove(new DamageKey(request.ship().ship(), request.sequence()));
        if (entry == null) {
            return;
        }
        if (outcome.fault().isPresent()) {
            DamageFaultCode code = outcome.fault().orElseThrow();
            if (entry.ownHull) {
                settle(entry, plain(entry, FireOutcome.HIT_OWN_HULL, null));
            } else {
                settle(entry, plain(entry,
                        code == DamageFaultCode.PROTECTED ? FireOutcome.NOT_AUTHORISED : FireOutcome.UNRESOLVED,
                        entry.sighting));
            }
            return;
        }
        DamagePlan plan = outcome.plan().orElseThrow();
        int destroyed = 0;
        int damaged = 0;
        for (BlockIntegrityChange change : plan.integrityChanges()) {
            if (change.destroyed()) {
                destroyed++;
            } else {
                damaged++;
            }
        }
        int strikes = plan.componentStrikes().size();
        Optional<ShieldImpactOutcome> shield = outcome.shield();
        int absorbed = FireResult.saturate(plan.energy().shieldAbsorbed());
        Optional<ShieldRegion> face = shield.map(ShieldImpactOutcome::region);
        boolean collapsed = shield.map(ShieldImpactOutcome::collapsedThisImpact).orElse(false);
        FireOutcome result;
        if (entry.ownHull) {
            result = FireOutcome.HIT_OWN_HULL;
        } else if (damaged + destroyed + strikes == 0 && absorbed > 0 && face.isPresent()) {
            result = FireOutcome.HIT_SHIELD;
        } else {
            result = FireOutcome.HIT_HULL;
        }
        // A face is named only when it did something to this shot: a hull with no emitters still
        // classifies every hit to a region, and "struck the aft face" would be false of it.
        boolean shieldDetail = result != FireOutcome.HIT_OWN_HULL && face.isPresent() && absorbed > 0;
        SeatContacts.Sighting sighting = entry.ownHull || entry.sighting == null ? null : entry.sighting;
        settle(entry, new FireResult(entry.sequence, entry.mount, entry.slot, result, Optional.empty(), 0,
                sighting == null ? FireTargetRelation.NONE : sighting.relation(),
                sighting == null ? Optional.empty() : sighting.contact(),
                shieldDetail ? face : Optional.empty(),
                shieldDetail ? absorbed : 0,
                shieldDetail && collapsed,
                FireResult.saturate(damaged), FireResult.saturate(destroyed), FireResult.saturate(strikes),
                Optional.empty(), -1, -1, entry.maxRangeMetres));
    }

    // ------------------------------------------------------------------------------ expiry

    /**
     * Ends every correlation whose answer is overdue: an accepted press P7 never resolved, a hit the
     * damage pipeline never answered, a round that vanished without an end.
     *
     * @param tick the tick that just finished
     */
    public void endTick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        expire(awaitingResolve, tick);
        expire(awaitingDamage, tick);
        expire(inFlight, tick);
    }

    private <K> void expire(Map<K, Entry> waiting, TickStamp tick) {
        Iterator<Map.Entry<K, Entry>> iterator = waiting.entrySet().iterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next().getValue();
            if (entry.deadline < tick.tick()) {
                iterator.remove();
                abandon(entry);
            }
        }
    }

    private <K> void putBounded(Map<K, Entry> waiting, K key, Entry entry) {
        while (waiting.size() >= MAXIMUM_PENDING) {
            Iterator<Map.Entry<K, Entry>> eldest = waiting.entrySet().iterator();
            Entry dropped = eldest.next().getValue();
            eldest.remove();
            abandon(dropped);
        }
        waiting.put(key, entry);
    }

    private void abandon(Entry entry) {
        settle(entry, entry.ownHull
                ? plain(entry, FireOutcome.HIT_OWN_HULL, null)
                : plain(entry, FireOutcome.UNRESOLVED, entry.sighting));
    }

    // ------------------------------------------------------------------------------ helpers

    private FireResult plain(Entry entry, FireOutcome outcome, SeatContacts.Sighting sighting) {
        SeatContacts.Sighting named = outcome == FireOutcome.HIT_OWN_HULL ? null : sighting;
        return FireResult.plain(entry.sequence, entry.mount, entry.slot, outcome,
                named == null ? FireTargetRelation.NONE : named.relation(),
                named == null ? Optional.empty() : named.contact(),
                entry.maxRangeMetres);
    }

    private void settle(Entry entry, FireResult result) {
        publishEntry(entry, result);
    }

    private void publishEntry(Entry entry, FireResult result) {
        entry.result = result;
        if (entry.salvo != null) {
            // A bank fire's shot is counted on its salvo, not shown on its own: sixty mounts' answers
            // would push every other result off the seat's four-result history.
            entry.salvo.observe(entry, result);
            Seat current = seats.get(entry.session);
            if (current != null && current.recent(entry.sequence).orElse(null) == entry.salvo
                    && result.contact().isPresent()
                    && (result.outcome() == FireOutcome.HIT_SHIELD || result.outcome() == FireOutcome.HIT_HULL)) {
                current.impact = result;
            }
            revision++;
            return;
        }
        // Least recently touched first: re-inserting moves this seat to the end, and the table's
        // head is then the seat to forget when it is full.
        Seat seat = seatFor(entry.session);
        seat.impact = null;
        seat.shown.remove(entry);
        seat.shown.addLast(entry);
        while (seat.shown.size() > RESULTS_PER_SEAT) {
            seat.shown.pollFirst();
        }
        revision++;
    }

    private void publish(SessionKey session, FireResult result) {
        Objects.requireNonNull(session, "session");
        Entry entry = new Entry(session, null, result.mount(), result.slot(), result.sequence(), 0);
        publishEntry(entry, result);
    }

    private int weaponCooldownSeconds(ShipKey ship, ComponentKey weapon) {
        return components.get(weapon, ship).value()
                .flatMap(ComponentRecord::extension)
                .filter(WeaponExtension.class::isInstance)
                .map(extension -> seconds(((WeaponExtension) extension).state().cooldownRemainingTicks()))
                .orElse(0);
    }

    private int launcherCooldownSeconds(ShipKey ship, ComponentKey launcher) {
        return components.get(launcher, ship).value()
                .flatMap(ComponentRecord::extension)
                .filter(LauncherExtension.class::isInstance)
                .map(extension -> seconds(((LauncherExtension) extension).state().cooldownRemainingTicks()))
                .orElse(0);
    }

    private int weaponRange(ShipKey ship, ComponentKey weapon) {
        return components.get(weapon, ship).value()
                .filter(record -> record.extension().filter(WeaponExtension.class::isInstance).isPresent())
                .map(record -> WeaponTuning.forKind(
                        ((WeaponExtension) record.extension().orElseThrow()).kind(), record.grade()).maxRangeCells())
                .map(FireResult::saturate)
                .orElse(0);
    }

    private static int seconds(long ticks) {
        return FireResult.saturate((ticks + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND);
    }

    /**
     * The hull direction a mount faces: the face whose outward axis its forward is closest to, in the
     * same ship-local convention the shield faces use (ADR-0062: port is {@code +X}).
     *
     * @param forward the mount's placed forward
     * @return the face
     */
    static ShieldRegion facingOf(ModelVector forward) {
        ShieldRegion best = ShieldRegion.FORWARD;
        double bestDot = Double.NEGATIVE_INFINITY;
        for (ShieldRegion region : ShieldRegion.values()) {
            double dot = region.outwardAxis().dot(forward);
            if (dot > bestDot) {
                bestDot = dot;
                best = region;
            }
        }
        return best;
    }

    private static Optional<FireMount> mountOf(StationCommandKind kind) {
        if (kind.equals(StationCommandKinds.WEAPON_REQUEST_FIRE)
                || kind.equals(StationCommandKinds.WEAPON_REQUEST_BARRAGE)) {
            return Optional.of(FireMount.WEAPON);
        }
        if (kind.equals(StationCommandKinds.LAUNCHER_REQUEST_LAUNCH)) {
            return Optional.of(FireMount.LAUNCHER);
        }
        return Optional.empty();
    }

    /**
     * A station refusal in a gunner's words.
     *
     * @param code the pipeline's reason
     * @return the refusal
     */
    public static FireRefusal refusalOf(StationFaultCode code) {
        return switch (Objects.requireNonNull(code, "code")) {
            case NOT_AUTHENTICATED, NO_CONTROL_LEASE, WRONG_CONTEXT -> FireRefusal.NOT_AT_CONSOLE;
            case NO_PERMISSION, NOT_CREW, DOMAIN_CLAIMED -> FireRefusal.NOT_PERMITTED;
            case RATE_LIMITED -> FireRefusal.RATE_LIMITED;
            case SHIP_NOT_LOADED, LIFECYCLE_BUSY, LIFECYCLE_INVALIDATED -> FireRefusal.SHIP_UNAVAILABLE;
            case TARGET_UNAVAILABLE -> FireRefusal.MOUNT_UNAVAILABLE;
            case REPLAY_OR_SEQUENCE, MALFORMED, INSUFFICIENT_RESOURCE, COMPONENT_UNAVAILABLE, SUPERSEDED ->
                    FireRefusal.REJECTED;
        };
    }

    /**
     * One seat's last bank fire, counted as its shots are answered. A shot counts once as fired when
     * the weapon or launcher system takes it, once as a hit if it then strikes a ship, and moves from
     * fired to own hull if the resolution-time interlock held it after all.
     */
    private static final class Salvo {
        private final long sequence;
        private final Optional<BankSelector> selector;
        private final Optional<FireRefusal> refused;
        private final Map<WeaponBank, SalvoResult.Bank> banks = new java.util.TreeMap<>(
                java.util.Comparator.comparingInt(WeaponBank::index));

        Salvo(long sequence, Optional<BankSelector> selector, Optional<FireRefusal> refused) {
            this.sequence = sequence;
            this.selector = selector;
            this.refused = refused;
        }

        void add(WeaponBank bank, SalvoCount count) {
            banks.put(bank, banks.getOrDefault(bank, SalvoResult.Bank.empty(bank)).plus(count));
        }

        void observe(Entry entry, FireResult result) {
            if (entry.bank == null || entry.counted) {
                return;
            }
            if (result.outcome() == FireOutcome.HIT_SHIELD || result.outcome() == FireOutcome.HIT_HULL
                    || result.outcome() == FireOutcome.HIT_WORLD_BLOCK
                    || result.outcome() == FireOutcome.HIT_PERSONNEL) {
                entry.counted = true;
                add(entry.bank, SalvoCount.HIT);
            } else if (result.refusal().filter(FireRefusal.OWN_HULL_IN_LINE::equals).isPresent()) {
                entry.counted = true;
                banks.put(entry.bank, banks.getOrDefault(entry.bank, SalvoResult.Bank.empty(entry.bank))
                        .minus(SalvoCount.FIRED).plus(SalvoCount.OWN_HULL));
            }
        }

        SalvoResult result() {
            return refused.isPresent()
                    ? SalvoResult.refused(sequence, selector, refused.orElseThrow())
                    : new SalvoResult(sequence, selector, Optional.empty(), List.copyOf(banks.values()));
        }
    }

    /** One seat's shown results, newest last, and its last bank fire. */
    private static final class Seat {
        private FireResult impact;
        private final Deque<Entry> shown = new ArrayDeque<>();
        /** The seat's last few salvos, newest last: a seat that presses several banks in one tick has each. */
        private final Deque<Salvo> recent = new ArrayDeque<>();
        private Salvo salvo;

        /** Makes a salvo the seat's current one, and keeps it among its recent ones. */
        void hold(Salvo held) {
            salvo = held;
            recent.removeIf(each -> each.sequence == held.sequence);
            recent.addLast(held);
            while (recent.size() > RECENT_SALVOS) {
                recent.removeFirst();
            }
        }

        Optional<Salvo> recent(long sequence) {
            for (Salvo each : recent) {
                if (each.sequence == sequence) {
                    return Optional.of(each);
                }
            }
            return Optional.empty();
        }

        boolean has(long sequence) {
            for (Entry entry : shown) {
                if (entry.sequence == sequence) {
                    return true;
                }
            }
            return false;
        }
    }

    /** One press, while its answers arrive. */
    private static final class Entry {
        private final SessionKey session;
        private final ShipKey ship;
        private final FireMount mount;
        private final int slot;
        private final long sequence;
        private final int maxRangeMetres;
        private Optional<ShipKey> target = Optional.empty();
        private SeatContacts.Sighting sighting;
        private boolean ownHull;
        private long deadline;
        private FireResult result;
        private Salvo salvo;
        private WeaponBank bank;
        private boolean counted;

        Entry(SessionKey session, ShipKey ship, FireMount mount, int slot, long sequence, int maxRangeMetres) {
            this.session = Objects.requireNonNull(session, "session");
            this.ship = ship;
            this.mount = mount;
            this.slot = slot;
            this.sequence = sequence;
            this.maxRangeMetres = maxRangeMetres;
        }
    }

    /**
     * One mount of one command. A bank fire's mounts share its sequence, so the mount is part of the
     * key: every shot, launch and round names the mount it came from.
     */
    private record CommandKey(SessionKey session, long sequence, ComponentKey mount) {
    }

    private record DamageKey(ShipKey ship, long sequence) {
    }
}
