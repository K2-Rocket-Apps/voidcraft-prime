package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.bootstrap.transporter.CrewSensorPicture;
import dev.voidcraft.bootstrap.transporter.TransporterConsoleSource;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportSiteCatalog;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0152 Amendment 24, through the real sensor sweep, knowledge ledger, discovery, power and transport operations:
 * the Transporter console offers only the ships her crew's sensors hold (it used to offer every live ship in reach,
 * so it named ships Tactical did not show), lists one it cannot choose with the reason, and lands on a friendly ship
 * with no transporter equipment at one of her landing sites.
 */
class TransporterSensedShipsIntegrationTest {

    private static final ActorKey CREW = ActorKeys.fromUuid(UUID.fromString("00000000-0000-0000-0000-00000000a024"));
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final double DECK = FakeScenarioStage.SURFACE_Y + 40.5;
    /** Where on her plate each part stands, from its centre. */
    private static final BlockCell CORE = new BlockCell(0, 1, -2);
    private static final BlockCell PAD = new BlockCell(2, 1, -2);
    private static final BlockCell BUFFER = new BlockCell(-1, 1, -2);
    private static final BlockCell CONSOLE = new BlockCell(1, 1, -3);

    private final Map<ShipKey, BlockCell> centres = new HashMap<>();
    private int plates;

