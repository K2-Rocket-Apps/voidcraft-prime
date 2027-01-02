package dev.voidcraft.domain.helm;

import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.power.PowerDistributionLookup;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.helm.ClearAirCorridor;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.helm.AutopilotGuidance;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.helm.FlightEnvironment;
import dev.voidcraft.model.helm.HelmFault;
import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.helm.AutopilotGuidance;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.helm.HoverVertical;
import dev.voidcraft.model.helm.SwivelFlight;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionFault;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative Helm session: validated intent, a temporary control token, and assists.
 *
 * <p>Helm sends intent, not force. Admitted stick and assists become one
 * {@link AccelerationRequest} that {@link PropulsionCommands} feeds to the same allocator
 * Issue #12 owns. A CLIENT origin never reaches that path. The control token is no longer minted
 * here: Issue #18's station protocol grants a control lease and binds this session to it, so the
 * token id <i>is</i> the lease id.
 *
 * <p>Sequence, rate, and token checks happen here in P3. Same-tick later sequences coalesce
 * (latest wins) up to eight distinct packets; the ninth is {@code RATE_LIMITED}. Grant and
 * transfer clear the previous holder's intent, heading lock, and sequence. P6 computes the
 * demand against the bound kinematics view. Authority snapshots dirty only when status,
 * outcome, residual class, or the token changes, so a held stick does not republish every tick.
 * Projectors do not clear those dirty flags; a dispatcher marks them after every observer.
 *
 * <p><b>Throttle and autopilot (Issue #283, ADR-0077).</b> Each ship's Helm also keeps a throttle
 * lever, which scales the stick — and only the stick — on its way into {@link FlightController},
 * and an autopilot, which moves the stick. An engaged autopilot's {@link HelmIntent} replaces the
 * admitted one each P6 and is flown through exactly the path a key's is; it is engaged under the
 * live control token and ends with it, and any intent the pilot submits takes the stick back.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmSystem implements ShipLifecycleListener, PowerDistributionLookup {
    private ShipProbe probe = ShipProbe.OFF;

    /** Install an optional server-thread observer for existing per-vessel batches. */
    public void profile(ShipProbe probe) {
        this.probe = java.util.Objects.requireNonNull(probe);
    }


    private final PropulsionSystem propulsion;
    private final PropulsionCommands propulsionCommands;
    private final Optional<BoundedCausalJournal> journal;
    private final AutopilotTargetFixes fixes;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, ShipLifecycleState> lifecycle = new LinkedHashMap<>();
    private final Map<ShipKey, BoundView> views = new LinkedHashMap<>();
    private final Map<ShipKey, Session> sessions = new LinkedHashMap<>();
    /** The ships {@link #flyOnSwivels} was asked to fly that way. */
    private final Set<ShipKey> swivelFlown = new HashSet<>();
    /** Where each dimension's clear air begins (ADR-0170 Amendment 1); nowhere until the world says. */
    private java.util.function.ToDoubleFunction<DimensionKey> clearAirFloor = dimension -> ClearAirCorridor.NONE;

    /**
     * @param propulsion the allocator this Helm feeds
     * @param propulsionCommands origin gate in front of the allocator
     */
    public HelmSystem(PropulsionSystem propulsion, PropulsionCommands propulsionCommands) {
        this(propulsion, propulsionCommands, Optional.empty());
    }

    /**
     * @param propulsion the allocator this Helm feeds
     * @param propulsionCommands origin gate in front of the allocator
     * @param journal optional causal journal
     */
    public HelmSystem(
            PropulsionSystem propulsion,
            PropulsionCommands propulsionCommands,
            Optional<BoundedCausalJournal> journal) {
        this(propulsion, propulsionCommands, journal, AutopilotTargetFixes.NONE);
    }

    /**
     * @param propulsion the allocator this Helm feeds
     * @param propulsionCommands origin gate in front of the allocator
     * @param journal optional causal journal
     * @param fixes where an autopilot's target is believed to be, from the engaging seat's knowledge
     */
    public HelmSystem(
            PropulsionSystem propulsion,
            PropulsionCommands propulsionCommands,
            Optional<BoundedCausalJournal> journal,
            AutopilotTargetFixes fixes) {
        this.propulsion = Objects.requireNonNull(propulsion, "propulsion");
        this.propulsionCommands = Objects.requireNonNull(propulsionCommands, "propulsionCommands");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.fixes = Objects.requireNonNull(fixes, "fixes");
    }

    /**
     * Where each dimension's clear air begins, the world y above which hover's Up and Down fly
     * {@link ClearAirCorridor}'s faster climb rate (ADR-0170 Amendment 1). The composition root supplies it from
     * each level's build height; it must be cheap and answer {@link ClearAirCorridor#NONE} for a dimension it
     * does not know.
     *
     * @param floors the clear-air floor of a dimension
     */
    public void useClearAirFloors(java.util.function.ToDoubleFunction<DimensionKey> floors) {
        this.clearAirFloor = Objects.requireNonNull(floors, "floors");
    }

    /**
     * @param ship a ship the Helm has a bound view of
     * @return the most hover climbs or sinks where she is now, m/s; empty without a view
     */
    public Optional<Double> verticalLimitOf(ShipKey ship) {
        BoundView bound = views.get(Objects.requireNonNull(ship, "ship"));
        if (bound == null) {
            return Optional.empty();
        }
        ShipFrame frame = bound.kinematics().frame();
        if (FlightEnvironment.of(frame.dimension()) == FlightEnvironment.SPACE) {
            return Optional.of(FlightController.HOVER_CLIMB_METRES_PER_SECOND);
        }
        Session session = sessionOf(ship);
        if (session.vertical == HoverVertical.FULL && session.autopilot.isEmpty()) {
            return Optional.of(FlightController.FULL_CLIMB_METRES_PER_SECOND);
        }
        return Optional.of(ClearAirCorridor.verticalLimit(frame.worldAnchor().y(), corridorFloor(ship, session),
                ClearAirCorridor.plannedBraking(liftCapacity(ship, bound.kinematics()),
                        DimensionGravity.metresPerSecondSquared(frame.dimension()))));
    }

    /**
     * Her dimension's clear-air floor, or none while the autopilot flies her: its guidance plans its vertical
     * braking on the terrain-layer rate (AutopilotGuidance), and a corridor under it would multiply its every
     * vertical command by up to twenty.
     */
    private double corridorFloor(ShipKey ship, Session session) {
        if (session.autopilot.isPresent()) {
            return ClearAirCorridor.NONE;
        }
        BoundView bound = views.get(ship);
        return bound == null ? ClearAirCorridor.NONE
                : clearAirFloor.applyAsDouble(bound.kinematics().frame().dimension());
    }


    /**
     * Records active incarnations and binds the physics view this tick's controller must use.
     *
     * @param directory the active set
     * @param state the tick's physics view
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P3_INGEST_COMMANDS})
    public void bindActiveShips(ShipDirectory directory, ShipStatePort state) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(state, "state");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.HELM);
            try {
                observeHandle(ship);
                var view = state.kinematicsOf(ship);
                if (view.isAvailable()) {
                    views.put(ship.ship(), new BoundView(ship, view.orElseThrow()));
                } else {
                    views.remove(ship.ship());
                }
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Binds the control token to a station lease, revoking any previous holder. Server-only.
     *
     * <p>The id is the {@code ControlLease} id Issue #18's station protocol minted, not a Helm
     * counter. Helm no longer mints control: a session at a helm station acquires a lease and
     * this method is what tells the flight surface who holds it, so the lease and the token
     * cannot disagree about who is flying.
     *
     * @param ship the incarnation
     * @param holder the authenticated actor
     * @param leaseId the station lease this control is bound to, positive
     * @param tick the granting tick
     * @return the bound token
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<ControlToken> grant(ShipHandle ship, ActorKey holder, long leaseId, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(tick, "tick");
        if (leaseId <= 0L) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NO_CONTROL_TOKEN, ship));
        }
        HelmResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return HelmResult.unavailable(live.fault().orElseThrow());
        }
        HelmResult<ShipHandle> active = requireActive(ship);
        if (!active.isAvailable()) {
            return HelmResult.unavailable(active.fault().orElseThrow());
        }
        Session session = sessionOf(ship.ship());
        clearControl(session, HelmStatus.UNDER_CONTROL);
        ControlToken token = new ControlToken(leaseId, ship.ship(), holder, tick);
        session.token = Optional.of(token);
        session.status = HelmStatus.UNDER_CONTROL;
        if (session.handedOver.isPresent() && session.handedOverAt == tick.tick()) {
            // ADR-0091: the lease was handed to this token's holder this tick, so the course the
            // previous holder set flies on under the successor's authority, latched points and all.
            AutopilotRun run = session.handedOver.orElseThrow();
            run.rebind(leaseId);
            session.autopilot = Optional.of(run);
            journalTransition(ship.ship(), tick, session, "helm:autopilot-handed-over");
        }
        session.handedOver = Optional.empty();
        journalTransition(ship.ship(), tick, session, "helm:grant");
        return HelmResult.of(token);
    }

    /**
     * Revokes the live token because its station's lease is being handed to another seat (ADR-0091).
     * Server-only.
     *
     * <p>It is {@link #revoke} with one difference: the autopilot is not released but set aside, and the
     * successor's {@link #grant} in the same tick takes it up, so a course a pilot set keeps flying
     * across the handover — to the ship's course keeper when the pilot stands up, and back to a crew
     * member when one takes the controls. A handover no grant follows in the same tick leaves the
     * autopilot released, as a revoke would.
     *
     * @param ship the incarnation
     * @param tick the handover tick
     * @return the revoked token, or {@code NO_CONTROL_TOKEN}
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<ControlToken> handOver(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        HelmResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return HelmResult.unavailable(live.fault().orElseThrow());
        }
        HelmResult<ShipHandle> active = requireActive(ship);
        if (!active.isAvailable()) {
            return HelmResult.unavailable(active.fault().orElseThrow());
        }
        Session session = sessionOf(ship.ship());
        if (session.token.isEmpty()) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NO_CONTROL_TOKEN, ship));
        }
        ControlToken revoked = session.token.get();
        session.handedOver = session.autopilot;
        session.handedOverAt = tick.tick();
        // Set aside, not released: clearControl would record CONTROL_LOST against a course that is not lost.
        session.autopilot = Optional.empty();
        clearControl(session, HelmStatus.DISCONNECTED);
        journalTransition(ship.ship(), tick, session, "helm:hand-over");
        return HelmResult.of(revoked);
    }

    /**
     * The order the ship's autopilot is flying, as it was given.
     *
     * @param ship the ship
     * @return the order, empty when the autopilot is off
     */
    public Optional<AutopilotOrder> autopilotOrderOf(ShipKey ship) {
        Session session = sessions.get(ship);
        return session == null ? Optional.empty() : session.autopilot.map(AutopilotRun::order);
    }

    /**
     * Revokes the live token without requiring the holder. Server-only.
     *
     * @param ship the incarnation
     * @param tick the revoking tick
     * @return the revoked token, or {@code NO_CONTROL_TOKEN}
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<ControlToken> revoke(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        HelmResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return HelmResult.unavailable(live.fault().orElseThrow());
        }
        HelmResult<ShipHandle> active = requireActive(ship);
        if (!active.isAvailable()) {
            return HelmResult.unavailable(active.fault().orElseThrow());
        }
        Session session = sessionOf(ship.ship());
        if (session.token.isEmpty()) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NO_CONTROL_TOKEN, ship));
        }
        ControlToken revoked = session.token.get();
        clearControl(session, HelmStatus.DISCONNECTED);
        journalTransition(ship.ship(), tick, session, "helm:revoke");
        return HelmResult.of(revoked);
    }

    /**
     * Releases every token held by {@code holder}. Server-only; the disconnect path.
     *
     * @param holder the departing actor
     * @param tick the disconnect tick
     * @return how many tokens were released
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    int disconnect(ActorKey holder, TickStamp tick) {
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(tick, "tick");
        int released = 0;
        for (Map.Entry<ShipKey, Session> entry : sessions.entrySet()) {
            Session session = entry.getValue();
            if (session.token.isPresent() && session.token.get().holder().equals(holder)) {
                clearControl(session, HelmStatus.DISCONNECTED);
                journalTransition(entry.getKey(), tick, session, "helm:disconnect");
                released++;
            }
        }
        return released;
    }

    /**
     * Admits one validated intent if the token, sequence, and rate checks pass.
     *
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param sequence strictly increasing command sequence
     * @param intent the validated intent
     * @param tick the admitting tick
     * @return the stored intent
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<HelmIntent> submitIntent(
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            long sequence,
            HelmIntent intent,
            TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(tick, "tick");
        if (sequence <= 0L) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.INVALID_INTENT, ship));
        }
        HelmResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return HelmResult.unavailable(live.fault().orElseThrow());
        }
        HelmResult<ShipHandle> active = requireActive(ship);
        if (!active.isAvailable()) {
            return HelmResult.unavailable(active.fault().orElseThrow());
        }
        Session session = sessionOf(ship.ship());
        if (session.token.isEmpty()) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NO_CONTROL_TOKEN, ship));
        }
        if (session.token.get().id() != tokenId) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.TOKEN_MISMATCH, ship));
        }
        if (!session.token.get().holder().equals(actor)) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NOT_TOKEN_HOLDER, ship));
        }
        if (sequence < session.lastSequence) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.STALE_SEQUENCE, ship));
        }
        if (sequence == session.lastSequence) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.REPLAYED_SEQUENCE, ship));
        }
        if (session.lastAdmittedTick.isPresent() && session.lastAdmittedTick.get().equals(tick)) {
            session.submitsThisTick++;
            if (session.submitsThisTick > Session.MAX_SUBMITS_PER_TICK) {
                return HelmResult.unavailable(HelmFault.of(HelmFaultCode.RATE_LIMITED, ship));
            }
        } else {
            session.submitsThisTick = 1;
        }
        if (session.autopilot.isPresent()) {
            // Any key the pilot presses takes the stick back from the autopilot (ADR-0077): a
            // maneuver, All Stop, or the emergency stop, each named so the console can say which.
            release(session, intent.emergencyStop()
                    ? AutopilotRelease.EMERGENCY_STOP
                    : centred(intent) ? AutopilotRelease.ALL_STOP : AutopilotRelease.MANUAL_INPUT);
        }
        session.intent = intent.emergencyStop() ? intent.emergencyStopped() : intent;
        session.lastSequence = sequence;
        session.lastAdmittedTick = Optional.of(tick);
        if (intent.assists().headingHold()) {
            if (intent.headingTarget().isPresent()) {
                session.lockedHeading = intent.headingTarget();
            } else if (session.lockedHeading.isEmpty()) {
                BoundView bound = views.get(ship.ship());
                if (bound != null) {
                    session.lockedHeading = Optional.of(
                            bound.kinematics().frame().toWorld(FlightController.FORWARD));
                }
            }
        } else {
            session.lockedHeading = Optional.empty();
        }
        session.status = intent.emergencyStop() ? HelmStatus.EMERGENCY_STOP : HelmStatus.UNDER_CONTROL;
        journalTransition(ship.ship(), tick, session, "helm:intent");
        return HelmResult.of(session.intent);
    }

    /**
     * Sets the Helm's throttle lever if the token, holder and lifecycle checks pass.
     *
     * <p>The lever belongs to the ship's Helm, not to a seat: a relieving pilot finds it where the
     * last one left it, as a lever on a console would be. It is not reset by a grant or a lost lease
     * either — only a retired ship forgets it.
     *
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param throttle the new lever position
     * @param tick the admitting tick
     * @return the lever as now set
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<HelmThrottle> setThrottle(
            ShipHandle ship, ActorKey actor, long tokenId, HelmThrottle throttle, TickStamp tick) {
        Objects.requireNonNull(throttle, "throttle");
        Objects.requireNonNull(tick, "tick");
        HelmResult<Session> held = requireHolder(ship, actor, tokenId);
        if (!held.isAvailable()) {
            return HelmResult.unavailable(held.fault().orElseThrow());
        }
        held.orElseThrow().throttle = throttle;
        return HelmResult.of(throttle);
    }

    /**
     * Sets how hover's Up and Down are flown if the token, holder and lifecycle checks pass (ADR-0064 Amendment 1).
     *
     * <p>A lever, as the throttle is: it belongs to the ship's Helm, a relieving pilot finds it where the last one
     * left it, and only a retired ship forgets it.
     *
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param vertical the new mode
     * @param tick the admitting tick
     * @return the mode as now set
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<HoverVertical> setVertical(
            ShipHandle ship, ActorKey actor, long tokenId, HoverVertical vertical, TickStamp tick) {
        Objects.requireNonNull(vertical, "vertical");
        Objects.requireNonNull(tick, "tick");
        HelmResult<Session> held = requireHolder(ship, actor, tokenId);
        if (!held.isAvailable()) {
            return HelmResult.unavailable(held.fault().orElseThrow());
        }
        held.orElseThrow().vertical = vertical;
        return HelmResult.of(vertical);
    }

    /**
     * How the ship's hover flies Up and Down.
     *
     * @param ship the ship
     * @return the mode, {@link HoverVertical#FINE} for a ship whose Helm has never been touched
     */
    public HoverVertical verticalOf(ShipKey ship) {
        Session session = sessions.get(ship);
        return session == null ? HoverVertical.FINE : session.vertical;
    }

    /**
     * Sets the Helm's power distribution if the token, holder and lifecycle checks pass (task #35, ADR-0098).
     *
     * <p>A lever, as the throttle is: it belongs to the ship's Helm, a relieving pilot finds it where the last one
     * left it, and only a retired ship forgets it.
     *
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param distribution the new distribution
     * @param tick the admitting tick
     * @return the distribution as now set
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<PowerDistribution> setPowerDistribution(
            ShipHandle ship, ActorKey actor, long tokenId, PowerDistribution distribution, TickStamp tick) {
        Objects.requireNonNull(distribution, "distribution");
        Objects.requireNonNull(tick, "tick");
        HelmResult<Session> held = requireHolder(ship, actor, tokenId);
        if (!held.isAvailable()) {
            return HelmResult.unavailable(held.fault().orElseThrow());
        }
        held.orElseThrow().power = distribution;
        return HelmResult.of(distribution);
    }

    /**
     * Re-aims the engaged APPROACH or FOLLOW at the same ship as another seat knows it (task #55): a course a
     * server seat kept is handed back to the crew member who sat down, and flies on their seat's picture.
     *
     * @param ship the ship
     * @param target the crew seat and its contact for the same ship
     * @return whether an APPROACH or FOLLOW was engaged to re-aim
     */
    public boolean retargetAutopilot(ShipKey ship, AutopilotTarget target) {
        Objects.requireNonNull(target, "target");
        Session session = sessions.get(ship);
        if (session == null || session.autopilot.isEmpty()
                || !session.autopilot.orElseThrow().order().mode().needsTarget()) {
            return false;
        }
        session.autopilot.orElseThrow().retarget(target);
        return true;
    }

    /**
     * The Helm's power distribution.
     *
     * @param ship the ship
     * @return the distribution, balanced for a ship whose Helm has never been touched
     */
    @Override
    public PowerDistribution distributionOf(ShipKey ship) {
        Session session = sessions.get(ship);
        return session == null ? PowerDistribution.BALANCED : session.power;
    }

    /**
     * The lever the stick is flown with: the throttle, and below a balanced engine share that share of it
     * (ADR-0098 D3). Weight support, levelling, damping and the emergency stop are not the stick, so engines
     * starved of power never drop her out of the sky.
     */
    private static HelmThrottle stickOf(Session session) {
        double engines = session.power.factor(PowerFamily.ENGINES);
        return engines >= 1.0 ? session.throttle
                : HelmThrottle.clamped(Math.round(session.throttle.permille() * engines));
    }

    /**
     * Engages, re-targets or disengages the autopilot if the token, holder and lifecycle checks pass.
     *
     * <p>An order replaces whatever the autopilot was flying. {@link AutopilotMode#OFF} releases it
     * and centres the stick with weight support armed, which is what All Stop does: the pilot has the
     * stick back, centred. Turning off an autopilot that is not engaged is not a refusal — the state
     * asked for is the state she is in.
     *
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param order the order
     * @param target the seat and contact an {@code APPROACH} or {@code FOLLOW} flies relative to; empty
     *     for every other mode
     * @param tick the admitting tick
     * @return the order now in force
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    HelmResult<AutopilotOrder> engageAutopilot(
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            AutopilotOrder order,
            Optional<AutopilotTarget> target,
            TickStamp tick) {
        Objects.requireNonNull(order, "order");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        HelmResult<Session> held = requireHolder(ship, actor, tokenId);
        if (!held.isAvailable()) {
            return HelmResult.unavailable(held.fault().orElseThrow());
        }
        Session session = held.orElseThrow();
        if (order.mode() == AutopilotMode.OFF) {
            if (session.autopilot.isPresent()) {
                release(session, AutopilotRelease.COMMANDED_OFF);
                session.intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                        Optional.empty(), 0.0, AssistFlags.HOVER, false);
                session.lockedHeading = Optional.empty();
                session.status = HelmStatus.UNDER_CONTROL;
                journalTransition(ship.ship(), tick, session, "helm:autopilot-off");
            }
            return HelmResult.of(order);
        }
        if (order.mode().needsTarget() != target.isPresent()) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.INVALID_INTENT, ship));
        }
        session.autopilot = Optional.of(new AutopilotRun(order, tokenId, target));
        session.lockedHeading = Optional.empty();
        if (session.intent.emergencyStop() || !session.intent.assists().hover()) {
            // The autopilot flies with weight support armed from its first tick, as every key does.
            session.intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                    Optional.empty(), 0.0, AssistFlags.HOVER, false);
        }
        session.status = HelmStatus.UNDER_CONTROL;
        journalTransition(ship.ship(), tick, session,
                "helm:autopilot-" + order.mode().name().toLowerCase(Locale.ROOT));
        return HelmResult.of(order);
    }

    /**
     * Lets go of whatever course the autopilot flies and centres the stick, because the warp drive engaged (Issue #43,
     * ADR-0171 D3). Not a command: the drive's ENGAGE was the crew's order, already admitted and leased; this is its
     * consequence, so it checks no token. A ship with no Helm session or no autopilot is left as she is.
     *
     * @param ship the ship
     * @param tick the tick
     */
    public void releaseForWarp(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Session session = sessions.get(ship);
        if (session == null) {
            return;
        }
        boolean flying = session.autopilot.isPresent();
        release(session, AutopilotRelease.WARP);
        session.intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 0.0, AssistFlags.HOVER, false);
        session.lockedHeading = Optional.empty();
        if (flying) {
            journalTransition(ship, tick, session, "helm:autopilot-warp");
        }
    }

    /**
     * Takes her heading from the Helm while her warp field charges, or gives it back. Held, no stick, assist or
     * autopilot turns or levels her: the warp coils' field swings her onto her lane, and a Helm still pushing the other
     * way would fight it. The pilot keeps every other axis. Given back, she keeps whatever heading she has.
     *
     * @param ship the ship
     * @param held whether the warp drive has her heading
     */
    public void holdHeadingForWarp(ShipKey ship, boolean held) {
        Objects.requireNonNull(ship, "ship");
        Session session = held ? sessionOf(ship) : sessions.get(ship);
        if (session == null || session.headingHeldForWarp == held) {
            return;
        }
        session.headingHeldForWarp = held;
        session.lockedHeading = Optional.empty();
    }

    /**
     * What a planetary interception can count on (ADR-0181): the acceleration her stick can ask along her bow at the
     * throttle, bounded by what her committed thrusters, admitted as for a burn along the bow, can push that way over
     * her mass. Damage, starved power, heat and a closed throttle all show here the tick they bite.
     *
     * @param ship the ship
     * @return m/s^2, empty before her first bound view
     */
    public java.util.OptionalDouble interceptAcceleration(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Session session = sessions.get(ship);
        BoundView bound = views.get(ship);
        if (bound == null) {
            return java.util.OptionalDouble.empty();
        }
        AssistGains gains = session == null ? AssistGains.STANDARD : session.gains;
        HelmThrottle throttle = session == null ? HelmThrottle.FULL : stickOf(session);
        double stick = gains.stickLinearMetresPerSecondSquared() * throttle.fraction();
        double massKg = bound.kinematics().mass().massKg();
        // Not her last solve's feasible set: at rest her demand is nil, and a spinal main engine is admitted only for a
        // demand along its axis, so the solve leaves her mains out. Her committed actuators are admitted as they would
        // be for a burn along the bow, the one the interception flies: health, power, heat lock and engine pips count.
        var feasibility = dev.voidcraft.model.propulsion.ActuatorFeasibility.reduce(
                propulsion.readOnlySamplesOf(ship), FlightController.FORWARD.scaled(massKg));
        double push = 0.0;
        for (var actuator : feasibility.feasible()) {
            double along = actuator.descriptor().thrustDirection().dot(FlightController.FORWARD);
            if (along > 0.0) {
                push += actuator.effectiveMaxThrustNewtons() * along;
            }
        }
        double thrust = massKg > 0.0 ? push / massKg : 0.0;
        return java.util.OptionalDouble.of(Math.max(0.0, Math.min(stick, thrust)));
    }

    /**
     * Lets go of a planetary interception (ADR-0181) because its orbit entry ended: crossed, cancelled or refused.
     * Not a command: the entry was the crew's order and this is its end, so it checks no token. Any other autopilot
     * mode, or none, is left as it is.
     *
     * @param ship the ship
     * @param tick the tick
     * @return whether an interception was released
     */
    public boolean releaseIntercept(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Session session = sessions.get(ship);
        if (session == null || session.autopilot.filter(run -> run.order().mode() == AutopilotMode.INTERCEPT)
                .isEmpty()) {
            return false;
        }
        release(session, AutopilotRelease.COMMANDED_OFF);
        session.intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 0.0, AssistFlags.HOVER, false);
        session.lockedHeading = Optional.empty();
        journalTransition(ship, tick, session, "helm:autopilot-intercept-ended");
        return true;
    }

    /**
     * Re-engages a planetary interception (ADR-0181) after a crossing that was prepared and then not made gave her the
     * stick back, under whichever token holds her Helm now: the course keeper's handover and a re-seated pilot both
     * change the token, and the order was the crew's. Not when nobody holds the Helm, and not when the crew let go of
     * the interception themselves (a key, All Stop, an emergency stop or switching it off): their stick is theirs.
     *
     * @param ship the ship
     * @param tokenId the token the orbit entry was ordered under, for the journal only
     * @param tick the tick
     * @return whether it is engaged now
     */
    public boolean resumeIntercept(ShipKey ship, long tokenId, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Session session = sessions.get(ship);
        if (session == null || session.token.isEmpty()) {
            return false;
        }
        if (session.autopilot.isPresent()) {
            return session.autopilot.get().order().mode() == AutopilotMode.INTERCEPT;
        }
        if (session.lastRelease.filter(cause -> cause != AutopilotRelease.CONTROL_LOST
                && cause != AutopilotRelease.SHIP_UNLOADED).isPresent()) {
            return false;
        }
        long live = session.token.get().id();
        session.autopilot = Optional.of(new AutopilotRun(AutopilotOrder.INTERCEPT, live, Optional.empty()));
        session.lockedHeading = Optional.empty();
        session.intent = new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(),
                Optional.empty(), 0.0, AssistFlags.HOVER, false);
        session.status = HelmStatus.UNDER_CONTROL;
        journalTransition(ship, tick, session, "helm:autopilot-intercept-resumed");
        return true;
    }

    /**
     * The Helm's throttle lever.
     *
     * @param ship the ship
     * @return the lever, full for a ship whose Helm has never been touched
     */
    public HelmThrottle throttleOf(ShipKey ship) {
        Session session = sessions.get(ship);
        return session == null ? HelmThrottle.FULL : session.throttle;
    }

    /**
     * The ship's autopilot as of its last step.
     *
     * @param ship the ship
     * @return the view, {@link AutopilotView#NEVER} for a ship whose autopilot has never engaged
     */
    public AutopilotView autopilotOf(ShipKey ship) {
        Session session = sessions.get(ship);
        if (session == null) {
            return AutopilotView.NEVER;
        }
        return session.autopilot
                .map(run -> run.view(session.lastRelease))
                .orElseGet(() -> AutopilotView.off(session.lastRelease));
    }

    /**
     * Replaces one ship's assist gains. Server-only configuration.
     *
     * @param ship the ship
     * @param gains the new gains
     */
    public void setGains(ShipKey ship, AssistGains gains) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(gains, "gains");
        sessionOf(ship).gains = gains;
    }

    /**
     * Computes each active ship's demand and feeds the Issue #12 allocator.
     *
     * @param directory the active set
     * @param tick the solving tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipDirectory directory, TickStamp tick) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(tick, "tick");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.HELM);
            try {
                observeHandle(ship);
                solveOne(ship, tick);
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Solves one ship. Public for tests and per-ship budgeting callers.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the demand that was submitted, or a named fault
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public HelmResult<AccelerationRequest> solveOne(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        HelmResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return HelmResult.unavailable(live.fault().orElseThrow());
        }
        Session session = sessionOf(ship.ship());
        BoundView bound = views.get(ship.ship());
        if (bound == null || !bound.handle().equals(ship)) {
            session.status = HelmStatus.ALLOCATOR_FAILED;
            journalTransition(ship.ship(), tick, session, "helm:allocator");
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.ALLOCATOR_FAILED, ship));
        }
        if (session.autopilot.isPresent()) {
            AutopilotRun run = session.autopilot.get();
            if (session.token.isEmpty() || session.token.get().id() != run.tokenId()) {
                // Engaged under a token that is no longer live. clearControl releases it on every
                // path that ends one; this is the net under that, not a second policy.
                release(session, AutopilotRelease.CONTROL_LOST);
            } else {
                // The autopilot moves the stick, and the stick is then flown exactly as a key's is:
                // same controller, same throttle, same allocator (ADR-0077).
                session.intent = run.step(bound.kinematics(), stickOf(session), session.gains, fixes,
                        propulsion.solutionOf(ship.ship()), tick);
            }
        }
        // A helm nobody holds asks for nothing — unless the ship was carrying her own weight when
        // the pilot let go, in which case she holds station (clearControl) rather than falling.
        boolean unflown = session.token.isEmpty() && !session.intent.assists().hover()
                && !session.intent.assists().weightSupport();
        AccelerationRequest demand = unflown
                ? AccelerationRequest.ZERO
                : onSwivels(ship.ship(), session, bound.kinematics())
                ? SwivelFlight.demand(session.intent, bound.kinematics(), stickOf(session).fraction(),
                        way -> propulsion.swivelThrustNewtons(ship.ship(), way) / bound.kinematics().mass().massKg())
                : FlightController.demand(session.intent, bound.kinematics(), session.gains,
                        session.lockedHeading, stickOf(session).fraction(),
                        // The autopilot plans its vertical on FINE's climb rate (AutopilotGuidance), so it is
                        // flown on that law whatever the pilot's keys use (ADR-0064 Amendment 1).
                        session.autopilot.isPresent() ? HoverVertical.FINE : session.vertical,
                        liftCapacity(ship.ship(), bound.kinematics()), corridorFloor(ship.ship(), session));
        if (session.headingHeldForWarp) {
            demand = new AccelerationRequest(demand.linearMetresPerSecondSquared(), ModelVector.ZERO,
                    demand.supportMetresPerSecondSquared());
        }
        var submitted = propulsionCommands.requestAcceleration(
                PropulsionCommandOrigin.SERVER, ship, demand);
        if (!submitted.isAvailable()) {
            session.status = HelmStatus.ALLOCATOR_FAILED;
            journalTransition(ship.ship(), tick, session, "helm:allocator");
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.ALLOCATOR_FAILED, ship));
        }
        return HelmResult.of(demand);
    }

    /**
     * Flies a ship by {@link SwivelFlight} in space, for as long as a swivel engine of hers works, or stops doing so
     * (ADR-0197). No ship is flown that way unless a scenario asks for it here.
     *
     * @param ship the ship
     * @param on whether she is
     */
    public void flyOnSwivels(ShipKey ship, boolean on) {
        Objects.requireNonNull(ship, "ship");
        if (on) {
            swivelFlown.add(ship);
        } else {
            swivelFlown.remove(ship);
        }
    }

    private boolean onSwivels(ShipKey ship, Session session, ShipKinematics kinematics) {
        return swivelFlown.contains(ship)
                && session.autopilot.isEmpty()
                && SwivelFlight.flies(session.intent)
                && FlightEnvironment.of(kinematics.frame().dimension()) == FlightEnvironment.SPACE
                && propulsion.swivelsWork(ship);
    }

    /**
     * How hard, in m/s², the actuators her last propulsion solve found feasible can push her along the world's up:
     * the capacity a full-power climb keeps a share of in reserve for attitude (ADR-0064 Amendment 1). Infinite before
     * her first solve, when it is not known.
     */
    private double liftCapacity(ShipKey ship, ShipKinematics kinematics) {
        return propulsion.solutionOf(ship)
                .map(solution -> AutopilotGuidance.achievableAcceleration(solution,
                        kinematics.frame().toModel(new WorldVector(0.0, 1.0, 0.0)), kinematics.mass().massKg()))
                .orElse(Double.POSITIVE_INFINITY);
    }

    /**
     * Rebuilds dirty authority snapshots from the latest propulsion solutions.
     *
     * @param directory the active set
     * @param tick the committing tick
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commitAuthority(ShipDirectory directory, TickStamp tick) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(tick, "tick");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.HELM);
            try {
                Session session = sessionOf(ship.ship());
                ControlAuthoritySnapshot next = snapshotOf(ship, session, tick);
                if (session.authority.isEmpty() || materiallyChanged(session.authority.get(), next)) {
                    session.authoritySequence++;
                    session.authority = Optional.of(new ControlAuthoritySnapshot(
                            next.ship(),
                            next.tick(),
                            session.authoritySequence,
                            next.status(),
                            next.outcome(),
                            next.allocatorFault(),
                            next.requested(),
                            next.achieved(),
                            next.residual(),
                            next.saturated(),
                            next.feasibleCount(),
                            next.excludedCount(),
                            next.exclusions(),
                            next.assists(),
                            next.tokenId()));
                    session.authorityDirty = true;
                    journalTransition(ship.ship(), tick, session, "helm:authority");
                }
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Records a high-rate kinematics sample from an accepted P1 frame.
     *
     * @param kinematics the accepted observation
     * @return the sample
     */
    @CalledIn(TickPhase.P1_INGEST_PHYSICS_RESULTS)
    public KinematicsSample recordKinematics(ShipKinematics kinematics) {
        Objects.requireNonNull(kinematics, "kinematics");
        Session session = sessionOf(kinematics.ship().ship());
        session.kinematicsSequence++;
        KinematicsSample sample = new KinematicsSample(
                kinematics.ship().ship(),
                kinematics.sourceTick(),
                session.kinematicsSequence,
                kinematics.frame().worldAnchor(),
                kinematics.frame().rotation(),
                kinematics.linearVelocityMetresPerSecond(),
                kinematics.angularVelocityRadiansPerSecond());
        session.lastSample = Optional.of(sample);
        session.kinematicsDirty = true;
        return sample;
    }

    /**
     * The live token, if any.
     *
     * @param ship the ship
     * @return the token
     */
    public Optional<ControlToken> tokenOf(ShipKey ship) {
        return Optional.ofNullable(sessions.get(ship)).flatMap(session -> session.token);
    }

    /**
     * The last admitted intent, idle when none.
     *
     * @param ship the ship
     * @return the intent
     */
    public HelmIntent intentOf(ShipKey ship) {
        Session session = sessions.get(ship);
        return session == null ? HelmIntent.IDLE : session.intent;
    }

    /**
     * The last committed authority snapshot.
     *
     * @param ship the ship
     * @return the snapshot
     */
    public Optional<ControlAuthoritySnapshot> authorityOf(ShipKey ship) {
        return Optional.ofNullable(sessions.get(ship)).flatMap(session -> session.authority);
    }

    /**
     * The latest accepted kinematics sample.
     *
     * @param ship the ship
     * @return the sample
     */
    public Optional<KinematicsSample> lastSample(ShipKey ship) {
        return Optional.ofNullable(sessions.get(ship)).flatMap(session -> session.lastSample);
    }

    /**
     * Whether the authority snapshot changed since the last projection consumed it.
     *
     * @param ship the ship
     * @return true when a projector should emit a durable delta
     */
    public boolean authorityDirty(ShipKey ship) {
        Session session = sessions.get(ship);
        return session != null && session.authorityDirty;
    }

    /**
     * Marks the authority snapshot clean after a projector consumed it.
     *
     * @param ship the ship
     */
    public void markAuthorityProjected(ShipKey ship) {
        Session session = sessions.get(ship);
        if (session != null) {
            session.authorityDirty = false;
        }
    }

    /**
     * Whether a new kinematics sample arrived since the last projection consumed it.
     *
     * @param ship the ship
     * @return true when a projector should emit a high-rate sample
     */
    public boolean kinematicsDirty(ShipKey ship) {
        Session session = sessions.get(ship);
        return session != null && session.kinematicsDirty;
    }

    /**
     * Marks the kinematics sample clean after a projector consumed it.
     *
     * @param ship the ship
     */
    public void markKinematicsProjected(ShipKey ship) {
        Session session = sessions.get(ship);
        if (session != null) {
            session.kinematicsDirty = false;
        }
    }

    /**
     * The current session status.
     *
     * @param ship the ship
     * @return the status, {@code IDLE} when none
     */
    public HelmStatus statusOf(ShipKey ship) {
        Session session = sessions.get(ship);
        return session == null ? HelmStatus.IDLE : session.status;
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        lifecycle.put(key, transition.to());
        if (transition.runsLifecycleFence()) {
            views.remove(key);
            Session session = sessionOf(key);
            clearControl(session, HelmStatus.UNLOADED);
            session.lastSample = Optional.empty();
            session.authoritySequence++;
            session.authority = Optional.of(new ControlAuthoritySnapshot(
                    key,
                    transition.tick(),
                    Math.max(1L, session.authoritySequence),
                    HelmStatus.UNLOADED,
                    Optional.empty(),
                    Optional.empty(),
                    Wrench.ZERO,
                    Wrench.ZERO,
                    Wrench.ZERO,
                    false,
                    0,
                    0,
                    ActuatorExclusionSummary.EMPTY,
                    AssistFlags.NONE,
                    Optional.empty()));
            session.authorityDirty = true;
            journalTransition(key, transition.tick(), session, "helm:unload");
        }
        if (transition.to() == ShipLifecycleState.ACTIVE) {
            Session session = sessions.get(key);
            if (session != null && session.status == HelmStatus.UNLOADED) {
                session.status = HelmStatus.IDLE;
                journalTransition(key, transition.tick(), session, "helm:reload");
            }
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            liveHandles.remove(key);
            lifecycle.remove(key);
            views.remove(key);
            sessions.remove(key);
            swivelFlown.remove(key);
        }
    }

    private static List<ShipHandle> activeInKeyOrder(ShipDirectory directory) {
        List<ShipHandle> ships = new ArrayList<>(directory.activeShips());
        ships.sort(Comparator.comparingLong(ship -> ship.ship().value()));
        return ships;
    }

    private void observeHandle(ShipHandle ship) {
        ShipHandle known = liveHandles.get(ship.ship());
        if (known == null || ship.epoch().isAfter(known.epoch())) {
            liveHandles.put(ship.ship(), ship);
        }
    }

    private HelmResult<ShipHandle> requireLive(ShipHandle ship) {
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.SHIP_UNKNOWN, ship));
        }
        if (!live.equals(ship)) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.EPOCH_SUPERSEDED, ship));
        }
        return HelmResult.of(live);
    }

    private HelmResult<ShipHandle> requireActive(ShipHandle ship) {
        ShipLifecycleState state = lifecycle.get(ship.ship());
        if (state != null && state != ShipLifecycleState.ACTIVE) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.SHIP_UNLOADED, ship));
        }
        Session session = sessions.get(ship.ship());
        if (session != null && session.status == HelmStatus.UNLOADED) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.SHIP_UNLOADED, ship));
        }
        return HelmResult.of(ship);
    }

    private Session sessionOf(ShipKey ship) {
        return sessions.computeIfAbsent(ship, key -> new Session());
    }

    private HelmResult<Session> requireHolder(ShipHandle ship, ActorKey actor, long tokenId) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(actor, "actor");
        HelmResult<ShipHandle> live = requireLive(ship);
        if (!live.isAvailable()) {
            return HelmResult.unavailable(live.fault().orElseThrow());
        }
        HelmResult<ShipHandle> active = requireActive(ship);
        if (!active.isAvailable()) {
            return HelmResult.unavailable(active.fault().orElseThrow());
        }
        Session session = sessionOf(ship.ship());
        if (session.token.isEmpty()) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NO_CONTROL_TOKEN, ship));
        }
        if (session.token.get().id() != tokenId) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.TOKEN_MISMATCH, ship));
        }
        if (!session.token.get().holder().equals(actor)) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.NOT_TOKEN_HOLDER, ship));
        }
        return HelmResult.of(session);
    }

    private static boolean centred(HelmIntent intent) {
        return intent.translation().length() == 0.0 && intent.rotation().length() == 0.0;
    }

    private static void release(Session session, AutopilotRelease cause) {
        if (session.autopilot.isPresent()) {
            session.autopilot = Optional.empty();
            session.lastRelease = Optional.of(cause);
        }
    }

    private static void clearControl(Session session, HelmStatus status) {
        // The autopilot flies on the authority of the token it was engaged under, and ends with it.
        release(session, status == HelmStatus.UNLOADED
                ? AutopilotRelease.SHIP_UNLOADED
                : AutopilotRelease.CONTROL_LOST);
        session.token = Optional.empty();
        // A pilot who walks away from a ship in the air leaves her holding station — stick centred,
        // velocity damped, weight carried — not falling out of the sky because a lease ended. A ship
        // that was never carrying her weight (on the ground, or never flown) stays idle.
        session.intent = session.intent.assists().hover() ? HelmIntent.HOLD
                : session.intent.assists().weightSupport() ? HelmIntent.FIGHTER_HOLD : HelmIntent.IDLE;
        session.lastSequence = 0L;
        session.lastAdmittedTick = Optional.empty();
        session.submitsThisTick = 0;
        session.lockedHeading = Optional.empty();
        session.status = status;
    }

    private ControlAuthoritySnapshot snapshotOf(ShipHandle ship, Session session, TickStamp tick) {
        Optional<PropulsionFaultCode> allocatorFault =
                propulsion.lastSolveFault(ship.ship()).map(PropulsionFault::code);
        if (allocatorFault.isPresent()) {
            session.status = HelmStatus.ALLOCATOR_FAILED;
            return new ControlAuthoritySnapshot(
                    ship.ship(),
                    tick,
                    Math.max(1L, session.authoritySequence),
                    HelmStatus.ALLOCATOR_FAILED,
                    Optional.empty(),
                    allocatorFault,
                    Wrench.ZERO,
                    Wrench.ZERO,
                    Wrench.ZERO,
                    false,
                    0,
                    0,
                    ActuatorExclusionSummary.EMPTY,
                    session.intent.assists(),
                    session.token.map(ControlToken::id));
        }
        Optional<PropulsionSolution> solution = propulsion.solutionOf(ship.ship())
                .filter(item -> item.tick().equals(tick) && item.ship().equals(ship));
        Optional<AllocationOutcome> outcome = solution.map(item -> item.allocation().outcome());
        Wrench requested = solution.map(item -> item.allocation().requested()).orElse(Wrench.ZERO);
        Wrench achieved = solution.map(item -> item.allocation().achieved()).orElse(Wrench.ZERO);
        Wrench residual = solution.map(item -> item.allocation().residual()).orElse(Wrench.ZERO);
        boolean saturated = solution.map(item -> !item.allocation().saturatedKeys().isEmpty()).orElse(false);
        int feasible = solution.map(item -> item.feasibility().feasible().size()).orElse(0);
        int excluded = solution.map(item -> item.feasibility().exclusions().size()).orElse(0);
        ActuatorExclusionSummary exclusions = solution
                .map(item -> ActuatorExclusionSummary.tally(item.feasibility().exclusions()))
                .orElse(ActuatorExclusionSummary.EMPTY);
        HelmStatus status = session.status;
        if (session.token.isPresent() && solution.isPresent()) {
            status = statusFrom(solution.get(), session);
            session.status = status;
        }
        return new ControlAuthoritySnapshot(
                ship.ship(),
                tick,
                Math.max(1L, session.authoritySequence),
                status,
                outcome,
                // A fresh fault took the early return above; this ship's is empty here even if
                // status still reads a carried-over ALLOCATOR_FAILED from a tick this session
                // could not re-derive a status for (no token, or no solution yet).
                Optional.empty(),
                requested,
                achieved,
                residual,
                saturated,
                feasible,
                excluded,
                exclusions,
                session.intent.assists(),
                session.token.map(ControlToken::id));
    }

    private static HelmStatus statusFrom(PropulsionSolution solution, Session session) {
        if (session.intent.emergencyStop()) {
            return HelmStatus.EMERGENCY_STOP;
        }
        boolean powerStarved = solution.feasibility().exclusions().containsValue(
                ActuatorExclusionReason.POWER_STARVED);
        if (powerStarved && solution.allocation().outcome() != AllocationOutcome.ACHIEVED) {
            return HelmStatus.POWER_STARVED;
        }
        return switch (solution.allocation().outcome()) {
            case ACHIEVED -> HelmStatus.ACHIEVED;
            case SATURATED -> HelmStatus.SATURATED;
            case INFEASIBLE -> HelmStatus.INFEASIBLE;
        };
    }

    private static boolean materiallyChanged(ControlAuthoritySnapshot before, ControlAuthoritySnapshot after) {
        return before.status() != after.status()
                || !before.outcome().equals(after.outcome())
                || before.saturated() != after.saturated()
                || wrenchClassChanged(before.requested(), after.requested())
                || wrenchClassChanged(before.achieved(), after.achieved())
                || wrenchClassChanged(before.residual(), after.residual())
                || before.feasibleCount() != after.feasibleCount()
                || before.excludedCount() != after.excludedCount()
                || !before.exclusions().equals(after.exclusions())
                || !before.assists().equals(after.assists())
                || !before.tokenId().equals(after.tokenId());
    }

    /**
     * Whether a wrench changed by more than a coarse threshold, per ADR-0015 Decision D5's
     * "coarse-grained, not exact-equality" rule for this replication class.
     *
     * <p>Compares the vector difference, not the difference of magnitudes: a full-deflection stick
     * reversed to the opposite axis at the same magnitude (Forward to Back, Port to Starboard) is a
     * material change a magnitude-only comparison would miss entirely, and {@code requested}/
     * {@code achieved} exist specifically so the console can show which way thrust is pushing — a
     * stale direction on an unchanged-looking magnitude is exactly the failure this guards against.
     */
    private static boolean wrenchClassChanged(Wrench before, Wrench after) {
        return before.forceNewtons().minus(after.forceNewtons()).length() > 1.0
                || before.torqueNewtonMetres().minus(after.torqueNewtonMetres()).length() > 1.0;
    }

    private void journalTransition(ShipKey ship, TickStamp tick, Session session, String cause) {
        if (journal.isEmpty()) {
            return;
        }
        JournalKey now = new JournalKey(
                session.status,
                session.token.map(ControlToken::id).orElse(0L),
                session.intent.assists(),
                session.autopilot.map(run -> run.order().mode()).orElse(AutopilotMode.OFF));
        if (now.equals(session.lastJournaled)) {
            return;
        }
        session.lastJournaled = now;
        long sequence = session.journalSequence + 1L;
        session.journalSequence = sequence;
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.HELM_CONTROL,
                cause,
                InvalidationTopic.HELM_STATE,
                Optional.empty(),
                Optional.empty(),
                0L,
                sequence,
                new CausalOutcome.HelmControl(session.status, session.token.isPresent(), session.lastSequence),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                severityOf(session.status)));
    }

    private static CausalSeverity severityOf(HelmStatus status) {
        return switch (status) {
            case SATURATED, INFEASIBLE, POWER_STARVED, ALLOCATOR_FAILED, DISCONNECTED, UNLOADED
                    -> CausalSeverity.WARNING;
            default -> CausalSeverity.INFO;
        };
    }

    private record BoundView(ShipHandle handle, ShipKinematics kinematics) {
    }

    private record JournalKey(HelmStatus status, long tokenId, AssistFlags assists, AutopilotMode autopilot) {
    }

    private static final class Session {
        private Optional<ControlToken> token = Optional.empty();
        private HelmIntent intent = HelmIntent.IDLE;
        private long lastSequence;
        private Optional<TickStamp> lastAdmittedTick = Optional.empty();
        private int submitsThisTick;
        private static final int MAX_SUBMITS_PER_TICK = 8;
        private Optional<WorldVector> lockedHeading = Optional.empty();
        /** The warp drive is swinging her onto her lane, so nothing the Helm asks may turn her. */
        private boolean headingHeldForWarp;
        private AssistGains gains = AssistGains.STANDARD;
        private HelmStatus status = HelmStatus.IDLE;
        private Optional<ControlAuthoritySnapshot> authority = Optional.empty();
        private long authoritySequence;
        private boolean authorityDirty;
        private Optional<KinematicsSample> lastSample = Optional.empty();
        private long kinematicsSequence;
        private boolean kinematicsDirty;
        private long journalSequence;
        private JournalKey lastJournaled;
        private HelmThrottle throttle = HelmThrottle.FULL;
        private HoverVertical vertical = HoverVertical.FINE;
        private PowerDistribution power = PowerDistribution.BALANCED;
        private Optional<AutopilotRun> autopilot = Optional.empty();
        private Optional<AutopilotRelease> lastRelease = Optional.empty();
        /** An engagement whose lease was handed over this tick, waiting for its successor's token. */
        private Optional<AutopilotRun> handedOver = Optional.empty();
        private long handedOverAt = Long.MIN_VALUE;
    }
}
