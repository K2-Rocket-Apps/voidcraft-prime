package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.vs.ShipWeather;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Run outside VS 2.4.11's world_weather wrappers. Only defer precipitation on an unavailable projection. */
@Mixin(value = ServerLevel.class, priority = 1100)
abstract class ShipWeatherMixin {
    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getHeightmapPos("
                    + "Lnet/minecraft/world/level/levelgen/Heightmap$Types;"
                    + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
    private BlockPos voidcraft$residentWeather(ServerLevel level, Heightmap.Types type, BlockPos pos,
            Operation<BlockPos> original, @Local(argsOnly = true) LevelChunk chunk) {
        var ship = ValkyrienSkies.api().getShipManagingChunk(level, chunk.getPos());
        if (ship != null) {
            int y = chunk.getHeight(type, pos.getX(), pos.getZ()) + 1;
            var centre = new Vector3d(pos.getX() + 0.5, y + 0.5, pos.getZ() + 0.5);
            ship.getTransform().getShipToWorld().transformPosition(centre);
            if (!ShipWeather.resident((int) Math.floor(centre.x), (int) Math.floor(centre.z),
                    (x, z) -> level.getChunkSource().getChunkNow(x, z) != null)) {
                return new BlockPos(0, level.getMinBuildHeight() - 1, 0);
            }
        }
        return original.call(level, type, pos);
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getBiome("
                    + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"))
    private Holder<Biome> voidcraft$skipInvalidWeather(ServerLevel level, BlockPos pos,
            Operation<Holder<Biome>> original) {
        // VS returns a below-world sentinel when a ship is sheltered. Transforming that sentinel
        // back through the ship can query a distant chunk. No block can freeze or snow at this Y.
        if (ShipWeather.occluded(pos.getX(), pos.getY(), pos.getZ(), level.getMinBuildHeight())) {
            return level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS);
        }
        return original.call(level, pos);
    }
}
