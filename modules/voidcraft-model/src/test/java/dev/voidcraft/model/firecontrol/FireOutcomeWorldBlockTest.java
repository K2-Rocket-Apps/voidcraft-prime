package dev.voidcraft.model.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class FireOutcomeWorldBlockTest {

    @Test
    void worldBlockImpactIsFinalAndAppendedAfterExistingWireOrdinals() {
        FireOutcome worldBlock = FireOutcome.valueOf("HIT_WORLD_BLOCK");
        assertFalse(worldBlock.interim());
        assertEquals(FireOutcome.EXPIRED.ordinal() + 1, worldBlock.ordinal());
    }
}
