package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.ENGINE_ROOM;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The ten-stage pipeline: identity, membership, rate, replay, shape, lifecycle, permission,
 * lease, context, target, application, coalescing, ordering, and the bounded audit.
 *
 * <p>Handlers here are recording stubs registered against the real command kinds. The point of
 * this suite is the pipeline; that the Helm and power handlers really move authoritative state is
 * {@link StationIntegrationTest}'s job.
 */
class StationCommandBusTest {

    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey CHIEF = new ActorKey(8);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey CHIEF_SESSION = new SessionKey(200, 1);
    private static final ComponentKey CONSUMER = new ComponentKey(42);

    private final StationRegistry registry = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private final StationPolicy policy = StationPolicy.standard();
    private final BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
    private StationProtocol protocol;
    private StationCommandBus bus;
    private RecordingHandler helm;
    private RecordingHandler priority;
    private RecordingHandler breaker;
    private StationDescriptor helmStation;
    private StationDescriptor engineering;
    private TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        protocol = new StationProtocol(
                registry, policy, StationPermissions.standard(), crew, Optional.of(journal));
        protocol.observe(SHIP);
        helmStation = registry.bind(
                SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        engineering = registry.bind(
                SHIP_KEY, StationRoles.ENGINEERING, ENGINE_ROOM, ControlSharing.SHARED, tick);
        crew.place(PILOT, BRIDGE);
        crew.place(CHIEF, ENGINE_ROOM);
        helm = new RecordingHandler(StationCommandKinds.HELM_SET_INTENT);
        priority = new RecordingHandler(StationCommandKinds.POWER_SET_PRIORITY);
        breaker = new RecordingHandler(StationCommandKinds.POWER_REQUEST_BREAKER);
        bus = new StationCommandBus(
                protocol, StationCommandKinds.registered(), Optional.of(journal));
        bus.register(helm);
        bus.register(priority);
        bus.register(breaker);
        // The pipeline tests below never submit a reactor command; these five exist only to
        // satisfy start()'s "every declared kind has a handler" invariant now that Issue #19
        // registers the reactor kinds too.
        bus.register(new RecordingHandler(StationCommandKinds.REACTOR_SCRAM));
        bus.register(new RecordingHandler(StationCommandKinds.REACTOR_SHUTDOWN));
        bus.register(new RecordingHandler(StationCommandKinds.REACTOR_RESTART));
        bus.register(new RecordingHandler(StationCommandKinds.REACTOR_FLUSH_COOLANT));
        bus.register(new RecordingHandler(StationCommandKinds.REACTOR_SET_TARGET));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_ALLOCATION));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_OVERCHARGE));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_FREQUENCY));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_REINFORCEMENT));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_COLOUR));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_ENABLED));
        bus.register(new RecordingHandler(StationCommandKinds.WEAPON_REQUEST_FIRE));
        bus.register(new RecordingHandler(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR));
        // Issue #129 declares the airlock cycle and the manual override; this suite submits
        // neither, so these stand in only to satisfy start()'s "every declared kind has a
        // handler" invariant, exactly as the door kind above does.
        bus.register(new RecordingHandler(StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK));
        bus.register(new RecordingHandler(StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE));
        // The pipeline tests below never submit a launcher or point-defense command; these two
        // exist only to satisfy start()'s "every declared kind has a handler" invariant now that
        // Issue #26 registers those two kinds too, exactly as the reactor/shield/weapon kinds do
        // above.
        bus.register(new RecordingHandler(StationCommandKinds.LAUNCHER_REQUEST_LAUNCH));
        bus.register(new RecordingHandler(StationCommandKinds.POINT_DEFENSE_SET_MODE));
        bus.register(new RecordingHandler(StationCommandKinds.SENSOR_SET_MODE));
        bus.register(new RecordingHandler(StationCommandKinds.TARGETING_SELECT));
        bus.register(new RecordingHandler(StationCommandKinds.EWAR_SET_MODE));
        bus.register(new RecordingHandler(StationCommandKinds.TARGETING_RELEASE));
        bus.register(new RecordingHandler(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE));
        bus.register(new RecordingHandler(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_MODE));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_STRENGTH));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_LENGTH));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_MODE_ALL));
        bus.register(new RecordingHandler(StationCommandKinds.AUTOMATION_REQUEST_EDIT));
        bus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_POLARIZATION));
        bus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER));
        bus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_STEALTH));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_TARGET));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_LOCK));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_ENERGIZE));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_ABORT));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SET_STANDBY));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_SITE));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_RECALL_CREW));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SCAN_SHIP));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_PATTERN_LOCK));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_INVOLUNTARY_ENERGIZE));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_RELEASE_BRIG));
        bus.register(new RecordingHandler(StationCommandKinds.COMMAND_AUTHORIZE_INVOLUNTARY));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SET_INHIBITOR));
        bus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_INHIBITOR));
        bus.register(new RecordingHandler(StationCommandKinds.DAMAGE_CONTROL_SET_INHIBITOR));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_REVOKE_COMMUNICATOR));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_REQUEST_WINDOW));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_ANSWER_TRANSPORT_WINDOW));
        bus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_WINDOW_POLICY));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SET_ENABLED));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_ACKNOWLEDGE_VACUUM));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_DEPLOYMENT));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_STATION));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_BEACON));
        bus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_EXTRACT_BEACON));
        bus.register(new RecordingHandler(StationCommandKinds.WEAPON_REQUEST_BARRAGE));
        bus.register(new RecordingHandler(StationCommandKinds.NAV_PLANET_TRANSITION));
        bus.register(new RecordingHandler(StationCommandKinds.WARP_HELM));
        bus.register(new RecordingHandler(StationCommandKinds.WARP_ENGINEERING));
        bus.register(new RecordingHandler(StationCommandKinds.WARP_COMMAND));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_SET_AUTO));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_SET_PRIORITY));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_SET_BEHAVIOR));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_LAUNCH));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_RECALL));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_RECALL_ALL));
        bus.register(new RecordingHandler(StationCommandKinds.COMMAND_RECALL_DRONES));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_ASSIGN_TASK));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_PAUSE));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_RESUME));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_FABRICATE));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_CANCEL_FABRICATION));
        bus.register(new RecordingHandler(StationCommandKinds.DRONE_SERVICE));
        bus.register(new RecordingHandler(StationCommandKinds.SENSOR_MARK_SUBSYSTEM));
        bus.register(new RecordingHandler(StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE));
        bus.register(new RecordingHandler(StationCommandKinds.SENSOR_SCAN_TARGET));
        bus.register(new RecordingHandler(StationCommandKinds.SENSOR_SET_SCAN_FOCUS));
        bus.register(new RecordingHandler(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_SWITCH));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_AUTO_LEVEL));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_GROUP));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_AUTO_CATCH));
        bus.register(new RecordingHandler(StationCommandKinds.NAV_INTERCEPT));
        bus.register(new RecordingHandler(StationCommandKinds.NAV_SET_ROUTE));
        bus.register(new RecordingHandler(StationCommandKinds.WEAPON_SET_ENGAGE_ALL));
        bus.register(new RecordingHandler(StationCommandKinds.VIEWSCREEN_REQUEST_VIEW));
        // Issue #283's Helm throttle and NAVIGATION kinds; the pipeline tests here submit none.
        bus.register(new RecordingHandler(StationCommandKinds.HELM_SET_THROTTLE));
        bus.register(new RecordingHandler(StationCommandKinds.HELM_SET_POWER_DISTRIBUTION));
        bus.register(new RecordingHandler(StationCommandKinds.HELM_SET_VERTICAL_MODE));
        bus.register(new RecordingHandler(StationCommandKinds.TARGETING_SET_TRACKS));
        bus.register(new RecordingHandler(StationCommandKinds.NAV_SET_AUTOPILOT));
        bus.register(new RecordingHandler(StationCommandKinds.NAV_SET_TARGET));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SELECT_TARGET));
        bus.register(new RecordingHandler(StationCommandKinds.TRACTOR_RELEASE_TARGET));
        bus.register(new RecordingHandler(StationCommandKinds.COMMAND_CLAIM_CONSOLE));
        // #976 declares Engineering's emergency power mode; this suite submits none.
        bus.register(new RecordingHandler(StationCommandKinds.POWER_SET_EMERGENCY_MODE));
        // ADR-0187 declares the Helm's SLIPSTREAM; this suite submits none.
        bus.register(new RecordingHandler(StationCommandKinds.NAV_SLIPSTREAM));
        bus.start();
        seat(PILOT_SESSION, PILOT, helmStation);
        seat(CHIEF_SESSION, CHIEF, engineering);
    }

    @Nested
    @DisplayName("startup invariant")
    class Startup {

        @Test
        @DisplayName("a declared kind with no handler fails startup, not a runtime outcome")
        void missingHandlerFailsStartup() {
            StationCommandBus incomplete =
                    new StationCommandBus(protocol, StationCommandKinds.registered());
            incomplete.register(new RecordingHandler(StationCommandKinds.HELM_SET_INTENT));
            IllegalStateException failure =
                    assertThrows(IllegalStateException.class, incomplete::start);
            assertTrue(failure.getMessage().contains("power.set_priority"));
        }

        @Test
        @DisplayName("commands cannot be admitted before start()")
        void submissionBeforeStart() {
            StationCommandBus unstarted =
                    new StationCommandBus(protocol, List.of());
            assertThrows(
                    IllegalStateException.class,
                    () -> unstarted.submit(helmEnvelope(PILOT_SESSION, 1L), tick));
        }
    }

    @Nested
    @DisplayName("stages 0 to 3, with authoritative state closed")
    class Submission {

        @Test
        @DisplayName("an unresolvable session allocates nothing")
        void forgedSessionAllocatesNothing() {
            CommandAcknowledgement refused = bus.submit(
                    helmEnvelope(new SessionKey(999, 1), 1L), tick);
            assertEquals(StationFaultCode.NOT_AUTHENTICATED, refused.reason().orElseThrow());
            assertEquals(0, bus.queueCount());
        }

        @Test
        @DisplayName("an envelope naming another ship is refused as a non-member, not as unknown")
        void wrongShipIsNotAnOracle() {
            ShipHandle other = new ShipHandle(new ShipKey(77), ShipEpoch.INITIAL);
            CommandEnvelope envelope = new CommandEnvelope(
                    PILOT_SESSION, 1L, StationCommandKinds.HELM_SET_INTENT, other,
                    helmStation.id(), CommandTarget.NONE,
                    new CommandPayload.HelmIntentPayload(stick()));
            assertEquals(
                    StationFaultCode.NOT_AUTHENTICATED,
                    bus.submit(envelope, tick).reason().orElseThrow());
        }

        @Test
        @DisplayName("a replayed and a delayed lower sequence both fail closed")
        void replayAndOutOfOrder() {
            assertEquals(CommandStatus.ACCEPTED, bus.submit(helmEnvelope(PILOT_SESSION, 5L), tick).status());
            assertEquals(
                    StationFaultCode.REPLAY_OR_SEQUENCE,
                    bus.submit(helmEnvelope(PILOT_SESSION, 5L), tick).reason().orElseThrow());
            assertEquals(
                    StationFaultCode.REPLAY_OR_SEQUENCE,
                    bus.submit(helmEnvelope(PILOT_SESSION, 3L), tick).reason().orElseThrow());
        }

        @Test
        @DisplayName("the per-tick submission budget refuses the ninth envelope")
        void rateLimited() {
            for (long sequence = 1; sequence <= policy.maxSubmissionsPerTick(); sequence++) {
                assertEquals(
                        CommandStatus.ACCEPTED,
                        bus.submit(helmEnvelope(PILOT_SESSION, sequence), tick).status());
            }
            assertEquals(
                    StationFaultCode.RATE_LIMITED,
                    bus.submit(helmEnvelope(PILOT_SESSION, 99L), tick).reason().orElseThrow());
        }

        @Test
        @DisplayName("a payload of the wrong shape for its kind is malformed")
        void malformedPayload() {
            CommandEnvelope wrong = new CommandEnvelope(
                    PILOT_SESSION, 1L, StationCommandKinds.HELM_SET_INTENT, SHIP,
                    helmStation.id(), CommandTarget.NONE,
                    new CommandPayload.BreakerPayload(true));
            assertEquals(
                    StationFaultCode.MALFORMED, bus.submit(wrong, tick).reason().orElseThrow());
        }

        @Test
        @DisplayName("a stale session's queued work is invalidated and its queue released")
        void staleSessionIsInvalidated() {
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            protocol.closeSession(PILOT_SESSION, tick);
            List<CommandAcknowledgement> acknowledged = bus.drain(tick);
            assertEquals(1, acknowledged.size());
            assertEquals(
                    StationFaultCode.LIFECYCLE_INVALIDATED, acknowledged.get(0).reason().orElseThrow());
            assertEquals(0, bus.queueCount());
        }
    }

    @Nested
    @DisplayName("coalescing and ordering")
    class Queueing {

        @Test
        @DisplayName("a newer desired state supersedes an older one in the same tick")
        void desiredStateCoalesces() {
            lease(PILOT_SESSION);
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            bus.submit(helmEnvelope(PILOT_SESSION, 2L), tick);
            List<CommandAcknowledgement> acknowledged = bus.drain(tick);
            assertEquals(
                    List.of(CommandStatus.SUPERSEDED, CommandStatus.APPLIED),
                    acknowledged.stream().map(CommandAcknowledgement::status).toList());
            assertEquals(1L, acknowledged.get(0).sequence());
            assertEquals(1, helm.applied.size());
            assertEquals(2L, helm.applied.get(0).envelope().sequence());
        }

        @Test
        @DisplayName("two desired states for different targets are two states, not one")
        void coalescingIsPerTarget() {
            lease(CHIEF_SESSION);
            bus.submit(priorityFor(CHIEF_SESSION, 1L, new ComponentKey(1)), tick);
            bus.submit(priorityFor(CHIEF_SESSION, 2L, new ComponentKey(2)), tick);
            List<CommandAcknowledgement> acknowledged = bus.drain(tick);
            assertEquals(2, acknowledged.size());
            assertTrue(acknowledged.stream().allMatch(CommandAcknowledgement::applied));
            assertEquals(2, priority.applied.size());
        }

        @Test
        @DisplayName("two desired states for the same target still coalesce")
        void coalescingStillCollapsesTheSameTarget() {
            lease(CHIEF_SESSION);
            bus.submit(priorityFor(CHIEF_SESSION, 1L, new ComponentKey(1)), tick);
            bus.submit(priorityFor(CHIEF_SESSION, 2L, new ComponentKey(1)), tick);
            List<CommandAcknowledgement> acknowledged = bus.drain(tick);
            assertEquals(
                    List.of(CommandStatus.SUPERSEDED, CommandStatus.APPLIED),
                    acknowledged.stream().map(CommandAcknowledgement::status).toList());
            assertEquals(1, priority.applied.size());
        }

        @Test
        @DisplayName("actions never coalesce: two breaker throws are two applications")
        void actionsDoNotCoalesce() {
            lease(CHIEF_SESSION);
            bus.submit(breakerEnvelope(CHIEF_SESSION, 1L, true), tick);
            bus.submit(breakerEnvelope(CHIEF_SESSION, 2L, false), tick);
            bus.drain(tick);
            assertEquals(2, breaker.applied.size());
        }

        @Test
        @DisplayName("a full action queue refuses new work and leaves the sequence resubmittable")
        void fullActionQueueRefusesWithoutBurningTheSequence() {
            // A queue bound below the submission budget, so the refusal is provably the queue's
            // and not the rate limiter's.
            StationPolicy shallow = new StationPolicy(100, 300, 8, 2, 16, 4, 64, java.util.Set.of());
            StationRegistry owned = new StationRegistry();
            StationProtocol bounded =
                    new StationProtocol(owned, shallow, StationPermissions.standard(), crew);
            bounded.observe(SHIP);
            StationDescriptor station = owned.bind(
                    SHIP_KEY, StationRoles.ENGINEERING, ENGINE_ROOM, ControlSharing.SHARED, tick);
            bounded.openSession(
                    CHIEF_SESSION, CHIEF, SHIP, station.id(), StationAccessMode.PHYSICAL, tick)
                    .orElseThrow();
            bounded.acquire(CHIEF_SESSION, tick).orElseThrow();
            RecordingHandler throwHandler =
                    new RecordingHandler(StationCommandKinds.POWER_REQUEST_BREAKER);
            StationCommandBus small = new StationCommandBus(
                    bounded, List.of(StationCommandKinds.POWER_REQUEST_BREAKER));
            small.register(throwHandler);
            small.start();

            for (long sequence = 1; sequence <= shallow.maxQueuedActions(); sequence++) {
                assertEquals(
                        CommandStatus.ACCEPTED,
                        small.submit(breakerAt(station, CHIEF_SESSION, sequence, true), tick)
                                .status());
            }
            assertEquals(
                    StationFaultCode.RATE_LIMITED,
                    small.submit(breakerAt(station, CHIEF_SESSION, 3L, true), tick)
                            .reason().orElseThrow());
            small.drain(tick);
            assertEquals(
                    CommandStatus.ACCEPTED,
                    small.submit(breakerAt(station, CHIEF_SESSION, 3L, true), tick).status());
        }

        @Test
        @DisplayName("both queues drain in one per-session sequence order")
        void drainOrderSpansBothQueues() {
            lease(CHIEF_SESSION);
            bus.submit(breakerEnvelope(CHIEF_SESSION, 1L, true), tick);
            bus.submit(priorityEnvelope(CHIEF_SESSION, 2L), tick);
            bus.submit(breakerEnvelope(CHIEF_SESSION, 3L, false), tick);
            List<CommandAcknowledgement> acknowledged = bus.drain(tick);
            assertEquals(
                    List.of(1L, 2L, 3L),
                    acknowledged.stream().map(CommandAcknowledgement::sequence).toList());
        }

        @Test
        @DisplayName("sequences from different sessions are never compared")
        void sessionsDoNotShareASequenceSpace() {
            lease(PILOT_SESSION);
            lease(CHIEF_SESSION);
            bus.submit(helmEnvelope(PILOT_SESSION, 900L), tick);
            assertEquals(
                    CommandStatus.ACCEPTED,
                    bus.submit(priorityEnvelope(CHIEF_SESSION, 1L), tick).status());
            List<CommandAcknowledgement> acknowledged = bus.drain(tick);
            assertEquals(2, acknowledged.size());
            assertTrue(acknowledged.stream().allMatch(CommandAcknowledgement::applied));
        }

        @Test
        @DisplayName("the supersession record is bounded and the overflow is a diagnostic count")
        void supersessionRecordIsBounded() {
            lease(PILOT_SESSION);
            StationPolicy narrow = new StationPolicy(100, 300, 64, 8, 2, 4, 64, java.util.Set.of());
            StationProtocol other = new StationProtocol(
                    registry, narrow, StationPermissions.standard(), crew);
            other.observe(SHIP);
            other.openSession(
                    PILOT_SESSION, PILOT, SHIP, helmStation.id(), StationAccessMode.PHYSICAL, tick);
            other.acquire(PILOT_SESSION, tick);
            StationCommandBus narrowBus =
                    new StationCommandBus(other, StationCommandKinds.registered());
            narrowBus.register(new RecordingHandler(StationCommandKinds.HELM_SET_INTENT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.POWER_SET_PRIORITY));
            narrowBus.register(new RecordingHandler(StationCommandKinds.POWER_REQUEST_BREAKER));
            narrowBus.register(new RecordingHandler(StationCommandKinds.REACTOR_SCRAM));
            narrowBus.register(new RecordingHandler(StationCommandKinds.REACTOR_SHUTDOWN));
            narrowBus.register(new RecordingHandler(StationCommandKinds.REACTOR_RESTART));
            narrowBus.register(new RecordingHandler(StationCommandKinds.REACTOR_FLUSH_COOLANT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.REACTOR_SET_TARGET));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_ALLOCATION));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_OVERCHARGE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_FREQUENCY));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_REINFORCEMENT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_COLOUR));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_ENABLED));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WEAPON_REQUEST_FIRE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR));
            narrowBus.register(
                    new RecordingHandler(StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK));
            narrowBus.register(
                    new RecordingHandler(StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.LAUNCHER_REQUEST_LAUNCH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.POINT_DEFENSE_SET_MODE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SENSOR_SET_MODE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TARGETING_SELECT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.EWAR_SET_MODE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TARGETING_RELEASE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_MODE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_STRENGTH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_LENGTH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_MODE_ALL));
            narrowBus.register(new RecordingHandler(StationCommandKinds.AUTOMATION_REQUEST_EDIT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_POLARIZATION));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_STEALTH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_TARGET));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_LOCK));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_ENERGIZE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_ABORT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SET_STANDBY));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_SITE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_RECALL_CREW));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SCAN_SHIP));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_PATTERN_LOCK));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_INVOLUNTARY_ENERGIZE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_RELEASE_BRIG));
            narrowBus.register(new RecordingHandler(StationCommandKinds.COMMAND_AUTHORIZE_INVOLUNTARY));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SET_INHIBITOR));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DEFENSE_SET_INHIBITOR));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DAMAGE_CONTROL_SET_INHIBITOR));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_REVOKE_COMMUNICATOR));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_REQUEST_WINDOW));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_ANSWER_TRANSPORT_WINDOW));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SHIELD_SET_WINDOW_POLICY));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SET_ENABLED));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_ACKNOWLEDGE_VACUUM));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_DEPLOYMENT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_STATION));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_SELECT_BEACON));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRANSPORTER_EXTRACT_BEACON));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WEAPON_REQUEST_BARRAGE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.NAV_PLANET_TRANSITION));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WARP_HELM));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WARP_ENGINEERING));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WARP_COMMAND));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_SET_AUTO));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_SET_PRIORITY));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_SET_BEHAVIOR));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_LAUNCH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_RECALL));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_RECALL_ALL));
            narrowBus.register(new RecordingHandler(StationCommandKinds.COMMAND_RECALL_DRONES));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_ASSIGN_TASK));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_PAUSE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_RESUME));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_FABRICATE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_CANCEL_FABRICATION));
            narrowBus.register(new RecordingHandler(StationCommandKinds.DRONE_SERVICE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SENSOR_MARK_SUBSYSTEM));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SENSOR_SCAN_TARGET));
            narrowBus.register(new RecordingHandler(StationCommandKinds.SENSOR_SET_SCAN_FOCUS));
            narrowBus.register(new RecordingHandler(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_SWITCH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SET_AUTO_LEVEL));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_GROUP));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_AUTO_CATCH));
            narrowBus.register(new RecordingHandler(StationCommandKinds.NAV_INTERCEPT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.NAV_SET_ROUTE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.WEAPON_SET_ENGAGE_ALL));
            narrowBus.register(new RecordingHandler(StationCommandKinds.VIEWSCREEN_REQUEST_VIEW));
            narrowBus.register(new RecordingHandler(StationCommandKinds.HELM_SET_THROTTLE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.HELM_SET_POWER_DISTRIBUTION));
            narrowBus.register(new RecordingHandler(StationCommandKinds.HELM_SET_VERTICAL_MODE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TARGETING_SET_TRACKS));
            narrowBus.register(new RecordingHandler(StationCommandKinds.NAV_SET_AUTOPILOT));
            narrowBus.register(new RecordingHandler(StationCommandKinds.NAV_SET_TARGET));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_SELECT_TARGET));
            narrowBus.register(new RecordingHandler(StationCommandKinds.TRACTOR_RELEASE_TARGET));
            narrowBus.register(new RecordingHandler(StationCommandKinds.COMMAND_CLAIM_CONSOLE));
            narrowBus.register(new RecordingHandler(StationCommandKinds.POWER_SET_EMERGENCY_MODE));
            // ADR-0187 declares the Helm's SLIPSTREAM; this suite submits none.
            narrowBus.register(new RecordingHandler(StationCommandKinds.NAV_SLIPSTREAM));
            narrowBus.start();
            for (long sequence = 1; sequence <= 6; sequence++) {
                narrowBus.submit(helmEnvelope(PILOT_SESSION, sequence), tick);
            }
            assertEquals(3L, narrowBus.collapsedSupersessions(PILOT_SESSION));
            assertEquals(2, narrowBus.drain(tick).stream()
                    .filter(ack -> ack.status() == CommandStatus.SUPERSEDED).count());
        }
    }

    @Nested
    @DisplayName("stages 5 to 10")
    class Validation {

        @Test
        @DisplayName("a role without the domain is refused before the lease is consulted")
        void permissionBeforeLease() {
            // The pilot holds no engineering lease either; NO_PERMISSION is what must surface.
            bus.submit(priorityEnvelope(PILOT_SESSION, 1L), tick);
            assertEquals(
                    StationFaultCode.NO_PERMISSION,
                    bus.drain(tick).get(0).reason().orElseThrow());
        }

        @Test
        @DisplayName("stage 5 refuses a superseded incarnation before any later stage runs")
        void supersededIncarnationIsRefusedAtStageFive() {
            lease(PILOT_SESSION);
            // submit compares only the ShipKey, so a client-supplied epoch reaches drain
            // unexamined; stage 5 is the only thing that looks at it. Without stage 5 this
            // envelope reaches a handler and applies against a dead incarnation.
            assertEquals(
                    CommandStatus.ACCEPTED,
                    bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick).status());
            protocol.observe(new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next()));
            assertEquals(
                    StationFaultCode.SHIP_NOT_LOADED,
                    bus.drain(tick).get(0).reason().orElseThrow());
            assertTrue(helm.applied.isEmpty(), "no handler may run against a superseded ship");
        }

        @Test
        @DisplayName("stage 5 refuses a fenced ship before any later stage runs")
        void fencedShipIsRefusedAtStageFive() {
            lease(PILOT_SESSION);
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            ShipHandle successor = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    SHIP, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            assertEquals(
                    StationFaultCode.SHIP_NOT_LOADED,
                    bus.drain(tick).get(0).reason().orElseThrow());
            assertTrue(helm.applied.isEmpty());
        }

        @Test
        @DisplayName("a permitted role with no lease is refused NO_CONTROL_LEASE")
        void leaseRequired() {
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            assertEquals(
                    StationFaultCode.NO_CONTROL_LEASE,
                    bus.drain(tick).get(0).reason().orElseThrow());
            assertTrue(helm.applied.isEmpty());
        }

        @Test
        @DisplayName("an expired lease stops admitting commands without any sweep having run")
        void expiredLeaseStopsAdmitting() {
            lease(PILOT_SESSION);
            TickStamp later = new TickStamp(tick.tick() + policy.leaseTimeoutTicks());
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), later);
            assertEquals(
                    StationFaultCode.NO_CONTROL_LEASE,
                    bus.drain(later).get(0).reason().orElseThrow());
        }

        @Test
        @DisplayName("walking away from the console fails the context stage")
        void contextRechecked() {
            lease(PILOT_SESSION);
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            crew.remove(PILOT);
            assertEquals(
                    StationFaultCode.WRONG_CONTEXT,
                    bus.drain(tick).get(0).reason().orElseThrow());
        }

        @Test
        @DisplayName("a target the handler cannot resolve is TARGET_UNAVAILABLE")
        void targetStage() {
            lease(CHIEF_SESSION);
            priority.targetFault = Optional.of(StationFault.of(
                    StationFaultCode.TARGET_UNAVAILABLE, SHIP_KEY, engineering.id()));
            bus.submit(priorityEnvelope(CHIEF_SESSION, 1L), tick);
            assertEquals(
                    StationFaultCode.TARGET_UNAVAILABLE,
                    bus.drain(tick).get(0).reason().orElseThrow());
            assertTrue(priority.applied.isEmpty());
        }

        @Test
        @DisplayName("a handler that refuses a resource is not acknowledged APPLIED")
        void resourceStage() {
            lease(CHIEF_SESSION);
            priority.applyFault = Optional.of(StationFault.of(
                    StationFaultCode.INSUFFICIENT_RESOURCE, SHIP_KEY, engineering.id()));
            bus.submit(priorityEnvelope(CHIEF_SESSION, 1L), tick);
            CommandAcknowledgement acknowledged = bus.drain(tick).get(0);
            assertEquals(CommandStatus.REJECTED, acknowledged.status());
            assertFalse(acknowledged.applied());
        }

        @Test
        @DisplayName("a lifecycle fence invalidates queued work for that ship")
        void fenceInvalidatesQueuedWork() {
            lease(PILOT_SESSION);
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            ShipHandle successor = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    SHIP, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            List<CommandAcknowledgement> invalidated = bus.invalidate(SHIP_KEY, tick);
            assertEquals(1, invalidated.size());
            assertEquals(
                    StationFaultCode.LIFECYCLE_INVALIDATED, invalidated.get(0).reason().orElseThrow());
            assertTrue(bus.drain(tick).isEmpty());
            assertTrue(helm.applied.isEmpty());
        }
    }

    @Nested
    @DisplayName("audit")
    class Audit {

        @Test
        @DisplayName("an applied command names the audit entry that carries its outcome")
        void appliedCommandIsLinked() {
            lease(PILOT_SESSION);
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            CommandAcknowledgement acknowledged = bus.drain(tick).get(0);
            assertEquals(CommandStatus.APPLIED, acknowledged.status());
            assertTrue(acknowledged.auditSequence() > 0L);
            CausalOutcome.StationCommand outcome = stationOutcomes().stream()
                    .filter(entry -> entry.kindId().equals(
                            StationCommandKinds.HELM_SET_INTENT.id()))
                    .findFirst()
                    .orElseThrow();
            assertEquals(CommandStatus.APPLIED, outcome.status());
            assertEquals(1L, outcome.sequence());
            assertTrue(outcome.leaseId() > 0L);
        }

        @Test
        @DisplayName("a refused command is audited with its reason, one entry per decision")
        void refusalIsAudited() {
            int rounds = 400;
            long lastAudit = 0L;
            for (int round = 0; round < rounds; round++) {
                tick = tick.next();
                bus.submit(helmEnvelope(PILOT_SESSION, round + 1L), tick);
                lastAudit = bus.drain(tick).get(0).auditSequence();
            }
            assertTrue(stationOutcomes().stream()
                    .anyMatch(outcome -> outcome.reason()
                            .filter(StationFaultCode.NO_CONTROL_LEASE::equals).isPresent()));
            assertEquals(
                    rounds,
                    lastAudit,
                    "the audit sequence must advance once per terminal decision");
            assertTrue(
                    journal.detailCount() <= CausalJournalLimits.patrol().globalDetail(),
                    "the audit journal must stay inside its declared bound");
            assertEquals(0L, journal.droppedFacts());
        }

        @Test
        @DisplayName("one decision appends exactly one audit entry, not a burst under one sequence")
        void oneDecisionAppendsOneEntry() {
            // The journal enforces its own retention, so "it stayed inside its bound" proves
            // nothing about this bus — a bus appending twenty entries per command would pass it,
            // and so would an audit-sequence check, because a burst can share one sequence. The
            // per-tick append list is the only view that counts what was actually written.
            tick = tick.next();
            bus.submit(helmEnvelope(PILOT_SESSION, 1L), tick);
            bus.drain(tick);
            assertEquals(
                    1,
                    journal.currentTickEntries().stream()
                            .filter(entry -> entry.kind() == CausalKind.STATION_COMMAND)
                            .count(),
                    "a refusal is one audit entry");

            lease(PILOT_SESSION);
            tick = tick.next();
            bus.submit(helmEnvelope(PILOT_SESSION, 2L), tick);
            bus.drain(tick);
            assertEquals(
                    1,
                    journal.currentTickEntries().stream()
                            .filter(entry -> entry.kind() == CausalKind.STATION_COMMAND
                                    && entry.outcome() instanceof CausalOutcome.StationCommand outcome
                                    && outcome.kindId().equals(
                                            StationCommandKinds.HELM_SET_INTENT.id()))
                            .count(),
                    "an application is one audit entry");
        }

        @Test
        @DisplayName("an unauthenticated submission writes nothing into any ship's journal")
        void forgedSubmissionsAreNotAudited() {
            int before = journal.detailCount();
            for (int attempt = 0; attempt < 50; attempt++) {
                bus.submit(helmEnvelope(new SessionKey(900 + attempt, 1), 1L), tick);
            }
            assertEquals(before, journal.detailCount());
        }
    }

    private List<CausalOutcome.StationCommand> stationOutcomes() {
        List<CausalOutcome.StationCommand> outcomes = new ArrayList<>();
        for (CausalEntry entry : journal.details(SHIP_KEY)) {
            if (entry.kind() == CausalKind.STATION_COMMAND
                    && entry.outcome() instanceof CausalOutcome.StationCommand outcome) {
                outcomes.add(outcome);
            }
        }
        return outcomes;
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, SHIP, station.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
    }

    private void lease(SessionKey key) {
        protocol.acquire(key, tick).orElseThrow();
    }

    private CommandEnvelope helmEnvelope(SessionKey session, long sequence) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.HELM_SET_INTENT, SHIP, helmStation.id(),
                CommandTarget.NONE, new CommandPayload.HelmIntentPayload(stick()));
    }

    private CommandEnvelope priorityFor(SessionKey session, long sequence, ComponentKey consumer) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.POWER_SET_PRIORITY, SHIP, engineering.id(),
                new CommandTarget.OnComponent(consumer),
                new CommandPayload.PowerPriorityPayload(PowerPriority.HIGH));
    }

    private CommandEnvelope priorityEnvelope(SessionKey session, long sequence) {
        StationDescriptor station = session.equals(PILOT_SESSION) ? helmStation : engineering;
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.POWER_SET_PRIORITY, SHIP, station.id(),
                new CommandTarget.OnComponent(CONSUMER),
                new CommandPayload.PowerPriorityPayload(PowerPriority.HIGH));
    }

    private CommandEnvelope breakerEnvelope(SessionKey session, long sequence, boolean closed) {
        return breakerAt(engineering, session, sequence, closed);
    }

    private static CommandEnvelope breakerAt(
            StationDescriptor station, SessionKey session, long sequence, boolean closed) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.POWER_REQUEST_BREAKER, SHIP,
                station.id(), new CommandTarget.OnComponent(CONSUMER),
                new CommandPayload.BreakerPayload(closed));
    }

    private static HelmIntent stick() {
        return new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    /** A handler that records what reached it and can be told to refuse a stage. */
    private static final class RecordingHandler implements StationCommandHandler {

        private final StationCommandKind kind;
        private final List<AdmittedCommand> applied = new ArrayList<>();
        private Optional<StationFault> targetFault = Optional.empty();
        private Optional<StationFault> applyFault = Optional.empty();

        private RecordingHandler(StationCommandKind kind) {
            this.kind = kind;
        }

        @Override
        public StationCommandKind kind() {
            return kind;
        }

        @Override
        public boolean accepts(CommandPayload payload, CommandTarget target) {
            if (payload instanceof CommandPayload.HelmIntentPayload) {
                return kind.equals(StationCommandKinds.HELM_SET_INTENT)
                        && target instanceof CommandTarget.None;
            }
            if (payload instanceof CommandPayload.PowerPriorityPayload) {
                return kind.equals(StationCommandKinds.POWER_SET_PRIORITY)
                        && target instanceof CommandTarget.OnComponent;
            }
            return kind.equals(StationCommandKinds.POWER_REQUEST_BREAKER)
                    && target instanceof CommandTarget.OnComponent;
        }

        @Override
        public Optional<StationFault> resolveTarget(AdmittedCommand command) {
            return targetFault;
        }

        @Override
        public Optional<StationFault> apply(AdmittedCommand command) {
            if (applyFault.isPresent()) {
                return applyFault;
            }
            applied.add(command);
            return Optional.empty();
        }
    }
}
