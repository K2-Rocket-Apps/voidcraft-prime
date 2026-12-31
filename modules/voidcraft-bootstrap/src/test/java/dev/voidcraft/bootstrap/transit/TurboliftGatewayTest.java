package dev.voidcraft.bootstrap.transit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.transit.TurboliftCar;
import dev.voidcraft.application.transit.TurboliftGateway;
import dev.voidcraft.application.transit.TurboliftRide;
import dev.voidcraft.application.transit.TurboliftRider;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.transit.TurboliftDiscoveryRules;
import dev.voidcraft.domain.transit.TurboliftNames;
import dev.voidcraft.domain.transit.TurboliftTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transit.TurboliftFault;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Issue #281's authority and transit contract, against the fake ship world's real locator, frame,
 * block and proximity ports and a real component registry.
 *
 * <p>The client's only say is an index into the stops the server listed; everything here is about
 * what the gateway decides from authoritative state when a ride is asked for.
 */
class TurboliftGatewayTest {

    private static final BlockTypeId PAD = TurboliftTypes.TURBOLIFT_BLOCK;
    private static final ActorKey RIDER = new ActorKey(41L);
    /** A standing player's eye height. */
    private static final double EYE = 1.62;
    private static final BlockCell BRIDGE = new BlockCell(8, 20, 4);
    // The bow is +Z (ADR-0062).
    private static final BlockCell FORE = new BlockCell(8, 15, 28);
    private static final BlockCell AFT = new BlockCell(8, 15, 2);
    private static final BlockCell ENGINEERING = new BlockCell(8, 10, 16);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private TurboliftGateway gateway;
    private long tick = 1_000L;
    /** Where the rider's feet are, in the ship's frame: what the server's record of them says. */
    private ModelPoint riderFeet;

