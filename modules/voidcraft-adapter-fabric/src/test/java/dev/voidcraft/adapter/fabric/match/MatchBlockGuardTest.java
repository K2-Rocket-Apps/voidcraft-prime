package dev.voidcraft.adapter.fabric.match;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.PlacedBlock;
import org.junit.jupiter.api.Test;

/**
 * Issue #314: the block guard refuses exactly what its rule names, and with no rule installed (no match, or a server
 * that has stopped) it refuses nothing. Its Fabric callbacks only translate an engine event into this decision; the
 * rule itself is proved against a real match in {@code MatchSidesIntegrationTest}.
 */
class MatchBlockGuardTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    void refusesOnlyWhatTheRuleGuards() {
        BlockCell held = new BlockCell(1, 64, 1);
        MatchBlockGuard.Rule rule = block -> block.world().equals(OVERWORLD) && block.cell().equals(held);
        assertTrue(MatchBlockGuard.guards(rule, PlacedBlock.host(OVERWORLD, held)));
        assertFalse(MatchBlockGuard.guards(rule, PlacedBlock.host(OVERWORLD, new BlockCell(2, 64, 1))));
        assertFalse(MatchBlockGuard.guards(rule, PlacedBlock.host(new DimensionKey("voidcraft", "space"), held)));
        assertFalse(MatchBlockGuard.guards(null,
                PlacedBlock.host(OVERWORLD, held)), "no rule installed: nothing is guarded");
    }

    @Test
    void aRuleThatHoldsNothingIsNeverAskedPerBlock() {
        MatchBlockGuard.Rule idle = new MatchBlockGuard.Rule() {
            @Override
            public boolean guards(PlacedBlock block) {
                throw new AssertionError("asked per block while holding nothing");
            }

            @Override
            public boolean holding() {
                return false;
            }
        };
        assertFalse(MatchBlockGuard.guards(idle, PlacedBlock.host(OVERWORLD, new BlockCell(0, 64, 0))));
    }
}
