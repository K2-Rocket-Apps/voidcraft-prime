package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pins the Endeavour's additive LIGHT phaser banks and light tractor. */
class EndeavourLightGearTest {

    @Test
    void sheCarriesLightPhasersAndALightTractorNotCapital() {
        Map<BlockCell, Blueprint.Placement> blocks = EndeavourHull.blueprint().blocks();

        assertEquals(GradedBlocks.variant(WeaponTypes.PHASER_ARRAY_BLOCK, ComponentGrade.LIGHT),
                blocks.get(EndeavourHull.PORT_PHASER).type());
        assertEquals(GradedBlocks.variant(WeaponTypes.PHASER_ARRAY_BLOCK, ComponentGrade.LIGHT),
                blocks.get(EndeavourHull.STARBOARD_PHASER).type());
        assertEquals(TractorTypes.EMITTER_LIGHT_BLOCK, blocks.get(EndeavourHull.LIGHT_TRACTOR).type());
        assertTrue(blocks.values().stream().noneMatch(p -> p.type().path().endsWith("_capital")
                && (p.type().path().contains("phaser") || p.type().path().contains("tractor"))));
    }
}
