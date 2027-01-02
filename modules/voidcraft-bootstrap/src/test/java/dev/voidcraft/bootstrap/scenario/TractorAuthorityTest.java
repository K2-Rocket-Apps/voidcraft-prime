package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.adapter.fabric.bridge.TractorPresets;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.persistence.crew.CrewCodec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #275's authority criteria through the whole production pipeline (ADR-0072 D8): two hulls built
 * block by block in {@link ScenarioHarness} — every system composed as {@code VoidcraftBootstrap}
 * composes it — one with power, a placed tractor emitter, a search array and Tactical and Helm consoles,
 * the other a stone block 40 m off her bow with a Tactical console of its own.
 *
 * <p>A Tactical seat under its own lease holds the other hull; the Helm seat, a second Tactical seat
 * without the lease, the other ship's seat and a client-origin call are all refused, by name; a
 * designated engage spends only the seat's own designation and its own guiding lock; and the alerts
 * follow — the held hull's crew is told it is held and never by whom, the source's crew is told its
 * beam was lost only when it broke, not when it let go.
 */
class TractorAuthorityTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a7a7");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-0000-0000-00000000b8b8");
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final BlockCell EMITTER = new BlockCell(0, 1, 3);
    private static final BlockCell TACTICAL = new BlockCell(0, 1, -2);
    private static final BlockCell HELM = new BlockCell(2, 1, -2);

    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();
    private int plates;
    private long sequence;

    @Test
    @DisplayName("a pre-domain-move v1 crew tractor order restores and executes through the station pipeline")
    void legacyCrewTractorOrderExecutes() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        long savedTick = harness.tick().tick();
        ActorKey crew = new ActorKey(4_700_000_000_000_000_001L);
        CrewActor actor = new CrewActor(crew, source, Set.of(StationRoles.TACTICAL), Set.of(), CrewActorState.ACTIVE,
                0L, savedTick);
        StationCommandKind oldKind = new StationCommandKind("voidcraft", "tractor.set_mode", CommandDomain.WEAPONS,
                CommandDisposition.DESIRED_STATE);
        CrewTask legacyTask = CrewTask.posted(new CrewTaskId(1L), source, StationRoles.TACTICAL,
                new CrewWork.StationOrder(oldKind, new CommandTarget.OnComponent(emitter(harness, source).emitter()),
                        new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.BORESIGHT)),
                CrewPriority.of(500, 500), Optional.empty(), CrewReachability.REACHABLE,
                "order:legacy-tractor-mode", 1L, savedTick);
        CrewShipSnapshot v1 = new CrewShipSnapshot(source, 1L, savedTick, List.of(actor), List.of(legacyTask));
        // A prior v1 writer encoded these enum names and the old WEAPONS domain into the same record layout.
        CrewShipSnapshot restored = new CrewCodec().decode(new CrewCodec().encode(v1));

        assertEquals(2, harness.crew.install(restored, harness.tick()), "the actor and order are restored");
        harness.runUntil(null, 12, () -> harness.crew.endedOf(source).stream()
                .anyMatch(task -> task.id().equals(legacyTask.id()) && task.state() == CrewTaskState.COMPLETED));

        assertEquals(CrewTaskState.COMPLETED, harness.crew.endedOf(source).stream()
                .filter(task -> task.id().equals(legacyTask.id())).findFirst().orElseThrow().state(),
                "the restored order found the current TRACTOR handler and was applied");
    }

    @Test
    @DisplayName("a Tactical seat under its own lease holds the other hull; its crew is told it is held, not by whom")
    void aTacticalSeatHoldsTheOtherHull() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        ShipKey held = target(harness);
        SessionKey seat = seat(harness, source, StationRoles.TACTICAL, 1_001L, PLAYER, true);

        // Pull, so the beam is working from the first tick: a hold on a hull at rest pulls with zero force.
        CommandAcknowledgement pressed = press(harness, source, seat, StationRoles.TACTICAL,
                TractorPresets.mode(harness.bridgeStatus, seat, source, StationRoles.TACTICAL, 1, TractorMode.PULL));
        assertEquals(CommandStatus.APPLIED, pressed.status(), pressed.toString());
        TractorViews.Link link = latch(harness, source);
        assertEquals(held, link.target(), "boresight grabbed the first hull down the emitter's axis");

        harness.runUntil(null, 5, () -> false);
        Wrench onSource = harness.propulsion.lastPublishedExternal(source).orElseThrow();
        Wrench onHeld = harness.propulsion.lastPublishedExternal(held).orElseThrow();
        WorldVector sourceWorld = harness.world.frameOf(source).toWorld(onSource.forceNewtons());
        WorldVector heldWorld = harness.world.frameOf(held).toWorld(onHeld.forceNewtons());
        assertEquals(0.0, sourceWorld.plus(heldWorld).length(), 1e-6 * Math.max(1.0, heldWorld.length()),
                "equal and opposite in both ships' one frame: " + sourceWorld + " / " + heldWorld);

        var condition = harness.shipConditions.derive(held);
        assertTrue(condition.levelOf(ShipAlertKind.TRACTOR_HELD).compareTo(AlertLevel.CAUTION) >= 0,
                "the held hull's condition says so: " + condition.causes());
        condition.causes().stream().filter(cause -> cause.kind() == ShipAlertKind.TRACTOR_HELD)
                .forEach(cause -> assertEquals(Optional.empty(), cause.subject(), "and never names the source"));
        assertEquals(AlertLevel.NOMINAL, harness.shipConditions.derive(source).levelOf(ShipAlertKind.TRACTOR_HELD));

        // A release is the crew's own choice: the beam lets go, and no TRACTOR_LOST is raised for it.
        press(harness, source, seat, StationRoles.TACTICAL,
                TractorPresets.mode(harness.bridgeStatus, seat, source, StationRoles.TACTICAL, 1, TractorMode.RELEASE));
        harness.runUntil(null, 3, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty());
        assertEquals(Optional.of(TractorFaultCode.RELEASED_BY_CREW), emitter(harness, source).lastFault());
        assertTrue(alert(harness, source, ShipAlertKind.TRACTOR_LOST).isEmpty(), "a release is not a loss");
        assertEquals(AlertLevel.NOMINAL, harness.shipConditions.derive(held).levelOf(ShipAlertKind.TRACTOR_HELD));

        // Held again, then the emitter block is broken: that is a loss, told to the source by emitter only.
        ComponentKey emitterKey = emitter(harness, source).emitter();
        press(harness, source, seat, StationRoles.TACTICAL,
                TractorPresets.mode(harness.bridgeStatus, seat, source, StationRoles.TACTICAL, 1, TractorMode.HOLD));
        latch(harness, source);
        harness.world.authorBlockChange(source, new BlockMutation.RemoveBlock(local(source, EMITTER)));
        harness.runUntil(null, 3, () -> false);
        ShipAlert lost = alert(harness, source, ShipAlertKind.TRACTOR_LOST).orElseThrow(
                () -> new AssertionError("no TRACTOR_LOST on the source"));
        assertEquals(Optional.of(ShipAlertSubject.component(emitterKey)), lost.subject());
        assertTrue(alert(harness, held, ShipAlertKind.TRACTOR_LOST).isEmpty(), "the held hull is not told that way");
    }

    @Test
    @DisplayName("the Helm seat is refused NO_PERMISSION: tractors are fire control's")
    void theHelmSeatIsRefused() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        target(harness);
        SessionKey pilot = seat(harness, source, StationRoles.HELM, 1_002L, PLAYER, true);

        CommandAcknowledgement answer = submit(harness, source, pilot, StationRoles.HELM, modeCommand(harness, source));
        assertEquals(CommandStatus.REJECTED, answer.status(), answer.toString());
        assertEquals(Optional.of(StationFaultCode.NO_PERMISSION), answer.reason(), answer.toString());
        harness.runUntil(null, 3, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty(), "nothing latched");
    }

    @Test
    @DisplayName("a second Tactical seat without the lease is refused NO_CONTROL_LEASE")
    void aSeatWithoutTheLeaseIsRefused() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        target(harness);
        seat(harness, source, StationRoles.TACTICAL, 1_003L, PLAYER, true);
        SessionKey bystander = seat(harness, source, StationRoles.TACTICAL, 1_004L, STRANGER, false);

        CommandAcknowledgement answer =
                submit(harness, source, bystander, StationRoles.TACTICAL, modeCommand(harness, source));
        assertEquals(CommandStatus.REJECTED, answer.status(), answer.toString());
        assertEquals(Optional.of(StationFaultCode.NO_CONTROL_LEASE), answer.reason(), answer.toString());
        harness.runUntil(null, 3, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty(), "nothing latched");
    }

    @Test
    @DisplayName("another ship's seat can neither command this ship's emitter nor spend its designation here")
    void anotherShipsSeatIsRefused() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        ShipKey other = target(harness);
        SessionKey stranger = seat(harness, other, StationRoles.TACTICAL, 1_005L, STRANGER, true);
        ComponentKey emitterKey = emitter(harness, source).emitter();

        // Named against this ship from the other ship's station: the bus refuses a session that does
        // not belong to the ship and station an envelope names as unauthenticated, before it reads any
        // ship state, so neither this ship nor its emitter can be probed for from another hull.
        var station = harness.stations.stationsOf(other, StationRoles.TACTICAL).get(0);
        CommandAcknowledgement wrongShip = finalAnswer(harness, harness.stationGateway.submit(new CommandEnvelope(
                stranger, ++sequence, StationCommandKinds.TRACTOR_SET_MODE, harness.world.handleOf(source),
                station.id(), new CommandTarget.OnComponent(emitterKey),
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.BORESIGHT)), harness.tick()));
        assertEquals(CommandStatus.REJECTED, wrongShip.status(), wrongShip.toString());
        assertEquals(Optional.of(StationFaultCode.NOT_AUTHENTICATED), wrongShip.reason(), wrongShip.toString());

        // Named against its own ship: this ship's emitter is not aboard it.
        CommandAcknowledgement notAboard = submit(harness, other, stranger, StationRoles.TACTICAL,
                new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_MODE,
                        new CommandTarget.OnComponent(emitterKey),
                        new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.DESIGNATED)));
        assertEquals(CommandStatus.REJECTED, notAboard.status(), notAboard.toString());
        assertEquals(Optional.of(StationFaultCode.TARGET_UNAVAILABLE), notAboard.reason(), notAboard.toString());

        // And the production designation binding will not spend another hull's seat's designation here.
        harness.runUntil(null, 2, () -> harness.knowledge.knowledgeOf(new ObserverId(stranger.session())).isPresent());
        assertTrue(harness.knowledge.knowledgeOf(new ObserverId(stranger.session())).isPresent(),
                "the other ship's seat is a registered observer");
        TractorDesignations production = TractorDesignations.of(
                harness.knowledge, harness.targetDesignations, harness.targetSolutions, harness.lockRegistry);
        assertEquals(Optional.of(TractorFaultCode.NO_DESIGNATION), production.resolve(
                new ObserverId(stranger.session()), harness.world.handleOf(source), harness.tick()).refusal());
        harness.runUntil(null, 3, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty(), "nothing latched");
    }

    @Test
    @DisplayName("a client-origin call is refused UNAUTHORIZED_ORIGIN, for a mode and a strength")
    void aClientOriginIsRefused() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        target(harness);
        ComponentKey emitterKey = emitter(harness, source).emitter();

        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), harness.tractors.requestMode(
                TractorCommandOrigin.CLIENT, harness.world.handleOf(source), emitterKey, TractorMode.HOLD,
                TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), harness.tick()).refusal());
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), harness.tractors.setStrength(
                TractorCommandOrigin.CLIENT, harness.world.handleOf(source), emitterKey, 400, harness.tick())
                .refusal());
        harness.runUntil(null, 3, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty(), "nothing latched");
    }

    @Test
    @DisplayName("a designated engage spends only the seat's own designation and guiding lock")
    void aDesignatedEngageSpendsTheSeatsOwnDesignationAndLock() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        ShipKey held = target(harness);
        SessionKey seat = seat(harness, source, StationRoles.TACTICAL, 1_006L, PLAYER, true);

        // Nothing designated: the engage is resolved on the server, and refused by name.
        submit(harness, source, seat, StationRoles.TACTICAL, designatedHold(harness, source));
        harness.runUntil(null, 3, () -> false);
        assertEquals(Optional.of(TractorFaultCode.NO_DESIGNATION), emitter(harness, source).lastFault());

        // Designate the contact the seat's own sensors plotted, and engage before the lock completes.
        harness.runUntil(null, 600, () -> {
            harness.stationGateway.touch(seat, harness.tick());
            return harness.bridgeStatus.nextDesignationToken(seat, source, StationRoles.TACTICAL).isPresent();
        });
        long token = harness.bridgeStatus.nextDesignationToken(seat, source, StationRoles.TACTICAL).orElseThrow(
                () -> new AssertionError("the seat's search array never plotted the other hull"));
        CommandAcknowledgement designated = submit(harness, source, seat, StationRoles.TACTICAL,
                new TacticalFirePresets.Submit(StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                        new CommandPayload.TargetSelectionPayload(token, OptionalInt.empty())));
        assertEquals(CommandStatus.APPLIED, designated.status(), designated.toString());
        assertEquals(Optional.of(held), harness.bridgeStatus.designatedTarget(seat, source, StationRoles.TACTICAL));
        assertTrue(guidingLock(harness, seat, held).isEmpty(), "a lock takes time to acquire");
        submit(harness, source, seat, StationRoles.TACTICAL, designatedHold(harness, source));
        harness.runUntil(null, 1, () -> false);
        assertTrue(guidingLock(harness, seat, held).isEmpty(), "still acquiring when the engage was resolved");
        assertEquals(Optional.of(TractorFaultCode.NO_LOCK), emitter(harness, source).lastFault(),
                "a designation without a guiding lock is not enough");

        // Once the seat holds a guiding lock, the preset aims at the designation and the beam latches it.
        harness.runUntil(null, 1_200, () -> {
            harness.stationGateway.touch(seat, harness.tick());
            return guidingLock(harness, seat, held).isPresent();
        });
        assertTrue(guidingLock(harness, seat, held).isPresent(), "the seat never locked the other hull");
        TacticalFirePresets.Press press = TractorPresets.mode(
                harness.bridgeStatus, seat, source, StationRoles.TACTICAL, 1, TractorMode.PULL);
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.PULL, TractorAim.DESIGNATED),
                ((TacticalFirePresets.Submit) press).payload(), "with a designation the key aims at it");
        CommandAcknowledgement engaged = press(harness, source, seat, StationRoles.TACTICAL, press);
        assertEquals(CommandStatus.APPLIED, engaged.status(), engaged.toString());
        assertEquals(held, latch(harness, source).target());

        // Her lock lapses while the beam holds her: an engage is refused for it, but she is still the hull a
        // Release of the group on her lets go.
        ObserverId observer = new ObserverId(seat.session());
        harness.lockRegistry.remove(observer, held);
        TractorDesignations production = TractorDesignations.of(
                harness.knowledge, harness.targetDesignations, harness.targetSolutions, harness.lockRegistry);
        assertEquals(Optional.of(TractorFaultCode.NO_LOCK),
                production.resolve(observer, harness.world.handleOf(source), harness.tick()).refusal());
        assertEquals(Optional.of(held),
                production.designatedHull(observer, harness.world.handleOf(source), harness.tick()));
    }

    // ------------------------------------------------------------------ building

    /** A powered plate with a tractor emitter facing her bow, a search array, and Tactical and Helm consoles. */
    private ShipKey source(ScenarioHarness harness) {
        ShipKey ship = plate(harness, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 40.5, 0.5));
        // Reactor cores, not plain generators: a generator's 64 W cannot feed an emitter asking 40 to 240 W
        // beside a search array.
        place(harness, ship, new BlockCell(-2, 1, 0), PowerTypes.REACTOR_CORE_BLOCK, BlockFacing.NORTH);
        place(harness, ship, new BlockCell(2, 1, 0), PowerTypes.REACTOR_CORE_BLOCK, BlockFacing.NORTH);
        for (int x = -1; x <= 1; x++) {
            place(harness, ship, new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ship, new BlockCell(0, 1, 1), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, new BlockCell(0, 1, 2), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, EMITTER, TractorTypes.EMITTER_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, new BlockCell(-2, 2, 0), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        place(harness, ship, HELM, ScenarioHulls.HELM_CONSOLE, BlockFacing.SOUTH);
        harness.runUntil(null, 40, () -> !harness.tractors.emittersOf(ship).isEmpty());
        assertEquals(1, harness.tractors.emittersOf(ship).size(), "discovery authored the placed emitter");
        return ship;
    }

    /** A stone block 40 m off the source's bow, with a Tactical console of its own on its roof. */
    private ShipKey target(ScenarioHarness harness) {
        ShipKey ship = plate(harness, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 40.5, 40.5));
        for (int x = -3; x <= 3; x++) {
            for (int y = 1; y <= 5; y++) {
                for (int z = -2; z <= 3; z++) {
                    place(harness, ship, new BlockCell(x, y, z), STONE, BlockFacing.NORTH);
                }
            }
        }
        place(harness, ship, new BlockCell(0, 6, 0), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
        harness.runUntil(null, 2, () -> false);
        return ship;
    }

    /** A 7 x 7 stone plate, as the engine's assembler leaves one: its own far model region. */
    private ShipKey plate(ScenarioHarness harness, WorldPoint at) {
        plates++;
        BlockCell centre = new BlockCell(4_096 * plates, 128, 4_096 * plates);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), at, Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63));
        ShipKey ship = harness.world.addShip(frame, new MassProperties(49 * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        centres.put(ship, centre);
        return ship;
    }

    private BlockCell local(ShipKey ship, BlockCell offset) {
        return centres.get(ship).offset(offset.x(), offset.y(), offset.z());
    }

    private void place(ScenarioHarness harness, ShipKey ship, BlockCell offset, BlockTypeId type, BlockFacing facing) {
        harness.world.placeOriented(ship, local(ship, offset), type, facing);
    }

    // ------------------------------------------------------------------ seats and presses

    /** A seat at the ship's station of that role, as a right-click takes one; optionally under its lease. */
    private SessionKey seat(ScenarioHarness harness, ShipKey ship, StationRole role, long id, UUID player,
            boolean lease) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, role).isEmpty());
        var station = harness.stations.stationsOf(ship, role).get(0);
        SessionKey session = new SessionKey(id, 1L);
        harness.stationGateway.openSession(session, ActorKeys.fromUuid(player), harness.world.handleOf(ship),
                station.id(), StationAccessMode.SERVER, harness.tick()).orElseThrow();
        if (lease) {
            harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        }
        harness.runUntil(null, 1, () -> false);
        return session;
    }

    private TacticalFirePresets.Submit modeCommand(ScenarioHarness harness, ShipKey source) {
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_MODE,
                new CommandTarget.OnComponent(emitter(harness, source).emitter()),
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.BORESIGHT));
    }

    private TacticalFirePresets.Submit designatedHold(ScenarioHarness harness, ShipKey source) {
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_MODE,
                new CommandTarget.OnComponent(emitter(harness, source).emitter()),
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.DESIGNATED));
    }

    private CommandAcknowledgement press(ScenarioHarness harness, ShipKey ship, SessionKey seat, StationRole role,
            TacticalFirePresets.Press press) {
        return submit(harness, ship, seat, role, (TacticalFirePresets.Submit) press);
    }

    /** Submits through the gateway at the seat's own station, and returns the final answer. */
    private CommandAcknowledgement submit(ScenarioHarness harness, ShipKey ship, SessionKey seat, StationRole role,
            TacticalFirePresets.Submit submit) {
        var station = harness.stations.stationsOf(ship, role).get(0);
        return finalAnswer(harness, harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, submit.kind(),
                harness.world.handleOf(ship), station.id(), submit.target(), submit.payload()), harness.tick()));
    }

    /** A submission refused at stages 0 to 3 is final; an accepted one is answered by the next drain. */
    private CommandAcknowledgement finalAnswer(ScenarioHarness harness, CommandAcknowledgement submitted) {
        if (submitted.status() != CommandStatus.ACCEPTED) {
            return submitted;
        }
        long pressed = submitted.sequence();
        SessionKey session = submitted.session();
        harness.runUntil(null, 5, () -> drained(harness, session, pressed).isPresent());
        return drained(harness, session, pressed).orElseThrow(() -> new AssertionError("never drained: " + submitted));
    }

    private static Optional<CommandAcknowledgement> drained(ScenarioHarness harness, SessionKey session, long seq) {
        return harness.drained.stream().filter(ack -> ack.session().equals(session) && ack.sequence() == seq)
                .reduce((first, second) -> second);
    }

    // ------------------------------------------------------------------ reading

    private static TractorViews.Emitter emitter(ScenarioHarness harness, ShipKey ship) {
        List<TractorViews.Emitter> emitters = harness.tractors.emittersOf(ship);
        assertEquals(1, emitters.size(), "one emitter aboard: " + emitters);
        return emitters.get(0);
    }

    private static TractorViews.Link latch(ScenarioHarness harness, ShipKey ship) {
        // Tractor v2: a cold emitter boots and charges (60 ticks standard) before it latches.
        harness.runUntil(null, 200, () -> emitter(harness, ship).link().isPresent());
        TractorViews.Emitter emitter = emitter(harness, ship);
        return emitter.link().orElseThrow(() -> new AssertionError("no latch: " + emitter));
    }

    private static Optional<LockRecord> guidingLock(ScenarioHarness harness, SessionKey seat, ShipKey target) {
        return harness.lockRegistry.of(new ObserverId(seat.session()), target).filter(LockRecord::guiding);
    }

    private static Optional<ShipAlert> alert(ScenarioHarness harness, ShipKey ship, ShipAlertKind kind) {
        return harness.shipAlerts.view(ship, harness.tick()).alerts().stream()
                .filter(alert -> alert.kind() == kind).findFirst();
    }
}
