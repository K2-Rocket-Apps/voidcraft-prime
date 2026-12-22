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
}
