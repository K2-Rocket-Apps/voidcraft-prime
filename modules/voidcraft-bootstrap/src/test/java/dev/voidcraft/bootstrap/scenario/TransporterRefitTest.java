package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The non-destructive transporter refit (ADR-0157, plan section 18.5). */
class TransporterRefitTest {

    private static final BlockCell ORIGIN = new BlockCell(100, 64, -200);

    /** An Endeavour as built before the fit-out: her blueprint with the transporter's cells as they were. */
    private static Map<BlockCell, BlockTypeId> before() {
        Map<BlockCell, BlockTypeId> ship = new HashMap<>();
        EndeavourHull.blueprint().blocks().forEach((cell, placed) -> ship.put(offset(cell), placed.type()));
        ship.remove(offset(EndeavourHull.TRANSPORTER_EMITTER));
        ship.remove(offset(EndeavourHull.TRANSPORTER_CONSOLE));
        ship.remove(offset(EndeavourHull.TRANSPORTER_CORE));
        ship.remove(offset(EndeavourHull.PATTERN_BUFFER));
        BlockTypeId deck = new BlockTypeId("voidcraft", "hull_plating");
        ship.put(offset(EndeavourHull.TRANSPORTER_PAD), deck);
        for (BlockCell conduit : EndeavourHull.TRANSPORTER_CONDUITS) {
            ship.put(offset(conduit), deck);
        }
        return ship;
    }

    private static BlockCell offset(BlockCell local) {
        return new BlockCell(ORIGIN.x() + local.x(), ORIGIN.y() + local.y(), ORIGIN.z() + local.z());
    }

    @Test
    @DisplayName("a pre-change Endeavour gets exactly her seven transporter cells; a refitted one needs nothing")
    void endeavour() {
        Map<BlockCell, BlockTypeId> ship = before();
        TransporterRefit.Plan plan = TransporterRefit.plan(EndeavourHull.blueprint(), ORIGIN,
                cell -> Optional.ofNullable(ship.get(cell)));
        assertTrue(plan.allowed(), plan.conflicts().toString());
        assertEquals(7, plan.mutations().size(), plan.mutations().toString());
        for (BlockMutation mutation : plan.mutations()) {
            BlockMutation.SetBlock set = (BlockMutation.SetBlock) mutation;
            ship.put(set.cell(), set.type());
        }
        TransporterRefit.Plan again = TransporterRefit.plan(EndeavourHull.blueprint(), ORIGIN,
                cell -> Optional.ofNullable(ship.get(cell)));
        assertTrue(again.mutations().isEmpty(), "idempotent: " + again.mutations());
    }

    @Test
    @DisplayName("a chest where her core would go refuses the whole refit, naming the cell")
    void conflictRefusesWhole() {
        Map<BlockCell, BlockTypeId> ship = before();
        ship.put(offset(EndeavourHull.TRANSPORTER_CORE), new BlockTypeId("minecraft", "chest"));
        TransporterRefit.Plan plan = TransporterRefit.plan(EndeavourHull.blueprint(), ORIGIN,
                cell -> Optional.ofNullable(ship.get(cell)));
        assertFalse(plan.allowed());
        assertTrue(plan.mutations().isEmpty(), "nothing is placed when anything conflicts");
        assertTrue(plan.conflicts().get(0).contains("minecraft:chest"), plan.conflicts().toString());
        assertEquals(1, plan.conflicts().size());
        assertTrue(TransporterTypes.CORE_LIGHT_BLOCK.path().contains("light"));
    }
}
