package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.model.planet.WorldWeather;
import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * No snow layers, and no filling cauldrons, on a ship above the clouds ({@link WorldWeather}). Valkyrien Skies asks how
 * cold it is where the deck really is, and it only gets colder with height, so a ship high over a rainy land gathered
 * snow and carried it on into space.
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
        return original.call(biome, level, pos) && voidcraft$underTheClouds(pos);
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)"
                    + "Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Biome.Precipitation voidcraft$rainUnderTheClouds(Biome biome, BlockPos pos,
            Operation<Biome.Precipitation> original) {
        Biome.Precipitation falling = original.call(biome, pos);
        return falling == Biome.Precipitation.NONE || voidcraft$underTheClouds(pos) ? falling
                : Biome.Precipitation.NONE;
    }

    private boolean voidcraft$underTheClouds(BlockPos pos) {
        ServerLevel level = (ServerLevel) (Object) this;
        // Valkyrien Skies wraps one of the two calls as well and may hand on a world position already: its own height.
        Ship ship = ValkyrienSkies.api().getShipManagingBlock(level, pos);
        double y = ship == null ? pos.getY() : ship.getTransform().getShipToWorld()
                .transformPosition(new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)).y;
        ResourceLocation id = level.dimension().location();
        return WorldWeather.strength(new DimensionKey(id.getNamespace(), id.getPath()), y,
                level.getMaxBuildHeight()) > 0.0;
    }
}
