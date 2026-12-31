package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.adapter.fabric.bridge.TractorPresets;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * The scripted crews of one scenario run: who sits where, and the keys they press.
 *
 * <p>Every action here is one a person at the same console could take, through the same code:
 *
 * <ul>
 *   <li>Helm keys resolve through {@link HelmManeuvers#forButton}, which is what the Helm console
 *       block calls, and are submitted as {@code helm.set_intent}.
 *   <li>Next Target asks the server's bridge status for the seat's next designatable contact, as
 *       the Tactical console block does, and submits {@code targeting.select_target}.
 *   <li>Fire and Launch resolve through {@link TacticalFirePresets}, exactly as the console keys do,
 *       including Launch's refusal when the seat has designated nothing it can still see.
 *   <li>Tactical's tractor keys resolve through {@link TractorPresets} and submit
 *       {@code tractor.set_mode} and {@code tractor.set_strength} (ADR-0072).
 *   <li>Engineering's reactor keys submit {@code reactor.set_target} and {@code reactor.restart}.
 *   <li>Damage Control starts work through {@code RepairSystem.start}, the call the Fabric repair
 *       gateway makes when a player uses a repair tool, against a work order the damage commit
 *       minted.
 * </ul>
 *
 * <p>Every envelope passes stages 0 to 3 now and stages 5 to 10 and the shipped handler on the next
 * tick's drain; {@link #observe} records each drain answer, so a script can wait for "the Fire was
 * APPLIED" rather than assume it.
 *
 * <p>Seats are kept alive the way a console keeps its operator's seat: touched every tick, which
 * also renews the lease. When the run stands down, every lease is released, every session closed
 * and every crew member discharged from the repair roster.
 */
@CalledOn(ThreadRole.GAME)
public final class ScriptedCrew {

    /**
     * Where scenario session ids start. Physical consoles key their sessions on the actor's own id
     * (ADR-0019 D9) and the developer fire seat on {@code Long.MAX_VALUE}; this band sits just below
     * the latter, and each run opens its seats under its own incarnation.
     */
    static final long SESSION_BASE = Long.MAX_VALUE - 4_096L;

    /** Where scenario actor ids start; each run takes a block of {@link #ACTORS_PER_RUN}. */
    static final long ACTOR_BASE = 7_000_000_000_000_000_000L;

    /** The most seats one run may hold. */
    static final int ACTORS_PER_RUN = 64;

    /**
     * How many drain answers are remembered per seat, newest kept: a script only ever asks about
     * the press it just made, so older answers are evicted rather than refusing new ones.
     */
    static final int MAX_REMEMBERED_DRAINS = 128;

    private final ScenarioSystems systems;
    private final int run;
    private final List<CrewSeat> seats = new ArrayList<>();
    private final Map<SessionKey, Map<Long, CommandAcknowledgement>> drains = new LinkedHashMap<>();
    private final List<String> history = new ArrayList<>();

    /**
     * @param systems the production systems
     * @param run this run's number, which makes its session incarnations and actors unique
     */
    public ScriptedCrew(ScenarioSystems systems, int run) {
        this.systems = Objects.requireNonNull(systems, "systems");
        if (run < 1) {
            throw new IllegalArgumentException("run numbers start at 1");
        }
        this.run = run;
    }

    /**
     * Seats a crew member at a ship's console of one role.
     *
     * @param name who they are, for status and announcements
     * @param ship the ship
     * @param role the console's role; the ship's lowest-numbered station of that role is taken
     * @param takeLease whether to take the station's exclusive control lease
     * @return the seat
     * @throws ScenarioException with the protocol's own refusal
     */
    public CrewSeat seat(String name, ScenarioShip ship, StationRole role, boolean takeLease) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        if (seats.size() >= ACTORS_PER_RUN) {
            throw new ScenarioException("a run may seat at most " + ACTORS_PER_RUN + " crew");
        }
        ShipHandle handle = ship.handle(systems.directory())
                .orElseThrow(() -> new ScenarioException(ship + " is not active; nobody can board it"));
        StationDescriptor station = systems.stations().stationsOf(ship.key(), role).stream()
                .min(Comparator.comparingLong(candidate -> candidate.id().value()))
                .orElseThrow(() -> new ScenarioException(ship + " has no bound " + role.path() + " console"));
        int index = seats.size();
        ActorKey actor = new ActorKey(ACTOR_BASE + (long) run * ACTORS_PER_RUN + index);
        SessionKey session = new SessionKey(SESSION_BASE + index, run);
        StationResult<StationSession> opened = systems.gateway().openSession(
                session, actor, handle, station.id(), StationAccessMode.SERVER, systems.now());
        if (!opened.isAvailable()) {
            throw new ScenarioException(name + " could not sit at " + station.id() + ": "
                    + opened.fault().orElseThrow().code());
        }
        if (takeLease) {
            StationResult<ControlLease> lease = systems.gateway().acquire(session, systems.now());
            if (!lease.isAvailable()) {
                systems.gateway().closeSession(session, systems.now());
                throw new ScenarioException(name + " could not take " + station.id() + "'s control lease: "
                        + lease.fault().orElseThrow().code());
            }
        }
        systems.roster().enlist(actor, ship.key());
        CrewSeat seat = new CrewSeat(name, actor, ship.key(), role, station, session, takeLease);
        seats.add(seat);
        record(name + " took the " + role.path() + " console at " + station.id()
                + (takeLease ? " and its control lease" : ""));
        return seat;
    }

    /** @return every seat, in the order they were taken */
    public List<CrewSeat> seats() {
        return List.copyOf(seats);
    }

    /**
     * Renews every seat, as a console renews its operator's seat each tick. A touch renews the
     * seat's lease too.
     *
     * @param now the tick
     */
    public void maintain(dev.voidcraft.model.time.TickStamp now) {
        for (CrewSeat seat : seats) {
            if (systems.gateway().sessionInContext(seat.session())) {
                systems.gateway().touch(seat.session(), now);
            }
        }
    }

    /**
     * Whether a seat is still open.
     *
     * @param seat the seat
     * @return true while its session is live
     */
    public boolean seated(CrewSeat seat) {
        return systems.gateway().stationOfSession(seat.session()).isPresent();
    }

    /**
     * Records this tick's drain answers for the run's own seats.
     *
     * @param drained the drain stage's acknowledgements
     */
    public void observe(List<CommandAcknowledgement> drained) {
        for (CommandAcknowledgement ack : drained) {
            Map<Long, CommandAcknowledgement> bySequence = drains.get(ack.session());
            if (bySequence == null) {
                continue;
            }
            bySequence.put(ack.sequence(), ack);
        }
    }

    /**
     * The drain's answer to an action, once the bus has decided it.
     *
     * @param action the action
     * @return the answer, empty until the drain that decides it; a press refused when it was
     *     submitted answers with that refusal at once
     */
    public Optional<CommandAcknowledgement> drainOf(CrewAction action) {
        return action.submitted().flatMap(ack -> ack.status() == CommandStatus.ACCEPTED
                // Refused at stages 0-3: that answer is final and no drain will ever decide it.
                ? Optional.ofNullable(drains.getOrDefault(ack.session(), Map.of()).get(ack.sequence()))
                : Optional.of(ack));
    }

    /**
     * What became of a press, in one line, for a step that timed out waiting on it: refused at the
     * console, refused at submission (stages 0 to 3), accepted and not yet drained, or drained with the
     * status and reason stages 5 to 10 and the handler gave it — each with its sequence and tick. A
     * live failure then names whether the command ever reached its system, without
     * {@code -Dvoidcraft.bridgeDiagnostics=true}.
     *
     * @param action the press, or null when the step never made one
     * @return the account
     */
    public String drainReport(CrewAction action) {
        if (action == null) {
            return "no press was made";
        }
        if (action.refusedLocally().isPresent()) {
            return action.describe();
        }
        CommandAcknowledgement submitted = action.submitted().orElseThrow();
        String press = action.seat().name() + " " + action.what() + " (seq " + submitted.sequence() + ", submitted at"
                + " tick " + submitted.tick() + ")";
        if (submitted.status() != CommandStatus.ACCEPTED) {
            return press + ": " + submitted.status() + " at submission"
                    + submitted.reason().map(code -> " " + code.name()).orElse("");
        }
        Optional<CommandAcknowledgement> drained = drainOf(action);
        if (drained.isEmpty()) {
            return press + ": accepted, no drain answer yet";
        }
        CommandAcknowledgement answer = drained.orElseThrow();
        return press + ": drained " + answer.status() + answer.reason().map(code -> " " + code.name()).orElse("")
                + " at tick " + answer.tick();
    }

    // -----------------------------------------------------------------
    // Keys
    // -----------------------------------------------------------------

    /**
     * A Helm console key.
     *
     * @param pilot the Helm seat
     * @param key the key
     * @return what the press came to
     */
    public CrewAction helm(CrewSeat pilot, HelmManeuvers.Key key) {
        HelmIntent intent = HelmManeuvers.forButton(key.buttonId())
                .orElseThrow(() -> new IllegalArgumentException("not a Helm key: " + key));
        return submit(pilot, "pressed " + keyName(key), StationCommandKinds.HELM_SET_INTENT, CommandTarget.NONE,
                new CommandPayload.HelmIntentPayload(intent));
    }

    /**
     * One of the Helm's Issue #283 keys that needs nothing typed — a throttle step, FINE HOVER (ADR-0064
     * Amendment 1), or the autopilot's Off, Hold, Approach or Follow — sent as the console sends it.
     *
     * @param pilot the Helm seat
     * @param key the key
     * @return what the press came to
     */
    public CrewAction helm(CrewSeat pilot, HelmNavKeys.Key key) {
        if (key.buttonId() == HelmNavKeys.VERTICAL_MODE) {
            return submit(pilot, "pressed " + key.translationKey(), StationCommandKinds.HELM_SET_VERTICAL_MODE,
                    CommandTarget.NONE, CommandPayload.HelmVerticalPayload.toggle());
        }
        OptionalInt step = HelmNavKeys.throttleStep(key.buttonId());
        if (step.isPresent()) {
            return submit(pilot, "pressed " + key.translationKey(), StationCommandKinds.HELM_SET_THROTTLE,
                    CommandTarget.NONE, new CommandPayload.HelmThrottlePayload(step.getAsInt(), true));
        }
        AutopilotOrder order = HelmNavKeys.fixedOrder(key.buttonId())
                .orElseThrow(() -> new IllegalArgumentException("not a Helm key that needs nothing typed: " + key));
        return submit(pilot, "pressed " + key.translationKey(), StationCommandKinds.NAV_SET_AUTOPILOT,
                CommandTarget.NONE, new CommandPayload.AutopilotPayload(order));
    }

    /**
     * The Helm's throttle lever set to a value, as {@code /voidcraftdev helm <ship> throttle} sets it (Issue #283):
     * it scales every stick the Helm sends, the autopilot's included.
     *
     * @param pilot the Helm seat
     * @param percent the lever, 0 to 100
     * @return what the press came to
     */
    public CrewAction throttle(CrewSeat pilot, int percent) {
        return submit(pilot, "set the throttle to " + percent + " %", StationCommandKinds.HELM_SET_THROTTLE,
                CommandTarget.NONE, new CommandPayload.HelmThrottlePayload(percent * 10, false));
    }

    /**
     * How the Helm's hover flies Up and Down, set outright (ADR-0064 Amendment 1), as
     * {@code /voidcraftdev helm <ship> vertical} sets it.
     *
     * @param pilot the Helm seat
     * @param mode full power or the FINE 10 m/s hover
     * @return what the press came to
     */
    public CrewAction vertical(CrewSeat pilot, dev.voidcraft.model.helm.HoverVertical mode) {
        return submit(pilot, "set the vertical to " + mode, StationCommandKinds.HELM_SET_VERTICAL_MODE,
                CommandTarget.NONE, new CommandPayload.HelmVerticalPayload(java.util.Optional.of(mode)));
    }

    /**
     * The Helm's Go To key with a waypoint typed on its keypad, or given to {@code /helm goto}.
     *
     * @param pilot the Helm seat
     * @param waypoint the world waypoint
     * @return what the press came to
     */
    public CrewAction goTo(CrewSeat pilot, WorldPoint waypoint) {
        return submit(pilot, "pressed Go To " + waypoint, StationCommandKinds.NAV_SET_AUTOPILOT, CommandTarget.NONE,
                new CommandPayload.AutopilotPayload(AutopilotOrder.goTo(waypoint)));
    }

    /**
     * Any autopilot order from the Helm seat, as its NAV keys or {@code /helm autopilot} give one.
     *
     * @param pilot the Helm seat
     * @param order the order
     * @return what the press came to
     */
    public CrewAction autopilot(CrewSeat pilot, AutopilotOrder order) {
        return submit(pilot, "ordered the autopilot to " + order.mode(), StationCommandKinds.NAV_SET_AUTOPILOT,
                CommandTarget.NONE, new CommandPayload.AutopilotPayload(order));
    }

    /**
     * The Helm's Next Contact key: the server picks the seat's next navigable contact.
     *
     * @param pilot the Helm seat
     * @return what the press came to; refused locally when the seat can navigate by nothing
     */
    public CrewAction nextNavTarget(CrewSeat pilot) {
        Optional<Long> token = systems.bridge().nextNavTargetToken(pilot.session(), pilot.ship(), pilot.role());
        if (token.isEmpty()) {
            return refused(pilot, "pressed Next Contact", "NO_CONTACT");
        }
        return submit(pilot, "pressed Next Contact", StationCommandKinds.NAV_SET_TARGET, CommandTarget.NONE,
                new CommandPayload.NavTargetPayload(OptionalLong.of(token.orElseThrow())));
    }

    /**
     * Tactical's Next Target key: the server picks the seat's next designatable contact.
     *
     * @param gunner the Tactical seat
     * @return what the press came to; refused locally when the seat can designate nothing
     */
    public CrewAction nextTarget(CrewSeat gunner) {
        Optional<Long> token = systems.bridge().nextDesignationToken(gunner.session(), gunner.ship(), gunner.role());
        if (token.isEmpty()) {
            return refused(gunner, "pressed Next Target", "NO_CONTACT");
        }
        return submit(gunner, "pressed Next Target", StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                new CommandPayload.TargetSelectionPayload(token.orElseThrow(), OptionalInt.empty()));
    }

    /**
     * The ship the seat's designation names, while it can still see it: what Launch would steer at.
     *
     * @param gunner the Tactical seat
     * @return the designated ship, empty when the seat holds no designation it can still see
     */
    public Optional<dev.voidcraft.model.ship.ShipKey> designated(CrewSeat gunner) {
        return systems.bridge().designatedTarget(gunner.session(), gunner.ship(), gunner.role());
    }

    /**
     * Tactical's Fire key, resolved exactly as the console resolves it.
     *
     * @param gunner the Tactical seat
     * @return what the press came to
     */
    public CrewAction fire(CrewSeat gunner) {
        return press(gunner, "pressed Fire", TacticalFirePresets.weaponFire(systems.bridge(), gunner.ship()));
    }

    /**
     * The fire key of the slot one mount is in, by the console's own numbering: on a hull with more than one weapon,
     * the mount the script means rather than whichever is W1.
     *
     * @param gunner the Tactical seat
     * @param mount the mount to fire
     * @return what the press came to
     */
    public CrewAction fire(CrewSeat gunner, ComponentKey mount) {
        int slot = dev.voidcraft.domain.firecontrol.ArmamentSlots.slotOf(systems.registry(), gunner.ship(),
                dev.voidcraft.model.firecontrol.FireMount.WEAPON, mount);
        return press(gunner, "pressed Fire", TacticalFirePresets.weaponFire(systems.bridge(), gunner.ship(),
                Math.max(1, slot)));
    }

    /**
     * One of Tactical's bank keys (ADR-0071), resolved through
     * {@link dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons} exactly as the console's Banks page and
     * its FIRE ALL key resolve them: FIRE ALL BEARING, a torpedo salvo, one bank, or one mount.
     *
     * @param gunner the Tactical seat
     * @param buttonId the Banks page's button id, for example {@code TacticalBankButtons.FIRE_ALL_BEARING}
     * @return what the press came to; refused locally when the id names no bank key
     */
    public CrewAction bankKey(CrewSeat gunner, int buttonId) {
        return dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons.pressFor(buttonId, gunner.ship())
                .map(press -> press(gunner, "pressed bank key " + buttonId, press))
                .orElseGet(() -> refused(gunner, "pressed bank key " + buttonId, "NOT_A_BANK_KEY"));
    }

    /**
     * Tactical's Launch key: the primary launcher, at the seat's own designation.
     *
     * @param gunner the Tactical seat
     * @return what the press came to; refused locally with {@code NO_DESIGNATION} when the seat
     *     can no longer see anything it designated
     */
    public CrewAction launch(CrewSeat gunner) {
        return press(gunner, "pressed Launch", TacticalFirePresets.launch(
                systems.bridge(), gunner.session(), gunner.ship(), gunner.role()));
    }

    /**
     * One of Tactical's tractor keys (ADR-0072), resolved through {@link TractorPresets} exactly as
     * the console's tractor view resolves it: Hold, Pull and Push at the seat's designation when it has
     * one it can still see, down the emitter's axis otherwise; Release lets go.
     *
     * @param gunner the Tactical seat
     * @param slot the emitter slot, 1-based
     * @param mode the key
     * @return what the press came to; refused locally with {@code NO_TRACTOR_EMITTER} when the ship
     *     has no emitter in that slot
     */
    public CrewAction tractor(CrewSeat gunner, int slot, dev.voidcraft.model.tractor.TractorMode mode) {
        return press(gunner, "pressed Tractor " + mode.name().toLowerCase(java.util.Locale.ROOT) + " T" + slot,
                TractorPresets.mode(systems.bridge(), gunner.session(), gunner.ship(), gunner.role(), slot, mode));
    }

    /**
     * The Operations console's master tractor key (ADR-0119 Amendment 1): one order for every emitter aboard, at the
     * seat's designation when it has one and down each emitter's axis when not; the server picks those in position
     * and changes the mode of every beam already held.
     *
     * @param gunner the seat
     * @param mode the key
     * @return what the press came to; refused locally with {@code NO_TRACTOR_EMITTER} on a ship with none
     */
    public CrewAction tractorAll(CrewSeat gunner, dev.voidcraft.model.tractor.TractorMode mode) {
        return press(gunner, "pressed Tractor " + mode.name().toLowerCase(java.util.Locale.ROOT) + " ALL EMITTERS",
                TractorPresets.modeAll(systems.bridge(), gunner.session(), gunner.ship(), gunner.role(), mode));
    }

    /**
     * Tactical's tractor strength for one emitter slot.
     *
     * @param gunner the Tactical seat
     * @param slot the emitter slot, 1-based
     * @param permille the strength; clamped into the emitter's range
     * @return what the press came to
     */
    public CrewAction tractorStrength(CrewSeat gunner, int slot, int permille) {
        return press(gunner, "set Tractor T" + slot + " strength " + permille,
                TractorPresets.strength(systems.bridge(), gunner.ship(), slot, permille));
    }

    /**
     * Tactical's tow length for one emitter slot (ADR-0081 D2): the tether a TOW beam holds its target at.
     * The server clamps it to the emitter class's standoff and range.
     *
     * @param gunner the Tactical seat
     * @param slot the emitter slot, 1-based
     * @param metres the length
     * @return what the press came to
     */
    public CrewAction tractorLength(CrewSeat gunner, int slot, double metres) {
        return press(gunner, String.format(java.util.Locale.ROOT, "set Tractor T%d tow length %.1f m", slot, metres),
                TractorPresets.towLength(systems.bridge(), gunner.ship(), slot, metres));
    }

    /**
     * One of Tactical's tractor switches on one emitter slot (tractor v2): Arm, Stay armed, Auto re-latch, Power.
     *
     * @param gunner the Tactical seat
     * @param slot the emitter slot, 1-based
     * @param which the switch
     * @param on whether it is on
     * @return what the press came to
     */
    public CrewAction tractorSwitch(CrewSeat gunner, int slot, dev.voidcraft.model.tractor.TractorEmitterSwitch which,
            boolean on) {
        return press(gunner, "switched Tractor T" + slot + " " + which.name().toLowerCase(java.util.Locale.ROOT)
                        + (on ? " on" : " off"),
                TractorPresets.setSwitch(systems.bridge(), gunner.ship(), slot, which, on));
    }

    /**
     * Tactical's tractor level for the whole ship (tractor v2): Manual, Auto group or Auto catch.
     *
     * @param gunner the Tactical seat
     * @param level the level
     * @return what the press came to
     */
    public CrewAction tractorAutoLevel(CrewSeat gunner, dev.voidcraft.model.tractor.TractorAutoLevel level) {
        return press(gunner, "set the tractors to " + level.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '),
                TractorPresets.autoLevel(gunner.ship(), level));
    }

    /**
     * Engineering's reactor output target.
     *
     * @param engineer the Engineering seat
     * @param reactor the reactor
     * @param watts the target
     * @return what the press came to
     */
    public CrewAction reactorTarget(CrewSeat engineer, ComponentKey reactor, int watts) {
        return submit(engineer, "set reactor component#" + reactor.value() + " to " + watts + " W",
                StationCommandKinds.REACTOR_SET_TARGET, new CommandTarget.OnComponent(reactor),
                new CommandPayload.ReactorSetTargetPayload(watts));
    }

    /**
     * Engineering's breaker key: open or close one breaker — the throw {@code /voidcraftdev power breaker}
     * makes, here through the station command a seated engineer sends.
     *
     * @param engineer the Engineering seat, holding its lease
     * @param breaker the breaker
     * @param closed whether to close it
     * @return what the press came to
     */
    public CrewAction breaker(CrewSeat engineer, ComponentKey breaker, boolean closed) {
        return submit(engineer, (closed ? "closed" : "opened") + " breaker component#" + breaker.value(),
                StationCommandKinds.POWER_REQUEST_BREAKER, new CommandTarget.OnComponent(breaker),
                new CommandPayload.BreakerPayload(closed));
    }

    /**
     * Engineering's reactor restart.
     *
     * @param engineer the Engineering seat
     * @param reactor the reactor
     * @return what the press came to
     */
    public CrewAction reactorRestart(CrewSeat engineer, ComponentKey reactor) {
        return submit(engineer, "restarted reactor component#" + reactor.value(),
                StationCommandKinds.REACTOR_RESTART, new CommandTarget.OnComponent(reactor),
                new CommandPayload.ReactorRestartPayload());
    }

    /**
     * Damage Control's door key: open or close one door, or hand it to its automatic policy — the
     * press {@code /voidcraftdev door} makes, through the same station command.
     *
     * @param controller the Damage Control seat, holding its lease
     * @param door the door
     * @param command what to ask of it
     * @return what the press came to
     */
    public CrewAction door(
            CrewSeat controller, ComponentKey door, dev.voidcraft.model.atmosphere.DoorControlCommand command) {
        String what = command.name().toLowerCase(java.util.Locale.ROOT) + " door component#" + door.value();
        return submit(controller, what, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                new CommandTarget.OnComponent(door), new CommandPayload.DoorControlPayload(command));
    }

    /**
     * Damage Control starts work on one of the server's repair work orders.
     *
     * @param controller the Damage Control crew member
     * @param task the work order
     * @return the repair system's own verdict
     */
    public RepairResult startRepair(CrewSeat controller, RepairTask task) {
        RepairActionKey key = new RepairActionKey(controller.actor(), controller.takeRepairAction());
        RepairResult result = systems.repairs().start(new RepairRequest(key, task.id(), task.target()), systems.now());
        record(controller.name() + " started repair " + task.kind() + " (" + task.id() + "): " + result.status()
                + result.fault().map(code -> " " + code).orElse(""));
        return result;
    }

    // -----------------------------------------------------------------
    // Standing down
    // -----------------------------------------------------------------

    /**
     * Releases every lease, closes every seat and discharges every crew member.
     *
     * @param now the tick
     * @return how many seats were closed
     */
    public int standDown(dev.voidcraft.model.time.TickStamp now) {
        int closed = 0;
        for (CrewSeat seat : seats) {
            if (seat.leased()) {
                systems.gateway().release(seat.session(), now);
            }
            if (systems.gateway().closeSession(seat.session(), now)) {
                closed++;
            }
            systems.roster().discharge(seat.actor());
        }
        seats.clear();
        drains.clear();
        return closed;
    }

    /**
     * Stands one crew member down: releases their lease, closes their seat and discharges them, so
     * the console is free for a player to take.
     *
     * @param seat the seat
     * @param now the tick
     * @return whether the seat was open
     */
    public boolean release(CrewSeat seat, dev.voidcraft.model.time.TickStamp now) {
        Objects.requireNonNull(seat, "seat");
        if (!seats.remove(seat)) {
            return false;
        }
        if (seat.leased()) {
            systems.gateway().release(seat.session(), now);
        }
        boolean closed = systems.gateway().closeSession(seat.session(), now);
        systems.roster().discharge(seat.actor());
        drains.remove(seat.session());
        record(seat.name() + " stood down from " + seat.station().id());
        return closed;
    }

    /** @return the last actions, oldest first; bounded */
    public List<String> history() {
        return List.copyOf(history);
    }

    // -----------------------------------------------------------------

    private CrewAction press(CrewSeat seat, String what, TacticalFirePresets.Press press) {
        if (press instanceof TacticalFirePresets.Submit submit) {
            return submit(seat, what, submit.kind(), submit.target(), submit.payload());
        }
        return refused(seat, what, ((TacticalFirePresets.Refused) press).reason());
    }

    private CrewAction submit(
            CrewSeat seat, String what, StationCommandKind kind, CommandTarget target, CommandPayload payload) {
        ShipHandle handle = systems.directory().resolve(seat.ship()).isAvailable()
                ? systems.directory().resolve(seat.ship()).orElseThrow()
                : null;
        if (handle == null) {
            return refused(seat, what, "SHIP_UNAVAILABLE");
        }
        CommandAcknowledgement ack = systems.gateway().submit(new CommandEnvelope(
                seat.session(), seat.takeSequence(), kind, handle, seat.station().id(), target, payload),
                        systems.now());
        drains.computeIfAbsent(seat.session(), ignored -> new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, CommandAcknowledgement> eldest) {
                return size() > MAX_REMEMBERED_DRAINS;
            }
        });
        CrewAction action = new CrewAction(seat, what, Optional.of(ack), Optional.empty());
        record(action.describe());
        return action;
    }

    private CrewAction refused(CrewSeat seat, String what, String reason) {
        CrewAction action = new CrewAction(seat, what, Optional.empty(), Optional.of(reason));
        record(action.describe());
        return action;
    }

    private void record(String line) {
        history.add(line);
        if (history.size() > 64) {
            history.remove(0);
        }
    }

    private static String keyName(HelmManeuvers.Key key) {
        String id = key.translationKey();
        return id.substring(id.lastIndexOf('.') + 1).replace('_', ' ');
    }
}
