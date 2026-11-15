package dev.voidcraft.adapter.fabric.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.weapon.TerrainProbe;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Nullstar terrain break contract: flags 50 (2|16|32) and the classifier/break seams the live
 * wave uses so a chunked shockwave never invents unloaded or block-entity breaks.
 *
 * <p>Deliberately avoids {@code Blocks.*}: constructing those needs Minecraft's registries, which
 * a plain {@code ./gradlew test} JVM has not bootstrapped.
 */
class FabricWorldBlockImpactNullstarTest {

    @Test
    @DisplayName("Nullstar break flags are UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE | UPDATE_SUPPRESS_DROPS (= 50)")
    void breakFlagsAreFifty() {
        assertEquals(50, FabricWorldBlockImpact.NULLSTAR_BREAK_FLAGS);
        assertEquals(
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS,
                FabricWorldBlockImpact.NULLSTAR_BREAK_FLAGS);
    }

    @Test
    @DisplayName("an unloaded cell is reported unloaded and never broken")
    void unloadedCellsAreReportedUnloaded() {
        RecordingLevel level = RecordingLevel.unloaded();
        WorldBlockImpactPort.BreakResult result =
                FabricWorldBlockImpact.breakCellsOn(level, List.of(cell(1, 2, 3)), Optional.empty());
        assertEquals(List.of(), result.broken());
        assertEquals(List.of(), result.failed());
        assertEquals(List.of(cell(1, 2, 3)), result.unloaded());
        assertTrue(level.writes().isEmpty());
    }

    @Test
    @DisplayName("a block-entity cell is reported failed and never broken")
    void blockEntityCellsAreReportedFailed() {
        RecordingLevel level = RecordingLevel.solidWithBlockEntity();
        WorldBlockImpactPort.BreakResult result =
                FabricWorldBlockImpact.breakCellsOn(level, List.of(cell(0, 64, 0)), Optional.empty());
        assertEquals(List.of(), result.broken());
        assertEquals(List.of(cell(0, 64, 0)), result.failed());
        assertEquals(List.of(), result.unloaded());
        assertTrue(level.writes().isEmpty());
    }

    @Test
    @DisplayName("a breakable solid is cleared with the Nullstar flags and listed broken")
    void solidBreakUsesNullstarFlags() {
        RecordingLevel level = RecordingLevel.dirt();
        WorldBlockImpactPort.BreakResult result =
                FabricWorldBlockImpact.breakCellsOn(level, List.of(cell(4, 5, 6)), Optional.empty());
        assertEquals(List.of(cell(4, 5, 6)), result.broken());
        assertEquals(List.of(), result.failed());
        assertEquals(1, level.writes().size());
        assertEquals(FabricWorldBlockImpact.NULLSTAR_BREAK_FLAGS, level.writes().get(0).flags());
    }

    @Test
    @DisplayName("probe maps air, unbreakable, block-entity, ship and unloaded")
    void probeClassifiesKinds() {
        assertEquals(TerrainProbe.Kind.UNLOADED, FabricWorldBlockImpact.classify(
                RecordingLevel.unloaded(), cell(0, 0, 0), Optional.empty()).kind());
        assertEquals(TerrainProbe.Kind.AIR, FabricWorldBlockImpact.classify(
                RecordingLevel.air(), cell(0, 0, 0), Optional.empty()).kind());
        assertEquals(TerrainProbe.Kind.UNBREAKABLE, FabricWorldBlockImpact.classify(
                RecordingLevel.bedrock(), cell(0, 0, 0), Optional.empty()).kind());
        assertEquals(TerrainProbe.Kind.BLOCK_ENTITY, FabricWorldBlockImpact.classify(
                RecordingLevel.solidWithBlockEntity(), cell(0, 0, 0), Optional.empty()).kind());
        assertEquals(TerrainProbe.Kind.SHIP, FabricWorldBlockImpact.classify(
                RecordingLevel.dirt(), cell(0, 0, 0), Optional.of(new ShipKey(7L))).kind());
        assertEquals(TerrainProbe.Kind.SOLID, FabricWorldBlockImpact.classify(
                RecordingLevel.dirt(), cell(0, 0, 0), Optional.empty()).kind());
    }

    private static BlockCell cell(int x, int y, int z) {
        return new BlockCell(x, y, z);
    }

    /** In-memory stand-in for the world the Nullstar break/classify seams read. */
    static final class RecordingLevel implements FabricWorldBlockImpact.NullstarLevel {
        private final boolean loaded;
        private final boolean air;
        private final boolean fluid;
        private final boolean blockEntity;
        private final boolean unbreakable;
        private final BlockTypeId type;
        private final List<Write> writes = new ArrayList<>();

        private RecordingLevel(
                boolean loaded,
                boolean air,
                boolean fluid,
                boolean blockEntity,
                boolean unbreakable,
                BlockTypeId type) {
            this.loaded = loaded;
            this.air = air;
            this.fluid = fluid;
            this.blockEntity = blockEntity;
            this.unbreakable = unbreakable;
            this.type = type;
        }

        static RecordingLevel unloaded() {
            return new RecordingLevel(false, true, false, false, false, BlockTypeId.AIR);
        }

        static RecordingLevel air() {
            return new RecordingLevel(true, true, false, false, false, BlockTypeId.AIR);
        }

        static RecordingLevel dirt() {
            return new RecordingLevel(
                    true, false, false, false, false, new BlockTypeId("minecraft", "dirt"));
        }

        static RecordingLevel bedrock() {
            return new RecordingLevel(
                    true, false, false, false, true, new BlockTypeId("minecraft", "bedrock"));
        }

        static RecordingLevel solidWithBlockEntity() {
            return new RecordingLevel(
                    true, false, false, true, false, new BlockTypeId("minecraft", "chest"));
        }

        List<Write> writes() {
            return List.copyOf(writes);
        }

        @Override
        public boolean hasChunkAt(BlockPos pos) {
            return loaded;
        }

        @Override
        public boolean isAir(BlockPos pos) {
            return air;
        }

        @Override
        public boolean isFluid(BlockPos pos) {
            return fluid;
        }

        @Override
        public boolean hasBlockEntity(BlockPos pos) {
            return blockEntity;
        }

        @Override
        public boolean unbreakable(BlockPos pos) {
            return unbreakable;
        }

        @Override
        public BlockTypeId blockType(BlockPos pos) {
            return type;
        }

        @Override
        public boolean mayDamage(BlockPos pos, Optional<DamageProvenance> provenance) {
            return true;
        }

        @Override
        public boolean setAir(BlockPos pos, int flags) {
            writes.add(new Write(pos.immutable(), flags));
            return true;
        }

        record Write(BlockPos pos, int flags) {}
    }
}
