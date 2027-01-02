package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The feet the lab puts under a ship that cannot stand on her own keel. */
class LabFeetTest {

    private static final MaterialTable TABLE = LabTables.named("today");
    private static final BlockTypeId ARMOR = LabTables.block("voidcraft:strategic_armor");

    /** A wide deck high above a small keel. Legs that reach the deck are as heavy as a part of a ship. */
    private static LabHull tower() {
        int high = 40;
        LabHull.Builder hull = LabHull.builder("tower");
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                hull.put(x, high, z, ARMOR);
                for (int y = 0; y < high && Math.abs(x) <= 2 && Math.abs(z) <= 2; y++) {
                    hull.put(x, y, z, ARMOR);
                }
            }
        }
        return hull.build();
    }

    @Test
    void feetHoldTheirLegsAsWell() {
        LabFeet feet = LabFeet.under(tower(), TABLE, 2.0);
        LabKeel keel = LabKeel.onRock(feet.hull(), TABLE);
        int needed = LabFeet.needed(keel.kilograms(), 2.0);
        assertTrue(feet.feet().size() >= LabKeel.SPARE * needed, () -> feet.feet().size() + " feet, and with her legs "
                + needed + " are needed");
        assertTrue(keel.balanced(), "she would tip over on her feet");
    }

    @Test
    void whenTheLegsNeedMoreFeetTheEarlierPairsStayPut() {
        int[] west = {-3, 7, 0};
        int[] east = {3, 5, 0};
        int[] north = {0, 1, -3};
        int[] south = {0, 6, 3};
        int[] middle = {0, 4, 0};
        int[] alone = {5, 2, 2};
        // West and north tie. West comes first in the hull. The farthest column has no opposite.
        var sites = new FootPattern(List.of(alone, west, north, middle, east, south), 0.5, 0.5);
        var first = sites.extend(1);
        assertEquals(List.of(west, east, north, south), sites.extend(4));
        assertEquals(List.of(west, east, north, south, middle), sites.extend(7));
        assertEquals(List.of(west, east), first);
    }

    /** The place in the middle has no other one across from it, and every place is needed. */
    @Test
    void noBlockIsTwoFeet() {
        LabFeet feet = LabFeet.under(LabHull.box("post", ARMOR, 3, 60, 3), TABLE, 2.0);
        assertEquals(9, feet.feet().size());
        assertEquals(9, feet.feet().stream().map(Strut::cell).distinct().count());
    }

    /** A deck of armour, 41 long and 2 wide: legs at both ends go down to the same height, and none is between. */
    @Test
    void legsAtHerEndsLeaveHerMiddleFree() {
        LabHull deck = LabHull.box("deck", ARMOR, 2, 3, 41);
        LabFeet feet = LabFeet.atHerEnds(deck, TABLE);
        int[] legs = new int[41];
        int bottom = 0;
        for (int index = 0; index < feet.hull().count(); index++) {
            BlockCell cell = feet.hull().cell(index);
            legs[cell.z()] += cell.y() < 0 ? 1 : 0;
            bottom = Math.min(bottom, cell.y());
        }
        assertEquals(-1, bottom);
        assertTrue(legs[0] == 2 && legs[40] == 2, () -> Arrays.toString(legs));
        assertEquals(0, Arrays.stream(legs, 5, 36).sum(), () -> Arrays.toString(legs));
        assertTrue(feet.feet().isEmpty(), "they are blocks of hers and no landing gear");
    }
}
