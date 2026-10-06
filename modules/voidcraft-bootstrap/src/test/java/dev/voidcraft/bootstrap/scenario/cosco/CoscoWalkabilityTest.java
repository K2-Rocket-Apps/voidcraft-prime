package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A player who boards the USS Cosco at any of her airlocks can walk — no lift, no ladder, no jump
 * higher than a step, no fall deeper than three — to every room she names, every console's operator
 * cell, every turbolift pad, every hangar and escape-pod bay, and out of every other airlock. The walk
 * searches the blocks the generator emitted ({@link CoscoWalk}), not the plan's intentions.
 */
class CoscoWalkabilityTest {

    private static final int SHOW = 12;

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void fromEveryAirlockEveryRoomConsolePadAndAirlockIsReachableOnFoot(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        assertTrue(layout.airlocks().size() >= 6, "at least six airlocks: " + layout.airlocks().size());
        int reached = -1;
        for (AirlockModule lock : layout.airlocks()) {
            assertTrue(walk.standable(lock.padStanding()), lock.name() + "'s pad is somewhere to stand");
            int count = walk.walkFrom(lock.padStanding());
            List<String> missed = new ArrayList<>();
            for (CoscoLayout.Room room : layout.rooms()) {
                if (!walk.reached(room.anchor())) {
                    missed.add(room.name() + " (deck " + room.deck() + ") at " + room.anchor());
                }
            }
            for (CoscoLayout.Reservation r : layout.reservations()) {
                if (r.access().isPresent() && !walk.reached(r.access().get())) {
                    missed.add(r.kind() + " " + r.label() + " operated from " + r.access().get());
                }
            }
            for (AirlockModule other : layout.airlocks()) {
                if (!walk.reached(other.padStanding())) {
                    missed.add(other.name() + "'s pad");
                }
            }
            assertTrue(missed.isEmpty(), "from " + lock.name() + " a player cannot walk to " + missed.size()
                    + " places, e.g. " + missed.subList(0, Math.min(SHOW, missed.size())));
            if (reached >= 0) {
                assertEquals(reached, count, "every airlock opens onto the same walkable ship");
            }
            reached = count;
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theRoomsTheBriefNamesAreAllAboardAndReachable(HullProfile profile) {
        CoscoLayout layout = CoscoRaster.of(profile).hull.layout();
        Set<CoscoRooms.Kind> present = EnumSet.noneOf(CoscoRooms.Kind.class);
        layout.rooms().forEach(room -> present.add(room.kind()));
        Set<CoscoRooms.Kind> named = EnumSet.of(CoscoRooms.Kind.BRIDGE, CoscoRooms.Kind.BATTLE_BRIDGE,
                CoscoRooms.Kind.READY_ROOM, CoscoRooms.Kind.CAPTAINS_QUARTERS, CoscoRooms.Kind.OBSERVATION_LOUNGE,
                CoscoRooms.Kind.MAIN_ENGINEERING, CoscoRooms.Kind.SICKBAY, CoscoRooms.Kind.MESS_HALL,
                CoscoRooms.Kind.LOUNGE, CoscoRooms.Kind.ARBORETUM, CoscoRooms.Kind.CREW_QUARTERS,
                CoscoRooms.Kind.OFFICER_QUARTERS, CoscoRooms.Kind.SCIENCE_LAB, CoscoRooms.Kind.STELLAR_CARTOGRAPHY,
                CoscoRooms.Kind.COMPUTER_CORE, CoscoRooms.Kind.TRANSPORTER_ROOM, CoscoRooms.Kind.CARGO_HOLD,
                CoscoRooms.Kind.SHUTTLE_BAY, CoscoRooms.Kind.TORPEDO_ROOM, CoscoRooms.Kind.SHIELD_GENERATOR,
                CoscoRooms.Kind.LIFE_SUPPORT, CoscoRooms.Kind.DAMAGE_CONTROL, CoscoRooms.Kind.SPARE_PARTS,
                CoscoRooms.Kind.ESCAPE_POD_BAY, CoscoRooms.Kind.REACTOR_PLANT);
        Set<CoscoRooms.Kind> absent = EnumSet.copyOf(named);
        absent.removeAll(present);
        assertTrue(absent.isEmpty(), "rooms the brief asks for are missing: " + absent);
        assertEquals(1, count(layout, CoscoRooms.Kind.BRIDGE), "one main bridge");
        assertEquals(1, count(layout, CoscoRooms.Kind.BATTLE_BRIDGE), "one battle bridge");
        assertTrue(count(layout, CoscoRooms.Kind.TORPEDO_ROOM) >= 3, "torpedo rooms fore and aft");
        Set<Integer> decksWithRooms = new TreeSet<>();
        layout.rooms().forEach(room -> decksWithRooms.add(room.deck()));
        for (CoscoLayout.Deck deck : layout.decks()) {
            assertTrue(decksWithRooms.contains(deck.number()), "deck " + deck.number() + " has somewhere to go");
        }
    }

    private static long count(CoscoLayout layout, CoscoRooms.Kind kind) {
        return layout.rooms().stream().filter(room -> room.kind() == kind).count();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void stairwellsJoinEveryDeckTheyServeAtAStandingLanding(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoWalk walk = new CoscoWalk(raster);
        CoscoLayout layout = raster.hull.layout();
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        Set<Integer> served = new TreeSet<>();
        for (CoscoLayout.StairwellView well : layout.stairwells()) {
            assertTrue(well.highFloor() > well.lowFloor(), well.name() + " climbs");
            for (BlockCell landing : well.landings()) {
                assertTrue(walk.reached(landing), well.name() + "'s landing " + landing + " is walked to");
                served.add(layout.deckNumber(landing.y() - 1));
            }
        }
        for (CoscoLayout.Deck deck : layout.decks()) {
            assertTrue(served.contains(deck.number()), "a stairwell lands on deck " + deck.number());
        }
    }
}
