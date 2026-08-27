package dev.voidcraft.model.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepairValueTest {

    @Test
    void requestCarriesAnIdempotencyKeyAndNeverLetsTheCallerChooseTheOutcome() {
        RepairActionKey key = new RepairActionKey(new ActorKey(1L), 7L);
        RepairTarget target = new RepairTarget.Block(new BlockCell(1, 2, 3));
        RepairRequest request = new RepairRequest(key, new RepairTaskId(12L), target);

        assertEquals(key, request.key());
        assertEquals(new RepairTaskId(12L), request.task());
        assertEquals(target, request.target());
    }

    @Test
    void repairRecipesAreServerOwnedAndBoundTheirPhysicalAndResourceWork() {
        RepairRecipe recipe = new RepairRecipe(
                RepairKind.HULL_SEAL,
                new RepairToolId("voidcraft", "hull_sealer"),
                new RepairMaterial(new BlockTypeId("voidcraft", "hull_plate"), 2),
                4,
                new BlockTypeId("voidcraft", "hull_plate"));

        assertEquals(4, recipe.requiredTicks());
        assertThrows(IllegalArgumentException.class, () -> new RepairActionKey(new ActorKey(1L), 0L));
        assertThrows(IllegalArgumentException.class, () -> new RepairMaterial(BlockTypeId.AIR, 0));
    }

    @Test
    void emergencyCableSnapshotRejectsDuplicatePhysicalCells() {
        BlockCell cell = new BlockCell(2, 3, 4);

        assertThrows(IllegalArgumentException.class, () -> new EmergencyCableShipSnapshot(
                new ShipKey(9L),
                List.of(new EmergencyCablePersistEntry(cell, 10L), new EmergencyCablePersistEntry(cell, 20L))));
    }
}
