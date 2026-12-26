package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpCrew.Bubble;
import dev.voidcraft.domain.warp.WarpCrew.Hull;
import dev.voidcraft.domain.warp.WarpCrew.Person;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0171 Amendment 7: the one rule for who is aboard a ship, for her warp drive. */
class WarpCrewTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final UUID WHO = new UUID(0, 1);
    private static final ShipKey SHIP = new ShipKey(7);
    private static final BlockRegion EXTENT = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(19, 9, 19));

    private static Hull hull(double x, double slack) {
        return new Hull(new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(x, 0, 0), Rotation.IDENTITY, 1),
                EXTENT, slack);
    }

    private static Person at(double x, double y, double z) {
        return new Person(WHO, SPACE, new WorldPoint(x, y, z), true);
    }

    private static boolean aboard(Person person, State state, Set<UUID> riders, Optional<Hull> hull) {
        return WarpCrew.aboard(person, new Bubble(SHIP, state, SPACE, riders, hull));
    }

    @Test
    void herBubbleIsFourBlocksRoundHerAndEightAbove() {
        Optional<Hull> hull = Optional.of(hull(0, 0));
        assertTrue(aboard(at(-4, 5, 5), State.CHARGING, Set.of(), hull));
        assertFalse(aboard(at(-4.01, 5, 5), State.CHARGING, Set.of(), hull));
        assertTrue(aboard(at(24, 5, 5), State.CHARGING, Set.of(), hull));
        assertFalse(aboard(at(24.01, 5, 5), State.CHARGING, Set.of(), hull));
        assertTrue(aboard(at(5, 18, 5), State.CHARGING, Set.of(), hull));
        assertFalse(aboard(at(5, 18.01, 5), State.CHARGING, Set.of(), hull));
        assertTrue(aboard(at(5, -4, 5), State.CHARGING, Set.of(), hull));
        assertFalse(aboard(at(5, -4.01, 5), State.CHARGING, Set.of(), hull));
    }

    @Test
    void theBubbleTurnsWithHer() {
        Hull turned = new Hull(new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(0, 0, 0),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI), 1), EXTENT, 0);
        assertTrue(aboard(at(-10, 5, -10), State.CHARGING, Set.of(), Optional.of(turned)));
        assertFalse(aboard(at(10, 5, 10), State.CHARGING, Set.of(), Optional.of(turned)));
    }

    /** The bug: the roster taken when the spin-up began still counted someone who had stepped off. */
    @Test
    void theRosterTakenAtEngageDecidesNothingDuringTheSpinUp() {
        assertEquals(Set.of(), WarpCrew.ridersOf(State.ENGAGING, false, false, Set.of(WHO), Set.of()));
        assertEquals(Set.of(WHO), WarpCrew.ridersOf(State.ENGAGING, true, false, Set.of(WHO), Set.of()),
                "from the move on, whoever it took is hers");
    }

    @Test
    void whomAMoveCarriedAreHersUntilTheirPositionsCatchUp() {
        for (State state : List.of(State.TRANSIT, State.DROPPING_OUT, State.ARRIVING)) {
            assertEquals(Set.of(WHO), WarpCrew.ridersOf(state, false, false, Set.of(WHO), Set.of()), state.name());
        }
        assertEquals(Set.of(WHO), WarpCrew.ridersOf(State.COOLDOWN, false, false, Set.of(), Set.of(WHO)),
                "just placed at the far end");
        assertEquals(Set.of(), WarpCrew.ridersOf(State.TRANSIT, false, false, Set.of(), Set.of(WHO)),
                "someone who fell out of the bubble is not held by the placement that put them in it");
        assertEquals(Set.of(), WarpCrew.ridersOf(State.TRANSIT, false, true, Set.of(WHO), Set.of(WHO)),
                "a ship whose place is being recovered holds nobody on the word of an old roster");
    }

    @Test
    void theDeadAndThoseInAnotherDimensionAreAboardNothing() {
        Person dead = new Person(WHO, SPACE, new WorldPoint(5, 5, 5), false);
        Person elsewhere = new Person(WHO, new DimensionKey("minecraft", "overworld"), new WorldPoint(5, 5, 5), true);
        for (Set<UUID> riders : List.of(Set.<UUID>of(), Set.of(WHO))) {
            assertFalse(aboard(dead, State.TRANSIT, riders, Optional.of(hull(0, 0))));
            assertFalse(aboard(elsewhere, State.TRANSIT, riders, Optional.of(hull(0, 0))));
        }
    }

    @Test
    void ofTwoBubblesTheMoveThatCarriesThemThenTheShipInWarpThenTheSmallerHullIsTheirs() {
        ShipKey carrier = new ShipKey(1);
        ShipKey shuttle = new ShipKey(2);
        Hull small = new Hull(hull(0, 0).frame(), BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(4, 4, 4)), 0);
        Bubble big = new Bubble(carrier, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 0)));
        Bubble little = new Bubble(shuttle, State.IDLE, SPACE, Set.of(), Optional.of(small));
        Person person = at(2, 2, 2);
        assertEquals(Optional.of(shuttle), WarpCrew.shipOf(person, List.of(big, little)));
        Bubble going = new Bubble(carrier, State.ENGAGING, SPACE, Set.of(), Optional.of(hull(0, 0)));
        assertEquals(Optional.of(carrier), WarpCrew.shipOf(person, List.of(little, going)));
        Bubble carrying = new Bubble(shuttle, State.ENGAGING, SPACE, Set.of(WHO), Optional.empty());
        assertEquals(Optional.of(shuttle), WarpCrew.shipOf(person, List.of(going, carrying)));
        assertEquals(Optional.empty(), WarpCrew.shipOf(at(500, 2, 2), List.of(big, little)));
    }

    private static Person seated(ShipKey ship, WorldPoint at, boolean alive) {
        return new Person(WHO, SPACE, at, alive, Optional.of(ship), 0);
    }

    /**
     * A seat is certain. A ship's bubble moves her and whoever stands in it, never another ship, so the pilot of one
     * parked on her deck stays with the one they sit in, whatever a roster says.
     */
    @Test
    void whoeverSitsInAShipsSeatIsAboardThatShipAndNoOther() {
        ShipKey carrier = new ShipKey(1);
        ShipKey shuttle = new ShipKey(2);
        Bubble going = new Bubble(carrier, State.TRANSIT, SPACE, Set.of(WHO), Optional.of(hull(0, 0)));
        Bubble parked = new Bubble(shuttle, State.IDLE, SPACE, Set.of(), Optional.of(hull(2, 0)));
        Person pilot = seated(shuttle, new WorldPoint(5, 5, 5), true);
        assertFalse(WarpCrew.aboard(pilot, going), "inside her bubble and on her roster, in another ship's seat");
        assertEquals(Optional.of(shuttle), WarpCrew.shipOf(pilot, List.of(going, parked)));
        assertEquals(Optional.empty(), WarpCrew.shipOf(pilot, List.of(going)));
        Person farRead = seated(carrier, new WorldPoint(400, 5, 5), true);
        assertTrue(WarpCrew.aboard(farRead, new Bubble(carrier, State.CHARGING, SPACE, Set.of(),
                Optional.of(hull(0, 0)))), "her own seat holds them wherever their position reads");
        assertFalse(WarpCrew.aboard(seated(carrier, new WorldPoint(5, 5, 5), false), going), "the dead sit nowhere");
    }

    /** Four metres round a hull is another ship's deck as often as not: the hull a player is nearest is theirs. */
    @Test
    void theSmallerHullTakesNobodyWhoIsNearerTheOther() {
        ShipKey carrier = new ShipKey(1);
        ShipKey shuttle = new ShipKey(2);
        Hull parked = new Hull(new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(2, 0, 2),
                Rotation.IDENTITY, 1), BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(4, 4, 4)), 0);
        for (State state : List.of(State.IDLE, State.CHARGING)) {
            Bubble big = new Bubble(carrier, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 0)));
            Bubble little = new Bubble(shuttle, state, SPACE, Set.of(), Optional.of(parked));
            assertEquals(Optional.of(carrier), WarpCrew.shipOf(at(10, 2, 4), List.of(big, little)),
                    "on her deck, three blocks from the shuttle, whose drive is " + state);
            assertEquals(Optional.of(shuttle), WarpCrew.shipOf(at(4, 2, 4), List.of(big, little)), "in the shuttle");
            assertEquals(Optional.of(shuttle), WarpCrew.shipOf(at(4, 2, -2), List.of(big, new Bubble(shuttle, state,
                    SPACE, Set.of(), Optional.of(new Hull(new ShipFrame(SPACE, new ModelPoint(0, 0, 0),
                    new WorldPoint(2, 0, -6), Rotation.IDENTITY, 1), parked.extent(), 0))))), "in one alongside");
        }
    }

    /** A ship in warp comes first because she is about to take whoever is in her bubble: them, and nobody else. */
    @Test
    void aShipInWarpComesFirstOnlyForThoseHerBubbleWouldTake() {
        ShipKey carrier = new ShipKey(1);
        ShipKey shuttle = new ShipKey(2);
        BlockRegion small = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(4, 4, 4));
        ShipFrame parked = new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(0, 0, 0), Rotation.IDENTITY,
                1);
        Bubble big = new Bubble(carrier, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 0)));
        // Five blocks off her is outside her bubble; what she flew with a moment ago still widens it.
        Bubble coasting = new Bubble(shuttle, State.ENGAGING, SPACE, Set.of(), Optional.of(new Hull(parked, small,
                10)));
        assertEquals(Optional.of(carrier), WarpCrew.shipOf(at(10, 2, 2), List.of(big, coasting)));
        assertEquals(Optional.of(shuttle), WarpCrew.shipOf(at(8, 2, 2), List.of(big, coasting)));
        assertEquals(Optional.of(shuttle), WarpCrew.shipOf(at(10, 2, 2), List.of(coasting)),
                "with no other ship round them they are hers, read late");
    }

    /**
     * A position is behind a flying hull by the client's own delay ({@link WarpHulls}) and by the round trip: at 150
     * m/s and 150 ms, seven ticks, which is 52 m.
     */
    @Test
    void someoneOnASlowConnectionIsReadFartherBehindAFlyingHullAndIsStillAboardHer() {
        double speed = 150;
        Hull flying = hull(0, speed * WarpHulls.LAG_TICKS / 20);
        WorldPoint read = new WorldPoint(2 - speed * 7 / 20, 5, 5);
        Bubble bubble = new Bubble(SHIP, State.CHARGING, SPACE, Set.of(), Optional.of(flying));
        assertTrue(WarpCrew.aboard(new Person(WHO, SPACE, read, true, Optional.empty(), 3), bubble));
        assertFalse(WarpCrew.aboard(new Person(WHO, SPACE, read, true), bubble), "nobody is read that late at 0 ms");
        assertFalse(WarpCrew.aboard(new Person(WHO, SPACE, new WorldPoint(-5, 5, 5), true, Optional.empty(), 10),
                new Bubble(SHIP, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 0)))),
                "a hull at rest has exactly her bubble whatever the delay");
        assertFalse(WarpCrew.aboard(new Person(WHO, SPACE, new WorldPoint(-500, 5, 5), true, Optional.empty(), 100),
                bubble), "and a dead connection does not widen it without end");
    }

    /**
     * Seen live: a planet let her go tilted in space, and her next jump put her rider two blocks above her deck and a
     * block and a half along it. Who stands on her deck stands with their eye along her own up, so where their feet
     * are is not the point their position is, and they are put back by their feet.
     */
    @Test
    void onATiltedHullSomeoneStandsWhereTheirFeetAre() {
        ModelPoint feet = new ModelPoint(8, 1, 9);
        for (Rotation tilt : List.of(Rotation.IDENTITY, Rotation.ofAxisAngle(0.7, 0, 0.71, Math.toRadians(109)),
                Rotation.ofAxisAngle(0, 0, 1, Math.PI))) {
            ShipFrame frame = new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(600, 120, 40_000), tilt, 1);
            WorldPoint eye = frame.toWorld(new ModelPoint(feet.x(), feet.y() + 1.62, feet.z()));
            ModelPoint stood = WarpCrew.stoodAt(at(eye.x(), eye.y() - 1.62, eye.z()), new Bubble(SHIP, State.ENGAGING,
                    SPACE, Set.of(), Optional.of(new Hull(frame, EXTENT, 0))), Optional.empty()).orElseThrow();
            assertEquals(0, Math.hypot(Math.hypot(stood.x() - feet.x(), stood.y() - feet.y()), stood.z() - feet.z()),
                    1e-6, "metres from where they stand, on a hull turned " + tilt);
        }
    }

    /**
     * She flies at 100 m/s and somebody walking her corridor logs out: the server reads them where their client last
     * put them, half a second astern. Whoever warps her while they are away has them put back at the point remembered
     * here, and that was the nearest of her bubble to it: four metres outside her hull, in the vacuum.
     */
    @Test
    void whoHerGravityHoldsStandsWhereItHoldsThemHoweverLateTheyAreRead() {
        ModelPoint feet = new ModelPoint(8, 1, 9);
        Person late = new Person(WHO, SPACE, new WorldPoint(-42, 1, 9), true, Optional.empty(), 5, 1.62,
                Optional.of(new WarpCrew.Footing(SHIP, feet)));
        Bubble flying = new Bubble(SHIP, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 25)));
        assertEquals(Optional.of(feet), WarpCrew.stoodAt(late, flying, Optional.empty()),
                "where on her deck they are remembered");
        Bubble another = new Bubble(new ShipKey(8), State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 0)));
        assertFalse(WarpCrew.aboard(late, another), "a hold is on the deck of the ship whose it is, no other's");
        assertTrue(WarpCrew.aboard(late, new Bubble(SHIP, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 0)))),
                "and she counts them aboard, however late they are read");
    }

    /** A player who logs out is put back at this point of her deck, so it must be on her deck. */
    @Test
    void whereSomeoneStoodIsWhereTheyAreReadOnlyIfThatIsInHerBubble() {
        ModelPoint placed = new ModelPoint(3, 1, 3);
        Bubble transit = new Bubble(SHIP, State.TRANSIT, SPACE, Set.of(WHO), Optional.of(hull(5_600_000, 0)));
        assertEquals(new ModelPoint(8, 1, 9), WarpCrew.stoodAt(at(5_600_008, 1, 9), transit, Optional.of(placed))
                .orElseThrow(), "they walked since the move");
        assertEquals(Optional.of(placed), WarpCrew.stoodAt(at(8, 1, 9), transit, Optional.of(placed)),
                "still read where the ship left from, 5,600 km away: where the move put them");
        assertEquals(Optional.of(placed), WarpCrew.stoodAt(at(8, 1, 9), new Bubble(SHIP, State.ENGAGING, SPACE,
                Set.of(WHO), Optional.empty()), Optional.of(placed)), "her pose unread while she is moved");
        assertEquals(Optional.empty(), WarpCrew.stoodAt(at(8, 1, 9), transit, Optional.empty()),
                "nothing says where, so nothing is remembered");
        Bubble flying = new Bubble(SHIP, State.CHARGING, SPACE, Set.of(), Optional.of(hull(0, 50)));
        assertEquals(new ModelPoint(-4, 1, 9), WarpCrew.stoodAt(at(-30, 1, 9), flying, Optional.empty())
                .orElseThrow(), "read late behind a flying ship: the nearest point of her bubble, not open space");
    }
}
