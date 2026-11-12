package dev.voidcraft.bootstrap.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.match.MatchRole;
import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Issue #316: every alpha hull offers ADR-0120 D2's eight seats, each with somewhere to stand in front of it. */
class MatchSeatsTest {

    @Test
    void everyAlphaHullOffersEightDistinctSeats() {
        for (MatchHull hull : MatchHull.values()) {
            List<MatchSeats.Seat> seats = MatchSeats.of(hull);
            assertEquals(hull.seats(), seats.size(), hull + ": " + seats);
            EnumSet<MatchRole> roles = EnumSet.noneOf(MatchRole.class);
            seats.forEach(seat -> roles.add(seat.role()));
            assertEquals(EnumSet.allOf(MatchRole.class), roles, hull + " offers every role once");
        }
    }

    @Test
    void theEndeavoursSeatsAreHerConsoles() {
        assertEquals(EndeavourHull.HELM, MatchSeats.seat(MatchHull.ENDEAVOUR, MatchRole.HELM).console());
        assertEquals(EndeavourHull.ENGINEERING, MatchSeats.seat(MatchHull.ENDEAVOUR, MatchRole.ENGINEERING)
                .console(), "the bridge Engineering console is ENGINEERING");
        assertEquals(EndeavourHull.ENGINEERING_AFT, MatchSeats.seat(MatchHull.ENDEAVOUR, MatchRole.ENGINEERING_AFT)
                .console(), "the other is ENGINEERING_AFT");
        // The Helm faces north (-Z): its operator stands one block towards -Z of it.
        assertEquals(EndeavourHull.HELM.offset(0, 0, -1),
                MatchSeats.seat(MatchHull.ENDEAVOUR, MatchRole.HELM).standing());
    }

    @Test
    void everyStandingCellHasHeadroomAndAFloor() {
        for (MatchHull hull : MatchHull.values()) {
            Blueprint blueprint = switch (hull) {
                case ENDEAVOUR -> EndeavourHull.blueprint();
                case STRAKE -> StrakeHull.blueprint();
            };
            Map<BlockCell, Blueprint.Placement> blocks = blueprint.blocks();
            for (MatchSeats.Seat seat : MatchSeats.of(hull)) {
                BlockCell feet = seat.standing();
                assertFalse(solid(blocks, feet), hull + " " + seat.role() + ": feet at " + feet + " are "
                        + blocks.get(feet));
                assertFalse(solid(blocks, feet.offset(0, 1, 0)), hull + " " + seat.role() + ": head at "
                        + feet.offset(0, 1, 0) + " is " + blocks.get(feet.offset(0, 1, 0)));
                assertTrue(solid(blocks, feet.offset(0, -1, 0)), hull + " " + seat.role() + ": nothing under "
                        + feet);
            }
        }
    }

    @Test
    void roleNamesParseAsAPlayerTypesThem() {
        assertEquals(MatchRole.DAMAGE_CONTROL, MatchRole.parse("damage_control").orElseThrow());
        assertEquals(MatchRole.DAMAGE_CONTROL, MatchRole.parse("Damage-Control").orElseThrow());
        assertEquals(MatchRole.ENGINEERING_AFT, MatchRole.parse("engineering_aft").orElseThrow());
        assertTrue(MatchRole.parse("viewscreen").isEmpty(), "the viewscreen console is not a seat");
        assertTrue(MatchRole.parse("x".repeat(500)).isEmpty());
    }

    private static boolean solid(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        Blueprint.Placement placement = blocks.get(cell);
        return placement != null && !placement.type().equals(BlockTypeId.AIR);
    }
}
