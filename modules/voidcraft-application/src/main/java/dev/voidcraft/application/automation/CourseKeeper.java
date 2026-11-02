package dev.voidcraft.application.automation;

import dev.voidcraft.application.station.CourseKeeping;
import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Keeps a course flying when the pilot who set it stands up (ADR-0091).
 *
 * <p>The autopilot flies on the authority of the Helm lease it was engaged under, and a lease ends when
 * its seat closes: a pilot who set a course, a cruise or a hold and walked away used to leave the ship
 * holding station. So when a Helm seat whose ship is flying an autopilot order closes, the keeper opens
 * a server seat at the same console and the pilot's lease is <em>handed</em> to it
 * ({@link StationGateway#transfer}); the Helm carries the running autopilot across a handover
 * ({@code HelmSystem.handOver}), so the course flies on, its latched points and all. A course that flies
 * relative to a contact — APPROACH or FOLLOW — asks the pilot's own seat where its target is, and that
 * seat has gone; the keeper selects the same ship as its own seat's navigation target and gives the order
 * again, and the ship holds where she lost it until it can.
 *
 * <p>The keeper's seat sits under an actor of its own, one per ship, so a pilot who logs out does not
 * take the course with them; it waives nothing else a seat is checked for. It yields to the crew
 * ({@link LeaseYield}): a crew member who takes the Helm's controls — or ENGAGE ALL's own seat — is
 * handed the lease, and with it the course, which flies on under them until they change it. At another of her Helm
 * consoles the course ends instead, since a lease cannot move between consoles (ADR-0100). It stands
 * down when the autopilot lets go (arrived and switched off, All Stop, the ship unloading) or its lease
 * ends any other way.
 *
 * <p><b>Cost.</b> Per kept course per tick: one seat renewal, one lease read and one autopilot read; a
 * course waiting to re-select its target also reads its own seat's knowledge of one ship. No scan.
 */
@CalledOn(ThreadRole.GAME)
public final class CourseKeeper implements CourseKeeping, LeaseYield {

    /** The keeper's seats' session ids, clear of ENGAGE ALL's and of every player's. */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 21);

    /** The keeper's actors, one per ship, clear of the scenario crews' and of every player's. */
    public static final long ACTOR_BASE = 6_000_000_000_000_000_000L;

    /** How long a kept APPROACH or FOLLOW waits for its own seat to see its target before giving up. */
    public static final int RETARGET_TICKS = 400;

    /** How often a command the keeper sent is sent again while it has not taken effect. */
    public static final int RETRY_TICKS = 20;

    /** The most courses kept at once. */
    public static final int MAX_KEPT = 256;

    private static final int MAX_REMEMBERED = 64;

    private final Ports ports;
    private final Map<ShipKey, Kept> kept = new LinkedHashMap<>();
    /** APPROACH and FOLLOW courses handed back to the crew, waiting for their seat to see the target (task #55). */
    private final Map<ShipKey, Returned> returned = new LinkedHashMap<>();
    private final Map<ShipKey, String> lastEnded = new LinkedHashMap<>();
    private long nextSlot;
    private int nextIncarnation = 1;

    /**
     * What the keeper reads and commands through.
     *
     * @param gateway the station gateway
     * @param directory each ship's current incarnation
     * @param knowledge each seat's contacts
     * @param navigation each seat's navigation target
     * @param helm the Helm, for the order in force
     * @param keeps whether a ship's crew lets her courses fly on after the pilot stands up (ADR-0146 D5): her
     *     Automation Console's course-keeper switch
     */
    public record Ports(
            StationGateway gateway,
            ShipDirectory directory,
            KnowledgeLedger knowledge,
            NavigableContacts navigation,
            HelmSystem helm,
            java.util.function.Predicate<ShipKey> keeps) {

        /**
         * Ports under which every ship's course is kept: the shape before ADR-0146.
         *
         * @param gateway the station gateway
         * @param directory each ship's current incarnation
         * @param knowledge each seat's contacts
         * @param navigation each seat's navigation target
         * @param helm the Helm
         */
        public Ports(StationGateway gateway, ShipDirectory directory, KnowledgeLedger knowledge,
                NavigableContacts navigation, HelmSystem helm) {
            this(gateway, directory, knowledge, navigation, helm, ship -> true);
        }

        public Ports {
            Objects.requireNonNull(keeps, "keeps");
            Objects.requireNonNull(gateway, "gateway");
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(knowledge, "knowledge");
            Objects.requireNonNull(navigation, "navigation");
            Objects.requireNonNull(helm, "helm");
        }
    }

    /**
     * @param ports what it reads and commands through
     */
    public CourseKeeper(Ports ports) {
        this.ports = Objects.requireNonNull(ports, "ports");
    }

    /** The actor a ship's kept course flies under. */
    static ActorKey actorOf(ShipKey ship) {
        return new ActorKey(ACTOR_BASE + Math.floorMod(ship.value(), 900_000_000_000_000_000L));
    }

    @Override
    public boolean keep(SessionKey pilot, TickStamp tick) {
        Objects.requireNonNull(pilot, "pilot");
        Objects.requireNonNull(tick, "tick");
        Optional<ControlLease> lease = ports.gateway().leaseOf(pilot);
        if (lease.isEmpty() || !lease.orElseThrow().role().equals(StationRoles.HELM) || kept.size() >= MAX_KEPT) {
            return false;
        }
        ShipKey ship = lease.orElseThrow().ship();
        Optional<AutopilotOrder> order = ports.helm().autopilotOrderOf(ship);
        if (order.isEmpty() || kept.containsKey(ship)) {
            // Nothing set: she holds station when her pilot leaves, exactly as before.
            return false;
        }
        if (!ports.keeps().test(ship)) {
            // ADR-0146: her crew switched the course keeper off; the course ends with its pilot, as before ADR-0091.
            remember(ship, "not kept at tick " + tick.tick() + ": the course keeper is switched off on this ship");
            return false;
        }
        var resolved = ports.directory().resolve(ship);
        if (!resolved.isAvailable()) {
            return false;
        }
        ShipHandle handle = resolved.orElseThrow();
        Optional<ShipKey> target = Optional.empty();
        if (order.orElseThrow().mode().needsTarget()) {
            AutopilotView view = ports.helm().autopilotOf(ship);
            target = view.target().flatMap(held -> ports.knowledge().knowledgeOf(held.observer())
                    .flatMap(knowledge -> knowledge.byToken(held.contact()))
                    .map(ContactRecord::target));
        }
        long slot = nextSlot;
        nextSlot = (nextSlot + 1) % (1L << 20);
        SessionKey seat = new SessionKey(SESSION_BASE + slot, nextIncarnation++);
        StationId station = lease.orElseThrow().station();
        StationResult<StationSession> opened = ports.gateway().openSession(
                seat, actorOf(ship), handle, station, StationAccessMode.SERVER, tick);
        if (!opened.isAvailable()) {
            return false;
        }
        Kept course = new Kept(handle, station, seat, order.orElseThrow(), target, tick.tick());
        kept.put(ship, course);
        StationResult<ControlLease> handed = ports.gateway().transfer(pilot, seat, tick);
        if (!handed.isAvailable()) {
            kept.remove(ship);
            ports.gateway().closeSession(seat, tick);
            return false;
        }
        lastEnded.remove(ship);
        return true;
    }

    /**
     * Keeps the course of every Helm an actor holds: the disconnect path, run before their seats close,
     * so a pilot who logs out mid-course leaves her flying it.
     *
     * @param actor the departing actor
     * @param tick the tick
     * @return how many courses are now kept for them
     */
    public int keepAll(ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        int courses = 0;
        for (SessionKey session : ports.gateway().sessionsOf(actor)) {
            if (keep(session, tick)) {
                courses++;
            }
        }
        return courses;
    }

    /**
     * One tick: every kept course's seat renewed, a lost target selected again, and a course whose
     * autopilot has let go stood down.
     *
     * @param now the tick
     */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        for (Returned course : List.copyOf(returned.values())) {
            aimForTheCrew(course, now);
        }
        for (Kept course : List.copyOf(kept.values())) {
            if (!current(course.ship)) {
                standDown(course, now, "the ship left the active set");
                continue;
            }
            ports.gateway().touch(course.seat, now);
            if (ports.gateway().leaseOf(course.seat).isEmpty()) {
                standDown(course, now, "its lease ended");
                continue;
            }
            if (course.target.isPresent() && !course.retargeted) {
                retarget(course, now);
                continue;
            }
            if (ports.helm().autopilotOrderOf(course.ship.ship()).isEmpty()) {
                standDown(course, now, "the autopilot let go"
                        + ports.helm().autopilotOf(course.ship.ship()).lastRelease()
                                .map(release -> ": " + release).orElse(""));
            }
        }
    }

    /**
     * A crew seat takes a Helm console of the ship whose course is kept — the console the keeper holds, or any other
     * of her Helm consoles (ADR-0100). A lease cannot move between consoles, so at another one the course ends with
     * the keeper's seat; the crew member's own lease, taken straight after, is then the one the flight token binds to.
     */
    @Override
    public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(claimant, "claimant");
        Optional<StationDescriptor> claimed = ports.gateway().descriptor(station);
        for (Kept course : List.copyOf(kept.values())) {
            if (course.seat.equals(claimant)) {
                return false;
            }
            if (claimed.isEmpty() || !claimed.orElseThrow().role().equals(StationRoles.HELM)
                    || !claimed.orElseThrow().ship().equals(course.ship.ship())) {
                continue;
            }
            // The crew outranks the keeper: the lease, and the course with it, go to whoever took the
            // controls, and fly on under them until they change it.
            kept.remove(course.ship.ship());
            boolean handed = ports.gateway().transfer(course.seat, claimant, tick).isAvailable();
            if (!handed) {
                ports.gateway().release(course.seat, tick);
            }
            ports.gateway().closeSession(course.seat, tick);
            remember(course.ship.ship(), course.station.equals(station)
                    ? "handed back to the crew at tick " + tick.tick()
                    : "released to the crew at another Helm console at tick " + tick.tick()
                            + ": a course cannot move between consoles");
            if (handed && course.target.isPresent()) {
                // The course flew on the keeper's seat's picture, and that seat has closed: an APPROACH or
                // FOLLOW handed back would read TARGET_LOST and hold. It is flown on the crew's own seat instead,
                // once that seat sees the same ship (live, 2026-10-01: FOLLOW held the moment its pilot sat down).
                returned.put(course.ship.ship(),
                        new Returned(course.ship, claimant, course.order, course.target.orElseThrow(), tick.tick()));
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean ownsSession(SessionKey session) {
        Objects.requireNonNull(session, "session");
        for (Kept course : kept.values()) {
            if (course.seat.equals(session)) {
                return true;
            }
        }
        return false;
    }

    /**
     * What the keeper is doing for one ship, for {@code inspect helm}.
     *
     * @param ship the ship
     * @return one line, empty when it has never kept her course
     */
    public Optional<String> describe(ShipKey ship) {
        Kept course = kept.get(ship);
        if (course != null) {
            return Optional.of(String.format(Locale.ROOT, "course kept since tick %d: %s%s", course.since,
                    course.order.mode(), course.target.isEmpty() ? ""
                            : course.retargeted ? " on ship#" + course.target.orElseThrow().value()
                            : " (finding ship#" + course.target.orElseThrow().value() + " again)"));
        }
        return Optional.ofNullable(lastEnded.get(ship)).map(end -> "course no longer kept: " + end);
    }

    /**
     * Whether a ship's course is kept now.
     *
     * @param ship the ship
     * @return true while the keeper holds her Helm
     */
    public boolean keeping(ShipKey ship) {
        return kept.containsKey(ship);
    }

    // -----------------------------------------------------------------

    /**
     * A course handed back to the crew: their seat's record of the same ship, selected as their Helm target, and the
     * autopilot re-aimed at it; or, once they changed the order or {@link #RETARGET_TICKS} passed, left alone.
     */
    private void aimForTheCrew(Returned course, TickStamp now) {
        ShipKey ship = course.ship.ship();
        Optional<AutopilotOrder> order = ports.helm().autopilotOrderOf(ship);
        if (order.isEmpty() || !order.orElseThrow().equals(course.order)
                || now.tick() - course.since > RETARGET_TICKS) {
            returned.remove(ship);
            return;
        }
        ObserverId observer = new ObserverId(course.crew.session());
        Optional<ContactRecord> record = ports.knowledge().knowledgeOf(observer)
                .flatMap(held -> held.of(course.target)
                        .filter(contact -> NavigableContacts.navigable(contact, held.context().grants())));
        if (record.isEmpty()) {
            return;
        }
        ContactToken token = record.orElseThrow().token();
        ports.navigation().select(observer, token);
        ports.helm().retargetAutopilot(ship, new AutopilotTarget(observer, token));
        returned.remove(ship);
    }

    /** APPROACH and FOLLOW: its own seat selects the target the pilot's seat had, then the order again. */
    private void retarget(Kept course, TickStamp now) {
        ObserverId observer = new ObserverId(course.seat.session());
        ShipKey target = course.target.orElseThrow();
        Optional<ContactRecord> record = ports.knowledge().knowledgeOf(observer)
                .flatMap(held -> held.of(target)
                        .filter(contact -> NavigableContacts.navigable(contact, held.context().grants())));
        if (record.isEmpty()) {
            if (now.tick() - course.since > RETARGET_TICKS) {
                // She holds where she lost it; the course is still hers to be handed back.
                course.retargeted = true;
            }
            return;
        }
        ContactToken token = record.orElseThrow().token();
        if (ports.navigation().selected(observer).filter(token::equals).isEmpty()) {
            if (now.tick() - course.lastSent >= RETRY_TICKS) {
                course.lastSent = now.tick();
                submit(course, StationCommandKinds.NAV_SET_TARGET,
                        new CommandPayload.NavTargetPayload(OptionalLong.of(token.value())), now);
            }
            return;
        }
        submit(course, StationCommandKinds.NAV_SET_AUTOPILOT, new CommandPayload.AutopilotPayload(course.order), now);
        course.retargeted = true;
    }

    private void submit(Kept course, StationCommandKind kind, CommandPayload payload, TickStamp now) {
        ports.gateway().submit(new CommandEnvelope(course.seat, course.nextSequence++, kind, course.ship,
                course.station, CommandTarget.NONE, payload), now);
    }

    private void standDown(Kept course, TickStamp now, String why) {
        kept.remove(course.ship.ship());
        ports.gateway().release(course.seat, now);
        ports.gateway().closeSession(course.seat, now);
        remember(course.ship.ship(), why + " at tick " + now.tick());
    }

    private void remember(ShipKey ship, String why) {
        lastEnded.remove(ship);
        lastEnded.put(ship, why);
        List<ShipKey> oldest = new ArrayList<>(lastEnded.keySet());
        for (int index = 0; index < oldest.size() - MAX_REMEMBERED; index++) {
            lastEnded.remove(oldest.get(index));
        }
    }

    private boolean current(ShipHandle ship) {
        var resolved = ports.directory().resolve(ship.ship());
        var state = ports.directory().stateOf(ship.ship());
        return resolved.isAvailable() && resolved.orElseThrow().equals(ship)
                && state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE;
    }

    /** An APPROACH or FOLLOW handed back to a crew seat, to be flown on its picture. */
    private record Returned(ShipHandle ship, SessionKey crew, AutopilotOrder order, ShipKey target, long since) {
    }

    /** One kept course. */
    private static final class Kept {
        final ShipHandle ship;
        final StationId station;
        final SessionKey seat;
        final AutopilotOrder order;
        final Optional<ShipKey> target;
        final long since;
        boolean retargeted;
        long lastSent = Long.MIN_VALUE / 2;
        long nextSequence = 1L;

        Kept(ShipHandle ship, StationId station, SessionKey seat, AutopilotOrder order, Optional<ShipKey> target,
                long since) {
            this.ship = ship;
            this.station = station;
            this.seat = seat;
            this.order = order;
            this.target = target;
            this.since = since;
        }
    }
}
