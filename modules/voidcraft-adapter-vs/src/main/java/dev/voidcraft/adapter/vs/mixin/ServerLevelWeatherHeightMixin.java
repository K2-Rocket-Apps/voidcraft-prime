package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.VsWeatherColumns;
import dev.voidcraft.adapter.vs.VsWeatherHeight;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * No snow layers, and no filling cauldrons, on a ship above the clouds ({@link VsWeatherHeight}). Valkyrien Skies asks
 * how cold it is where the deck really is, and it only gets colder with height, so a ship high over a rainy land
 * gathered snow and carried it on into space.
 *
 * <p>Asked only once Minecraft has decided that something falls on this one block, which is at most one block of a
 * chunk in sixteen ticks. A block of the world itself is always under its own clouds.
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelWeatherHeightMixin {

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;"
                    + "shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean voidcraft$snowUnderTheClouds(Biome biome, LevelReader level, BlockPos pos,
            Operation<Boolean> original) {
        return original.call(biome, level, pos) && VsWeatherHeight.underTheClouds((ServerLevel) (Object) this, pos);
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)"
                    + "Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Biome.Precipitation voidcraft$rainUnderTheClouds(Biome biome, BlockPos pos,
            Operation<Biome.Precipitation> original) {
        Biome.Precipitation falling = original.call(biome, pos);
        return falling != Biome.Precipitation.NONE && VsWeatherHeight.underTheClouds((ServerLevel) (Object) this, pos)
                ? falling : Biome.Precipitation.NONE;
    }

    /**
     * The height reads of a ticked chunk's weather, Valkyrien Skies' own included, wait for no chunk
     * ({@link VsWeatherColumns}). Marked whichever way round this and Valkyrien Skies' wrapper of the same call are
     * woven: both reads happen inside the mark.
     */
    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getHeightmapPos("
                    + "Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/core/BlockPos;)"
                    + "Lnet/minecraft/core/BlockPos;"))
    private BlockPos voidcraft$weatherWaitsForNoChunk(ServerLevel level, Heightmap.Types types, BlockPos pos,
            Operation<BlockPos> original) {
        Thread before = VsWeatherColumns.enter();
        try {
            return original.call(level, types, pos);
        } finally {
            VsWeatherColumns.exit(before);
        }
    }
}
