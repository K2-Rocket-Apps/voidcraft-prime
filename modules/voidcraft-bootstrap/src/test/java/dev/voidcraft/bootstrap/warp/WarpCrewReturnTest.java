package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamJoin;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class WarpCrewReturnTest {

    private static final ModelPoint FEET = new ModelPoint(7, 10, -2);

    @BeforeAll
    static void space() {
        VanillaRegistries.bootstrap();
    }

    private static ShipFrame rolled(DimensionKey world) {
        return new ShipFrame(world, FEET, new WorldPoint(40, 70, 9),
                Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2), 1.0);
    }

    private static final ShipKey SHIP = new ShipKey(8);
    private static final ShipKey OTHER = new ShipKey(9);
    private static final BlockRegion DECK = BlockRegion.of(new BlockCell(7, 10, -2));

    @Test
    void aCrewMemberLeavingDuringAJoinHasNotYetMadeTheMoveIntoTheBubble() {
        WorldPoint own = new WorldPoint(5_660_000.5, 128.5, 5_600_000.5);
        WarpJournal flying = new WarpJournal(SHIP, 4, WarpJournal.Stage.IN_CORRIDOR, 3, Optional.of(own), 2);
        WarpRecord.Bubble bubble = new WarpRecord.Bubble(OTHER, 7, BubbleSlots.Side.BEHIND, 0, 0, 0, 455);
        WarpJournal join = SlipstreamJoin.intent(flying, bubble,
                new WorldPoint(5_620_000.5, 128.5, 5_599_545.5));
        assertEquals(2, WarpRuntime.lastPlaced(flying));
        assertEquals(2, WarpRuntime.lastPlaced(join));
        assertEquals(3, WarpRuntime.lastPlaced(SlipstreamJoin.joined(join, 1)));
    }

    @Test
    void bothWarpHopsKeepTheFeetOfSomeoneOnARolledDeck() {
        ShipFrame ship = rolled(SpaceDimension.KEY);
        WorldPoint at = ShipCrewCarrier.standingAt(ship, FEET, 1.62);
        WarpPassenger rider = new WarpPassenger(true, Optional.empty(), Optional.empty(), Optional.empty());
        ModelPoint aboard = rider.local(SHIP, ship, at, 1.62);
        WorldPoint placed = ShipCrewCarrier.standingAt(ship, aboard, 1.62);
        assertEquals(0, placed.distanceTo(at), 1e-8);
    }

    @Test
    void anAcceptedFootingWinsAgainstALaggingPoseAndAnOverlappingShuttle() {
        ShipFrame ship = rolled(SpaceDimension.KEY);
        WorldPoint late = ShipCrewCarrier.standingAt(ship, new ModelPoint(7, 10, -6), 1.62);
        WarpPassenger rider = new WarpPassenger(true, Optional.empty(), Optional.of(SHIP), Optional.of(FEET));
        assertEquals(FEET, rider.local(SHIP, ship, late, 1.62));
        assertEquals(true, rider.aboard(SHIP, DECK, FEET));
        assertEquals(false, rider.aboard(OTHER, DECK, FEET));
    }

    @Test
    void aNearbyBubbleCannotTakeSomeoneStandingOnAnotherDeck() {
        WarpPassenger free = new WarpPassenger(true, Optional.empty(), Optional.empty(), Optional.empty());
        ModelPoint near = new ModelPoint(11.5, 10, -2);
        assertEquals(true, free.aboard(OTHER, DECK, near));
        WarpPassenger supported = free.supportedBy(Optional.of(SHIP));
        assertEquals(false, supported.aboard(OTHER, DECK, near));
        assertEquals(true, supported.aboard(SHIP, DECK, FEET));
        WarpPassenger held = new WarpPassenger(true, Optional.empty(), Optional.of(SHIP), Optional.of(FEET));
        assertEquals(held, held.supportedBy(Optional.of(OTHER)));
        WarpPassenger seated = new WarpPassenger(true, Optional.of(SHIP), Optional.empty(), Optional.empty());
        assertEquals(seated, seated.supportedBy(Optional.of(OTHER)));
    }

    @Test
    void deathOnDeckIsNeitherARiderNorAnOutsideCameraForThatShip() {
        WarpPassenger dead = new WarpPassenger(false, Optional.empty(), Optional.empty(), Optional.empty())
                .supportedBy(Optional.of(SHIP));
        assertEquals(false, dead.aboard(SHIP, DECK, FEET));
        assertEquals(true, dead.deathOnDeck(SHIP));
        assertEquals(false, dead.deathOnDeck(OTHER));
    }

    @Test
    void aSeatDecidesWhichShipCarriesItsRider() {
        WarpPassenger seated = new WarpPassenger(true, Optional.of(SHIP), Optional.of(OTHER), Optional.empty());
        assertEquals(false, seated.aboard(OTHER, DECK, FEET));
        assertEquals(true, seated.aboard(SHIP, DECK, new ModelPoint(7, 10, -22)));
        assertEquals(false, seated.dismount());
        WarpPassenger dead = new WarpPassenger(false, Optional.of(SHIP), Optional.empty(), Optional.empty());
        assertEquals(false, dead.aboard(SHIP, DECK, FEET));
    }

    @Test
    void anOccupiedVanillaBoatTravelsWithItsRider() {
        WarpPassenger rider = new WarpPassenger(true, Optional.empty(), Optional.empty(), Optional.empty());
        assertEquals(true, rider.aboard(SHIP, DECK, FEET));
        assertEquals(true, rider.dismount());
        assertEquals(true, WarpPassenger.carryVehicle(false, true));
        assertEquals(false, WarpPassenger.carryVehicle(false, false));
    }

    @Test
    void aWarpWhileOfflineCannotOverwriteAPlanetArrival() {
        var saved = new WarpJournal.CrewRecord(new UUID(0, 3), new ShipKey(8), FEET.x(), FEET.y(), FEET.z(), 1);
        DimensionKey ground = new DimensionKey("minecraft", "overworld");
        assertEquals(Optional.of(FEET), WarpRuntime.rejoinFeet(rolled(SpaceDimension.KEY), saved, SpaceDimension.KEY));
        assertEquals(Optional.empty(), WarpRuntime.rejoinFeet(rolled(ground), saved, SpaceDimension.KEY));
        assertEquals(Optional.of(FEET), WarpRuntime.rejoinFeet(rolled(ground), saved, ground));
        assertEquals(Optional.empty(), WarpRuntime.rejoinFeet(rolled(SpaceDimension.KEY), saved, ground));
    }

    @Test
    void aWarpKeepsTheSameFeetOnARolledDeck() {
        ShipFrame ship = rolled(SpaceDimension.KEY);
        WorldPoint standing = ShipCrewCarrier.standingAt(ship, FEET, 1.62);
        ModelPoint local = WarpRuntime.logoutFeet(ship, standing, 1.62);
        assertEquals(FEET.x(), local.x(), 1e-8);
        assertEquals(FEET.y(), local.y(), 1e-8);
        assertEquals(FEET.z(), local.z(), 1e-8);
    }
}
