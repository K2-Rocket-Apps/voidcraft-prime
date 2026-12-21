package dev.voidcraft.bootstrap.collision;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class FabricTerrainFractureTest {
    @BeforeAll
    static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    @Test
    void persistentLeavesAreNeverPartOfTheNaturalGround() {
        var spruce = Blocks.SPRUCE_LEAVES.defaultBlockState();
        assertTrue(FabricTerrainFracture.persistentFoliage(spruce.setValue(LeavesBlock.PERSISTENT, true)));
        assertFalse(FabricTerrainFracture.persistentFoliage(spruce.setValue(LeavesBlock.PERSISTENT, false)));
        assertFalse(FabricTerrainFracture.persistentFoliage(Blocks.STONE.defaultBlockState()));
    }

    @Test
    void vetoWaterloggedCaveBlocksBeforeChargingExcavation() {
        var tip = Blocks.POINTED_DRIPSTONE.defaultBlockState();
        var wet = tip.setValue(PointedDripstoneBlock.WATERLOGGED, true);
        assertFalse(FabricTerrainFracture.eligibleState(wet, 1.5));
        assertTrue(FabricTerrainFracture.eligibleState(tip, 1.5));
        assertFalse(FabricTerrainFracture.eligibleState(Blocks.CHEST.defaultBlockState(), 2.5));
        assertFalse(FabricTerrainFracture.eligibleState(Blocks.BEDROCK.defaultBlockState(), -1));
        assertFalse(FabricTerrainFracture.eligibleState(Blocks.STONE.defaultBlockState(), Double.NaN));
        assertFalse(FabricTerrainFracture.eligibleState(Blocks.SPRUCE_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.PERSISTENT, true), .2));
        assertTrue(FabricTerrainFracture.eligibleState(Blocks.STONE.defaultBlockState(), 1.5));
    }
}
