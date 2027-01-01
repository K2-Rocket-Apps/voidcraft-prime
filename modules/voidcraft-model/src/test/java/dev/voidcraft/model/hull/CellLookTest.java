package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.hull.CellLook.Stage;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CellLookTest {

    @Test
    void damagedFacesUseTheSameByteInTheSnapshotAndTheEdit() {
        int code = 0;
        for (BlockFacing side : List.of(BlockFacing.DOWN, BlockFacing.UP, BlockFacing.NORTH, BlockFacing.SOUTH,
                BlockFacing.WEST, BlockFacing.EAST)) {
            for (Stage stage : List.of(Stage.SCUFFED, Stage.BUCKLED, Stage.TORN)) {
                CellLook look = CellLook.pushed(side, stage);
                assertEquals(++code, Byte.toUnsignedInt(look.value()));
                assertEquals(Optional.of(side), look.face());
                assertEquals(stage, look.stage());
                CellChange change = new CellChange(0, (short) 42, (byte) 2, 77, look.value(), (byte) 1);
                FrozenSection section = new FrozenSection(0, 7, new int[4096], new byte[4096],
                        Map.of(42, change.look()));
                assertEquals(look, new CellLook(section.look(42)));
            }
        }
    }

    @Test
    void undirectedDamageDoesNotInventAnImpactNormal() {
        for (Stage stage : Stage.values()) {
            CellLook look = CellLook.plain(stage);
            assertEquals(Optional.empty(), look.face());
            assertEquals(stage, look.stage());
        }
        assertEquals(0, CellLook.plain(Stage.WHOLE).value());
        assertEquals(19, CellLook.plain(Stage.SCUFFED).value());
        assertEquals(20, CellLook.plain(Stage.BUCKLED).value());
        assertEquals(21, CellLook.plain(Stage.TORN).value());
        assertEquals(255, Byte.toUnsignedInt(CellLook.plain(Stage.GONE).value()));
        assertThrows(IllegalArgumentException.class, () -> CellLook.pushed(BlockFacing.NORTH, Stage.WHOLE));
        assertThrows(IllegalArgumentException.class, () -> CellLook.pushed(BlockFacing.UP, Stage.GONE));
    }

    @Test
    void everyUnusedCodeIsRejectedByTheSameRuleAsTheCodec() {
        for (int code = 22; code < 255; code++) {
            byte value = (byte) code;
            assertEquals(false, FrozenSection.validLook(value));
            assertThrows(IllegalArgumentException.class, () -> new CellLook(value));
        }
    }
}
