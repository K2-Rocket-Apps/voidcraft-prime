package dev.voidcraft.application.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.station.AdmittedCommand;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationCommandHandler;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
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
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The P0/P3 driver: fence before admit, expire before validate.
 */
class StationTickDriverTest {

    private static final ShipKey SHIP_KEY = new ShipKey(1);
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
    private static final BlockCell BRIDGE = new BlockCell(0, 0, 0);
    private static final ActorKey PILOT = new ActorKey(7);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);

    private final StationRegistry stations = new StationRegistry();
    private final ShipProximityPort atTheConsole =
            query -> ShipResult.of(ProximityVerdict.WITHIN);
    private final StationPolicy policy = StationPolicy.standard();
    private final BoundedCausalJournal journal =
            new BoundedCausalJournal(CausalJournalLimits.patrol());
    private final RecordingHandler handler =
            new RecordingHandler(StationCommandKinds.HELM_SET_INTENT);
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTickDriver driver;
    private StationDescriptor helm;
    private TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        protocol = new StationProtocol(
                stations, policy, StationPermissions.standard(), atTheConsole);
        bus = new StationCommandBus(
                protocol, List.of(StationCommandKinds.HELM_SET_INTENT), Optional.of(journal));
        bus.register(handler);
        bus.start();
        driver = new StationTickDriver(protocol, bus);
        driver.bind(new StubDirectory(SHIP));
        helm = stations.bind(SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        protocol.openSession(
                PILOT_SESSION, PILOT, SHIP, helm.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
    }

    @Test
    @DisplayName("P3 drains an admitted command")
    void drainsAdmittedCommands() {
        bus.submit(envelope(1L), tick);
        List<CommandAcknowledgement> acknowledged = driver.ingest(tick);
        assertEquals(1, acknowledged.size());
        assertEquals(CommandStatus.APPLIED, acknowledged.get(0).status());
    }

    @Test
    @DisplayName("expiry runs before validation, so a lapsed lease admits nothing that tick")
    void expiryPrecedesValidation() {
        TickStamp later = new TickStamp(tick.tick() + policy.leaseTimeoutTicks());
        bus.submit(envelope(1L), later);
        List<CommandAcknowledgement> acknowledged = driver.ingest(later);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE, acknowledged.get(0).reason().orElseThrow());
        assertTrue(handler.applied.isEmpty());
        assertEquals(0, protocol.leaseCount());
    }

    @Test
    @DisplayName("a P0 fence invalidates queued work and reports it at the head of P3")
    void fenceInvalidatesBeforeAdmit() {
        bus.submit(envelope(1L), tick);
        ShipHandle successor = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());
        driver.onLifecycleTransition(new ShipLifecycleTransition(
                SHIP, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
        assertEquals(1, driver.pendingFenceAcknowledgements().size());
        List<CommandAcknowledgement> acknowledged = driver.ingest(tick);
        assertEquals(
                StationFaultCode.LIFECYCLE_INVALIDATED, acknowledged.get(0).reason().orElseThrow());
        assertTrue(handler.applied.isEmpty());
        assertTrue(driver.pendingFenceAcknowledgements().isEmpty());
        assertEquals(0, protocol.leaseCount());
    }

    @Test
    @DisplayName("retirement releases the bus's audit counter for that ship")
    void retirementReleasesAuditState() {
        bus.submit(envelope(1L), tick);
        driver.ingest(tick);
        assertEquals(1, bus.auditedShipCount());
        ShipHandle quiescing = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());
        driver.onLifecycleTransition(new ShipLifecycleTransition(
                SHIP, quiescing, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
        ShipHandle suspended = new ShipHandle(SHIP_KEY, quiescing.epoch().next());
        driver.onLifecycleTransition(new ShipLifecycleTransition(
                quiescing, suspended, ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED,
                LifecycleReason.PERSISTENCE_ACKNOWLEDGED, tick));
        ShipHandle retired = new ShipHandle(SHIP_KEY, suspended.epoch().next());
        driver.onLifecycleTransition(new ShipLifecycleTransition(
                suspended, retired, ShipLifecycleState.SUSPENDED, ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED, tick));
        assertEquals(0, bus.auditedShipCount());
        assertEquals(0, protocol.sessionCount());
    }

    @Test
    @DisplayName("a session that goes quiet is timed out by the P3 sweep")
    void sweepClosesQuietSessions() {
        tick = new TickStamp(tick.tick() + policy.sessionTimeoutTicks());
        driver.ingest(tick);
        assertEquals(0, protocol.sessionCount());
    }

    private CommandEnvelope envelope(long sequence) {
        return new CommandEnvelope(
                PILOT_SESSION, sequence, StationCommandKinds.HELM_SET_INTENT, SHIP, helm.id(),
                CommandTarget.NONE,
                new CommandPayload.HelmIntentPayload(new HelmIntent(
                        new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(),
                        Optional.empty(), 1.0, AssistFlags.NONE, false)));
    }

    private static final class RecordingHandler implements StationCommandHandler {

        private final StationCommandKind kind;
        private final List<AdmittedCommand> applied = new ArrayList<>();

        private RecordingHandler(StationCommandKind kind) {
            this.kind = kind;
        }

        @Override
        public StationCommandKind kind() {
            return kind;
        }

        @Override
        public boolean accepts(CommandPayload payload, CommandTarget target) {
            return payload instanceof CommandPayload.HelmIntentPayload
                    && target instanceof CommandTarget.None;
        }

        @Override
        public Optional<StationFault> apply(AdmittedCommand command) {
            applied.add(command);
            return Optional.empty();
        }
    }

    private static final class StubDirectory implements ShipDirectory {
        private final ShipHandle ship;

        private StubDirectory(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return key.equals(ship.ship())
                    ? ShipResult.of(ship)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(ship);
        }
    }
}