    @Test
    @DisplayName("nothing her sensors do not hold; then what they hold, with its reason, and landed on with no pad")
    void offersWhatHerSensorsHold() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey ours = plate(harness, new WorldPoint(0.5, DECK, 0.5));
        BlockCell centre = centres.get(ours);
        for (int x = -3; x <= 3; x++) {
            place(harness, ours, centre, new BlockCell(x, 1, -1), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ours, centre, new BlockCell(-3, 1, -2), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        place(harness, ours, centre, CORE, TransporterTypes.CORE_LIGHT_BLOCK, BlockFacing.WEST);
        place(harness, ours, centre, BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST);
        place(harness, ours, centre, PAD, TransporterTypes.PAD_BLOCK, BlockFacing.NORTH);
        place(harness, ours, centre, new BlockCell(0, 1, 0), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ours, centre, CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.SOUTH);
        // South of her, in front of her search array and well within her transporter's reach.
        ShipKey padded = plate(harness, new WorldPoint(-10.5, DECK, 40.5));
        place(harness, padded, centres.get(padded), new BlockCell(0, 1, 0), TransporterTypes.PAD_BLOCK,
                BlockFacing.NORTH);
        ShipKey bare = plate(harness, new WorldPoint(10.5, DECK, 46.5));
        ShipKey roomless = plate(harness, new WorldPoint(30.5, DECK, 52.5));

        // Her landing sites, as production's catalog reads them: one room over the bare ship's deck.
        TransportSiteCatalog sites = new TransportSiteCatalog(ship -> ship.equals(bare)
                ? Optional.of(roomOver(bare, centres.get(bare))) : Optional.empty(), harness.world.blocks(),
                harness.world.directory(), ship -> List.of());
        TransporterConsoleSource source = new TransporterConsoleSource(harness.world.directory(),
                harness.transporters, new TransportPassengerPort() {
                    @Override
                    public List<Passenger> standingOn(ShipHandle on, BlockCell pad) {
                        return List.of();
                    }

                    @Override
                    public Optional<Passenger> find(UUID actor, ShipHandle on) {
                        return Optional.empty();
                    }
                }, new TransporterConsoleSource.Projection(harness.world.state(),
                        ship -> Optional.of(ship.value()), player -> Optional.empty(),
                        new dev.voidcraft.application.transporter.TransportProjectionAudience(
                                TransportAffiliation.EVERYONE), sites));
        source.usePicture(new CrewSensorPicture(harness.knowledge));
        BlockCell console = centre.offset(CONSOLE.x(), CONSOLE.y(), CONSOLE.z());
        harness.runUntil(null, 200, () -> harness.transporters.installations().installationsOf(ours).size() == 1
                && !harness.stations.stationsOf(ours, StationRoles.TRANSPORTER).isEmpty());
        TransporterSystem.InstallationView installation =
                harness.transporters.installations().installationsOf(ours).get(0);

        // Nobody aboard her: no seat, so no sensor picture. The padded ship is live and in reach, and was offered.
        assertEquals(List.of(ours), source.targets(ours, installation), "only her own ship");
        assertEquals(1, source.view(ours, console, harness.tick().tick()).ships().size());

        // A crew member sits at her Transporter console: her search array's sweeps fill the crew's picture.
        SessionKey seat = new SessionKey(9_024L, 1);
        harness.stationGateway.openSession(seat, CREW, harness.world.handleOf(ours),
                harness.stations.stationsOf(ours, StationRoles.TRANSPORTER).get(0).id(), StationAccessMode.SERVER,
                harness.tick()).orElseThrow();
        // Until her sensors hold all three and the bare ship's landing sites are surveyed (a budgeted build).
        for (int i = 0; i < 600 && source.destinations(ours, installation).stream()
                .filter(TransporterSensedShipsIntegrationTest::choosable).count() < 3; i++) {
            harness.stationGateway.touch(seat, harness.tick());
            sites.tick(harness.tick().tick());
            harness.step(null);
        }
        Map<ShipKey, Optional<TransportFaultCode>> offered = new LinkedHashMap<>();
        source.destinations(ours, installation).forEach(row -> offered.put(row.ship(), row.unavailable()));
        assertEquals(List.of(ours, padded, bare, roomless), List.copyOf(offered.keySet()),
                "her own, then what her sensors hold, nearest first: " + offered + "; seats "
                        + harness.knowledge.all().stream().map(held -> held.context().ship() + ":"
                                + held.contacts().size()).toList());
        assertEquals(Optional.empty(), offered.get(padded));
        assertEquals(Optional.empty(), offered.get(bare), "no pad needed: a landing site is enough");
        assertEquals(Optional.of(TransportFaultCode.TARGET_NOT_READY), offered.get(roomless),
                "listed, with why it cannot be chosen");

        TransporterConsoleView view = source.view(ours, console, harness.tick().tick());
        assertEquals(4, view.ships().size());
        assertEquals(TransporterConsoleView.Relation.OWN, view.ships().get(0).relation());
        assertTrue(view.ships().get(0).chosen(), "her own ship until another is chosen");
        // At a detection's tier only a bearing sector and a range band are disclosed (DisclosureMatrix), never metres:
        // the row says what Tactical shows, and no more.
        TransporterConsoleView.ShipRow first = view.ships().get(1);
        assertTrue(first.bearingDegrees() >= 0 && first.bearingSpanDegrees() > 0 && first.rangeBands() > 0
                && first.distanceMetres() == -1, "a sector and a band: " + first);
        assertEquals(Optional.of(TransportFaultCode.TARGET_NOT_READY), view.ships().get(3).unavailable());

        // Choosing a row: the padded ship on her pad, the bare one at a landing site; the unavailable one is not sent.
        TransporterConsoles.Press toPad = source.press(ours, console, TransporterConsoles.BUTTON_SHIP_BASE + 1)
                .orElseThrow();
        assertEquals(StationCommandKinds.TRANSPORTER_SELECT_TARGET, toPad.kind());
        assertEquals(padded.value(), ((CommandPayload.TransporterTargetPayload) toPad.payload()).destinationShip());
        TransporterConsoles.Press toSite = source.press(ours, console, TransporterConsoles.BUTTON_SHIP_BASE + 2)
                .orElseThrow();
        assertEquals(StationCommandKinds.TRANSPORTER_SELECT_SITE, toSite.kind());
        assertEquals(bare.value(), ((CommandPayload.TransporterSitePayload) toSite.payload()).destinationShip());
        assertEquals(Optional.empty(), source.press(ours, console, TransporterConsoles.BUTTON_SHIP_BASE + 3));

        // Amendment 25: the ship computer reads the same rows as tokens and chooses one as its console key, then
        // locks, through the station pipeline from a seat holding the console. (No passenger stands in this rig, so
        // nobody is moved; LumenTransporterToolsTest covers the tool around the key.)
        TransporterConsoleView computer = source.computerView(ours).orElseThrow();
        assertEquals(view.ships(), computer.ships(), "the computer's view is the console's");
        assertEquals("ship 2", dev.voidcraft.adapter.fabric.transporter.TransporterTargetTokens.of(computer).get(1)
                .token());
        int key = dev.voidcraft.adapter.fabric.transporter.TransporterTargetTokens.button(computer, "ship 2")
                .orElseThrow();
        TransporterConsoles.Press chosen = source.computerPress(ours, key).orElseThrow();
        harness.stationGateway.acquire(seat, harness.tick()).orElseThrow();
        dev.voidcraft.model.station.StationId transporterConsole =
                harness.stations.stationsOf(ours, StationRoles.TRANSPORTER).get(0).id();
        long sequence = 1;
        var ack = harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(seat, sequence++,
                chosen.kind(), harness.world.handleOf(ours), transporterConsole,
                dev.voidcraft.model.station.CommandTarget.NONE, chosen.payload()), harness.tick());
        for (int i = 0; i < 3; i++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(null);
        }
        assertEquals(Optional.of(padded), harness.transporters.viewOf(ours, installation.installation().core().key(),
                harness.tick().tick()).orElseThrow().destinationShip(), "the computer chose the padded ship: " + ack
                + " " + chosen + " " + harness.transporters.viewOf(ours, installation.installation().core().key(),
                harness.tick().tick()).orElseThrow());
        TransporterConsoles.Press lock = source.computerPress(ours, TransporterConsoles.BUTTON_LOCK).orElseThrow();
        harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(seat, sequence,
                lock.kind(), harness.world.handleOf(ours), transporterConsole,
                dev.voidcraft.model.station.CommandTarget.NONE, lock.payload()), harness.tick());
        for (int i = 0; i < 400 && harness.transporters.viewOf(ours, installation.installation().core().key(),
                harness.tick().tick()).orElseThrow().stage().filter(stage -> stage
                        == dev.voidcraft.model.transporter.TransportStage.LOCKED).isEmpty(); i++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(null);
        }
        assertEquals(Optional.of(dev.voidcraft.model.transporter.TransportStage.LOCKED), harness.transporters.viewOf(
                ours, installation.installation().core().key(), harness.tick().tick()).orElseThrow().stage(),
                "locked on her pad: " + harness.transporters.viewOf(ours, installation.installation().core().key(),
                        harness.tick().tick()).orElseThrow());
    }

    @Test
    @DisplayName("a landing site 130 m out locks STABLE on a LIGHT core: range is counted once (plan section 10.5)")
    void aSiteWellInsideReachLocksStable() {
        // Found by the real-client tour: with range scored against the reduced reach as well as by it, a site lock
        // inside reach sat at LOCKING (about 0.69 here) with no fault. Scored against the nominal 256 m, it is 0.77.
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey ours = plate(harness, new WorldPoint(0.5, DECK, 0.5));
        BlockCell centre = centres.get(ours);
        for (int x = -3; x <= 3; x++) {
            place(harness, ours, centre, new BlockCell(x, 1, -1), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ours, centre, new BlockCell(-3, 1, -2), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        place(harness, ours, centre, CORE, TransporterTypes.CORE_LIGHT_BLOCK, BlockFacing.WEST);
        place(harness, ours, centre, BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST);
        place(harness, ours, centre, PAD, TransporterTypes.PAD_BLOCK, BlockFacing.NORTH);
        place(harness, ours, centre, new BlockCell(0, 1, 0), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ours, centre, CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.SOUTH);
        ShipKey bare = plate(harness, new WorldPoint(2.5, DECK, 130.5));
        TransportSiteCatalog sites = new TransportSiteCatalog(ship -> ship.equals(bare)
                ? Optional.of(roomOver(bare, centres.get(bare))) : Optional.empty(), harness.world.blocks(),
                harness.world.directory(), ship -> List.of());
        TransporterConsoleSource source = new TransporterConsoleSource(harness.world.directory(),
                harness.transporters, new TransportPassengerPort() {
                    @Override
                    public List<Passenger> standingOn(ShipHandle on, BlockCell pad) {
                        return List.of();
                    }

                    @Override
                    public Optional<Passenger> find(UUID actor, ShipHandle on) {
                        return Optional.empty();
                    }
                }, new TransporterConsoleSource.Projection(harness.world.state(),
                        ship -> Optional.of(ship.value()), player -> Optional.empty(),
                        new dev.voidcraft.application.transporter.TransportProjectionAudience(
                                TransportAffiliation.EVERYONE), sites));
        source.usePicture(new CrewSensorPicture(harness.knowledge));
        BlockCell console = centre.offset(CONSOLE.x(), CONSOLE.y(), CONSOLE.z());
        harness.runUntil(null, 200, () -> harness.transporters.installations().installationsOf(ours).size() == 1
                && !harness.stations.stationsOf(ours, StationRoles.TRANSPORTER).isEmpty());
        TransporterSystem.InstallationView installation =
                harness.transporters.installations().installationsOf(ours).get(0);
        SessionKey seat = new SessionKey(9_025L, 1);
        dev.voidcraft.model.station.StationId transporterConsole =
                harness.stations.stationsOf(ours, StationRoles.TRANSPORTER).get(0).id();
        harness.stationGateway.openSession(seat, CREW, harness.world.handleOf(ours), transporterConsole,
                StationAccessMode.SERVER, harness.tick()).orElseThrow();
        for (int i = 0; i < 600 && source.destinations(ours, installation).stream()
                .filter(TransporterSensedShipsIntegrationTest::choosable).count() < 2; i++) {
            harness.stationGateway.touch(seat, harness.tick());
            sites.tick(harness.tick().tick());
            harness.step(null);
        }
        harness.stationGateway.acquire(seat, harness.tick()).orElseThrow();
        long sequence = 1;
        for (int button : new int[] {TransporterConsoles.BUTTON_SHIP_BASE + 1, TransporterConsoles.BUTTON_LOCK}) {
            TransporterConsoles.Press press = source.press(ours, console, button).orElseThrow(
                    () -> new AssertionError("no press for " + button + ": " + source.destinations(ours,
                            installation)));
            harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(seat, sequence++,
                    press.kind(), harness.world.handleOf(ours), transporterConsole,
                    dev.voidcraft.model.station.CommandTarget.NONE, press.payload()), harness.tick());
            for (int i = 0; i < 3; i++) {
                harness.stationGateway.touch(seat, harness.tick());
                harness.step(null);
            }
        }
        java.util.function.Supplier<TransportOperations.OperationView> now = () -> harness.transporters.viewOf(ours,
                installation.installation().core().key(), harness.tick().tick()).orElseThrow();
        for (int i = 0; i < 400 && now.get().stage().filter(stage -> stage
                == dev.voidcraft.model.transporter.TransportStage.LOCKED).isEmpty(); i++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(null);
        }
        TransportOperations.OperationView locked = now.get();
        assertEquals(Optional.of(bare), locked.destinationShip(), "her landing site: " + locked);
        assertTrue(locked.distance() > 120 && locked.distance() < 140, "about 130 m: " + locked.distance());
        assertEquals(Optional.of(dev.voidcraft.model.transporter.TransportStage.LOCKED), locked.stage(),
                "locked: " + locked);
        assertTrue(locked.lockQuality() >= dev.voidcraft.model.transporter.LockQualityMath.STABLE,
                "stable: " + locked.lockQuality());
    }

    private static boolean choosable(dev.voidcraft.domain.transporter.TransportDestinationShips.Candidate row) {
        return row.available();
    }

    /** One room over a plate's deck: its cells one to three over the stone, within the plate. */
    private static CompartmentPublishedView roomOver(ShipKey ship, BlockCell centre) {
        CompartmentId room = new CompartmentId(1);
        return new CompartmentPublishedView(ship, 1, true, false, Map.of(room,
                new CompartmentAggregates(147, 100, false, centre.offset(0, 1, 0))), Map.of(),
                cell -> Math.abs(cell.x() - centre.x()) <= 3 && Math.abs(cell.z() - centre.z()) <= 3
                        && cell.y() > centre.y() && cell.y() <= centre.y() + 3 ? Optional.of(room) : Optional.empty());
    }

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
        ShipKey ship = harness.world.addShip(frame, new MassProperties(blocks.size() * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        centres.put(ship, centre);
        return ship;
    }

    private static void place(ScenarioHarness harness, ShipKey ship, BlockCell centre, BlockCell local,
            BlockTypeId type, BlockFacing facing) {
        harness.world.placeOriented(ship, centre.offset(local.x(), local.y(), local.z()), type, facing);
    }
}
