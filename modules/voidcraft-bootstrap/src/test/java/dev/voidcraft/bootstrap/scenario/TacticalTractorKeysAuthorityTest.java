package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.OperationsMasterButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.adapter.fabric.bridge.TacticalTractorButtons;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.replication.tactical.TractorReadinessRows;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #276 (tractor T4): the Tactical Tractor page's keys through the whole production pipeline, on two
 * hulls built block by block in {@link ScenarioHarness} — one with power, a placed tractor emitter, a
 * search array and two Tactical consoles, the other a stone block 40 m off her bow.
 *
 * <p>A key's id is all a client sends. On the server it becomes {@code TacticalTractorButtons}'s answer
 * for the pressing seat's own session: an engage aims at that seat's own designation and never another
 * seat's, a forged designated engage from a seat that designated nothing is refused, a seat without the
 * lease is refused, a client-origin call is refused, and each seat's readiness row names the held hull
 * only by that seat's own sighting. The latched beam is also what the Helm tow row reads: the source
 * towing, the other hull held.
 */
class TacticalTractorKeysAuthorityTest {

    private static final UUID GUNNER = UUID.fromString("00000000-0000-0000-0000-00000000c1c1");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-00000000c2c2");
    private static final UUID BYSTANDER = UUID.fromString("00000000-0000-0000-0000-00000000c3c3");
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final BlockCell EMITTER = new BlockCell(0, 1, 3);
    private static final BlockCell TACTICAL = new BlockCell(0, 1, -2);
    private static final BlockCell SECOND_TACTICAL = new BlockCell(2, 1, -2);

    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();
    private final Map<SessionKey, StationId> stationOf = new LinkedHashMap<>();
    private int plates;
    private long sequence;

    @Test
    @DisplayName("each seat's key aims at its own designation; another seat's is never borrowed or spent")
    void aKeyUsesOnlyThePressingSeatsDesignation() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        ShipKey held = target(harness);
        SessionKey gunner = seat(harness, source, 0, 2_001L, GUNNER, true);
        SessionKey second = seat(harness, source, 1, 2_002L, SECOND, true);

        // The gunner designates the other hull, as Next target does.
        harness.runUntil(null, 600, () -> {
            harness.stationGateway.touch(gunner, harness.tick());
            return harness.bridgeStatus.nextDesignationToken(gunner, source, StationRoles.TACTICAL).isPresent();
        });
        long token = harness.bridgeStatus.nextDesignationToken(gunner, source, StationRoles.TACTICAL).orElseThrow(
                () -> new AssertionError("the gunner's search array never plotted the other hull"));
        CommandAcknowledgement designated = submit(harness, source, gunner,
                new TacticalFirePresets.Submit(StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                        new CommandPayload.TargetSelectionPayload(token, OptionalInt.empty())));
        assertEquals(CommandStatus.APPLIED, designated.status(), designated.toString());

