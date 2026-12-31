package dev.voidcraft.application.automation;

import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.automation.EngagementOrders;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.domain.firecontrol.FireResultLedger;
import dev.voidcraft.domain.firecontrol.WeaponBankIndex;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.EngagementDoctrine;
import dev.voidcraft.model.automation.EngagementEnd;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.automation.TargetScore;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.helm.WaypointGeometry;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

/**
 * ENGAGE ALL (ADR-0087): a ship that designates, locks, fires and flies against every hostile its own
 * sensors hold, one after another, through the same station commands a crew presses.
 *
 * <p><b>It is a crew, not a second ship model.</b> An engagement seats two server seats
 * ({@link StationAccessMode#SERVER}, which waives only the proximity a body-less seat cannot answer) at
 * the ship's own Helm and Tactical consoles and holds their control leases, as a scripted scenario crew
 * does. Every act is an ordinary {@link CommandEnvelope} through {@link StationGateway#submit}: Tactical's
 * {@code targeting.select_target}, {@code weapon.request_bank_fire} (fire all bearing and the torpedo
 * salvo) and {@code pointdefense.set_mode_all}, and the Helm's {@code nav.set_target} and
 * {@code nav.set_autopilot}. The pipeline and the shipped handlers decide every one of them — the own-hull
 * interlock, readiness, arcs, the fire-result channel, the autopilot's guidance — exactly as they decide
 * a person's press. What it knows is only what those two seats' own sensors disclosed.
 *
 * <p><b>It holds the ship's Helm and Tactical roles, not two consoles (ADR-0100).</b> A hull can carry several
 * of each (the USS Cosco has two bridges of seven consoles), and the Helm's flight token is one per ship, so
 * what the crew may do to it — watch it from, take it back at, be refused it at — is decided by role on the ship,
 * at whichever console they are seated. The Tactical seat is the console that ordered it; the Helm seat is the
 * ship's lowest-numbered Helm console, and it refuses to start while a pilot holds the flight token at any other.
 *
 * <p><b>Choosing.</b> Every {@value #EVALUATE_EVERY_TICKS} ticks it scores the contacts its Tactical seat
 * holds and its rules allow ({@link TargetScore}, {@link EngagementRules}) and, with no target, designates
 * the best. It then stays on that target until the seat's sensors no longer hold it — out of range, gone
 * stale, or gone — and only then chooses again. The one exception (ADR-0096 D2): a target whose weapons
 * her sensors no longer show is set aside while another contact still shows one, and fought again once
 * nothing armed is left. With nothing left to choose it orders the Helm to hold station and reports
 * {@link EngagementPhase#COMPLETE}, still watching.
 *
 * <p><b>Firing and flying.</b> On a target it fires every energy family she carries — phasers, beams,
 * spinal mounts, one bank-fire press per family at the designation, so the mounts that bear fire — every
 * {@value #FIRE_EVERY_TICKS} ticks. It names each family rather than pressing Fire All Bearing, so what
 * that console key covers can change without putting torpedoes outside this gate: the torpedo salvo,
 * every {@value #SALVO_EVERY_TICKS} ticks while its lock guides at
 * {@value #GOOD_LOCK_PERMILLE}‰ or better and the target lies past a torpedo's arming run. It selects the
 * target as the Helm's navigation target and orders the autopilot to FOLLOW it at the range and on the
 * side {@link EngagementDoctrine} chooses for her weapon mix.
 *
 * <p><b>Standing down.</b> A crew member who presses one of a Helm or Tactical console's controls, or presses
 * Disengage, takes it back ({@link LeaseYield}), at any such console of the ship; one who only sits down watches
 * it fight ({@link #watchedOnSit}, ADR-0096 D5), and one who clicks out leaves it fighting. All Stop,
 * Emergency Stop and a manual Helm key also stand it down (the autopilot it engaged lets go for that reason),
 * as do losing a lease any other way and the ship leaving the active set. Every end is kept with its reason.
 *
 * <p><b>Cost.</b> Per engagement per tick: two seat renewals, two lease reads, one autopilot read and one
 * contact lookup. Every {@value #EVALUATE_EVERY_TICKS} ticks, one pass over the Tactical seat's own
 * contact set, which its knowledge budget bounds, capped again at {@value #MAX_CANDIDATES}. Her weapon mix
 * is read from the bank index's counts, and her energy mounts' reach only when those counts change. No
 * component scan, no flood fill, nothing whole-ship.
 */
@CalledOn(ThreadRole.GAME)
public final class EngageAllAutomation implements LeaseYield {

    /** How often the contacts are scored. */
    public static final int EVALUATE_EVERY_TICKS = 20;
    /** How often the energy volley (one press per energy family she carries) is fired on a target. */
    public static final int FIRE_EVERY_TICKS = 10;
    /** How often the torpedo salvo is pressed while a lock is good. */
    public static final int SALVO_EVERY_TICKS = 40;
    /** How long a refused or unanswered press waits before it is made again. */
    public static final int RETRY_TICKS = 20;
    /** How often the weapon mix is looked at again. */
    public static final int DOCTRINE_REFRESH_TICKS = 100;
    /** How good a guiding lock must be before a torpedo is launched on it. */
    public static final int GOOD_LOCK_PERMILLE = 500;
    /** The most contacts one evaluation scores. */
    public static final int MAX_CANDIDATES = 64;
    /** The most ships engaged at once. */
    public static final int MAX_ENGAGEMENTS = 64;
    /** How long a contact whose designation the pipeline refused is passed over. */
    public static final int PASS_OVER_TICKS = 200;
    /** The most decisions kept per ship. */
    public static final int MAX_DECISIONS = 12;
    /** The most ended engagements remembered. */
    public static final int MAX_REMEMBERED = 256;
    /**
     * How long its Tactical seat must have been an observer before an empty picture means nothing is
     * there: a new seat's first sweeps and the crew's shared contacts take several seconds to arrive (in
     * process, about seven), and calling ENGAGEMENT COMPLETE before they have is a false report.
     */
    public static final int FIRST_LOOK_TICKS = 200;
    /**
     * How long a pursuit can lose contact before giving up the chase. Sensor loss is never a hull kill.
     */
    public static final int PURSUIT_LOST_TICKS = 200;

