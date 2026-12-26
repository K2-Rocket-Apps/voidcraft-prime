package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsShipObstruction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;

/** Nobody can build a block into somebody aboard a ship, as nobody can on the ground ({@link VsShipObstruction}). */
@Mixin(Level.class)
abstract class LevelShipObstructionMixin implements LevelAccessor {

    @Override
    public boolean isUnobstructed(Entity except, VoxelShape shape) {
        return LevelAccessor.super.isUnobstructed(except, shape)
                && !VsShipObstruction.obstructed((Level) (Object) this, except, shape);
    }
}
