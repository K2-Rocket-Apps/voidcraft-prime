package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.warp.WarpCorridor;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * What a camera in the subspace corridor does not see: the tunnel is all there is there (ADR-0171 D2), so the far
 * hull and distant-ground passes draw nothing for a camera in the corridor's sector (ADR-0182). The server sends
 * neither there either; this keeps what the client already held from showing in the frames before it is taken away.
 */
public final class WarpCorridorView {

    /** The space dimension's id, {@code SpaceDimension.ID}: the corridor is there. */
    static final String SPACE = "voidcraft:space";

    private WarpCorridorView() {
    }

    /**
     * @param dimension the camera's level, or null
     * @param x the camera's world x
     * @param z the camera's world z
     * @return whether the camera is in the corridor, where nothing of ordinary space is drawn
     */
    public static boolean blind(ResourceKey<Level> dimension, double x, double z) {
        return dimension != null && blind(dimension.location().toString(), x, z);
    }

    /**
     * @param dimension the camera's level's id
     * @param x the camera's world x
     * @param z the camera's world z
     * @return whether the camera is in the corridor
     */
    static boolean blind(String dimension, double x, double z) {
        return SPACE.equals(dimension) && WarpCorridor.inSector(x, z);
    }
}
