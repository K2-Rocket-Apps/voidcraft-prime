package dev.voidcraft.adapter.fabric.client.warp;

import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Tells the space sunlight which hull the warp is lighting this frame, so that she is not shaded a second time: the
 * warp's own light ({@link WarpLight}) has already lit her.
 */
public final class WarpSunlight {

    private WarpSunlight() {
    }

    /**
     * Sets the sunlight shader's box to leave alone.
     *
     * @param shader the sunlight shader
     * @param view camera-relative world to view space
     */
    public static void set(ShaderInstance shader, Matrix4f view) {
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

    private static void axis(ShaderInstance shader, Matrix4f view, String name, double[] v) {
        Vector3f d = view.transformDirection(new Vector3f((float) v[0], (float) v[1], (float) v[2]));
        shader.safeGetUniform(name).set(d.x, d.y, d.z);
    }
}