    @BeforeEach
    void buildShip() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int deck : new int[] {10, 15, 20}) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 32; z++) {
                    blocks.put(new BlockCell(x, deck, z), FakeShipWorld.STONE);
                }
            }
        }
        for (BlockCell pad : List.of(BRIDGE, FORE, AFT, ENGINEERING)) {
            blocks.put(pad, PAD);
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(8, 15, 16),
                        new WorldPoint(500, 90, -300), Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), 1.0),
                new MassProperties(1_500_000.0, new ModelPoint(8, 15, 16)), blocks);
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        TurboliftTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        for (BlockCell pad : List.of(BRIDGE, FORE, AFT, ENGINEERING)) {
            register(ship, pad, TurboliftDiscoveryRules.DEFAULT_HEALTH, ComponentOperatingState.OPERATIONAL);
        }
        gateway = gateway((key, dimension, cell) -> cell.equals(BRIDGE) ? Optional.of("Main Bridge")
                : Optional.empty());
        place(BRIDGE.offset(0, 1, 0));
    }

    /** Puts the rider's feet in a cell, as the platform records them, standing upright on her deck. */
    private void place(BlockCell feet) {
        world.placeActor(ship, RIDER, feet);
        riderFeet = new ModelPoint(feet.x() + 0.5, feet.y(), feet.z() + 0.5);
    }

    private TurboliftRider rider() {
        ShipFrame frame = world.frameOf(ship);
        // Upright in her frame: the eye is EYE along her up, whatever her attitude.
        return new TurboliftRider(RIDER,
                frame.toWorld(new ModelPoint(riderFeet.x(), riderFeet.y() + EYE, riderFeet.z())), EYE);
    }

    private TurboliftGateway gateway(TurboliftNames names) {
        return new TurboliftGateway(world.locator(), world.state(), world.blocks(), world.proximity(), registry,
                names);
    }

    private ComponentRecord register(ShipKey owner, BlockCell cell, ComponentHealth health,
            ComponentOperatingState state) {
        return registry.register(owner, TurboliftTypes.TURBOLIFT,
                new ComponentPlacement(cell, TurboliftDiscoveryRules.UP), health, state, Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
    }

    private TurboliftCar carAtBridge() {
        return gateway.carAt(PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)).orElseThrow();
    }

    private TurboliftStop stop(TurboliftCar car, BlockCell cell) {
        return car.stops().stream().filter(stop -> stop.cell().equals(cell)).findFirst().orElseThrow();
    }

    private TurboliftRide rideTo(BlockCell from, long padKey) {
        return gateway.ride(rider(), PlacedBlock.host(FakeShipWorld.OVERWORLD, from), padKey, tick);
    }

    @Test
    void aCarListsEveryPadOfItsShipByDeckCountedFromTheTop() {
        TurboliftCar car = carAtBridge();

        assertEquals(List.of("Deck 1 · Main Bridge", "Deck 2 · Aft", "Deck 2 · Fore", "Deck 3"),
                car.stops().stream().map(TurboliftStop::label).toList());
        assertEquals(BRIDGE, car.here().cell());
        assertEquals(1, stop(car, BRIDGE).deck());
        assertEquals(2, stop(car, FORE).deck());
        assertEquals(3, stop(car, ENGINEERING).deck());
    }

    @Test
    void aRideArrivesOnTopOfTheDestinationPadWhereTheShipIsNow() {
        TurboliftStop fore = stop(carAtBridge(), FORE);
        // She flies between the panel opening and the press: the rider must land on the pad where
        // it is now, not where it was when the list was drawn.
        world.reposition(ship, new WorldPoint(-2_000, 140, 900), Rotation.ofAxisAngle(0, 1, 0, -Math.PI / 3));

        TurboliftRide ride = rideTo(BRIDGE, fore.padKey());

        TurboliftRide.Arrived arrived = assertInstanceOf(TurboliftRide.Arrived.class, ride);
        WorldPoint expected = world.frameOf(ship).toWorld(new ModelPoint(8.5, 16.05, 28.5));
        assertEquals(expected.x(), arrived.feet().x(), 1e-9);
        assertEquals(expected.y(), arrived.feet().y(), 1e-9);
        assertEquals(expected.z(), arrived.feet().z(), 1e-9);
        assertEquals(FakeShipWorld.OVERWORLD, arrived.dimension());
        assertEquals(fore, arrived.stop());
        // The same point in her own frame, which a held rider's client lands on (ADR-0079): she
        // keeps flying in the ticks the move takes to arrive.
        assertEquals(ship, arrived.ship());
        assertEquals(new ModelPoint(8.5, 16.05, 28.5), arrived.shipFeet());
    }

    @Test
    void aRiderNotStandingAtThePadIsRefusedAndNothingMoves() {
        long aft = stop(carAtBridge(), AFT).padKey();
        place(new BlockCell(8, 11, 30));

        assertEquals(new TurboliftRide.Refused(TurboliftFault.OUT_OF_REACH), rideTo(BRIDGE, aft));
        assertFalse(gateway.standingOn(rider(), PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)));

        world.removeActor(ship, RIDER);
        assertEquals(new TurboliftRide.Refused(TurboliftFault.OUT_OF_REACH), rideTo(BRIDGE, aft));
    }

    @Test
    void withinReachIsNotInTheCarARiderBesideThePadOrOnTheHullAboveItIsRefused() {
        long aft = stop(carAtBridge(), AFT).padKey();

        // Two cells across her deck, the far side of a wall from the pad: within 4.5 m, not in the car.
        place(BRIDGE.offset(2, 1, 0));
        assertEquals(new TurboliftRide.Refused(TurboliftFault.OUT_OF_REACH), rideTo(BRIDGE, aft));
        assertFalse(gateway.standingOn(rider(), PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)));

        // On the hull over the pad, three cells up: a stranger on EVA, past every airlock (ADR-0049).
        place(BRIDGE.offset(0, 4, 0));
        assertEquals(new TurboliftRide.Refused(TurboliftFault.OUT_OF_REACH), rideTo(BRIDGE, aft));

        place(BRIDGE.offset(0, 1, 0));
        assertTrue(gateway.standingOn(rider(), PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)));
        assertInstanceOf(TurboliftRide.Arrived.class, rideTo(BRIDGE, aft));
    }

    @Test
    void oneFootOnThePadIsStandingOnItAndAStepPastItIsNot() {
        riderFeet = new ModelPoint(BRIDGE.x() + 1.0 + 0.4, BRIDGE.y() + 1.0, BRIDGE.z() + 0.5);
        assertTrue(gateway.standingOn(rider(), PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)));

        riderFeet = new ModelPoint(BRIDGE.x() + 1.0 + 0.6, BRIDGE.y() + 1.0, BRIDGE.z() + 0.5);
        assertFalse(gateway.standingOn(rider(), PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)));
    }

    @Test
    void aRiderUprightOnARolledDeckIsFoundOnThePadAlongHerDownNotTheWorlds() {
        // Rolled 40 degrees: the world point 1.62 m below the eye is 1.04 m off across her deck,
        // past the pad's edge. The gateway must walk down her own axis to find the feet on it.
        world.reposition(ship, new WorldPoint(500, 90, -300), Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(40)));
        TurboliftRider upright = rider();
        ModelPoint naive = world.frameOf(ship).toModel(new WorldPoint(upright.eye().x(), upright.eye().y() - EYE,
                upright.eye().z()));
        assertTrue(Math.abs(naive.x() - riderFeet.x()) > 0.5 + 0.5, "the roll must matter for this test");

        assertTrue(gateway.standingOn(upright, PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)));
    }

    @Test
    void aPadOfAnotherShipIsNeverADestination() {
        ShipKey other = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(0, 70, 0), 1.0);
        ComponentRecord foreign = register(other, new BlockCell(3, 8, 3), TurboliftDiscoveryRules.DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL);

        assertEquals(new TurboliftRide.Refused(TurboliftFault.UNKNOWN_DESTINATION),
                rideTo(BRIDGE, foreign.key().value()));
        assertTrue(carAtBridge().stops().stream().noneMatch(stop -> stop.padKey() == foreign.key().value()));
    }

    @Test
    void theSamePadAndAnArbitraryKeyAreRefusedByName() {
        TurboliftCar car = carAtBridge();

        assertEquals(new TurboliftRide.Refused(TurboliftFault.SAME_PAD), rideTo(BRIDGE, car.here().padKey()));
        assertEquals(new TurboliftRide.Refused(TurboliftFault.UNKNOWN_DESTINATION), rideTo(BRIDGE, 987_654L));
    }

    @Test
    void aDestroyedPadIsLeftOffTheListAndSaysSoIfRiddenTo() {
        long before = stop(carAtBridge(), ENGINEERING).padKey();
        ComponentRecord pad = registry.byCapability(ship, TurboliftTypes.TURBOLIFT_CAPABILITY).stream()
                .filter(record -> record.key().value() == before).findFirst().orElseThrow();
        registry.update(pad.key(), ship, pad.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, Optional.empty(), ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(2L)).orElseThrow();

        assertTrue(carAtBridge().stops().stream().noneMatch(stop -> stop.padKey() == before));
        assertEquals(new TurboliftRide.Refused(TurboliftFault.DESTINATION_OUT_OF_SERVICE), rideTo(BRIDGE, before));
    }

    @Test
    void aBlockedDestinationIsRefusedUntilItIsCleared() {
        long aft = stop(carAtBridge(), AFT).padKey();
        world.authorBlockChange(ship, new BlockMutation.SetBlock(AFT.offset(0, 2, 0), FakeShipWorld.STONE));

        assertEquals(new TurboliftRide.Refused(TurboliftFault.DESTINATION_OBSTRUCTED), rideTo(BRIDGE, aft));

        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(AFT.offset(0, 2, 0)));
        assertInstanceOf(TurboliftRide.Arrived.class, rideTo(BRIDGE, aft));
    }

    @Test
    void aRiderRidesAtMostOncePerCooldown() {
        TurboliftCar car = carAtBridge();
        assertInstanceOf(TurboliftRide.Arrived.class, rideTo(BRIDGE, stop(car, ENGINEERING).padKey()));

        place(ENGINEERING.offset(0, 1, 0));
        tick += TurboliftGateway.COOLDOWN_TICKS - 1;
        assertEquals(new TurboliftRide.Refused(TurboliftFault.COOLING_DOWN),
                rideTo(ENGINEERING, stop(car, BRIDGE).padKey()));

        tick += 1;
        assertInstanceOf(TurboliftRide.Arrived.class, rideTo(ENGINEERING, stop(car, BRIDGE).padKey()));
    }

    @Test
    void aBlockOfTheOrdinaryWorldIsNoCar() {
        BlockCell ordinary = new BlockCell(90_000, 64, 90_000);

        assertTrue(gateway.carAt(PlacedBlock.host(FakeShipWorld.OVERWORLD, ordinary)).isEmpty());
        assertEquals(new TurboliftRide.Refused(TurboliftFault.NOT_A_PAD),
                rideTo(ordinary, stop(carAtBridge(), AFT).padKey()));
    }

    @Test
    void aShipBlockThatIsNotAPadIsNoCar() {
        assertTrue(gateway.carAt(PlacedBlock.host(FakeShipWorld.OVERWORLD, new BlockCell(3, 15, 3))).isEmpty());
    }

    @Test
    void unnamedPadsAreStillToldApartByPosition() {
        gateway = gateway(TurboliftNames.NONE);

        assertEquals(List.of("Deck 1", "Deck 2 · Aft", "Deck 2 · Fore", "Deck 3"),
                carAtBridge().stops().stream().map(TurboliftStop::label).toList());
    }

    @Test
    void aShipWithMorePadsThanACarCanListOffersItsOwnPadAndTheNearestDecks() {
        // Seventy pads stacked one to a deck; the car at the middle one can list 64.
        List<BlockCell> column = new java.util.ArrayList<>();
        for (int y = 30; y < 100; y++) {
            BlockCell pad = new BlockCell(12, y, 12);
            column.add(pad);
            register(ship, pad, TurboliftDiscoveryRules.DEFAULT_HEALTH, ComponentOperatingState.OPERATIONAL);
        }
        BlockCell middle = new BlockCell(12, 65, 12);

        List<TurboliftStop> stops = new dev.voidcraft.domain.transit.TurboliftDirectory(registry,
                (key, dimension, cell) -> Optional.empty()).stops(ship, FakeShipWorld.OVERWORLD, middle);

        assertEquals(TurboliftStop.MAX_STOPS_PER_CAR, stops.size());
        assertTrue(stops.stream().anyMatch(stop -> stop.cell().equals(middle)), "a car always lists its own pad");
        // The farthest decks from the rider are the ones left off; the nearest never are.
        int farthest = stops.stream().mapToInt(stop -> Math.abs(stop.cell().y() - middle.y())).max().orElseThrow();
        int nearestLeftOff = column.stream().filter(pad -> stops.stream().noneMatch(stop -> stop.cell().equals(pad)))
                .mapToInt(pad -> Math.abs(pad.y() - middle.y())).min().orElseThrow();
        assertTrue(nearestLeftOff >= farthest, "a nearer deck was dropped for a farther one");
    }

    @Test
    void underWayTheServersTrailingRecordOfTheRiderIsAllowedAlongHerTravelOnly() {
        // She flies bow-first (+Z in her frame) at 28 m/s. A client places its player through its own
        // copy of her transform, a few ticks behind the server's, so the server sees the rider aft of
        // the pad they are standing on: 3.6 m, measured live.
        WorldPoint bowPoint = world.frameOf(ship).toWorld(new ModelPoint(8.5, 21.0, 30.0));
        WorldPoint sternPoint = world.frameOf(ship).toWorld(new ModelPoint(8.5, 21.0, 0.0));
        double length = Math.sqrt(Math.pow(bowPoint.x() - sternPoint.x(), 2)
                + Math.pow(bowPoint.y() - sternPoint.y(), 2) + Math.pow(bowPoint.z() - sternPoint.z(), 2));
        double speed = 28.0;
        world.setVelocities(ship, new dev.voidcraft.model.space.WorldVector(
                (bowPoint.x() - sternPoint.x()) / length * speed, (bowPoint.y() - sternPoint.y()) / length * speed,
                (bowPoint.z() - sternPoint.z()) / length * speed), new dev.voidcraft.model.space.WorldVector(0, 0, 0));

        riderFeet = new ModelPoint(BRIDGE.x() + 0.5, BRIDGE.y() + 1.0, BRIDGE.z() + 0.5 - 3.6);
        assertTrue(gateway.standingOn(rider(),
                PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)), "trailing aft, along her travel");

        riderFeet = new ModelPoint(BRIDGE.x() + 0.5, BRIDGE.y() + 1.0, BRIDGE.z() + 0.5 + 3.6);
        assertFalse(gateway.standingOn(rider(),
                PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)), "ahead of the pad is not a lag");

        riderFeet = new ModelPoint(BRIDGE.x() + 0.5 + 3.6, BRIDGE.y() + 1.0, BRIDGE.z() + 0.5);
        assertFalse(gateway.standingOn(rider(),
                PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)), "beside it stays refused");

        riderFeet = new ModelPoint(BRIDGE.x() + 0.5, BRIDGE.y() + 4.0, BRIDGE.z() + 0.5 - 3.6);
        assertFalse(gateway.standingOn(rider(),
                PlacedBlock.host(FakeShipWorld.OVERWORLD, BRIDGE)), "on the hull above stays refused");
    }
}
