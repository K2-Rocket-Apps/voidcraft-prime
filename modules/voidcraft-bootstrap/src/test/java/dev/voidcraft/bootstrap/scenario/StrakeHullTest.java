package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.space.BlockCell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pins the USS Strake's size and STANDARD-class combat fit. */
class StrakeHullTest {

    /** Committed block count of {@link StrakeHull#blueprint()}. */
    static final int BLOCKS = 9_005;

    @Test
    void sheIsAboutTenThousandBlocksWithStandardPhasersAndTractor() {
        Blueprint hull = StrakeHull.blueprint();
        assertEquals(BLOCKS, hull.size(), "Strake block count drifted; update docs/uss-strake.md with it");
        assertTrue(BLOCKS >= 9_000 && BLOCKS <= 11_000);

        Map<BlockCell, Blueprint.Placement> blocks = hull.blocks();
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.PORT_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.STARBOARD_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.AFT_PHASER).type());
        assertEquals(TractorTypes.EMITTER_BLOCK, blocks.get(StrakeHull.TRACTOR).type());
        assertEquals(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, blocks.get(StrakeHull.AIRLOCK_CONTROLLER).type(),
                "airlock controller must survive every later fill pass");
        assertFalse(blocks.values().stream().anyMatch(p -> p.type().path().endsWith("_capital")),
                "Strake must not carry capital-class blocks");
        assertFalse(blocks.values().stream()
                        .anyMatch(p -> p.type().path().endsWith("_light") && !p.type().path().equals("light_strip")),
                "Strake combat fit is STANDARD, not light");
    }
}
