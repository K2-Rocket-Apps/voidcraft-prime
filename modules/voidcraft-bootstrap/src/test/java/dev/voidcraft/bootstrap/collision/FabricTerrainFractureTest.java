package dev.voidcraft.bootstrap.collision;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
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
}
