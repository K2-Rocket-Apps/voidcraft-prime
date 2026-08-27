package dev.voidcraft.persistence.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairShipSnapshot;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTaskPersistEntry;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepairTaskCodecTest {

    @Test
    void roundTripPreservesOutstandingPhysicalAndComponentRepairTasks() {
        RepairShipSnapshot snapshot = new RepairShipSnapshot(
                new ShipKey(41L),
                7L,
                List.of(
                        new RepairTaskPersistEntry(
                                new RepairTaskId(9L),
                                RepairKind.HULL_SEAL,
                                new RepairTarget.Block(new BlockCell(-4, 7, 9)),
                                new RepairRecipe(
                                        RepairKind.HULL_SEAL,
                                        new RepairToolId("voidcraft", "legacy_hull_kit"),
                                        new RepairMaterial(new BlockTypeId("voidcraft", "legacy_plate"), 2),
                                        9,
                                        new BlockTypeId("voidcraft", "legacy_hull_plating")),
                                new BlockTypeId("voidcraft", "hull_plating"),
                                "damage:hull"),
                        new RepairTaskPersistEntry(
                                new RepairTaskId(10L),
                                RepairKind.COMPONENT,
                                new RepairTarget.Component(
                                        new ComponentKey(4L),
                                        new ComponentRevision(3L),
                                        new BlockCell(20, 1, -8)),
                                new RepairRecipe(
                                        RepairKind.COMPONENT,
                                        new RepairToolId("voidcraft", "component_kit"),
                                        new RepairMaterial(new BlockTypeId("voidcraft", "component_parts"), 1),
                                        3,
                                        BlockTypeId.AIR),
                                BlockTypeId.AIR,
                                "damage:component")));
        RepairTaskCodec codec = new RepairTaskCodec();

        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    @Test
    void checksumMismatchRefusesTheWholeRepairTaskSnapshot() {
        RepairTaskCodec codec = new RepairTaskCodec();
        byte[] bytes = codec.encode(new RepairShipSnapshot(
                new ShipKey(42L),
                1L,
                List.of(new RepairTaskPersistEntry(
                        new RepairTaskId(1L),
                        RepairKind.HULL_SEAL,
                        new RepairTarget.Block(new BlockCell(0, 0, 0)),
                        new RepairRecipe(
                                RepairKind.HULL_SEAL,
                                new RepairToolId("voidcraft", "hull_sealer"),
                                new RepairMaterial(new BlockTypeId("voidcraft", "hull_plating"), 1),
                                3,
                                new BlockTypeId("voidcraft", "hull_plating")),
                        new BlockTypeId("voidcraft", "hull_plating"),
                        "damage:test"))));
        bytes[bytes.length - 1] ^= 0x01;

        assertThrows(CorruptRepairTaskDataException.class, () -> codec.decode(bytes));
    }

    @Test
    void roundTripAcceptsValidMultiByteProvenanceWithinTheTaskCharacterLimit() {
        String cause = "\uD83D\uDE80".repeat(100);
        RepairShipSnapshot snapshot = new RepairShipSnapshot(
                new ShipKey(43L),
                1L,
                List.of(new RepairTaskPersistEntry(
                        new RepairTaskId(1L),
                        RepairKind.HULL_SEAL,
                        new RepairTarget.Block(new BlockCell(0, 0, 0)),
                        new RepairRecipe(
                                RepairKind.HULL_SEAL,
                                new RepairToolId("voidcraft", "hull_sealer"),
                                new RepairMaterial(new BlockTypeId("voidcraft", "hull_plating"), 1),
                                3,
                                new BlockTypeId("voidcraft", "hull_plating")),
                        new BlockTypeId("voidcraft", "hull_plating"),
                        cause)));

        RepairTaskCodec codec = new RepairTaskCodec();
        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }
}