        int pull = TacticalTractorButtons.id(1, TacticalTractorButtons.Key.PULL);
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.PULL, TractorAim.DESIGNATED),
                payload(harness, pull, gunner, source), "the gunner's key aims at the gunner's designation");
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.PULL, TractorAim.BORESIGHT),
                payload(harness, pull, second, source), "the second seat's key does not borrow it");

        // A forged designated engage from the second seat is resolved against its own designation: none.
        CommandAcknowledgement forged = submit(harness, source, second, new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_MODE, new CommandTarget.OnComponent(emitter(harness, source).emitter()),
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.DESIGNATED)));
        assertEquals(CommandStatus.APPLIED, forged.status(), "admitted; the engage is refused on resolution");
        harness.runUntil(null, 3, () -> false);
        assertEquals(Optional.of(TractorFaultCode.NO_DESIGNATION), emitter(harness, source).lastFault());
        assertTrue(emitter(harness, source).link().isEmpty(), "the gunner's designation was not spent");

        // The second seat's own key press grabs down the emitter's axis: the hull dead ahead.
        CommandAcknowledgement grabbed = press(harness, source, second, pull);
        assertEquals(CommandStatus.APPLIED, grabbed.status(), grabbed.toString());
        TractorViews.Link link = latch(harness, source);
        assertEquals(held, link.target());
        // The Helm tow row's two reads: this hull tows, the other is held, and neither is both.
        assertEquals(TowState.TOWING, TowState.of(harness.tractors.towing(source),
                harness.tractors.heldStrain(source).isPresent()));
        assertEquals(TowState.HELD, TowState.of(harness.tractors.towing(held),
                harness.tractors.heldStrain(held).isPresent()));

        // Each seat's readiness row names the held hull only by that seat's own sighting.
        SeatContacts contacts = SeatContacts.of(harness.knowledge, harness.targetDesignations);
        TractorEmitterReadiness gunnerRow = row(harness, source, contacts, gunner);
        assertEquals(FireTargetRelation.DESIGNATED, gunnerRow.relation());
        assertEquals(Optional.of(new ContactToken(token)), gunnerRow.contact());
        assertEquals(Optional.of(TractorMode.PULL), gunnerRow.linkMode());
        assertNotEquals(FireTargetRelation.DESIGNATED, row(harness, source, contacts, second).relation(),
                "the second seat designated nothing");
    }

    @Test
    @DisplayName("ADR-0119 Amendment 1: a master key through the pipeline latches the emitter in position, a seat"
            + " without the lease is refused, a client origin is refused, and Release all lets go")
    void masterKeysThroughThePipeline() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        ShipKey held = target(harness);
        SessionKey gunner = seat(harness, source, 0, 2_006L, GUNNER, true);
        SessionKey bystander = seat(harness, source, 0, 2_007L, BYSTANDER, false);

        CommandAcknowledgement refused = submit(harness, source, bystander, master(harness, bystander, source,
                TractorMode.HOLD));
        assertEquals(Optional.of(StationFaultCode.NO_CONTROL_LEASE), refused.reason(), refused.toString());
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), harness.tractors.requestModeAll(
                TractorCommandOrigin.CLIENT, harness.world.handleOf(source), TractorMode.HOLD, TractorAim.BORESIGHT,
                Optional.empty(), Optional.empty(), harness.tick()).refusal());

        TacticalFirePresets.Submit hold = master(harness, gunner, source, TractorMode.HOLD);
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_MODE_ALL,
                new CommandTarget.OnShip(source),
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.BORESIGHT)), hold);
        CommandAcknowledgement applied = submit(harness, source, gunner, hold);
        assertEquals(CommandStatus.APPLIED, applied.status(), applied.toString());
        TractorViews.Link link = latch(harness, source);
        assertEquals(held, link.target());
        assertEquals(TractorMode.HOLD, link.mode());

        CommandAcknowledgement released = submit(harness, source, gunner, master(harness, gunner, source,
                TractorMode.RELEASE));
        assertEquals(CommandStatus.APPLIED, released.status(), released.toString());
        harness.runUntil(null, 2, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty(), "Release all let go");
    }

    private static TacticalFirePresets.Submit master(ScenarioHarness harness, SessionKey seat, ShipKey ship,
            TractorMode mode) {
        return (TacticalFirePresets.Submit) OperationsMasterButtons.pressFor(OperationsMasterButtons.id(mode),
                harness.bridgeStatus, seat, ship, StationRoles.TACTICAL).orElseThrow();
    }

    @Test
    @DisplayName("a seat without the lease is refused, so is a client origin, and a strength key steps the setting")
    void refusalsAndStrength() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        target(harness);
        SessionKey gunner = seat(harness, source, 0, 2_003L, GUNNER, true);
        SessionKey bystander = seat(harness, source, 0, 2_004L, BYSTANDER, false);

        CommandAcknowledgement refused = press(harness, source, bystander,
                TacticalTractorButtons.id(1, TacticalTractorButtons.Key.HOLD));
        assertEquals(CommandStatus.REJECTED, refused.status(), refused.toString());
        assertEquals(Optional.of(StationFaultCode.NO_CONTROL_LEASE), refused.reason(), refused.toString());
        harness.runUntil(null, 3, () -> false);
        assertTrue(emitter(harness, source).link().isEmpty(), "nothing latched");

        ComponentKey emitterKey = emitter(harness, source).emitter();
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), harness.tractors.requestMode(
                TractorCommandOrigin.CLIENT, harness.world.handleOf(source), emitterKey, TractorMode.HOLD,
                TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), harness.tick()).refusal());
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), harness.tractors.setStrength(
                TractorCommandOrigin.CLIENT, harness.world.handleOf(source), emitterKey, 400, harness.tick())
                .refusal());

        CommandAcknowledgement weaker = press(harness, source, gunner,
                TacticalTractorButtons.id(1, TacticalTractorButtons.Key.WEAKER));
        assertEquals(CommandStatus.APPLIED, weaker.status(), weaker.toString());
        harness.runUntil(null, 2, () -> false);
        assertEquals(900, emitter(harness, source).strengthPermille(), "one tenth off full strength");
        press(harness, source, gunner, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.WEAKER));
        harness.runUntil(null, 2, () -> false);
        assertEquals(800, emitter(harness, source).strengthPermille(), "stepped from the committed setting");
    }

    @Test
    @DisplayName("two strength presses before one drain move two steps: a step is applied where it lands, and"
            + " stops at the class's floor and ceiling")
    void strengthStepsAddUpBeforeADrain() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        target(harness);
        SessionKey gunner = seat(harness, source, 0, 2_005L, GUNNER, true);
        int weaker = TacticalTractorButtons.id(1, TacticalTractorButtons.Key.WEAKER);
        int stronger = TacticalTractorButtons.id(1, TacticalTractorButtons.Key.STRONGER);

        // Both pressed inside one tick, before the pipeline drains either.
        assertEquals(CommandStatus.ACCEPTED, pressOnly(harness, source, gunner, weaker).status());
        assertEquals(CommandStatus.ACCEPTED, pressOnly(harness, source, gunner, weaker).status());
        harness.runUntil(null, 3, () -> false);
        assertEquals(800, emitter(harness, source).strengthPermille(), "two presses, two steps");

        for (int press = 0; press < 12; press++) {
            pressOnly(harness, source, gunner, weaker);
        }
        harness.runUntil(null, 3, () -> false);
        assertEquals(100, emitter(harness, source).strengthPermille(), "held at the floor");
        pressOnly(harness, source, gunner, stronger);
        pressOnly(harness, source, gunner, stronger);
        pressOnly(harness, source, gunner, stronger);
        harness.runUntil(null, 3, () -> false);
        assertEquals(400, emitter(harness, source).strengthPermille(), "three steps back up from it");
    }

    @Test
    @DisplayName("Tow latches down the axis through the pipeline; Dock on a ship with no dock point is refused by"
            + " name and the tow stands; two tow length presses before one drain are two steps")
    void towDockAndLengthKeys() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey source = source(harness);
        ShipKey held = target(harness);
        SessionKey gunner = seat(harness, source, 0, 2_006L, GUNNER, true);
        SessionKey bystander = seat(harness, source, 0, 2_007L, BYSTANDER, false);

        int longer = TacticalTractorButtons.id(1, TacticalTractorButtons.Key.LONGER);
        assertEquals(CommandStatus.ACCEPTED, pressOnly(harness, source, gunner, longer).status());
        assertEquals(CommandStatus.ACCEPTED, pressOnly(harness, source, gunner, longer).status());
        harness.runUntil(null, 3, () -> false);
        assertEquals(22.0, emitter(harness, source).towLengthSetting(), 1e-9,
                "from the 12 m standoff, two five metre steps");
        CommandAcknowledgement refusedLength = press(harness, source, bystander,
                TacticalTractorButtons.id(1, TacticalTractorButtons.Key.SHORTER));
        assertEquals(Optional.of(StationFaultCode.NO_CONTROL_LEASE), refusedLength.reason(), refusedLength.toString());

        CommandAcknowledgement tow = press(harness, source, gunner,
                TacticalTractorButtons.id(1, TacticalTractorButtons.Key.TOW));
        assertEquals(CommandStatus.APPLIED, tow.status(), tow.toString());
        TractorViews.Link towing = latch(harness, source);
        assertEquals(held, towing.target());
        assertEquals(TractorMode.TOW, towing.mode());
        assertEquals(Optional.of(22.0), towing.lengthSetting(), "the tether reels to the crew's setting");

        CommandAcknowledgement dock = press(harness, source, gunner,
                TacticalTractorButtons.id(1, TacticalTractorButtons.Key.DOCK));
        assertEquals(CommandStatus.REJECTED, dock.status(), "the server refuses a dock it has no point for: " + dock);
        harness.runUntil(null, 2, () -> false);
        assertEquals(Optional.of(TractorFaultCode.NO_DOCK_POINT), emitter(harness, source).lastFault());
        assertEquals(TractorMode.TOW, emitter(harness, source).link().orElseThrow().mode(), "the tow stands");
    }

    // ------------------------------------------------------------------ building

    /** A powered plate with a tractor emitter facing her bow, a search array, and two Tactical consoles. */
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
        place(harness, ship, SECOND_TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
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

    /** A seat at one of the ship's Tactical stations, as a right-click takes one; optionally under its lease. */
    private SessionKey seat(ScenarioHarness harness, ShipKey ship, int station, long id, UUID player, boolean lease) {
        harness.runUntil(null, 40, () -> harness.stations.stationsOf(ship, StationRoles.TACTICAL).size() > station);
        StationId at = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(station).id();
        SessionKey session = new SessionKey(id, 1L);
        harness.stationGateway.openSession(session, ActorKeys.fromUuid(player), harness.world.handleOf(ship),
                at, StationAccessMode.SERVER, harness.tick()).orElseThrow();
        if (lease) {
            harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        }
        stationOf.put(session, at);
        harness.runUntil(null, 1, () -> false);
        return session;
    }

    /** What a Tractor page key press becomes on the server for this seat. */
    private CommandPayload payload(ScenarioHarness harness, int id, SessionKey seat, ShipKey ship) {
        TacticalFirePresets.Press press = TacticalTractorButtons.pressFor(
                id, harness.bridgeStatus, seat, ship, StationRoles.TACTICAL).orElseThrow();
        return ((TacticalFirePresets.Submit) press).payload();
    }

    /** A key press, as the console's block entity handles it: the id, resolved for the seat, then submitted. */
    private CommandAcknowledgement press(ScenarioHarness harness, ShipKey ship, SessionKey seat, int id) {
        TacticalFirePresets.Press press = TacticalTractorButtons.pressFor(
                id, harness.bridgeStatus, seat, ship, StationRoles.TACTICAL).orElseThrow();
        return submit(harness, ship, seat, (TacticalFirePresets.Submit) press);
    }

    /** A key press submitted and left for the next drain: its admission answer only. */
    private CommandAcknowledgement pressOnly(ScenarioHarness harness, ShipKey ship, SessionKey seat, int id) {
        TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) TacticalTractorButtons.pressFor(
                id, harness.bridgeStatus, seat, ship, StationRoles.TACTICAL).orElseThrow();
        return harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, submit.kind(),
                harness.world.handleOf(ship), stationOf.get(seat), submit.target(), submit.payload()), harness.tick());
    }

    /** Submits through the gateway at the seat's own station, and returns the final answer. */
    private CommandAcknowledgement submit(ScenarioHarness harness, ShipKey ship, SessionKey seat,
            TacticalFirePresets.Submit submit) {
        return finalAnswer(harness, harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, submit.kind(),
                harness.world.handleOf(ship), stationOf.get(seat), submit.target(), submit.payload()),
                harness.tick()));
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

    /** T1's readiness row as one seat is sent it: the held hull by that seat's own sighting. */
    private static TractorEmitterReadiness row(ScenarioHarness harness, ShipKey ship, SeatContacts contacts,
            SessionKey seat) {
        return TractorReadinessRows.of(harness.tractors.emittersOf(ship),
                heldShip -> contacts.identify(seat, ship, heldShip)).rows().get(0);
    }
}
