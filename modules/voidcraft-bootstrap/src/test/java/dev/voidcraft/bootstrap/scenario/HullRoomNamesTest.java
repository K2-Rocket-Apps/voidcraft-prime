package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 7.3, step 4: the rooms the generators name, each at a cell of a room's air. */
class HullRoomNamesTest {

    private static void inAir(String hull, Blueprint blueprint) {
        assertFalse(blueprint.rooms().isEmpty(), hull + " names its rooms");
        for (Map.Entry<BlockCell, String> room : blueprint.rooms().entrySet()) {
            assertFalse(blueprint.blocks().containsKey(room.getKey()),
                    hull + "'s " + room.getValue() + " is named at " + room.getKey() + ", which holds a block");
            BlockCell above = new BlockCell(room.getKey().x(), room.getKey().y() + 1, room.getKey().z());
            assertFalse(blueprint.blocks().containsKey(above), hull + "'s " + room.getValue() + " has headroom");
        }
    }

    @Test
    @DisplayName("the Strake names her bridge, main hall and engineering, each in open air")
    void strake() {
        Blueprint strake = StrakeHull.blueprint();
        inAir("Strake", strake);
        assertEquals(new TreeSet<>(List.of("BRIDGE", "ENGINEERING", "MAIN HALL")),
                new TreeSet<>(strake.rooms().values()));
    }

    @Test
    @DisplayName("the Endeavour names her bridge, midships and engineering, each in open air")
    void endeavour() {
        Blueprint endeavour = EndeavourHull.blueprint();
        inAir("Endeavour", endeavour);
        assertEquals(new TreeSet<>(List.of("BRIDGE", "ENGINEERING", "MIDSHIPS")),
                new TreeSet<>(endeavour.rooms().values()));
    }

    @Test
    @DisplayName("the Bastion names her six decks D1 to D6, on walkways, in the streamed blueprint too")
    void bastion() {
        Blueprint bastion = BastionHull.blueprint();
        inAir("Bastion", bastion);
        assertEquals(new TreeSet<>(List.of("D1", "D2", "D3", "D4", "D5", "D6")),
                new TreeSet<>(bastion.rooms().values()));
        assertEquals(bastion.rooms(), BastionHull.streamed().rooms(), "the stream carries the names");
        assertEquals(bastion.rooms(), BastionHull.streamed().asSource().rooms(), "and its source");
    }

    @Test
    @DisplayName("a turned or mirrored hull keeps every name on the same cell of air as its blocks")
    void turnedAndMirrored() {
        Blueprint strake = StrakeHull.blueprint();
        for (Blueprint moved : List.of(strake.turned(BlockFacing.SOUTH), strake.turned(BlockFacing.WEST),
                strake.mirroredX())) {
            inAir("a moved Strake", moved);
            assertEquals(strake.rooms().size(), moved.rooms().size());
        }
        Map<BlockCell, String> placed = strake.roomsAt(new BlockCell(10, 20, 30));
        BlockCell bridge = placed.entrySet().stream().filter(e -> e.getValue().equals("BRIDGE")).findFirst()
                .orElseThrow().getKey();
        assertEquals(new BlockCell(StrakeHull.BRIDGE_STANDING.x() + 10, StrakeHull.BRIDGE_STANDING.y() + 20,
                StrakeHull.BRIDGE_STANDING.z() + 30), bridge);
        assertTrue(placed.values().containsAll(strake.rooms().values()));
    }
}
