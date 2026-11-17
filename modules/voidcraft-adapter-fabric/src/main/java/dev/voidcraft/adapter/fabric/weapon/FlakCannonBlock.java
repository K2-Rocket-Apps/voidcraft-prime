package dev.voidcraft.adapter.fabric.weapon;

import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * A flak cannon mount (Issue #716): a weapon mount in every respect the simulation sees, whose turret
 * head and barrels are drawn by a block entity renderer so they can traverse, elevate and recoil. The
 * block model is the fixed base and traverse ring; the block entity holds and saves nothing.
 */
public final class FlakCannonBlock extends WeaponMountBlock implements EntityBlock {

    /**
     * @param properties block properties
     * @param componentClass the class tooltip
     */
    public FlakCannonBlock(Properties properties, ComponentClassTooltip componentClass) {
        super(properties, Optional.of(componentClass));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FlakCannonBlockEntity(pos, state);
    }
}
