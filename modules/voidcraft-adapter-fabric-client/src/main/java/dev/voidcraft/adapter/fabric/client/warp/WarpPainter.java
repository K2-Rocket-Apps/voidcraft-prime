package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.warp.Warp;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * One kind of warp other than the ordinary, as {@link MovieOutside} draws it in the world: a ship going or coming by
 * it, and the player's own from the Warp camera. A clock is seconds from the jump while {@code in}, from the drop-out
 * otherwise.
 */
interface WarpPainter {

    /** @return the painter of a kind of warp, null for the ordinary one and while its shaders are not loaded */
    static WarpPainter of(Warp.Kind kind) {
        return switch (kind) {
            case NORMAL -> null;
            case TRANSWARP -> TranswarpSky.ready() ? TranswarpOutside.PAINTER : null;
            case RIPTIDE -> RiptideSky.ready() ? RiptideOutside.PAINTER : null;
        };
    }

    /** @return the painter of the warp the player's own ship is on now, null when she is on none of these */
    static WarpPainter own(long now) {
        return WarpClient.visuals().underWay(now) ? of(WarpClient.visuals().way()) : null;
    }

    /** @return how long an arrival by it goes on after the drop-out */
    double arrivalSeconds();

    /** @return {right, up, along} in metres, her stretch, 1 to draw her or 0 to hide her, her roll in radians */
    double[] drawn(WarpHull by, double clock, boolean in, long nanos, boolean calm);

    /** What is done to the picture before any of the warp is drawn on it. */
    void picture(WorldRenderContext context, Vec3 camera, Long ship, WarpHull by, WarpHull hull, double clock,
            boolean in, long now, boolean calm, boolean dim);

    /** What she goes through, which hides what is behind it, and then her own light. */
    void draw(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, Long ship, WarpHull by, WarpHull hull, double clock,
            boolean in, long now, boolean calm, boolean dim);

    /** Under way, from the Warp camera: the light on her. */
    void underWayPicture(WorldRenderContext context, Vec3 camera, Long ship, WarpHull h, long now, double left,
            boolean calm);

    /** Under way, from the Warp camera: her own light. */
    void underWayLights(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, Long ship, WarpHull h, long now,
            boolean calm);

    /** @return whether she may be part way through what she goes through, so that part of her is not to be seen */
    boolean cuts(double clock, boolean in);

    /** @return where what she goes through is, her lengths ahead of her place */
    double through(boolean in);

    /** @return the light it throws on her, red, green, blue */
    float[] shine(double clock, boolean in, boolean dim);

    /** @return how hard it shakes whoever watches from the camera */
    double rattle(WarpHull by, Vec3 camera, double clock, boolean in);
}
