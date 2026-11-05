package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.transporter.ActorMove;
import dev.voidcraft.model.transporter.LandingClearance;
import dev.voidcraft.model.transporter.LockQualityMath;
import dev.voidcraft.model.transporter.RelocationPlan;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
import dev.voidcraft.model.transporter.TransportSequence;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransportTimingProfile;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath.DemandState;
import dev.voidcraft.model.transporter.TransporterTuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Every ship's transport operations (ADR-0152, Amendment 3): one operation an installation, run as a stage machine on
 * the server tick and nowhere else.
 *
 * <p><b>The tick.</b> A command (from a station handler in P3) chooses the pads, locks, energizes, aborts or stands
 * the installation by. {@link #declareDemand} (P3) asks the allocator for each core's watts by its operation's state.
 * {@link #step} (P6) reads what P5 served, fills the capacitor, advances the stage machine
 * ({@link TransportSequence#next}), and checks the passengers are still where they stood. {@link #resolve} (P7)
 * re-validates every passenger and the destination at the commit tick and builds the {@link RelocationPlan};
 * {@link #commit} (P8) moves each passenger at most once, setting its commit marker before it calls the adapter.
 *
 * <p><b>Journal.</b> An operation's {@code Intent} is appended when it is energized, and it may pass its commit only
 * once the journal says the intent is durable ({@code JOURNAL_NOT_DURABLE} otherwise). A move appends
 * {@code Committed}, and an ended operation appends {@code Settled}. Recovery never moves anyone
 * ({@link TransportRecovery}).
 *
 * <p><b>T3's scope.</b> Pad to pad on one ship, one passenger an operation. Ship-to-ship, groups and the shield path are
 * T4.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportOperations {

    /** The self-energize countdown the console offers by default: 5 s. */
    public static final int DEFAULT_SELF_DELAY_TICKS = 100;

    /** How far outside a pad's footprint a passenger's feet may be and still stand on it, in metres. */
    public static final double STANDING_MARGIN = 0.2;

    /** How high above a pad's top a passenger's feet may be and still stand on it, in metres. */
    public static final double STANDING_HEIGHT = 0.6;

    /** The pipeline's ports. */
    public record Ports(ShipStatePort state, ShipBlockPort blocks, TransportPassengerPort passengers,
            TransportActorPort actors, TransportJournalPort journal) {

        public Ports {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(passengers, "passengers");
            Objects.requireNonNull(actors, "actors");
            Objects.requireNonNull(journal, "journal");
        }
    }

    /**
     * One installation's operation, as a console and the inspector read it.
     *
     * @param core the installation's core
     * @param standby whether it stands by
     * @param stage its stage, empty while nothing is chosen
     * @param sourcePad the chosen source pad
     * @param destinationPad the chosen destination pad
     * @param sequenceTick ticks since ENERGIZE, or -1 outside a sequence
     * @param capacitor the energy stored for the next transport
     * @param requiredEnergy the energy the chosen transport needs
     * @param lockQuality the lock's quality, 0 when there is no target
     * @param passengers the passengers of the operation in flight
     * @param cooldownTicks ticks until the installation may energize again
     * @param selfCountdownTicks ticks until a self-energize fires, or -1
     * @param operation the operation in flight
     * @param lastFault the last thing refused or that cancelled an operation
     * @param transports how many passengers this installation has moved since boot
     */
    public record OperationView(ComponentKey core, boolean standby, Optional<TransportStage> stage,
            Optional<ComponentKey> sourcePad, Optional<ComponentKey> destinationPad, int sequenceTick, long capacitor,
            long requiredEnergy, double lockQuality, List<UUID> passengers, long cooldownTicks,
            long selfCountdownTicks, Optional<TransportOperationId> operation, Optional<TransportFaultCode> lastFault,
            long transports) {

        public OperationView {
            Objects.requireNonNull(core, "core");
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(sourcePad, "sourcePad");
            Objects.requireNonNull(destinationPad, "destinationPad");
            passengers = List.copyOf(passengers);
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(lastFault, "lastFault");
        }

        /** @return the lock's band, from its quality */
        public LockQualityMath.Band band() {
            return LockQualityMath.band(lockQuality);
        }
    }

    private final TransporterSystem system;
    private final Ports ports;
    private final TransportTimingProfile profile;
    private final Map<ShipKey, Map<ComponentKey, Control>> ships = new HashMap<>();
    private final Set<Marker> commitMarkers = new HashSet<>();
    private Consumer<TransportFaultPoint> faultHook = point -> { };

    /**
     * @param system the installations, their power and heat
     * @param ports the ship, passenger, actor and journal ports
     */
    public TransportOperations(TransporterSystem system, Ports ports) {
        this(system, ports, TransportTimingProfile.STANDARD);
    }

    /**
     * @param system the installations, their power and heat
     * @param ports the ship, passenger, actor and journal ports
     * @param profile the sequence's tick table
     */
    public TransportOperations(TransporterSystem system, Ports ports, TransportTimingProfile profile) {
        this.system = Objects.requireNonNull(system, "system");
        this.ports = Objects.requireNonNull(ports, "ports");
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    /**
     * Installs the crash-injection hook (plan section 19.6). Only a test or the developer-only pause property installs
     * one.
     *
     * @param hook called at each {@link TransportFaultPoint}; it may throw to simulate a stop there
     */
    public void useFaultHook(Consumer<TransportFaultPoint> hook) {
        this.faultHook = Objects.requireNonNull(hook, "hook");
    }

    // ------------------------------------------------------------------------------------------------ commands

    /**
     * Chooses an installation's source and destination pads; the operation goes to TARGETING.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad passengers leave from
     * @param destinationPad the pad they arrive on
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectTarget(ShipHandle ship, ComponentKey core, ComponentKey sourcePad,
            ComponentKey destinationPad) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (control.inSequence()) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        if (sourcePad.equals(destinationPad) || pad(installation, sourcePad).isEmpty()
                || pad(installation, destinationPad).isEmpty()) {
            return refuse(control, TransportFaultCode.STALE_OPERATION);
        }
        control.sourcePad = sourcePad;
        control.destinationPad = destinationPad;
        control.stage = TransportStage.TARGETING;
        control.capacitor = 0;
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Starts locking the chosen target.
     *
     * @param ship the ship
     * @param core the installation's core
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> lock(ShipHandle ship, ComponentKey core) {
        Control control = control(ship.ship(), core);
        if (control.stage == null || control.sourcePad == null) {
            return refuse(control, TransportFaultCode.NO_TARGET);
        }
        if (control.inSequence()) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (control.standby) {
            return refuse(control, TransportFaultCode.STANDBY);
        }
        if (control.stage == TransportStage.TARGETING) {
            control.stage = TransportStage.LOCKING;
        }
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Energizes when the lock is stable and the capacitor full: now, or after a countdown in which the operator steps
     * onto the source pad (plan section 17.1).
     *
     * @param ship the ship
     * @param core the installation's core
     * @param selfDelayTicks 0 to energize as soon as offered, otherwise the countdown
     * @param operator the actor who pressed it, for a self-energize
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> energize(ShipHandle ship, ComponentKey core, int selfDelayTicks,
            Optional<ActorKey> operator, long tick) {
        Objects.requireNonNull(operator, "operator");
        if (selfDelayTicks < 0) {
            throw new IllegalArgumentException("a countdown is not negative, got " + selfDelayTicks);
        }
        Control control = control(ship.ship(), core);
        Optional<TransportFaultCode> ready = readiness(ship.ship(), control, tick);
        if (ready.isPresent()) {
            return refuse(control, ready.orElseThrow());
        }
        if (control.stage != TransportStage.LOCKED && control.stage != TransportStage.LOCKING) {
            return refuse(control, TransportFaultCode.LOCK_TOO_WEAK);
        }
        if (selfDelayTicks > 0) {
            if (operator.isEmpty()) {
                return refuse(control, TransportFaultCode.NOT_AUTHORIZED);
            }
            control.selfDeadline = tick + selfDelayTicks;
            control.selfOperator = operator.orElseThrow();
            control.energizeRequested = false;
        } else {
            control.energizeRequested = true;
            control.selfDeadline = -1;
        }
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Aborts the installation's operation if it has not committed; a cancelled sequence still costs its heat and
     * cooldown.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> abort(ShipHandle ship, ComponentKey core, long tick) {
        Control control = control(ship.ship(), core);
        if (control.stage == null) {
            return Optional.empty();
        }
        if (!control.stage.isBeforeCommit()) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        cancel(ship.ship(), core, control, null, tick);
        control.stage = control.sourcePad == null ? null : TransportStage.TARGETING;
        return Optional.empty();
    }

    /**
     * Stands an installation by (it draws nothing and refuses to lock) or brings it back.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param standby whether it should stand by
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> setStandby(ShipHandle ship, ComponentKey core, boolean standby, long tick) {
        if (system.installationOf(ship.ship(), core).isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (standby && control.inSequence()) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        control.standby = standby;
        if (standby && control.stage != null) {
            cancel(ship.ship(), core, control, null, tick);
            control.stage = control.sourcePad == null ? null : TransportStage.TARGETING;
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------------ the tick

    /**
     * P3: every core asks for the watts its operation's state needs.
     *
     * @param ship the incarnation
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship) {
        Map<ComponentKey, Control> controls = ships.getOrDefault(ship.ship(), Map.of());
        system.declareDemand(ship, core -> demandState(controls.get(core)));
    }

    /**
     * P6: reads what was served, then advances every operation of the ship by one tick.
     *
     * @param ship the incarnation
     * @param tick the server tick now
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void step(ShipHandle ship, long tick) {
        system.step(ship.ship());
        Map<ComponentKey, Control> controls = ships.get(ship.ship());
        if (controls == null) {
            return;
        }
        List<ComponentKey> cores = new ArrayList<>(controls.keySet());
        for (ComponentKey core : cores) {
            Control control = controls.get(core);
            Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
            if (view.isEmpty()) {
                // The core is gone: an operation before its commit is cancelled; after it, it has nothing left to do.
                if (control.stage != null && control.stage.isBeforeCommit()) {
                    cancel(ship.ship(), core, control, TransportFaultCode.CORE_DAMAGED, tick);
                }
                controls.remove(core);
                continue;
            }
            stepOne(ship, view.orElseThrow(), control, tick);
        }
        if (controls.isEmpty()) {
            ships.remove(ship.ship());
        }
    }

    /**
     * P7: for every operation at its commit tick, re-validates each passenger and the destination and holds the plan
     * {@link #commit} carries out. Nothing is moved here.
     *
     * @param ship the incarnation
     * @param tick the server tick now
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve(ShipHandle ship, long tick) {
        Map<ComponentKey, Control> controls = ships.get(ship.ship());
        if (controls == null) {
            return;
        }
        for (Map.Entry<ComponentKey, Control> entry : controls.entrySet()) {
            Control control = entry.getValue();
            if (control.stage != TransportStage.COMMIT || control.plan != null) {
                continue;
            }
            Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), entry.getKey());
            if (view.isEmpty()) {
                continue;
            }
            control.plan = plan(ship, view.orElseThrow().installation(), control, tick);
        }
    }

    /**
     * P8: carries out every plan {@link #resolve} held, moving each passenger at most once.
     *
     * @param ship the incarnation
     * @param tick the server tick now
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(ShipHandle ship, long tick) {
        Map<ComponentKey, Control> controls = ships.get(ship.ship());
        if (controls == null) {
            return;
        }
        for (Control control : controls.values()) {
            RelocationPlan plan = control.plan;
            if (plan == null || control.committed) {
                continue;
            }
            control.committed = true;
            for (ActorMove move : plan.moves()) {
                Marker marker = new Marker(plan.operation(), move.actor());
                if (!commitMarkers.add(marker)) {
                    continue;
                }
                faultHook.accept(TransportFaultPoint.BEFORE_RELOCATE);
                try {
                    ports.actors().relocate(move);
                } catch (RuntimeException failure) {
                    control.lastFault = TransportFaultCode.RELOCATION_FAILED;
                    control.passengers.remove(move.actor());
                    continue;
                }
                faultHook.accept(TransportFaultPoint.AFTER_RELOCATE_BEFORE_COMMITTED);
                ports.journal().append(new TransportJournalEntry.Committed(plan.operation(), move.actor(), tick));
                faultHook.accept(TransportFaultPoint.AFTER_COMMITTED);
                control.transports++;
            }
        }
    }

    // --------------------------------------------------------------------------------------------- read views

    /**
     * @param ship the ship
     * @return every installation's operation view, in core key order
     */
    public List<OperationView> viewsOf(ShipKey ship) {
        List<OperationView> views = new ArrayList<>();
        Map<ComponentKey, Control> controls = ships.getOrDefault(ship, Map.of());
        for (TransporterSystem.InstallationView installation : system.installationsOf(ship)) {
            ComponentKey core = installation.installation().core().key();
            views.add(viewOf(core, controls.get(core), 0));
        }
        return List.copyOf(views);
    }

    /**
     * @param ship the ship
     * @param core an installation's core
     * @param tick the server tick now, for the countdowns
     * @return its operation view, empty when no installation has that core
     */
    public Optional<OperationView> viewOf(ShipKey ship, ComponentKey core, long tick) {
        if (system.installationOf(ship, core).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(viewOf(core, ships.getOrDefault(ship, Map.of()).get(core), tick));
    }

    /** @return the installations, for the inspector and the console */
    public TransporterSystem installations() {
        return system;
    }

    /**
     * Drops a retired ship. An operation not yet committed is settled as cancelled, so the journal holds nothing
     * unsettled for it.
     *
     * @param ship the ship
     * @param tick the server tick now
     */
    public void forget(ShipKey ship, long tick) {
        Map<ComponentKey, Control> controls = ships.remove(ship);
        if (controls != null) {
            for (Map.Entry<ComponentKey, Control> entry : controls.entrySet()) {
                Control control = entry.getValue();
                if (control.operation != null && control.stage != null && !control.stage.isTerminal()) {
                    settle(control, control.stage.isBeforeCommit() ? TransportJournalEntry.Outcome.CANCELLED
                            : TransportJournalEntry.Outcome.COMPLETED, tick);
                }
            }
        }
        system.forget(ship);
    }

    // -------------------------------------------------------------------------------------------- the machine

    private void stepOne(ShipHandle ship, TransporterSystem.InstallationView view, Control control, long tick) {
        TransporterInstallations.Installation installation = view.installation();
        ComponentKey core = installation.core().key();
        if (control.stage == null || control.standby) {
            return;
        }
        if (control.stage.isBeforeCommit() && !control.inSequence()) {
            control.quality = quality(ship.ship(), installation, control);
            if (control.stage == TransportStage.TARGETING || control.stage == TransportStage.LOCKING
                    || control.stage == TransportStage.LOCKED) {
                control.requiredEnergy = requiredEnergy(installation, control);
            }
            if (control.stage == TransportStage.LOCKED && control.capacitor < control.requiredEnergy
                    && view.state() == TransporterSystem.InstallationState.IDLE) {
                control.capacitor = Math.min(control.requiredEnergy,
                        control.capacitor + (long) Math.floor(view.coreServed()));
            }
            fireSelfEnergize(ship, installation, control, tick);
        }
        if (control.inSequence()) {
            if (control.stage.isBeforeCommit()) {
                Optional<TransportFaultCode> broken = sequenceFault(ship, view, control);
                if (broken.isPresent()) {
                    cancel(ship.ship(), core, control, broken.orElseThrow(), tick);
                    control.stage = TransportStage.TARGETING;
                    return;
                }
            }
            if (!control.acknowledged && ports.journal().durable(control.operation)) {
                control.acknowledged = true;
                faultHook.accept(TransportFaultPoint.AFTER_INTENT_ACK);
            }
        }
        int sequenceTick = control.inSequence() ? (int) Math.min(Integer.MAX_VALUE, tick - control.sequenceStart)
                : 0;
        TransportSequence.Inputs inputs = new TransportSequence.Inputs(LockQualityMath.band(control.quality),
                control.capacitor >= control.requiredEnergy && control.requiredEnergy > 0,
                control.energizeRequested, control.acknowledged, false);
        TransportSequence.Step step = TransportSequence.next(control.stage, sequenceTick, profile, inputs);
        if (step instanceof TransportSequence.Step.Abort abort) {
            cancel(ship.ship(), core, control, abort.fault(), tick);
            control.stage = TransportStage.TARGETING;
            return;
        }
        if (!(step instanceof TransportSequence.Step.Advance advance)) {
            return;
        }
        TransportStage next = advance.next();
        if (next == TransportStage.ENERGIZING) {
            control.energizeRequested = false;
            Optional<TransportFaultCode> refused = begin(ship, view, control, tick);
            if (refused.isPresent()) {
                control.lastFault = refused.orElseThrow();
                return;
            }
        }
        if (next == TransportStage.COMPLETED) {
            finish(ship.ship(), installation, control, tick);
            return;
        }
        control.stage = next;
    }

    /** At ENERGIZE: the one passenger, a clear destination, the intent, the energy spent. */
    private Optional<TransportFaultCode> begin(ShipHandle ship, TransporterSystem.InstallationView view,
            Control control, long tick) {
        Optional<TransportFaultCode> ready = readiness(ship.ship(), control, tick);
        if (ready.isPresent()) {
            return ready;
        }
        TransporterInstallations.Installation installation = view.installation();
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        Optional<ComponentRecord> destination = pad(installation, control.destinationPad);
        if (source.isEmpty() || destination.isEmpty()) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        List<TransportPassengerPort.Passenger> aboard = ports.passengers().standingOn(ship,
                source.orElseThrow().placement().cell());
        if (aboard.isEmpty()) {
            return Optional.of(TransportFaultCode.NO_PASSENGER);
        }
        if (aboard.size() > 1) {
            return Optional.of(TransportFaultCode.PAD_OBSTRUCTED);
        }
        Optional<TransportFaultCode> landing = landingFault(ship, destination.orElseThrow());
        if (landing.isPresent()) {
            return landing;
        }
        TransportPassengerPort.Passenger passenger = aboard.get(0);
        control.operation = new TransportOperationId(UUID.randomUUID(), ports.journal().serverEpoch());
        control.passengers.clear();
        control.passengers.add(passenger.actor());
        control.yaw.put(passenger.actor(), passenger.yawDegrees());
        control.spentEnergy = control.capacitor;
        control.capacitor = 0;
        control.sequenceStart = tick;
        control.acknowledged = false;
        control.committed = false;
        control.plan = null;
        control.selfDeadline = -1;
        control.lastFault = null;
        ports.journal().append(new TransportJournalEntry.Intent(control.operation, TransportOperationKind.VOLUNTARY,
                installation.core().key(), List.of(new TransportJournalEntry.PlannedMove(passenger.actor(),
                        new TransportAnchor.Ship(ship.ship(), slot(source.orElseThrow())),
                        new TransportAnchor.Ship(ship.ship(), slot(destination.orElseThrow())))), tick));
        faultHook.accept(TransportFaultPoint.BEFORE_INTENT_ACK);
        return Optional.empty();
    }

    /** What may stop an operation between ENERGIZE and its commit. */
    private Optional<TransportFaultCode> sequenceFault(ShipHandle ship, TransporterSystem.InstallationView view,
            Control control) {
        if (!TransporterInstallations.inService(view.installation().core())) {
            return Optional.of(TransportFaultCode.CORE_DAMAGED);
        }
        if (view.state() != TransporterSystem.InstallationState.IDLE) {
            return Optional.of(TransportFaultCode.POWER_INTERRUPTED);
        }
        Optional<ComponentRecord> source = pad(view.installation(), control.sourcePad);
        Optional<ComponentRecord> destination = pad(view.installation(), control.destinationPad);
        if (source.isEmpty() || !TransporterInstallations.inService(source.orElseThrow())
                || destination.isEmpty() || !TransporterInstallations.inService(destination.orElseThrow())) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        TransportFaultCode last = null;
        for (UUID actor : List.copyOf(control.passengers)) {
            Optional<TransportPassengerPort.Passenger> where = ports.passengers().find(actor, ship);
            if (where.isEmpty()) {
                control.passengers.remove(actor);
                last = TransportFaultCode.ACTOR_DISCONNECTED;
            } else if (!standingOn(source.orElseThrow().placement().cell(), where.orElseThrow().feet())) {
                control.passengers.remove(actor);
                last = TransportFaultCode.ACTOR_INTERRUPTED;
            }
        }
        return control.passengers.isEmpty() ? Optional.ofNullable(last) : Optional.empty();
    }

    /** P7's re-validation and the plan. */
    private RelocationPlan plan(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        Optional<ComponentRecord> destination = pad(installation, control.destinationPad);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (source.isEmpty() || destination.isEmpty() || !frame.isAvailable()) {
            control.lastFault = TransportFaultCode.TARGET_NOT_READY;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        Optional<TransportFaultCode> landing = landingFault(ship, destination.orElseThrow());
        if (landing.isPresent()) {
            control.lastFault = landing.orElseThrow();
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        ShipFrame live = frame.orElseThrow();
        ModelPoint to = slot(destination.orElseThrow());
        WorldVector velocity = ports.state().kinematicsOf(ship).isAvailable()
                ? ports.state().kinematicsOf(ship).orElseThrow().linearVelocityMetresPerSecond()
                : new WorldVector(0, 0, 0);
        List<ActorMove> moves = new ArrayList<>();
        for (UUID actor : control.passengers) {
            Optional<TransportPassengerPort.Passenger> where = ports.passengers().find(actor, ship);
            if (where.isEmpty() || !standingOn(source.orElseThrow().placement().cell(), where.orElseThrow().feet())) {
                control.lastFault = where.isEmpty() ? TransportFaultCode.ACTOR_DISCONNECTED
                        : TransportFaultCode.ACTOR_INTERRUPTED;
                continue;
            }
            moves.add(new ActorMove(actor, new TransportAnchor.Ship(ship.ship(), where.orElseThrow().feet()),
                    new TransportAnchor.Ship(ship.ship(), to), live.toWorld(to), velocity, live.dimension(),
                    control.yaw.getOrDefault(actor, where.orElseThrow().yawDegrees())));
        }
        control.passengers.retainAll(moves.stream().map(ActorMove::actor).toList());
        return new RelocationPlan(control.operation, moves, tick);
    }

    private void fireSelfEnergize(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        if (control.selfDeadline < 0 || tick < control.selfDeadline) {
            return;
        }
        control.selfDeadline = -1;
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        boolean aboard = source.isPresent() && ports.passengers().standingOn(ship,
                source.orElseThrow().placement().cell()).stream()
                .anyMatch(passenger -> ActorKeys.fromUuid(passenger.actor()).equals(control.selfOperator));
        if (!aboard) {
            control.lastFault = TransportFaultCode.ACTOR_INTERRUPTED;
            return;
        }
        control.energizeRequested = true;
    }

    private void finish(ShipKey ship, TransporterInstallations.Installation installation, Control control,
            long tick) {
        settle(control, TransportJournalEntry.Outcome.COMPLETED, tick);
        coolDown(ship, installation, control, tick);
        control.stage = TransportStage.TARGETING;
    }

    /** Ends an operation that did not reach its commit: settles its intent and, inside a sequence, its heat. */
    private void cancel(ShipKey ship, ComponentKey core, Control control, TransportFaultCode fault, long tick) {
        TransportStage from = control.stage;
        if (control.operation != null) {
            settle(control, TransportJournalEntry.Outcome.CANCELLED, tick);
            if (from != null && TransportSequence.startsCooldown(from, TransportStage.CANCELLED)) {
                system.installationOf(ship, core).ifPresent(view ->
                        coolDown(ship, view.installation(), control, tick));
            }
        }
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.capacitor = 0;
        control.plan = null;
        control.passengers.clear();
        if (fault != null) {
            control.lastFault = fault;
        }
    }

    private void settle(Control control, TransportJournalEntry.Outcome outcome, long tick) {
        if (control.operation == null) {
            return;
        }
        ports.journal().append(new TransportJournalEntry.Settled(control.operation, outcome, tick));
        TransportOperationId settled = control.operation;
        commitMarkers.removeIf(marker -> marker.operation().equals(settled));
        control.operation = null;
        control.plan = null;
        control.committed = false;
        control.acknowledged = false;
        control.sequenceStart = -1;
        control.yaw.clear();
    }

    private void coolDown(ShipKey ship, TransporterInstallations.Installation installation, Control control,
            long tick) {
        TransporterTuning tuning = installation.tuning();
        system.addHeat(ship, installation.core().key(), TransporterPowerHeatMath.heatFor(tuning, control.spentEnergy));
        control.spentEnergy = 0;
        long cooldown = tuning.cooldownTicks();
        if (installation.core().operatingState() == ComponentOperatingState.DEGRADED) {
            cooldown = cooldown * 3 / 2;
        }
        control.cooldownUntil = tick + cooldown;
    }

    /** Whether a new transport may begin: standby, heat and cooldown. */
    private Optional<TransportFaultCode> readiness(ShipKey ship, Control control, long tick) {
        if (control.standby) {
            return Optional.of(TransportFaultCode.STANDBY);
        }
        if (control.inSequence()) {
            return Optional.of(TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (control.sourcePad == null) {
            return Optional.of(TransportFaultCode.NO_TARGET);
        }
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship, control.core);
        if (view.isEmpty() || view.orElseThrow().state() != TransporterSystem.InstallationState.IDLE) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        if (view.orElseThrow().tripped()) {
            return Optional.of(TransportFaultCode.OVERHEATED);
        }
        if (tick < control.cooldownUntil) {
            return Optional.of(TransportFaultCode.COOLING_DOWN);
        }
        return Optional.empty();
    }

    private Optional<TransportFaultCode> landingFault(ShipHandle ship, ComponentRecord destination) {
        BlockCell pad = destination.placement().cell();
        if (!TransporterInstallations.inService(destination)) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        if (!ports.passengers().standingOn(ship, pad).isEmpty()) {
            return Optional.of(TransportFaultCode.DESTINATION_OCCUPIED);
        }
        LandingClearance.Verdict verdict = LandingClearance.check(cell -> kindOf(ship, cell),
                new BlockCell(pad.x(), pad.y() + 1, pad.z()));
        return verdict == LandingClearance.Verdict.CLEAR ? Optional.empty()
                : Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
    }

    private LandingClearance.CellKind kindOf(ShipHandle ship, BlockCell cell) {
        ShipResult<BlockSample> sample = ports.blocks().sample(ship, cell);
        if (!sample.isAvailable()) {
            return LandingClearance.CellKind.HAZARD;
        }
        return sample.orElseThrow().solid() ? LandingClearance.CellKind.FULL_SOLID
                : LandingClearance.CellKind.PASSABLE;
    }

    /** The lock's quality for the chosen pads (plan section 10.5): range, hardware, emitter, buffer. */
    private double quality(ShipKey ship, TransporterInstallations.Installation installation, Control control) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        Optional<ComponentRecord> destination = pad(installation, control.destinationPad);
        if (source.isEmpty() || destination.isEmpty() || !TransporterInstallations.inService(source.orElseThrow())
                || !TransporterInstallations.inService(destination.orElseThrow())) {
            return 0.0;
        }
        TransporterTuning tuning = installation.tuning();
        boolean emitter = installation.emitterOver().containsKey(destination.orElseThrow().key());
        if (!emitter && tuning.grade() != dev.voidcraft.model.component.ComponentGrade.LIGHT) {
            control.lastFault = TransportFaultCode.EMITTER_DAMAGED;
            return 0.0;
        }
        double hardware = installation.core().operatingState() == ComponentOperatingState.DEGRADED ? 0.8 : 1.0;
        for (ComponentRecord pad : List.of(source.orElseThrow(), destination.orElseThrow())) {
            if (pad.operatingState() == ComponentOperatingState.DEGRADED) {
                hardware *= 0.9;
            }
        }
        double range = LockQualityMath.rangeFactor(distance(source.orElseThrow(), destination.orElseThrow()),
                LockQualityMath.effectiveRange(tuning.rangeMetres(), installation.hasBuffer()));
        return LockQualityMath.quality(1.0, range, 1.0, hardware, 1.0,
                emitter ? 1.0 : LockQualityMath.NO_EMITTER_FACTOR,
                installation.hasBuffer() ? LockQualityMath.BUFFER_FACTOR : 1.0);
    }

    private long requiredEnergy(TransporterInstallations.Installation installation, Control control) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        Optional<ComponentRecord> destination = pad(installation, control.destinationPad);
        double reach = source.isPresent() && destination.isPresent()
                ? distance(source.orElseThrow(), destination.orElseThrow()) : 0.0;
        return TransporterPowerHeatMath.operationEnergy(installation.tuning(), 1, reach, 0);
    }

    private DemandState demandState(Control control) {
        if (control == null) {
            return DemandState.IDLE;
        }
        if (control.standby) {
            return DemandState.OFFLINE;
        }
        if (control.inSequence()) {
            return DemandState.SEQUENCE;
        }
        if (control.stage == TransportStage.LOCKED && control.capacitor < control.requiredEnergy) {
            return DemandState.PRE_CHARGING;
        }
        if (control.stage == TransportStage.TARGETING || control.stage == TransportStage.LOCKING
                || control.stage == TransportStage.LOCKED) {
            return DemandState.TARGETING;
        }
        return DemandState.IDLE;
    }

    private OperationView viewOf(ComponentKey core, Control control, long tick) {
        if (control == null) {
            return new OperationView(core, false, Optional.empty(), Optional.empty(), Optional.empty(), -1, 0, 0, 0.0,
                    List.of(), 0, -1, Optional.empty(), Optional.empty(), 0);
        }
        return new OperationView(core, control.standby, Optional.ofNullable(control.stage),
                Optional.ofNullable(control.sourcePad), Optional.ofNullable(control.destinationPad),
                control.inSequence() ? (int) Math.min(Integer.MAX_VALUE, tick - control.sequenceStart) : -1,
                control.capacitor, control.requiredEnergy, control.quality, control.passengers,
                Math.max(0, control.cooldownUntil - tick), control.selfDeadline < 0 ? -1
                        : Math.max(0, control.selfDeadline - tick),
                Optional.ofNullable(control.operation), Optional.ofNullable(control.lastFault), control.transports);
    }

    private Control control(ShipKey ship, ComponentKey core) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(core, "core");
        return ships.computeIfAbsent(ship, key -> new LinkedHashMap<>()).computeIfAbsent(core, Control::new);
    }

    private static Optional<TransportFaultCode> refuse(Control control, TransportFaultCode fault) {
        control.lastFault = fault;
        return Optional.of(fault);
    }

    private static Optional<ComponentRecord> pad(TransporterInstallations.Installation installation,
            ComponentKey key) {
        if (key == null) {
            return Optional.empty();
        }
        return installation.pads().stream().filter(pad -> pad.key().equals(key)).findFirst();
    }

    /** Where a passenger stands on a pad: the middle of its top, in the ship's model space. */
    static ModelPoint slot(ComponentRecord pad) {
        BlockCell cell = pad.placement().cell();
        return new ModelPoint(cell.x() + 0.5, cell.y() + 1.0, cell.z() + 0.5);
    }

    /** Whether feet in the ship's model space are on a pad's top. */
    public static boolean standingOn(BlockCell pad, ModelPoint feet) {
        double top = pad.y() + 1.0;
        return feet.x() >= pad.x() - STANDING_MARGIN && feet.x() <= pad.x() + 1.0 + STANDING_MARGIN
                && feet.z() >= pad.z() - STANDING_MARGIN && feet.z() <= pad.z() + 1.0 + STANDING_MARGIN
                && feet.y() >= top - STANDING_MARGIN && feet.y() <= top + STANDING_HEIGHT;
    }

    private static double distance(ComponentRecord a, ComponentRecord b) {
        BlockCell p = a.placement().cell();
        BlockCell q = b.placement().cell();
        double dx = p.x() - q.x();
        double dy = p.y() - q.y();
        double dz = p.z() - q.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** One installation's operation state. */
    private static final class Control {
        private final ComponentKey core;
        private boolean standby;
        private TransportStage stage;
        private ComponentKey sourcePad;
        private ComponentKey destinationPad;
        private double quality;
        private long requiredEnergy;
        private long capacitor;
        private long spentEnergy;
        private boolean energizeRequested;
        private long selfDeadline = -1;
        private ActorKey selfOperator;
        private long sequenceStart = -1;
        private TransportOperationId operation;
        private boolean acknowledged;
        private boolean committed;
        private RelocationPlan plan;
        private final List<UUID> passengers = new ArrayList<>();
        private final Map<UUID, Double> yaw = new HashMap<>();
        private long cooldownUntil;
        private TransportFaultCode lastFault;
        private long transports;

        private Control(ComponentKey core) {
            this.core = core;
        }

        private boolean inSequence() {
            return stage != null && stage.isInSequence();
        }
    }

    /** A passenger of an operation, moved at most once. */
    private record Marker(TransportOperationId operation, UUID actor) {
    }
}
