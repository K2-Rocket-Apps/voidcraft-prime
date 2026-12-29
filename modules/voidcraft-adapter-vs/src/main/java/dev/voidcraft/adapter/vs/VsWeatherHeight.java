package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.planet.WorldWeather;
import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Whether a world's rain and snow reach a block ({@link WorldWeather}), at the height a ship's block really is. */
public final class VsWeatherHeight {

    private VsWeatherHeight() {
    }

    /**
     * @param level the world
     * @param pos a block of the world's, or one of a ship's in the shipyard
     * @return whether anything can fall on it
     */
    public static boolean underTheClouds(Level level, BlockPos pos) {
        // Valkyrien Skies may hand on a ship's block as the world position it is drawn at: that is its own height.
        Ship ship = ValkyrienSkies.api().getShipManagingBlock(level, pos);
        double y = ship == null ? pos.getY() : ship.getTransform().getShipToWorld()
                .transformPosition(new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)).y;
        ResourceLocation id = level.dimension().location();
        return WorldWeather.strength(new DimensionKey(id.getNamespace(), id.getPath()), y,
                level.getMaxBuildHeight()) > 0.0;
    }
}
