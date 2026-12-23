package dev.voidcraft.adapter.fabric.gravity.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The parts of an entity vanilla's block effects read and write, for asking them in a ship's own frame (ADR-0079
 * Amendment 6). The position is set here without {@code setPos}, which would file the entity under a shipyard chunk.
 */
@Mixin(Entity.class)
public interface EntityDeckFrameAccessor {

    @Accessor("position")
    void voidcraft$position(Vec3 position);

    @Accessor("blockPosition")
    void voidcraft$blockPosition(BlockPos position);

    @Accessor("bb")
    void voidcraft$box(AABB box);

    @Accessor("feetBlockState")
    void voidcraft$feetBlock(BlockState state);

    @Accessor("stuckSpeedMultiplier")
    Vec3 voidcraft$stuck();

    @Accessor("stuckSpeedMultiplier")
    void voidcraft$stuck(Vec3 multiplier);

    @Invoker("tryCheckInsideBlocks")
    void voidcraft$checkInsideBlocks();

    @Invoker("getBlockSpeedFactor")
    float voidcraft$blockSpeedFactor();

    @Invoker("getBlockJumpFactor")
    float voidcraft$blockJumpFactor();
}
