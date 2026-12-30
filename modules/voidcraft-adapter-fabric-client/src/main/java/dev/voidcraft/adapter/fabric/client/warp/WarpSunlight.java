package dev.voidcraft.adapter.fabric.client.warp;

import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Tells the space sunlight which hull the warp is lighting this frame, so that she is not shaded a second time: the
 * warp's own light ({@link WarpLight}) has already lit her; and when the Warp camera is open, so that a ship between it
 * and the star is not a black shape.
 */
public final class WarpSunlight {

    /** Toward the Movie's key light: from above, a little ahead and to one side (movie.js P.ship). */
    private static final Vector3f KEY = new Vector3f(0.4f, 0.8f, 0.45f).normalize();

    private WarpSunlight() {
    }

    /**
     * Sets the sunlight shader's box to leave alone.
     *
     * @param shader the sunlight shader
     * @param view camera-relative world to view space
     */
    public static void set(ShaderInstance shader, Matrix4f view) {
        Vector4f film = film(WarpCamera.on(), view);
        shader.safeGetUniform("Film").set(film.x, film.y, film.z, film.w);
        WarpLight.Lit lit = WarpLight.lit();
        if (lit == null) {
            shader.safeGetUniform("Skip").set(0f, 0f, 0f, 0f);
            return;
        }
        double[] c = lit.centre();
        Vector3f middle = view.transformPosition(new Vector3f((float) c[0], (float) c[1], (float) c[2]));
        shader.safeGetUniform("SkipCenter").set(middle.x, middle.y, middle.z);
        axis(shader, view, "SkipX", lit.hull().right());
        axis(shader, view, "SkipY", lit.hull().up());
        axis(shader, view, "SkipZ", lit.hull().bow());
        double[] size = lit.hull().size();
        shader.safeGetUniform("Skip").set((float) (size[0] / 2 + 1), (float) (size[1] / 2 + 1),
                (float) ((size[2] / 2 + 1) * Math.max(1, lit.stretch())), (float) Math.min(1, lit.amount()));
    }

    /**
     * The Movie's light on hulls, for its own camera only: flight and the bridge keep the star's light alone.
     *
     * @param open whether the Warp camera is open
     * @param view camera-relative world to view space
     * @return toward the key light in view space, and 1 when it shines, 0 when not
     */
    static Vector4f film(boolean open, Matrix4f view) {
        return open ? new Vector4f(view.transformDirection(new Vector3f(KEY)), 1f) : new Vector4f();
    }

    private static void axis(ShaderInstance shader, Matrix4f view, String name, double[] v) {
        Vector3f d = view.transformDirection(new Vector3f((float) v[0], (float) v[1], (float) v[2]));
        shader.safeGetUniform(name).set(d.x, d.y, d.z);
    }
}