    /**
     * Where the automation's session ids start: below the scripted scenario crews' band
     * ({@code Long.MAX_VALUE - 4096}) and the developer fire seat ({@code Long.MAX_VALUE}). Each ship's
     * engagement takes two consecutive ids, Tactical then Helm.
     */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 20);
    /**
     * ADR-0187 D18: how long a ship following her target through warp may be fenced by the warp's move before the
     * engagement is given up. A corridor move or a turn on the spot takes a tick or two.
     */
    public static final int RESEAT_TICKS = 600;

    /** The states in which the seat's sensors still hold a contact: it is seen, not remembered. */
    private static final Set<ContactState> SEEN =
            EnumSet.of(ContactState.ACQUIRING, ContactState.TRACKED, ContactState.DEGRADED);

    private final Ports ports;
    private final Optional<PursuitAim.Transfer> transfers;
    private final Map<ShipKey, Engagement> engagements = new LinkedHashMap<>();
    private final Map<ShipKey, Ended> ended = new LinkedHashMap<>();
    private int nextSlot;
    private int nextIncarnation = 1;

    /**
     * Everything the automation reads and the one boundary it acts through.
     *
     * @param gateway the station boundary every seat and command goes through
     * @param stations which consoles each ship has
     * @param directory which ships are active
     * @param state each ship's frame
     * @param knowledge each seat's own sensor knowledge
     * @param locks each seat's locks
     * @param designations each Tactical seat's designation
     * @param navigation each Helm seat's navigation target
     * @param helm each ship's autopilot, read to learn why it let go
     * @param banks each ship's weapon banks, from commit events
     * @param registry the components, read for an energy mount's reach when the banks change
     * @param orders the orders the Tactical key's drain applied
     * @param fireResults what became of each seat's bank fires, for {@code inspect combat}
     * @param sides the side of every match ship: a ship of her own side is never chosen, pursued or held (Issue #314)
     * @param warp what a follow of her target through warp reads (ADR-0187 D18): her own scanner's picture of the
     *     target, her own drive, and her crew's switches
     */
    public record Ports(
            StationGateway gateway,
            StationRegistry stations,
            ShipDirectory directory,
            ShipStatePort state,
            KnowledgeLedger knowledge,
            LockRegistry locks,
            TargetDesignationRegistry designations,
            NavigableContacts navigation,
            HelmSystem helm,
            WeaponBankIndex banks,
            ComponentRegistry registry,
            EngagementOrders orders,
            FireResultLedger fireResults,
            MatchSides sides,
            WarpFollowing warp) {

        /** The ports outside any match: no ship has a side. */
        public Ports(StationGateway gateway, StationRegistry stations, ShipDirectory directory, ShipStatePort state,
                KnowledgeLedger knowledge, LockRegistry locks, TargetDesignationRegistry designations,
                NavigableContacts navigation, HelmSystem helm, WeaponBankIndex banks, ComponentRegistry registry,
                EngagementOrders orders, FireResultLedger fireResults) {
            this(gateway, stations, directory, state, knowledge, locks, designations, navigation, helm, banks,
                    registry, orders, fireResults, MatchSides.NONE);
        }

        /** The ports with no warp: nothing is ever followed through warp. */
        public Ports(StationGateway gateway, StationRegistry stations, ShipDirectory directory, ShipStatePort state,
                KnowledgeLedger knowledge, LockRegistry locks, TargetDesignationRegistry designations,
                NavigableContacts navigation, HelmSystem helm, WeaponBankIndex banks, ComponentRegistry registry,
                EngagementOrders orders, FireResultLedger fireResults, MatchSides sides) {
            this(gateway, stations, directory, state, knowledge, locks, designations, navigation, helm, banks,
                    registry, orders, fireResults, sides, WarpFollowing.NONE);
        }

        public Ports {
            Objects.requireNonNull(gateway, "gateway");
            Objects.requireNonNull(stations, "stations");
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(knowledge, "knowledge");
            Objects.requireNonNull(locks, "locks");
            Objects.requireNonNull(designations, "designations");
            Objects.requireNonNull(navigation, "navigation");
            Objects.requireNonNull(helm, "helm");
            Objects.requireNonNull(banks, "banks");
            Objects.requireNonNull(registry, "registry");
            Objects.requireNonNull(orders, "orders");
            Objects.requireNonNull(fireResults, "fireResults");
            Objects.requireNonNull(sides, "sides");
            Objects.requireNonNull(warp, "warp");
        }
    }

    /**
     * What one ship's automation is doing, as its consoles show it.
     *
     * @param phase what it is doing
     * @param rules the rules it engages under, or last engaged under
     * @param lastEnd why it last stood down, while it is off
     * @param targetsEngaged how many targets it has fought until its sensors lost them, this engagement
     *     or, while off, the last
     * @param hostilesHeld how many contacts its rules allow its sensors held at the last evaluation
     * @param targetRangeMetres the believed range to its target, empty with none
     * @param lastDecision the newest decision, in words
     */
    public record View(
            EngagementPhase phase,
            EngagementRules rules,
            Optional<EngagementEnd> lastEnd,
            int targetsEngaged,
            int hostilesHeld,
            OptionalDouble targetRangeMetres,
            String lastDecision) {

        /** A ship that has never engaged. */
        public static final View NEVER = new View(EngagementPhase.OFF, EngagementRules.HOSTILE, Optional.empty(),
                0, 0, OptionalDouble.empty(), "never engaged");

        public View {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(rules, "rules");
            Objects.requireNonNull(lastEnd, "lastEnd");
            Objects.requireNonNull(targetRangeMetres, "targetRangeMetres");
            Objects.requireNonNull(lastDecision, "lastDecision");
        }
    }

    /**
     * @param ports what it reads and acts through
     */
    public EngageAllAutomation(Ports ports) {
        this.ports = Objects.requireNonNull(ports, "ports");
        this.transfers = Optional.empty();
    }

    /** The server binds the same observer discoveries and solutions the station handlers use. */
    public EngageAllAutomation(Ports ports, DiscoveredSubsystems discovered, TargetSolutionService solutions) {
        this.ports = Objects.requireNonNull(ports, "ports");
        this.transfers = Optional.of(new PursuitAim.Transfer(discovered, solutions));
    }

    // -----------------------------------------------------------------
    // Orders
    // -----------------------------------------------------------------

    /**
     * A developer's order, from no seat (ADR-0087 D8): {@code /voidcraftdev engage}. Recorded exactly as
     * the Tactical key's handler records one, and acted on at the next {@link #tick}.
     *
     * @param ship the ship
     * @param engage true to engage
     * @param rules which contacts it may choose
     * @param actor whose name its seats act in
     * @param tick the ordering tick
     * @return true when it was recorded
     */
    public boolean order(ShipHandle ship, boolean engage, EngagementRules rules, ActorKey actor, TickStamp tick) {
        return order(ship, engage, rules, actor, tick, Optional.empty());
    }

    /**
     * A developer's order that may name a pursuit's ship (ADR-0106): {@code /voidcraftdev engage <ship> on
     * pursue-<id>}.
     *
     * @param ship the ship
     * @param engage true to engage
     * @param rules which contacts it may choose
     * @param actor whose name its seats act in
     * @param tick the ordering tick
     * @param pursue the one ship a {@link EngagementRules#PURSUIT} order chases
     * @return true when it was recorded
     */
    public boolean order(ShipHandle ship, boolean engage, EngagementRules rules, ActorKey actor, TickStamp tick,
            Optional<ShipKey> pursue) {
        return ports.orders().submit(new EngagementOrders.EngagementOrder(
                ship, engage, rules, actor, Optional.empty(), Optional.empty(), tick, pursue));
    }

    // -----------------------------------------------------------------
    // The tick
    // -----------------------------------------------------------------

    /**
     * One tick, in P3 straight after the station drain: read what the drain answered its seats, act on
     * the orders it applied, and step every engagement. What it submits drains next tick, as a
     * console's presses do.
     *
     * @param drained this tick's drain answers
     * @param now the tick
     */
    public void tick(List<CommandAcknowledgement> drained, TickStamp now) {
        Objects.requireNonNull(drained, "drained");
        Objects.requireNonNull(now, "now");
        if (!engagements.isEmpty()) {
            for (CommandAcknowledgement ack : drained) {
                for (Engagement engagement : engagements.values()) {
                    if (engagement.owns(ack.session())) {
                        engagement.answered(ack, now);
                    }
                }
            }
        }
        for (EngagementOrders.EngagementOrder order : ports.orders().drain()) {
            if (order.engage()) {
                start(order, now);
            } else {
                Engagement running = engagements.get(order.ship().ship());
                if (running != null) {
                    standDown(running, EngagementEnd.DISENGAGED, now, "ordered off");
                }
            }
        }
        for (Engagement engagement : List.copyOf(engagements.values())) {
            step(engagement, now);
        }
    }

    /**
     * A crew seat takes a Helm or Tactical console of a ship ENGAGE ALL is flying: at the console its seats hold or
     * at any other of that role (ADR-0100), because the Helm's flight token is one per ship and the order was
     * given to the ship, not to a console.
     */
    @Override
    public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(claimant, "claimant");
        Objects.requireNonNull(claim, "claim");
        if (ownsSession(claimant)) {
            // Its own seat acquiring its own station: nothing to give up.
            return false;
        }
        Optional<StationDescriptor> claimed = ports.stations().descriptor(station);
        Engagement engagement = claimed.map(this::holding).orElse(null);
        if (engagement == null) {
            return false;
        }
        boolean helm = claimed.orElseThrow().role().equals(StationRoles.HELM);
        EngagementEnd end = claim == Claim.DISENGAGE ? EngagementEnd.DISENGAGED
                : helm ? EngagementEnd.CREW_TOOK_HELM : EngagementEnd.CREW_TOOK_TACTICAL;
        standDown(engagement, end, tick, claim == Claim.DISENGAGE ? "Disengage pressed"
                : "a crew member took the " + (helm ? "Helm" : "Tactical console"));
        return true;
    }

    /**
     * ADR-0096 D5: a crew member who opens a Helm or Tactical console of a ship ENGAGE ALL holds watches it fight;
     * it takes a DISENGAGE press, or any other control, to stand it down. Every console of the two roles, not only
     * the two its seats sit at (ADR-0100).
     */
    @Override
    public boolean watchedOnSit(StationId station) {
        Objects.requireNonNull(station, "station");
        return ports.stations().descriptor(station).map(this::holding).isPresent();
    }

    /**
     * The engagement that holds the role of one console on its ship, if it does: ENGAGE ALL holds the Helm and
     * the Tactical of the ship it flies, at every console of those roles (ADR-0100).
     */
    private Engagement holding(StationDescriptor console) {
        if (!console.role().equals(StationRoles.HELM) && !console.role().equals(StationRoles.TACTICAL)) {
            return null;
        }
        return engagements.get(console.ship());
    }

    // -----------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------

    /** Whether Tactical has opted this ship into automatic Nullstar launches. */
    public boolean nullstarEnabled(ShipKey ship) {
        return ports.orders().nullstarEnabled(ship);
    }

    /**
     * What one ship's automation is doing.
     *
     * @param ship the ship
     * @return its view, {@link View#NEVER} for a ship never engaged
     */
    public View view(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Engagement running = engagements.get(ship);
        if (running != null) {
            return new View(running.phase, running.rules, Optional.empty(), running.targetsEngaged,
                    running.hostilesHeld, running.targetRange, running.lastDecision());
        }
        Ended last = ended.get(ship);
        if (last == null) {
            return View.NEVER;
        }
        return new View(EngagementPhase.OFF, last.rules, Optional.of(last.end), last.targetsEngaged, 0,
                OptionalDouble.empty(), last.decisions.isEmpty() ? last.end.name() : last.decisions.getLast());
    }

    /**
     * What one ship's follow through warp last did or why it did not (ADR-0187 D18), for her Tactical consoles: kept
     * after the engagement stands down, until she is ordered again.
     *
     * @param ship the ship
     * @return the report, {@link WarpFollowReport#NONE} with nothing to say
     */
    public WarpFollowReport followReport(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Engagement running = engagements.get(ship);
        if (running != null) {
            return running.report;
        }
        Ended last = ended.get(ship);
        return last == null ? WarpFollowReport.NONE : last.follow;
    }

    /**
     * Whether a session is one of the automation's own seats.
     *
     * @param session the session
     * @return true for a seat of a running engagement
     */
    @Override
    public boolean ownsSession(SessionKey session) {
        Objects.requireNonNull(session, "session");
        for (Engagement engagement : engagements.values()) {
            if (engagement.owns(session)) {
                return true;
            }
        }
        return false;
    }

    /** @return how many ships are engaged */
    public int engaged() {
        return engagements.size();
    }

    /**
     * {@code /voidcraftdev inspect combat}: what one ship's automation is doing, and why.
     *
     * <p>A developer reading: it names the target's server ship id beside the seat's own contact
     * number, which no console ever shows. It is behind the same flag and permission level as the rest
     * of the suite.
     *
     * @param ship the ship
     * @param now the tick
     * @return the lines
     */
    public List<String> inspect(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        List<String> lines = new ArrayList<>();
        Engagement running = engagements.get(ship);
        if (running == null) {
            Ended last = ended.get(ship);
            if (last == null) {
                lines.add("combat ship#" + ship.value() + ": OFF, never engaged");
                return lines;
            }
            lines.add(String.format(Locale.ROOT, "combat ship#%d: OFF; last engagement (%s rules) ended %s at tick %d"
                    + " after %d target(s) fought until the sensors lost them", ship.value(), last.rules, last.end,
                    last.tick, last.targetsEngaged));
            lines.add("  decisions (oldest first):");
            last.decisions.forEach(line -> lines.add("    " + line));
            return lines;
        }
        lines.add(String.format(Locale.ROOT, "combat ship#%d: %s under %s rules for actor#%d, since tick %d (%d s)",
                ship.value(), running.phase, running.rules, running.actor.value(), running.startedAt,
                (now.tick() - running.startedAt) / 20));
        lines.add(String.format(Locale.ROOT, "  seats: Tactical %s session %d lease %s; Helm %s session %d lease %s",
                running.tacticalStation, running.tactical.session(),
                ports.gateway().leaseOf(running.tactical).isPresent() ? "held" : "NOT HELD",
                running.helmStation, running.helm.session(),
                ports.gateway().leaseOf(running.helm).isPresent() ? "held" : "NOT HELD"));
        lines.add("  doctrine: " + (running.doctrine == null ? "not yet read" : running.doctrine.describe()));
        if (running.follow != null && (running.follow.stage() != WarpFollowStage.NONE || running.follow.over())) {
            lines.add(String.format(Locale.ROOT, "  warp follow: %s %s of ship#%d, why %s, answer %s: %s",
                    running.follow.stage(), running.follow.mode(), running.followed.value(), running.follow.why(),
                    running.follow.refusal(), running.follow.words()));
        }
        if (running.pursued != null) {
            lines.add("  PURSUE & DESTROY: ship#" + running.pursued.value() + ", last held by her sensors at tick "
                    + running.pursuedSeenAt);
        }
        List<ContactToken> tracks = ports.designations().tracks(observerOf(running.tactical));
        lines.add(String.format(Locale.ROOT, "  tracks: %d (%s); locks %d", tracks.size(),
                tracks.stream().map(token -> "#" + token.value()).collect(java.util.stream.Collectors.joining(" ")),
                ports.locks().allOf(observerOf(running.tactical)).size()));
        if (running.target != null) {
            Target target = running.target;
            Optional<ContactRecord> record = tacticalKnowledge(running).flatMap(held -> held.of(target.ship));
            Optional<LockRecord> lock = ports.locks().of(observerOf(running.tactical), target.ship);
            lines.add(String.format(Locale.ROOT, "  target: contact #%d (ship#%d), %s, %s; lock %s; chosen at tick %d,"
                    + " score %s", target.token.value(), target.ship.value(),
                    running.targetRange.isPresent() ? Math.round(running.targetRange.getAsDouble()) + " m" : "range ?",
                    // The state, the scan tier her belief is held at, and how wide its position's
                    // uncertainty is: fire control aims at the estimate, so shots at a target smaller than
                    // that miss it however good the lock reads.
                    record.map(value -> String.format(Locale.ROOT, "%s at %s, estimate ±%.1f m", value.state(),
                            value.tier(), value.estimate().positionSigmaMetres())).orElse("NOT HELD"),
                    lock.map(value -> value.cycle().state() + " " + value.deliveredQualityPermille() + "‰")
                            .orElse("none"),
                    target.chosenAt, target.score.describe()));
        } else {
            lines.add("  target: none");
        }
        AutopilotView autopilot = ports.helm().autopilotOf(ship);
        lines.add(String.format(Locale.ROOT, "  helm: autopilot %s %s, standoff %.0f m%s", autopilot.mode(),
                autopilot.status(), autopilot.standoffMetres(),
                running.orderedAutopilot == null ? "" : String.format(Locale.ROOT, ", ordered %s aspect %+.0f deg",
                        running.orderedAutopilot.mode(), running.orderedAutopilot.aspectDegrees())));
        // Each family's own last press: one tick presses every energy family, and a single "last answer" was
        // whichever came back last, never the phaser banks that carry a capital hull's fire.
        StringBuilder answers = new StringBuilder();
        running.pressed.forEach((family, sequence) -> {
            answers.append(answers.length() == 0 ? "" : "; ").append(family).append(' ');
            answers.append(ports.fireResults().salvoOf(running.tactical, sequence)
                    .map(EngageAllAutomation::describe).orElse("seq " + sequence + " unanswered"));
        });
        if (running.flakPressed >= 0) {
            answers.append(answers.length() == 0 ? "" : "; ").append("FLAK ");
            answers.append(ports.fireResults().salvoOf(running.tactical, running.flakPressed)
                    .map(EngageAllAutomation::describe).orElse("seq " + running.flakPressed + " unanswered"));
        }
        lines.add(String.format(Locale.ROOT, "  fire: %d energy volleys (%s) and %d torpedo salvo presses, %d"
                + " presses answered that nothing could fire yet; last answers %s", running.firePresses,
                running.energyFamilies.isEmpty() ? "no energy mount" : running.energyFamilies, running.salvoPresses,
                running.quietRefusals, answers.length() == 0 ? "none" : answers));
        lines.add(String.format(Locale.ROOT, "  hostiles held %d; targets fought until the sensors lost them %d",
                running.hostilesHeld, running.targetsEngaged));
        lines.add("  decisions (oldest first):");
        running.decisions.forEach(line -> lines.add("    " + line));
        return lines;
    }

    // -----------------------------------------------------------------
    // Starting and standing down
    // -----------------------------------------------------------------

    private void start(EngagementOrders.EngagementOrder order, TickStamp now) {
        ShipKey ship = order.ship().ship();
        Engagement running = engagements.get(ship);
        // ADR-0106: a pursuit's one ship, the developer's or the ordering seat's own designation.
        Optional<ShipKey> pursued = order.rules() == EngagementRules.PURSUIT
                ? order.pursue().or(() -> designatedShip(order.requester())).filter(target -> !target.equals(ship))
                        .filter(target -> !ports.sides().sameSide(target, ship))
                : Optional.empty();
        if (order.rules() == EngagementRules.PURSUIT && pursued.isEmpty()) {
            if (running != null) {
                running.decide(now, "PURSUE & DESTROY refused: nothing designated; still under " + running.rules
                        + " rules");
                return;
            }
            refuse(ship, order, EngagementEnd.NO_TARGET, now, "nothing designated to pursue: select a target first");
            return;
        }
        Optional<PursuitAim> chosen = Optional.empty();
        if (pursued.isPresent() && order.pursue().isEmpty() && order.requester().isPresent()) {
            ObserverId pressing = observerOf(order.requester().get());
            Optional<TargetDesignation> designation = ports.designations().of(pressing);
            if (designation.isPresent() && !(designation.get().aim() instanceof AimSpec.Centre)) {
                chosen = ports.knowledge().knowledgeOf(pressing)
                        .filter(seat -> seat.context().ship().equals(ship))
                        .flatMap(seat -> transfers.flatMap(transfer ->
                                transfer.capture(seat, designation.get(), pursued.get(), now)));
                if (chosen.isEmpty()) {
                    if (running == null) {
                        refuse(ship, order, EngagementEnd.NO_TARGET, now, "chosen pursuit aim unavailable");
                    } else {
                        running.decide(now, "PURSUE refused: chosen aim unavailable");
                    }
                    return;
                }
            }
        }
        if (running != null) {
            running.pursuitAim = chosen;
            running.rules = order.rules();
            running.pursuitHeld = running.target != null && running.target.ship.equals(pursued.orElse(null));
            running.pursued = pursued.orElse(null);
            running.pursuedSeenAt = now.tick();
            if (running.target != null && running.pursued != null && !running.target.ship.equals(running.pursued)) {
                dropTarget(running, now);
            }
            running.lastEvaluated = Long.MIN_VALUE / 2;
            running.decide(now, "ordered again: " + order.rules() + " rules"
                    + pursued.map(target -> ", pursuing ship#" + target.value()).orElse(""));
            return;
        }
        List<String> why = new ArrayList<>();
        if (!current(order.ship())) {
            refuse(ship, order, EngagementEnd.SHIP_UNLOADED, now, "the ship is not active");
            return;
        }
        if (engagements.size() >= MAX_ENGAGEMENTS) {
            refuse(ship, order, EngagementEnd.SEAT_REFUSED, now, MAX_ENGAGEMENTS + " ships are already engaged");
            return;
        }
        if (ports.banks().counts(ship).isEmpty()) {
            refuse(ship, order, EngagementEnd.NO_WEAPONS, now, "she carries no weapon mount or launcher");
            return;
        }
        Optional<StationDescriptor> tacticalStation = order.station()
                .flatMap(ports.stations()::descriptor)
                .filter(station -> station.ship().equals(ship) && station.role().equals(StationRoles.TACTICAL))
                .or(() -> firstStation(ship, StationRoles.TACTICAL));
        Optional<StationDescriptor> helmStation = firstStation(ship, StationRoles.HELM);
        if (tacticalStation.isEmpty() || helmStation.isEmpty()) {
            // ADR-0130: a single-seat ship has one Conn and no Helm or Tactical console. ENGAGE ALL's two server
            // seats would take her only lease, and with it every system the pilot is flying, so it is refused there
            // by name rather than as a missing console.
            String missing = firstStation(ship, StationRoles.CONN).isPresent()
                    ? "she is flown from a single-seat Conn, which ENGAGE ALL cannot hold beside its pilot"
                    : "she has no " + (tacticalStation.isEmpty() ? "Tactical" : "Helm") + " console bound";
            refuse(ship, order, EngagementEnd.NO_STATIONS, now, missing);
            return;
        }
        long slot = nextSlot;
        nextSlot = (nextSlot + 1) % (1 << 19);
        int incarnation = nextIncarnation++;
        SessionKey tactical = new SessionKey(SESSION_BASE + 2L * slot, incarnation);
        SessionKey helm = new SessionKey(SESSION_BASE + 2L * slot + 1L, incarnation);
        Engagement engagement = new Engagement(order.ship(), order.rules(), order.actor(), tactical, helm,
                tacticalStation.orElseThrow().id(), helmStation.orElseThrow().id(), now);
        engagement.pursuitAim = chosen;
        engagement.pursued = pursued.orElse(null);
        engagement.pursuedSeenAt = now.tick();
        StationResult<StationSession> openedTactical = ports.gateway().openSession(
                tactical, order.actor(), order.ship(), engagement.tacticalStation, StationAccessMode.SERVER, now);
        StationResult<StationSession> openedHelm = openedTactical.isAvailable()
                ? ports.gateway().openSession(helm, order.actor(), order.ship(), engagement.helmStation,
                        StationAccessMode.SERVER, now)
                : openedTactical;
        if (!openedTactical.isAvailable() || !openedHelm.isAvailable()) {
            closeSeats(engagement, now);
            refuse(ship, order, EngagementEnd.SEAT_REFUSED, now, "a seat was refused: "
                    + (openedTactical.isAvailable() ? openedHelm : openedTactical).fault().orElseThrow().code());
            return;
        }
        // Registered before its leases are taken, so its own acquisitions are recognised as its own.
        engagements.put(ship, engagement);
        StationResult<ControlLease> helmLease = ports.gateway().acquire(helm, now);
        if (!helmLease.isAvailable()) {
            engagements.remove(ship);
            closeSeats(engagement, now);
            refuse(ship, order, EngagementEnd.STATION_CREWED, now, "the Helm is crewed ("
                    + helmLease.fault().orElseThrow().code() + "): stand the pilot down first");
            return;
        }
        if (ports.helm().tokenOf(ship).filter(token -> token.id() == helmLease.orElseThrow().id()).isEmpty()) {
            // ADR-0100: this console's lease is free but the ship's flight token is not. It is one per ship and a
            // lease is one per console, so a pilot at another Helm console of her keeps the stick, and an autopilot
            // ordered from this seat would be refused for as long as they do.
            engagements.remove(ship);
            ports.gateway().release(helm, now);
            closeSeats(engagement, now);
            refuse(ship, order, EngagementEnd.STATION_CREWED, now,
                    "another Helm console is crewed: stand the pilot down first");
            return;
        }
        StationResult<ControlLease> tacticalLease;
        Optional<SessionKey> requester = order.requester()
                .filter(seat -> ports.gateway().leaseOf(seat)
                        .filter(lease -> lease.station().equals(engagement.tacticalStation)).isPresent());
        if (requester.isPresent()) {
            // The crew member who pressed ENGAGE ALL hands the console to the automation; their seat
            // stays open, watching, and any control they press takes it back.
            tacticalLease = ports.gateway().transfer(requester.orElseThrow(), tactical, now);
            why.add("the Tactical console handed over by the seat that ordered it");
        } else {
            tacticalLease = ports.gateway().acquire(tactical, now);
        }
        if (!tacticalLease.isAvailable()) {
            engagements.remove(ship);
            ports.gateway().release(helm, now);
            closeSeats(engagement, now);
            refuse(ship, order, EngagementEnd.STATION_CREWED, now, "the Tactical console is crewed ("
                    + tacticalLease.fault().orElseThrow().code() + ")");
            return;
        }
        ports.orders().setEngaging(ship, true);
        ended.remove(ship);
        engagement.decide(now, (pursued.isPresent()
                ? "PURSUE & DESTROY ship#" + pursued.orElseThrow().value()
                : "ENGAGE ALL under " + order.rules() + " rules")
                + (why.isEmpty() ? "" : ": " + String.join("; ", why)));
    }

    /** The ship a seat has designated, as its own sensors hold it: what a seat's PURSUE & DESTROY chases. */
    private Optional<ShipKey> designatedShip(Optional<SessionKey> seat) {
        if (seat.isEmpty()) {
            return Optional.empty();
        }
        ObserverId observer = observerOf(seat.orElseThrow());
        // A friendly is never a pursuit's target, as it is never ENGAGE ALL's.
        return ports.designations().of(observer)
                .flatMap(designation -> ports.knowledge().resolve(observer, designation.contact()))
                .filter(record -> relationOf(record).filter(relation -> relation == IffRelation.FRIENDLY).isEmpty())
                .map(ContactRecord::target);
    }

    private void refuse(ShipKey ship, EngagementOrders.EngagementOrder order, EngagementEnd end, TickStamp now,
            String reason) {
        Ended refused = new Ended(order.rules(), end, now.tick(), 0,
                new ArrayDeque<>(List.of("tick " + now.tick() + ": ENGAGE ALL refused, " + end + ": " + reason)),
                WarpFollowReport.NONE);
        remember(ship, refused);
    }

    private void standDown(Engagement engagement, EngagementEnd end, TickStamp now, String reason) {
        if (engagements.get(engagement.ship.ship()) != engagement) {
            return;
        }
        engagements.remove(engagement.ship.ship());
        ports.orders().setEngaging(engagement.ship.ship(), false);
        engagement.decide(now, "stood down, " + end + ": " + reason);
        ports.gateway().release(engagement.tactical, now);
        ports.gateway().release(engagement.helm, now);
        closeSeats(engagement, now);
        remember(engagement.ship.ship(), new Ended(engagement.rules, end, now.tick(), engagement.targetsEngaged,
                engagement.decisions, engagement.report));
    }

    private void closeSeats(Engagement engagement, TickStamp now) {
        ports.gateway().closeSession(engagement.tactical, now);
        ports.gateway().closeSession(engagement.helm, now);
    }

    private void remember(ShipKey ship, Ended end) {
        ended.remove(ship);
        ended.put(ship, end);
        Iterator<ShipKey> oldest = ended.keySet().iterator();
        while (ended.size() > MAX_REMEMBERED && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
    }

    // -----------------------------------------------------------------
    // One engagement's tick
    // -----------------------------------------------------------------

    private void step(Engagement engagement, TickStamp now) {
        // ADR-0187 D18: a ship following her target through warp is fenced by the warp's own moves, which end every
        // lease and incarnation of hers; she is seated again rather than stood down.
        boolean carried = engagement.follow != null && engagement.follow.ordered() && engagement.follow.holds();
        if (!current(engagement.ship)) {
            if (!carried) {
                standDown(engagement, EngagementEnd.SHIP_UNLOADED, now, "the ship left the active set");
                return;
            }
            if (!reseat(engagement, now)) {
                return;
            }
        }
        ports.gateway().touch(engagement.tactical, now);
        ports.gateway().touch(engagement.helm, now);
        if (ports.gateway().leaseOf(engagement.tactical).isEmpty()
                || ports.gateway().leaseOf(engagement.helm).isEmpty()) {
            if (!carried) {
                standDown(engagement, EngagementEnd.CONTROL_LOST, now, "a seat's control lease ended");
                return;
            }
            if (!reseat(engagement, now)) {
                return;
            }
        }
        engagement.fencedSince = -1;
        AutopilotView autopilot = ports.helm().autopilotOf(engagement.ship.ship());
        if (engagement.orderedAutopilot != null && autopilot.mode() != AutopilotMode.OFF) {
            engagement.autopilotFlying = true;
        }
        if (engagement.autopilotFlying && autopilot.mode() == AutopilotMode.OFF) {
            Optional<EngagementEnd> end = autopilot.lastRelease().flatMap(EngagementEnd::ofAutopilotRelease);
            // Going to warp lets her autopilot go: the follow's own warp, not a hand taking her.
            boolean warped = carried && autopilot.lastRelease().filter(why -> why == AutopilotRelease.WARP)
                    .isPresent();
            if (end.isPresent() && !warped) {
                standDown(engagement, end.orElseThrow(), now,
                        "the autopilot it flew let go: " + autopilot.lastRelease().orElseThrow());
                return;
            }
            engagement.autopilotFlying = false;
            engagement.orderedAutopilot = null;
        }
        Optional<ObserverKnowledge> tactical = tacticalKnowledge(engagement);
        if (followThroughWarp(engagement, tactical, now)) {
            // Her target is out of her sensors because the follow holds her for it: nothing to choose, fire at or
            // count lost until it lets go.
            return;
        }
        if (tactical.isEmpty()) {
            // Its seat becomes an observer at the next sensor sync; nothing to choose from before that.
            return;
        }
        if (engagement.phase == EngagementPhase.STARTING) {
            engagement.phase = EngagementPhase.SEARCHING;
            engagement.observingSince = now.tick();
            submit(engagement, engagement.tactical, engagement.tacticalStation,
                    StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL, onShip(engagement),
                    new CommandPayload.PointDefenseModeRequestPayload(PointDefenseMode.AUTO),
                    Purpose.POINT_DEFENSE, now);
            engagement.decide(now, "point defense to AUTO on every mount");
        }
        refreshDoctrine(engagement, now);
        Optional<ShipFrame> frame = frameOf(engagement.ship);
        if (frame.isEmpty()) {
            return;
        }
        if (engagement.pursued != null && !ports.directory().resolve(engagement.pursued).isAvailable()) {
            Optional<ShipLifecycleState> state = ports.directory().stateOf(engagement.pursued).value();
            if (hullGone(state, engagement.pursuitHeld)) {
                targetDestroyed(engagement, now, "hull gone");
            } else if (now.tick() - engagement.pursuedSeenAt >= PURSUIT_LOST_TICKS) {
                targetLost(engagement, now, "contact unavailable");
            } else if (engagement.target != null) {
                dropTarget(engagement, now);
            }
            return;
        }
        if (engagement.target != null) {
            holdOrDrop(engagement, tactical.orElseThrow(), frame.orElseThrow(), now);
            if (engagements.get(engagement.ship.ship()) != engagement) {
                return;
            }
        }
        if (now.tick() - engagement.lastEvaluated >= EVALUATE_EVERY_TICKS) {
            engagement.lastEvaluated = now.tick();
            evaluate(engagement, tactical.orElseThrow(), frame.orElseThrow(), now);
            if (engagements.get(engagement.ship.ship()) != engagement) {
                return;
            }
        }
        if (engagement.target != null) {
            fight(engagement, frame.orElseThrow(), now);
        }
    }

    // -----------------------------------------------------------------
    // Following through warp (ADR-0187 D18)
    // -----------------------------------------------------------------

    /**
     * One look at the target's warp, by her own scanner only, and the Helm key it calls for. A pursuit follows its
     * one ship; ENGAGE ALL only the target it is on. A follow over is looked at again only now and then, and a new
     * warp of hers is followed afresh once nothing of the last is read.
     *
     * @return true while the follow holds her and her target is out of her sensors
     */
    private boolean followThroughWarp(Engagement engagement, Optional<ObserverKnowledge> tactical, TickStamp now) {
        if (!ports.warp().available()) {
            return false;
        }
        WarpPursuit follow = engagement.follow;
        ShipKey candidate = follow != null && follow.holds() ? engagement.followed
                : engagement.pursued != null ? engagement.pursued
                        : engagement.target != null ? engagement.target.ship : null;
        if (candidate == null) {
            return false;
        }
        boolean seen = tactical.flatMap(held -> held.of(candidate)).filter(record -> SEEN.contains(record.state()))
                .isPresent();
        if (follow == null || !candidate.equals(engagement.followed)) {
            follow = new WarpPursuit();
            engagement.follow = follow;
            engagement.followed = candidate;
            engagement.followLooked = Long.MIN_VALUE / 2;
        }
        ShipKey ship = engagement.ship.ship();
        if (follow.over()) {
            if (now.tick() - engagement.followLooked < EVALUATE_EVERY_TICKS) {
                return false;
            }
            engagement.followLooked = now.tick();
            WarpPursuit.Sight sight = ports.warp().sight(ship, candidate, engagement.followPressedAt);
            engagement.scanner = sight.scanner();
            if (sight.field().isEmpty() && sight.wake().isEmpty()) {
                engagement.follow = new WarpPursuit();
            }
            return false;
        }
        WarpPursuit.Sight sight = ports.warp().sight(ship, candidate, engagement.followPressedAt);
        engagement.scanner = sight.scanner();
        Optional<WarpPursuit.Press> press = follow.step(sight, ports.warp().switchedOn(ship,
                engagement.pursued != null), ports.sides().sideOf(ship).isPresent(), seen, now.tick());
        press.ifPresent(key -> pressWarp(engagement, key, now));
        follow.news().ifPresent(words -> tell(engagement, words, now));
        WarpFollowReport report = follow.report();
        if (report.said()) {
            engagement.report = report;
        }
        if (!follow.holds()) {
            return false;
        }
        engagement.pursuedSeenAt = now.tick();
        return !seen;
    }

    /** The Helm seat presses one warp key, as a crew's Helm does. */
    private void pressWarp(Engagement engagement, WarpPursuit.Press press, TickStamp now) {
        engagement.followPress = press;
        engagement.followPressedAt = now.tick();
        StationCommandKind kind;
        CommandPayload payload;
        switch (press.kind()) {
            case FACTOR -> {
                kind = StationCommandKinds.WARP_HELM;
                payload = new CommandPayload.WarpFactorPayload(press.value());
            }
            case SLIPSTREAM -> {
                kind = StationCommandKinds.NAV_SLIPSTREAM;
                payload = new CommandPayload.SlipstreamPayload(press.value(),
                        CommandPayload.SlipstreamPayload.BEHIND);
            }
            case CANCEL -> {
                kind = StationCommandKinds.NAV_SLIPSTREAM;
                payload = new CommandPayload.SlipstreamCancelPayload();
            }
            case INTERCEPT -> {
                kind = StationCommandKinds.NAV_INTERCEPT;
                payload = new CommandPayload.InterceptPayload(press.value());
            }
            case CONFIRM -> {
                kind = StationCommandKinds.WARP_HELM;
                payload = new CommandPayload.WarpPayload(Warp.Intent.CONFIRM);
            }
            case ENGAGE -> {
                kind = StationCommandKinds.WARP_HELM;
                payload = new CommandPayload.WarpPayload(Warp.Intent.ENGAGE);
            }
            default -> {
                kind = StationCommandKinds.WARP_HELM;
                payload = new CommandPayload.WarpPayload(Warp.Intent.ABORT);
            }
        }
        boolean order = press.kind() == WarpPursuit.Press.Kind.FACTOR
                || press.kind() == WarpPursuit.Press.Kind.SLIPSTREAM
                || press.kind() == WarpPursuit.Press.Kind.INTERCEPT;
        if (order && !AutopilotOrder.HOLD.equals(engagement.orderedAutopilot)) {
            // She goes to warp at no more than a walking pace: the orbit she was flying stops, and she holds.
            orderAutopilot(engagement, AutopilotOrder.HOLD, now);
        }
        engagement.decide(now, "warp follow: the Helm presses " + press.kind()
                + (press.value() == 0 ? "" : " " + press.value()));
        submit(engagement, engagement.helm, engagement.helmStation, kind, CommandTarget.NONE, payload, Purpose.WARP,
                now);
    }

    private void tell(Engagement engagement, String words, TickStamp now) {
        if (words.equals(engagement.followWords)) {
            return;
        }
        engagement.followWords = words;
        engagement.decide(now, words);
        ports.warp().told(engagement.ship.ship(), words);
    }

    /**
     * Why a target her sensors lost was not followed through warp, for the line that says she is lost: the follow's
     * own words when it was refused, or her scanner's when it could read nothing. Told to her crew once.
     */
    private String followNote(Engagement engagement, ShipKey target, TickStamp now) {
        if (!ports.warp().available()) {
            return "";
        }
        String note = "";
        if (engagement.follow != null && target.equals(engagement.followed)
                && engagement.follow.stage() == WarpFollowStage.ENDED) {
            engagement.report = engagement.follow.report();
            note = engagement.report.words();
        } else if (engagement.scanner != null) {
            Optional<WarpFollowWhy> why = WarpPursuit.unseen(engagement.scanner);
            if (why.isPresent()) {
                engagement.report = WarpFollowReport.notFollowed(why.get());
                note = engagement.report.words();
            }
        }
        if (note.isEmpty()) {
            return "";
        }
        tell(engagement, note, now);
        return "; " + note;
    }

    /**
     * Seats a ship following her target through warp again after the warp's fenced move: her new handle, new
     * incarnations of her two seats, and their leases. Whoever holds the Helm's lease decides: a crew member who has
     * it ends the engagement.
     *
     * @return true when she is seated and may go on this tick
     */
    private boolean reseat(Engagement engagement, TickStamp now) {
        ShipKey ship = engagement.ship.ship();
        var state = ports.directory().stateOf(ship);
        ShipLifecycleState lifecycle = state.isAvailable() ? state.orElseThrow() : ShipLifecycleState.UNTRACKED;
        if (lifecycle != ShipLifecycleState.ACTIVE && lifecycle != ShipLifecycleState.RECONCILING
                && lifecycle != ShipLifecycleState.DISCOVERED) {
            // Not a move in hand: unloaded, lost or gone.
            standDown(engagement, EngagementEnd.SHIP_UNLOADED, now,
                    "the ship left the active set (" + lifecycle + ")");
            return false;
        }
        var resolved = ports.directory().resolve(ship);
        if (lifecycle != ShipLifecycleState.ACTIVE || !resolved.isAvailable()) {
            if (engagement.fencedSince < 0) {
                engagement.fencedSince = now.tick();
            }
            if (now.tick() - engagement.fencedSince > RESEAT_TICKS) {
                standDown(engagement, EngagementEnd.SHIP_UNLOADED, now, "fenced by the warp's move and not back in "
                        + RESEAT_TICKS / 20 + " s");
            }
            return false;
        }
        engagement.ship = resolved.orElseThrow();
        if (ports.gateway().leaseOf(engagement.tactical).isPresent()
                && ports.gateway().leaseOf(engagement.helm).isPresent()) {
            return true;
        }
        int incarnation = nextIncarnation++;
        SessionKey tactical = new SessionKey(engagement.tactical.session(), incarnation);
        SessionKey helm = new SessionKey(engagement.helm.session(), incarnation);
        StationResult<StationSession> openedTactical = ports.gateway().openSession(tactical, engagement.actor,
                engagement.ship, engagement.tacticalStation, StationAccessMode.SERVER, now);
        StationResult<StationSession> openedHelm = openedTactical.isAvailable()
                ? ports.gateway().openSession(helm, engagement.actor, engagement.ship, engagement.helmStation,
                        StationAccessMode.SERVER, now)
                : openedTactical;
        engagement.tactical = tactical;
        engagement.helm = helm;
        engagement.pending.clear();
        if (!openedTactical.isAvailable() || !openedHelm.isAvailable()) {
            standDown(engagement, EngagementEnd.SEAT_REFUSED, now, "a seat was refused after the warp's move: "
                    + (openedTactical.isAvailable() ? openedHelm : openedTactical).fault().orElseThrow().code());
            return false;
        }
        StationResult<ControlLease> helmLease = ports.gateway().acquire(helm, now);
        if (!helmLease.isAvailable() || ports.helm().tokenOf(ship)
                .filter(token -> token.id() == helmLease.orElseThrow().id()).isEmpty()) {
            standDown(engagement, EngagementEnd.STATION_CREWED, now,
                    "a crew member holds the Helm after the warp's move");
            return false;
        }
        if (!ports.gateway().acquire(tactical, now).isAvailable()) {
            standDown(engagement, EngagementEnd.STATION_CREWED, now,
                    "a crew member holds the Tactical console after the warp's move");
            return false;
        }
        engagement.orderedAutopilot = null;
        engagement.autopilotFlying = false;
        engagement.navFor = null;
        engagement.lastNavSelected = Long.MIN_VALUE / 2;
        engagement.lastDesignated = Long.MIN_VALUE / 2;
        engagement.lastTracked = Long.MIN_VALUE / 2;
        engagement.fencedSince = -1;
        engagement.decide(now, "seated again at her Helm and Tactical consoles after the warp's move");
        return true;
    }

    /** A pruned tombstone is indistinguishable from an unknown order until the seat has held that ship. */
    static boolean hullGone(Optional<ShipLifecycleState> state, boolean previouslyHeld) {
        return state.map(value -> value == ShipLifecycleState.RETIRED).orElse(previouslyHeld);
    }

    /** Stays on the target while the Tactical seat's sensors hold it; lets it go when they do not. */
    private void holdOrDrop(Engagement engagement, ObserverKnowledge tactical, ShipFrame frame, TickStamp now) {
        Target target = engagement.target;
        Optional<ContactRecord> record = tactical.of(target.ship);
        if (record.isPresent() && !record.get().token().equals(target.token)) {
            // Reacquisition on a fresh token requires designation and an observer-local aim check again.
            dropTarget(engagement, now);
            engagement.lastEvaluated = Long.MIN_VALUE / 2;
            return;
        }
        if (record.isPresent() && SEEN.contains(record.orElseThrow().state())) {
            engagement.pursuedSeenAt = now.tick();
            if (relationOf(record.orElseThrow()).filter(relation -> relation == IffRelation.FRIENDLY).isPresent()
                    || ports.sides().sameSide(target.ship, engagement.ship.ship())) {
                if (engagement.pursued != null) {
                    targetLost(engagement, now, "#" + target.token.value() + " now reads FRIENDLY");
                    return;
                }
                engagement.decide(now, "ceased fire on #" + target.token.value() + ": it now reads FRIENDLY");
                dropTarget(engagement, now);
                return;
            }
            if (outOfTheFight(record.orElseThrow())
                    && !engagement.pursuitAim.map(PursuitAim::explicitGoal).orElse(false)) {
                // Issue #312: her sensors show it out of the fight. She stops firing at it this tick rather
                // than at the next evaluation, and takes it again only if her sensors show it back in.
                if (engagement.pursued != null) {
                    targetDisabled(engagement, now);
                    return;
                }
                engagement.targetsEngaged++;
                engagement.decide(now, String.format(Locale.ROOT, "ceased fire on #%d: her sensors show it out of"
                        + " the fight after %d s under fire; %d done so far", target.token.value(),
                        (now.tick() - target.chosenAt) / 20, engagement.targetsEngaged));
                dropTarget(engagement, now);
                engagement.lastEvaluated = Long.MIN_VALUE / 2;
                return;
            }
            engagement.targetRange = OptionalDouble.of(
                    record.orElseThrow().estimate().position().distanceTo(WaypointGeometry.shipPosition(frame)));
            return;
        }
        if (engagement.pursued != null) {
            // A pursuit waits for reacquisition. Its timeout is a lost contact.
            engagement.decide(now, "#" + target.token.value() + " is no longer held by her sensors: searching for it"
                    + followNote(engagement, target.ship, now));
            dropTarget(engagement, now);
            engagement.lastEvaluated = Long.MIN_VALUE / 2;
            return;
        }
        engagement.targetsEngaged++;
        engagement.decide(now, String.format(Locale.ROOT, "#%d is no longer held by her sensors (%s) after %d s under"
                + " fire: target done, %d so far", target.token.value(),
                record.map(value -> value.state().name()).orElse("gone from her plot"),
                (now.tick() - target.chosenAt) / 20, engagement.targetsEngaged)
                + followNote(engagement, target.ship, now));
        dropTarget(engagement, now);
        // Choose the next one now rather than at the next evaluation.
        engagement.lastEvaluated = Long.MIN_VALUE / 2;
    }

    /** COMBAT_STATUS discloses loss of fighting capability, which alone cannot establish hull loss. */
    private void targetDisabled(Engagement engagement, TickStamp now) {
        engagement.targetsEngaged++;
        standDown(engagement, EngagementEnd.TARGET_DISABLED, now, "TARGET DISABLED: out of the fight");
    }

    /** A pursuit's one target is gone (ADR-0106): the chase is over, and she holds station. */
    private void targetDestroyed(Engagement engagement, TickStamp now, String why) {
        engagement.targetsEngaged++;
        engagement.decide(now, "TARGET DESTROYED: " + why + "; holding station");
        // The Helm seat's lease ends with the engagement, and an autopilot whose token ends lets go and leaves her
        // holding station (ADR-0077 D3), so nothing is left flying her toward where the target was.
        standDown(engagement, EngagementEnd.TARGET_DESTROYED, now, why);
    }

    /** A pursuit's one target is out of her reach, alive, or reads friendly (ADR-0106): never called destroyed. */
    private void targetLost(Engagement engagement, TickStamp now, String why) {
        engagement.decide(now, "TARGET LOST: " + why + "; holding station");
        standDown(engagement, EngagementEnd.TARGET_LOST, now, why);
    }

    private void dropTarget(Engagement engagement, TickStamp now) {
        engagement.target = null;
        engagement.targetRange = OptionalDouble.empty();
        engagement.phase = EngagementPhase.SEARCHING;
    }

    /** Counts what the rules allow, and chooses a target when it has none. */
    private void evaluate(Engagement engagement, ObserverKnowledge tactical, ShipFrame frame, TickStamp now) {
        WorldPoint here = WaypointGeometry.shipPosition(frame);
        Set<dev.voidcraft.model.station.CommandDomain> grants = tactical.context().grants();
        engagement.passedOver.values().removeIf(until -> until <= now.tick());
        ContactRecord best = null;
        TargetScore bestScore = null;
        // ADR-0096 D2: whether the target she is on still shows a weapon, and the best other contact that does.
        boolean currentDisarmed = false;
        ContactRecord bestArmed = null;
        TargetScore bestArmedScore = null;
        int allowed = 0;
        int unclassified = 0;
        int outOfTheFight = 0;
        int visited = 0;
        boolean pursuit = engagement.pursued != null;
        // ADR-0106: every contact the rules allow, nearest first, becomes the Tactical seat's track list, so each is
        // locked and a TRACKED press spreads her fire over all of them.
        List<ContactRecord> tracked = new ArrayList<>();
        // A pursuit looks only at its one ship, by name, however many other contacts her sensors hold.
        Iterable<ContactRecord> candidates = pursuit
                ? tactical.of(engagement.pursued).map(List::of).orElse(List.of())
                : tactical.contacts();
        for (ContactRecord record : candidates) {
            if (visited++ >= MAX_CANDIDATES) {
                break;
            }
            if (!SEEN.contains(record.state())) {
                continue;
            }
            if (pursuit && !record.target().equals(engagement.pursued)) {
                continue;
            }
            // Issue #314: a ship of her own side is never a target, whatever her sensors have classified it as. The
            // side is server state about the match, not a sensor fact, so it is checked before the disclosure is.
            if (ports.sides().sameSide(record.target(), engagement.ship.ship())) {
                continue;
            }
            Optional<IffRelation> relation = relationOf(record);
            if (relation.isEmpty() && !pursuit) {
                // Held but not yet classified: it may still turn out hostile.
                unclassified++;
                continue;
            }
            // A pursuit's target is the crew's own choice: anything but a friendly, classified or not.
            if (pursuit ? relation.filter(held -> held == IffRelation.FRIENDLY).isPresent()
                    : !engagement.rules.allows(relation)) {
                continue;
            }
            Set<KnowledgeField> disclosed = DisclosureMatrix.INSTANCE.disclosedAt(record.tier(), grants);
            if (!disclosed.contains(KnowledgeField.ESTIMATED_POSITION)) {
                continue;
            }
            if (outOfTheFight(record) && !engagement.pursuitAim.map(PursuitAim::explicitGoal).orElse(false)) {
                // Issue #312: out of the fight on the seat's own evidence. Never chosen, tracked or fired at;
                // a pursuit that reaches here has nothing left to pursue.
                outOfTheFight++;
                continue;
            }
            allowed++;
            if (!pursuit) {
                tracked.add(record);
            }
            if (engagement.passedOver.containsKey(record.target())) {
                continue;
            }
            WorldPoint believed = record.estimate().position();
            double bearing = Math.toDegrees(WaypointGeometry.turnToFaceRadians(frame, believed.minus(here)));
            double off = engagement.doctrine == null ? 0.0 : engagement.doctrine.offBearingDegrees(bearing);
            boolean shieldsDown = disclosed.contains(KnowledgeField.SHIELD_PRESENCE)
                    && field(record, KnowledgeField.SHIELD_PRESENCE).isEmpty();
            OptionalDouble strength = field(record, KnowledgeField.SHIELD_STRENGTH_BAND)
                    .filter(value -> value instanceof DisclosedValue.Bucket)
                    .map(value -> (DisclosedValue.Bucket) value)
                    .map(bucket -> OptionalDouble.of((bucket.index() + 0.5) / bucket.bucketCount()))
                    .orElse(OptionalDouble.empty());
            boolean armed = field(record, KnowledgeField.WEAPON_PRESENCE).isPresent();
            TargetScore score = TargetScore.of(new TargetScore.Inputs(relation.orElse(IffRelation.HOSTILE), armed,
                    count(record, KnowledgeField.WEAPON_CLASS), believed.distanceTo(here), shieldsDown, strength, off));
            if (best == null || score.total() > bestScore.total()
                    || (score.total() == bestScore.total() && record.token().value() < best.token().value())) {
                best = record;
                bestScore = score;
            }
            boolean current = engagement.target != null && record.target().equals(engagement.target.ship);
            if (current) {
                // Disarmed only on the seat's own evidence: its sensors could have shown a weapon and show none.
                currentDisarmed = disclosed.contains(KnowledgeField.WEAPON_PRESENCE) && !armed;
            } else if (armed && (bestArmed == null || score.total() > bestArmedScore.total()
                    || (score.total() == bestArmedScore.total()
                            && record.token().value() < bestArmed.token().value()))) {
                bestArmed = record;
                bestArmedScore = score;
            }
        }
        engagement.hostilesHeld = allowed;
        tracked.sort(java.util.Comparator.comparingDouble((ContactRecord record) ->
                record.estimate().position().distanceTo(here)).thenComparingLong(record -> record.token().value()));
        track(engagement, tracked, now);
        if (pursuit && best == null) {
            if (outOfTheFight > 0) {
                targetDisabled(engagement, now);
            } else if (now.tick() - engagement.observingSince >= FIRST_LOOK_TICKS
                    && now.tick() - engagement.pursuedSeenAt >= PURSUIT_LOST_TICKS) {
                targetLost(engagement, now, "ship#" + engagement.pursued.value() + " has been out of her sensors"
                        + " for " + PURSUIT_LOST_TICKS / 20 + " s" + followNote(engagement, engagement.pursued, now));
            }
            return;
        }
        if (engagement.target != null) {
            // A pursuit never sets its one target aside (ADR-0106).
            if (pursuit || !currentDisarmed || bestArmed == null) {
                return;
            }
            // ADR-0096 D2: a target that no longer shows a weapon is set aside while another still fights. She
            // comes back to it when nothing armed is left, so everything her sensors hold is fought in the end.
            engagement.targetsEngaged++;
            engagement.decide(now, String.format(Locale.ROOT, "#%d shows no weapon after %d s under fire: set"
                    + " aside for #%d, which does; %d done so far", engagement.target.token.value(),
                    (now.tick() - engagement.target.chosenAt) / 20, bestArmed.token().value(),
                    engagement.targetsEngaged));
            dropTarget(engagement, now);
            best = bestArmed;
            bestScore = bestArmedScore;
        }
        if (best == null) {
            if (now.tick() - engagement.observingSince < FIRST_LOOK_TICKS || unclassified > 0) {
                // Too soon to say nothing is there: her new seat's picture is still filling, or a contact
                // she holds is not yet classified and may still turn out hostile.
                if (engagement.phase == EngagementPhase.COMPLETE && unclassified > 0) {
                    engagement.phase = EngagementPhase.SEARCHING;
                    engagement.decide(now, "classifying " + unclassified + " new contact(s)");
                }
                return;
            }
            if (engagement.phase != EngagementPhase.COMPLETE) {
                engagement.phase = EngagementPhase.COMPLETE;
                engagement.decide(now, "ENGAGEMENT COMPLETE: her sensors hold no contact her " + engagement.rules
                        + " rules allow" + (outOfTheFight > 0 ? " that is still in the fight (" + outOfTheFight
                                + " out of it)" : "") + "; holding station and watching");
                submit(engagement, engagement.tactical, engagement.tacticalStation,
                        StationCommandKinds.TARGETING_RELEASE, CommandTarget.NONE,
                        new CommandPayload.TargetReleasePayload(), Purpose.RELEASE, now);
                orderAutopilot(engagement, AutopilotOrder.HOLD, now);
            }
            return;
        }
        if (pursuit) {
            engagement.pursuitHeld = true;
            engagement.pursuedSeenAt = now.tick();
        }
        Target chosen = new Target(best.target(), best.token(), bestScore, now.tick());
        engagement.target = chosen;
        engagement.targetRange = OptionalDouble.of(best.estimate().position().distanceTo(here));
        engagement.phase = EngagementPhase.ENGAGING;
        engagement.lastDesignated = Long.MIN_VALUE / 2;
        engagement.lastNavSelected = Long.MIN_VALUE / 2;
        engagement.navFor = null;
        engagement.decide(now, String.format(Locale.ROOT, "%s #%d, %.0f m, %s: score %s, best of %d",
                pursuit ? "pursuing" : "target", best.token().value(), engagement.targetRange.getAsDouble(),
                relationOf(best).map(Enum::name).orElse("?"), bestScore.describe(), allowed));
    }

    /**
     * Sets the Tactical seat's track list (ADR-0106) to the contacts the rules allow, nearest first, when it has
     * changed or a press of it went unanswered.
     */
    private void track(Engagement engagement, List<ContactRecord> nearestFirst, TickStamp now) {
        List<Long> tokens = new ArrayList<>(CommandPayload.TargetTracksPayload.MAX_TRACKS);
        for (ContactRecord record : nearestFirst) {
            if (tokens.size() >= CommandPayload.TargetTracksPayload.MAX_TRACKS) {
                break;
            }
            tokens.add(record.token().value());
        }
        boolean held = ports.designations().tracks(observerOf(engagement.tactical)).stream()
                .map(ContactToken::value).toList().equals(tokens);
        if (held || (tokens.equals(engagement.tracksSent) && now.tick() - engagement.lastTracked < RETRY_TICKS)) {
            return;
        }
        engagement.tracksSent = List.copyOf(tokens);
        engagement.lastTracked = now.tick();
        submit(engagement, engagement.tactical, engagement.tacticalStation, StationCommandKinds.TARGETING_SET_TRACKS,
                CommandTarget.NONE, new CommandPayload.TargetTracksPayload(tokens), Purpose.TRACKS, now);
    }

    /** Designates, steers and fires on the target it holds. */
    private void fight(Engagement engagement, ShipFrame frame, TickStamp now) {
        Target target = engagement.target;
        ObserverId tacticalObserver = observerOf(engagement.tactical);
        Optional<AimSpec> aim = engagement.pursuitAim.isEmpty() ? Optional.of(AimSpec.centre())
                : tacticalKnowledge(engagement).flatMap(seat -> transfers.flatMap(transfer ->
                        transfer.resolve(engagement.pursuitAim.get(), seat, target.ship, now)));
        if (aim.isEmpty()) {
            // Steering can continue while the new seat analyses the target. Never substitute a centre shot.
            steer(engagement, now);
            return;
        }
        boolean designated = ports.designations().of(tacticalObserver)
                .filter(held -> held.contact().equals(target.token) && held.aim().equals(aim.get()))
                .isPresent();
        if (!designated) {
            if (now.tick() - engagement.lastDesignated >= RETRY_TICKS) {
                engagement.lastDesignated = now.tick();
                submit(engagement, engagement.tactical, engagement.tacticalStation,
                        StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                        new CommandPayload.TargetSelectionPayload(target.token.value(), aim.get()),
                        Purpose.DESIGNATE, now);
            }
        }
        steer(engagement, now);
        if (!designated) {
            return;
        }
        EngagementDoctrine doctrine = engagement.doctrine;
        // Issue #716: a flak cannon is in no bank, so no family press below names it; it is pressed by its own slot.
        List<ComponentKey> flak = ports.banks().flakMountsOf(engagement.ship.ship());
        List<ComponentKey> nullstars = ports.orders().nullstarEnabled(engagement.ship.ship())
                ? ports.banks().nullstarMountsOf(engagement.ship.ship()) : List.of();
        if (doctrine != null && (!engagement.energyFamilies.isEmpty() || !flak.isEmpty() || !nullstars.isEmpty())
                && now.tick() - engagement.lastFired >= FIRE_EVERY_TICKS) {
            engagement.lastFired = now.tick();
            engagement.firePresses++;
            // One press per energy family she carries, at the designation and every other hostile her seat
            // holds (ADR-0093): the planner fires the mounts that bear on the target at it, the mounts that
            // bear on another hostile at that one, and answers for the rest.
            // ADR-0106: TRACKED spreads every press over the designation and every contact the seat tracks; a
            // pursuit fires at its one target only.
            AimMode spread = engagement.pursued != null ? AimMode.DESIGNATION : AimMode.TRACKED;
            for (BankFamily family : engagement.energyFamilies) {
                engagement.pressed.put(family, submit(engagement, engagement.tactical, engagement.tacticalStation,
                        StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, onShip(engagement),
                        new CommandPayload.BankFirePayload(new BankSelector.Family(family), spread),
                        Purpose.FIRE, now));
            }
            for (ComponentKey mount : nullstars) {
                ports.registry().get(mount, engagement.ship.ship()).value().ifPresent(record ->
                        submit(engagement, engagement.tactical, engagement.tacticalStation,
                                StationCommandKinds.WEAPON_REQUEST_FIRE, new CommandTarget.OnComponent(mount),
                                new CommandPayload.WeaponFireRequestPayload(record.placement().forward()),
                                Purpose.FIRE, now));
            }
            // The planner fires each cannon at the designation or a tracked contact its arc holds, and answers for
            // it when none does, exactly as for a beam.
            for (ComponentKey cannon : flak) {
                int slot = ArmamentSlots.slotOf(ports.registry(), engagement.ship.ship(), FireMount.WEAPON, cannon);
                if (slot > 0) {
                    engagement.flakPressed = submit(engagement, engagement.tactical, engagement.tacticalStation,
                            StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, onShip(engagement),
                            new CommandPayload.BankFirePayload(new BankSelector.Mount(FireMount.WEAPON, slot), spread),
                            Purpose.FIRE, now);
                }
            }
        }
        // A pursuit waits for its one target to lie past a torpedo's arming run; a TRACKED salvo does not, because
        // the bank fire offers a tube only the targets past it (ADR-0106).
        boolean armingRun = engagement.pursued == null || (engagement.targetRange.isPresent()
                && engagement.targetRange.getAsDouble() >= EngagementDoctrine.torpedoMinimumMetres());
        if (doctrine != null && doctrine.launchers() > 0 && now.tick() - engagement.lastSalvo >= SALVO_EVERY_TICKS
                && armingRun) {
            // ADR-0106: a salvo goes whenever any ship she has locked is locked well; each tube launches at the
            // locked target on its own side. A pursuit's salvo waits on its one target's lock.
            boolean pursuit = engagement.pursued != null;
            WorldPoint here = WaypointGeometry.shipPosition(frame);
            boolean good = false;
            for (LockRecord lock : ports.locks().allOf(tacticalObserver)) {
                if ((!pursuit || lock.target().equals(target.ship)) && goodLockPastArmingRun(lock, here)) {
                    good = true;
                    break;
                }
            }
            if (good) {
                engagement.lastSalvo = now.tick();
                engagement.salvoPresses++;
                engagement.pressed.put(BankFamily.LAUNCHER, submit(engagement, engagement.tactical,
                        engagement.tacticalStation, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, onShip(engagement),
                        new CommandPayload.BankFirePayload(new BankSelector.Family(BankFamily.LAUNCHER),
                                pursuit ? AimMode.DESIGNATION : AimMode.TRACKED), Purpose.SALVO, now));
            }
        }
    }

    /**
     * Whether a lock guides well enough for a torpedo, on a ship its solution puts past a torpedo's arming run
     * (ADR-0106): a salvo is pressed only when some tube could launch a round that arms.
     */
    static boolean goodLockPastArmingRun(LockRecord lock, WorldPoint here) {
        return lock.guiding() && lock.deliveredQualityPermille() >= GOOD_LOCK_PERMILLE
                && lock.solution().filter(solution -> solution.aimPoint().distanceTo(here)
                        >= EngagementDoctrine.torpedoMinimumMetres()).isPresent();
    }

    /**
     * The Helm: select the target as its navigation target, then ORBIT it at the doctrine's range, holding it
     * on the doctrine's side (ADR-0093): she circles it fast while every weapon that bears keeps bearing, rather
     * than sitting at one point off it as a still target.
     */
    private void steer(Engagement engagement, TickStamp now) {
        EngagementDoctrine doctrine = engagement.doctrine;
        if (doctrine == null) {
            return;
        }
        if (engagement.follow != null && engagement.follow.ordered() && engagement.follow.holds()) {
            // ADR-0187 D18: her drive is ordered after the target: she holds still to go to warp, and in warp the
            // warp flies her.
            return;
        }
        ObserverId helmObserver = observerOf(engagement.helm);
        Optional<ContactRecord> helmRecord = ports.knowledge().knowledgeOf(helmObserver)
                .flatMap(held -> held.of(engagement.target.ship)
                        .filter(record -> NavigableContacts.navigable(record, held.context().grants())));
        if (helmRecord.isEmpty()) {
            // The Helm seat cannot yet navigate by it; its sensors are the ship's, and will.
            return;
        }
        ContactToken helmToken = helmRecord.orElseThrow().token();
        boolean selected = ports.navigation().selected(helmObserver).filter(helmToken::equals).isPresent();
        if (!selected) {
            if (now.tick() - engagement.lastNavSelected >= RETRY_TICKS) {
                engagement.lastNavSelected = now.tick();
                submit(engagement, engagement.helm, engagement.helmStation, StationCommandKinds.NAV_SET_TARGET,
                        CommandTarget.NONE, new CommandPayload.NavTargetPayload(OptionalLong.of(helmToken.value())),
                        Purpose.NAV_TARGET, now);
            }
            return;
        }
        AutopilotOrder wanted = AutopilotOrder.orbit(doctrine.standoffMetres(), doctrine.aspectDegrees());
        boolean flying = ports.helm().autopilotOf(engagement.ship.ship()).mode() == AutopilotMode.ORBIT;
        if (!helmToken.equals(engagement.navFor) || !wanted.equals(engagement.orderedAutopilot) || !flying) {
            if (now.tick() - engagement.lastAutopilot >= RETRY_TICKS) {
                engagement.navFor = helmToken;
                orderAutopilot(engagement, wanted, now);
            }
        }
    }

    private void orderAutopilot(Engagement engagement, AutopilotOrder order, TickStamp now) {
        engagement.lastAutopilot = now.tick();
        engagement.orderedAutopilot = order;
        submit(engagement, engagement.helm, engagement.helmStation, StationCommandKinds.NAV_SET_AUTOPILOT,
                CommandTarget.NONE, new CommandPayload.AutopilotPayload(order), Purpose.AUTOPILOT, now);
    }

    /** Her weapon mix, from the bank index's counts; her energy mounts' reach read again only when they change. */
    private void refreshDoctrine(Engagement engagement, TickStamp now) {
        if (engagement.doctrine != null && now.tick() - engagement.doctrineAt < DOCTRINE_REFRESH_TICKS) {
            return;
        }
        engagement.doctrineAt = now.tick();
        ShipKey ship = engagement.ship.ship();
        Map<WeaponBank, Integer> counts = ports.banks().counts(ship);
        if (engagement.doctrine != null && counts.equals(engagement.bankCounts)) {
            return;
        }
        engagement.bankCounts = counts;
        EnumSet<BankFamily> families = EnumSet.noneOf(BankFamily.class);
        counts.forEach((bank, count) -> {
            if (count > 0 && bank.family() != BankFamily.LAUNCHER) {
                families.add(bank.family());
            }
        });
        engagement.energyFamilies = families;
        int shortest = Integer.MAX_VALUE;
        for (ComponentKey mount : ports.banks().energyMountsOf(ship)) {
            var record = ports.registry().get(mount, ship);
            if (!record.isAvailable()) {
                continue;
            }
            ComponentRecord component = record.orElseThrow();
            Optional<WeaponKind> kind = WeaponTypes.kindOf(component.typeId());
            if (kind.isPresent()) {
                shortest = Math.min(shortest,
                        WeaponTuning.forKind(kind.orElseThrow(), component.grade()).maxRangeCells());
            }
        }
        EngagementDoctrine doctrine = EngagementDoctrine.of(counts,
                shortest == Integer.MAX_VALUE ? OptionalInt.empty() : OptionalInt.of(shortest));
        if (!doctrine.equals(engagement.doctrine)) {
            engagement.doctrine = doctrine;
            engagement.decide(now, "doctrine: " + doctrine.describe());
        }
    }

    // -----------------------------------------------------------------

    /** @return the command's sequence */
    private long submit(Engagement engagement, SessionKey seat, StationId station, StationCommandKind kind,
            CommandTarget target, CommandPayload payload, Purpose purpose, TickStamp now) {
        long sequence = engagement.nextSequence++;
        CommandAcknowledgement ack = ports.gateway().submit(new CommandEnvelope(
                seat, sequence, kind, engagement.ship, station, target, payload), now);
        if (ack.status() == CommandStatus.ACCEPTED) {
            engagement.pending.put(new Pending(seat, sequence), purpose);
            while (engagement.pending.size() > 64) {
                Iterator<Pending> oldest = engagement.pending.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
        } else {
            engagement.refused(purpose, ack, now);
        }
        return sequence;
    }

    private static CommandTarget onShip(Engagement engagement) {
        return new CommandTarget.OnShip(engagement.ship.ship());
    }

    private boolean current(ShipHandle ship) {
        var resolved = ports.directory().resolve(ship.ship());
        var state = ports.directory().stateOf(ship.ship());
        return resolved.isAvailable() && resolved.orElseThrow().equals(ship)
                && state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE;
    }

    private Optional<ShipFrame> frameOf(ShipHandle ship) {
        var frame = ports.state().frameOf(ship);
        return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
    }

    private Optional<StationDescriptor> firstStation(ShipKey ship, StationRole role) {
        return ports.stations().stationsOf(ship, role).stream()
                .min(Comparator.comparingLong(station -> station.id().value()));
    }

    private Optional<ObserverKnowledge> tacticalKnowledge(Engagement engagement) {
        return ports.knowledge().knowledgeOf(observerOf(engagement.tactical))
                .filter(held -> held.context().ship().equals(engagement.ship.ship()));
    }

    private static ObserverId observerOf(SessionKey session) {
        return new ObserverId(session.session());
    }

    private static Optional<IffRelation> relationOf(ContactRecord record) {
        return field(record, KnowledgeField.IFF_RELATION)
                .filter(value -> value instanceof DisclosedValue.Bucket)
                .flatMap(value -> IffRelation.of((DisclosedValue.Bucket) value));
    }

    /**
     * Whether the seat's own sensors show a contact out of the fight (Issue #312): the one bit of a ship's
     * combat status a classification scan discloses. Not disclosed is not evidence, so a contact this seat
     * has only detected is still a target.
     */
    private static boolean outOfTheFight(ContactRecord record) {
        return field(record, KnowledgeField.COMBAT_STATUS).filter(ShipCombatStatus::disclosesOut).isPresent();
    }

    private static Optional<DisclosedValue> field(ContactRecord record, KnowledgeField field) {
        for (BelievedField believed : record.believed()) {
            if (believed.field() == field) {
                return Optional.of(believed.value());
            }
        }
        return Optional.empty();
    }

    private static int count(ContactRecord record, KnowledgeField field) {
        int count = 0;
        for (BelievedField believed : record.believed()) {
            if (believed.field() == field) {
                count++;
            }
        }
        return count;
    }

    private static String describe(SalvoResult salvo) {
        if (salvo.refused().isPresent()) {
            return "seq " + salvo.sequence() + " refused " + salvo.refused().orElseThrow();
        }
        StringBuilder line = new StringBuilder("seq " + salvo.sequence());
        for (SalvoCount count : SalvoCount.values()) {
            int total = salvo.total(count);
            if (total > 0) {
                line.append(' ').append(count).append('=').append(total);
            }
        }
        return line.toString();
    }

    // -----------------------------------------------------------------

    private enum Purpose { POINT_DEFENSE, DESIGNATE, RELEASE, NAV_TARGET, AUTOPILOT, FIRE, SALVO, TRACKS, WARP }

    private record Pending(SessionKey seat, long sequence) {
    }

    private record Target(ShipKey ship, ContactToken token, TargetScore score, long chosenAt) {
    }

    private record Ended(EngagementRules rules, EngagementEnd end, long tick, int targetsEngaged,
            ArrayDeque<String> decisions, WarpFollowReport follow) {
    }

    /** One ship's running engagement. */
    private final class Engagement {
        /** Her handle: a new one after the warp's fenced move (ADR-0187 D18). */
        ShipHandle ship;
        final ActorKey actor;
        /** Each bank family's last press, by its command's sequence, for {@code inspect combat}. */
        final Map<BankFamily, Long> pressed = new EnumMap<>(BankFamily.class);
        /** The last flak cannon's press, by its command's sequence, for {@code inspect combat} (Issue #716). */
        long flakPressed = -1L;
        /** Her two seats: new incarnations of the same sessions after the warp's fenced move (ADR-0187 D18). */
        SessionKey tactical;
        SessionKey helm;
        final StationId tacticalStation;
        final StationId helmStation;
        final long startedAt;
        final ArrayDeque<String> decisions = new ArrayDeque<>();
        final Map<Pending, Purpose> pending = new LinkedHashMap<>();
        final Map<ShipKey, Long> passedOver = new LinkedHashMap<>();
        EngagementRules rules;
        EngagementPhase phase = EngagementPhase.STARTING;
        EngagementDoctrine doctrine;
        Map<WeaponBank, Integer> bankCounts = Map.of();
        /** The energy families she carries, fired one press each; never the launchers. */
        Set<BankFamily> energyFamilies = EnumSet.noneOf(BankFamily.class);
        long doctrineAt;
        Target target;
        OptionalDouble targetRange = OptionalDouble.empty();
        int targetsEngaged;
        int hostilesHeld;
        int firePresses;
        int salvoPresses;
        int quietRefusals;
        long nextSequence = 1;
        long lastEvaluated = Long.MIN_VALUE / 2;
        long lastDesignated = Long.MIN_VALUE / 2;
        long lastNavSelected = Long.MIN_VALUE / 2;
        long lastAutopilot = Long.MIN_VALUE / 2;
        long lastFired = Long.MIN_VALUE / 2;
        long lastSalvo = Long.MIN_VALUE / 2;
        AutopilotOrder orderedAutopilot;
        ContactToken navFor;
        /** A pursuit's one ship (ADR-0106); null for every other rule. */
        ShipKey pursued;
        Optional<PursuitAim> pursuitAim = Optional.empty();
        /** When her sensors last held the pursued ship. */
        boolean pursuitHeld;
        long pursuedSeenAt;
        /** The track list last pressed, and when (ADR-0106). */
        List<Long> tracksSent = List.of();
        long lastTracked = Long.MIN_VALUE / 2;
        boolean autopilotFlying;
        long observingSince;
        /** ADR-0187 D18: the follow of a target through warp, the ship it follows, and its last press. */
        WarpPursuit follow;
        ShipKey followed;
        WarpPursuit.Press followPress;
        long followPressedAt = Long.MIN_VALUE / 2;
        long followLooked = Long.MIN_VALUE / 2;
        /** What her warp scanner was at the last look, null before one. */
        WarpPursuit.Scanner scanner;
        /** The follow's words last told her crew, kept after it is over. */
        String followWords = "";
        /** The follow's last report worth showing, for her Tactical consoles. */
        WarpFollowReport report = WarpFollowReport.NONE;
        /** When the warp's move fenced her, -1 while she is not fenced. */
        long fencedSince = -1;

        Engagement(ShipHandle ship, EngagementRules rules, ActorKey actor, SessionKey tactical, SessionKey helm,
                StationId tacticalStation, StationId helmStation, TickStamp now) {
            this.ship = ship;
            this.rules = rules;
            this.actor = actor;
            this.tactical = tactical;
            this.helm = helm;
            this.tacticalStation = tacticalStation;
            this.helmStation = helmStation;
            this.startedAt = now.tick();
        }

        boolean owns(SessionKey session) {
            return tactical.equals(session) || helm.equals(session);
        }

        void answered(CommandAcknowledgement ack, TickStamp now) {
            Purpose purpose = pending.remove(new Pending(ack.session(), ack.sequence()));
            if (purpose == null || ack.status() == CommandStatus.APPLIED) {
                return;
            }
            refused(purpose, ack, now);
        }

        void refused(Purpose purpose, CommandAcknowledgement ack, TickStamp now) {
            String reason = ack.status() + ack.reason().map(code -> " " + code.name()).orElse("");
            if (purpose == Purpose.WARP) {
                // The drive's own reason is read from it at the next look (WarpFollowing.sight).
                if (follow != null && followPress != null) {
                    follow.refused(followPress, now.tick());
                }
                decide(now, "warp follow: " + (followPress == null ? "a warp key" : followPress.kind())
                        + " refused: " + reason);
                return;
            }
            if (purpose == Purpose.DESIGNATE && target != null) {
                // The pipeline would not let this seat designate it: pass it over for a while rather than
                // pressing the same refused key forever.
                passedOver.put(target.ship, now.tick() + PASS_OVER_TICKS);
                decide(now, "designating #" + target.token.value() + " was refused (" + reason + "): passed over for "
                        + PASS_OVER_TICKS / 20 + " s");
                dropTarget(this, now);
                lastEvaluated = Long.MIN_VALUE / 2;
                return;
            }
            if (purpose == Purpose.FIRE || purpose == Purpose.SALVO) {
                // A bank fire in which no mount could fire — all cycling, none bearing, the interlock —
                // is refused as a whole, and the fire-result ledger counts why per bank. It is what a
                // press between shots is answered, not news: counted, and the line kept for the rest.
                if (ack.reason().filter(code -> code == StationFaultCode.COMPONENT_UNAVAILABLE).isPresent()) {
                    quietRefusals++;
                    return;
                }
                decide(now, purpose.name().toLowerCase(Locale.ROOT) + " press refused: " + reason);
                return;
            }
            if (purpose == Purpose.POINT_DEFENSE
                    && ack.reason().filter(code -> code == StationFaultCode.TARGET_UNAVAILABLE).isPresent()) {
                decide(now, "no point-defense mount aboard to set to AUTO");
                return;
            }
            decide(now, purpose.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " press refused: " + reason);
        }

        void decide(TickStamp now, String line) {
            decisions.addLast("tick " + now.tick() + ": " + line);
            while (decisions.size() > MAX_DECISIONS) {
                decisions.removeFirst();
            }
        }

        String lastDecision() {
            return decisions.isEmpty() ? phase.name() : decisions.getLast();
        }
    }
}
