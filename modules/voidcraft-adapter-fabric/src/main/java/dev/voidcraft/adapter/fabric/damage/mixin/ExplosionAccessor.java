package dev.voidcraft.adapter.fabric.damage.mixin;

import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Narrow accessor for the explosion origin, radius, and level that Minecraft keeps private. */
@Mixin(Explosion.class)
public interface ExplosionAccessor {

    @Accessor("level")
    Level voidcraft$level();

    @Accessor("x")
    double voidcraft$x();

    @Accessor("y")
    double voidcraft$y();

    @Accessor("z")
    double voidcraft$z();

    @Accessor("radius")
    float voidcraft$radius();
}
