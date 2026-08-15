package dev.voidcraft.domain.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Token, sequence, origin, disconnect, and the path from admitted intent into Issue #12.
 */
class HelmSystemTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey INTRUDER = new ActorKey(8);

    private final ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
    private final PropulsionSystem propulsion = new PropulsionSystem(registry);
    private final PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
    private final HelmSystem helm = new HelmSystem(propulsion, propulsionCommands);
    private final HelmCommands commands = new HelmCommands(helm);
    private final ShipKey key = new ShipKey(1);
    private final ShipHandle ship = new ShipHandle(key, ShipEpoch.INITIAL);
    private final StubState state = new StubState(ship);
    private final StubDirectory directory = new StubDirectory(ship);
    private TickStamp tick = new TickStamp(400);

    HelmSystemTest() {
        registry.addListener(propulsion);
        helm.bindActiveShips(directory, state);
        propulsion.bindActiveShips(directory, state);
        registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(new BlockCell(6, 8, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, 10_000.0,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
        registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(new BlockCell(10, 8, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, 10_000.0,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
    }

    private TickStamp nextTick() {
        tick = tick.next();
        return tick;
    }

    private ControlToken grant() {
        return commands.grant(HelmCommandOrigin.SERVER, ship, PILOT, tick).orElseThrow();
    }

    private HelmIntent forwardStick() {
        return new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    @Nested
    @DisplayName("token and origin")
    class TokenAndOrigin {

        @Test
        @DisplayName("a client cannot mint a token; a granted token admits intent")
        void clientCannotGrant() {
            assertEquals(HelmFaultCode.UNAUTHORIZED_ORIGIN, commands.grant(
                    HelmCommandOrigin.CLIENT, ship, PILOT, tick).fault().orElseThrow().code());
            ControlToken token = grant();
            assertTrue(commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 1L, forwardStick(), tick)
                    .isAvailable());
            assertTrue(commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 2L, forwardStick(), nextTick())
                    .isAvailable());
            assertEquals(HelmFaultCode.TOKEN_MISMATCH, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, 99L, 3L, forwardStick(), nextTick())
                    .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("wrong token, wrong holder, stale, replayed, and rate-limited packets fail closed")
        void sequenceAndLeaseRefusals() {
            ControlToken token = grant();
            assertEquals(HelmFaultCode.TOKEN_MISMATCH, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id() + 1, 1L, forwardStick(), tick)
                    .fault().orElseThrow().code());
            assertEquals(HelmFaultCode.NOT_TOKEN_HOLDER, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, INTRUDER, token.id(), 1L, forwardStick(), tick)
                    .fault().orElseThrow().code());
            commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 5L, forwardStick(), tick)
                    .orElseThrow();
            assertEquals(HelmFaultCode.STALE_SEQUENCE, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 4L, forwardStick(), tick)
                    .fault().orElseThrow().code());
            assertEquals(HelmFaultCode.REPLAYED_SEQUENCE, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 5L, forwardStick(), tick)
                    .fault().orElseThrow().code());
            EnumSet<HelmFaultCode> seen = EnumSet.of(
                    HelmFaultCode.TOKEN_MISMATCH,
                    HelmFaultCode.NOT_TOKEN_HOLDER,
                    HelmFaultCode.STALE_SEQUENCE,
                    HelmFaultCode.REPLAYED_SEQUENCE);
            for (long sequence = 6L; sequence <= 20L; sequence++) {
                var result = commands.submitIntent(
                        HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), sequence, forwardStick(), tick);
                result.fault().ifPresent(fault -> seen.add(fault.code()));
            }
            assertTrue(seen.contains(HelmFaultCode.RATE_LIMITED), seen.toString());
        }

        @Test
        @DisplayName("disconnect drops the token so later intent cannot steer")
        void disconnectReleases() {
            ControlToken token = grant();
            commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 1L, forwardStick(), tick)
                    .orElseThrow();
            assertEquals(1, commands.disconnect(HelmCommandOrigin.SERVER, PILOT, tick).orElseThrow());
            assertEquals(HelmStatus.DISCONNECTED, helm.statusOf(key));
            assertEquals(HelmFaultCode.NO_CONTROL_TOKEN, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 2L, forwardStick(), nextTick())
                    .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("allocator path")
    class AllocatorPath {

        @Test
        @DisplayName("admitted stick becomes a propulsion demand through the same allocator")
        void stickFeedsAllocator() {
            ControlToken token = grant();
            commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 1L, forwardStick(), tick)
                    .orElseThrow();
            helm.bindActiveShips(directory, state);
            propulsion.bindActiveShips(directory, state);
            helm.solveOne(ship, tick).orElseThrow();
            var solution = propulsion.solveOne(ship, tick).orElseThrow();
            assertTrue(solution.demand().forceNewtons().z() > 0.0);
            helm.commitAuthority(directory, tick);
            assertEquals(HelmStatus.ACHIEVED, helm.authorityOf(key).orElseThrow().status());
        }

        @Test
        @DisplayName("a client cannot demand acceleration around Helm")
        void clientCannotBypassAllocator() {
            assertEquals(dev.voidcraft.model.propulsion.PropulsionFaultCode.UNAUTHORIZED_ORIGIN,
                    propulsionCommands.requestAcceleration(
                            PropulsionCommandOrigin.CLIENT,
                            ship,
                            new dev.voidcraft.model.propulsion.AccelerationRequest(
                                    new ModelVector(0, 0, 1), ModelVector.ZERO))
                            .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("lifecycle")
    class Lifecycle {

        @Test
        @DisplayName("a lifecycle fence unloads the token")
        void fenceClearsToken() {
            grant();
            ShipHandle successor = new ShipHandle(key, ShipEpoch.INITIAL.next());
            helm.onLifecycleTransition(new ShipLifecycleTransition(
                    ship, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            assertEquals(HelmStatus.UNLOADED, helm.statusOf(key));
            assertTrue(helm.tokenOf(key).isEmpty());
            assertEquals(HelmFaultCode.SHIP_UNLOADED, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, successor, PILOT, 1L, 1L, forwardStick(), tick)
                    .fault().orElseThrow().code());
            assertEquals(HelmFaultCode.SHIP_UNLOADED, commands.grant(
                    HelmCommandOrigin.SERVER, successor, PILOT, tick)
                    .fault().orElseThrow().code());
            assertEquals(HelmFaultCode.EPOCH_SUPERSEDED, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, 1L, 1L, forwardStick(), tick)
                    .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an unknown ship and a zero sequence fail closed before a session is minted")
        void unknownShipAndInvalidSequence() {
            ShipHandle stranger = new ShipHandle(new ShipKey(99), ShipEpoch.INITIAL);
            assertEquals(HelmFaultCode.SHIP_UNKNOWN, commands.grant(
                    HelmCommandOrigin.SERVER, stranger, PILOT, tick)
                    .fault().orElseThrow().code());
            ControlToken token = grant();
            assertEquals(HelmFaultCode.INVALID_INTENT, commands.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 0L, forwardStick(), tick)
                    .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("solving without a bound physics view is ALLOCATOR_FAILED")
        void missingViewIsAllocatorFailed() {
            grant();
            ShipHandle successor = new ShipHandle(key, ShipEpoch.INITIAL.next());
            helm.onLifecycleTransition(new ShipLifecycleTransition(
                    ship, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            assertEquals(HelmFaultCode.ALLOCATOR_FAILED,
                    helm.solveOne(successor, tick).fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("journaling")
    class Journaling {

        @Test
        @DisplayName("a held stick does not append a journal row on every packet")
        void journalOnTransitionsOnly() {
            BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
            HelmSystem journalled = new HelmSystem(propulsion, propulsionCommands, Optional.of(journal));
            HelmCommands gated = new HelmCommands(journalled);
            journalled.bindActiveShips(directory, state);
            ControlToken token = gated.grant(HelmCommandOrigin.SERVER, ship, PILOT, tick).orElseThrow();
            long afterGrant = helmEntries(journal);
            assertTrue(afterGrant >= 1, "grant is a session transition");
            gated.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 1L, forwardStick(), nextTick())
                    .orElseThrow();
            gated.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 2L, forwardStick(), nextTick())
                    .orElseThrow();
            assertEquals(afterGrant, helmEntries(journal),
                    "steady UNDER_CONTROL stick packets must not fill the journal");
            gated.submitIntent(
                    HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), 3L,
                    forwardStick().emergencyStopped(), nextTick())
                    .orElseThrow();
            assertTrue(helmEntries(journal) > afterGrant, "e-stop is a status transition");
        }

        private long helmEntries(BoundedCausalJournal journal) {
            return journal.details(key).stream()
                    .filter(entry -> entry.kind() == CausalKind.HELM_CONTROL)
                    .count();
        }
    }

    private static final class StubState implements ShipStatePort {
        private final ShipHandle ship;

        private StubState(ShipHandle ship) {
            this.ship = ship;
        }

        private ShipFrame frame() {
            return new ShipFrame(
                    OVERWORLD, new ModelPoint(8, 8, 8), new WorldPoint(1000, 70, 2000),
                    Rotation.IDENTITY, 1.0);
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            return ShipResult.of(frame());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            return ShipResult.of(new ShipKinematics(
                    handle.equals(ship) ? ship : handle,
                    frame(),
                    new MassProperties(1000.0, new ModelPoint(8.5, 8.5, 8.5)),
                    new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                    WorldVector.ZERO,
                    WorldVector.ZERO,
                    new TickStamp(99),
                    5L));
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
