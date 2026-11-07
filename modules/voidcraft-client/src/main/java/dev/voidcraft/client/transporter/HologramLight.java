package dev.voidcraft.client.transporter;

import java.util.Objects;

/**
 * The Physical hologram's light (plan section 6.4, step 4): Lambert from a fixed key light 40 degrees above the ship's
 * bow-port quarter (+Z is bow and +X port, as the shield regions name them), a cool fill from below, and ambient 0.35.
 * Light-emitting blocks are drawn unlit. Pure.
 */
public final class HologramLight {

    /** The ambient share every face keeps. */
    public static final double AMBIENT = 0.35;

    private static final double[] KEY = normalize(Math.cos(Math.toRadians(40)) * Math.sqrt(0.5),
            Math.sin(Math.toRadians(40)), Math.cos(Math.toRadians(40)) * Math.sqrt(0.5));
    private static final double[] COOL = {0.75, 0.85, 1.0};

    private HologramLight() {
    }

    /**
     * @param face the face's direction
     * @param emissive whether its block gives off light
     * @return its red, green and blue factors, each up to 1
     */
    public static float[] of(AppearanceGrid.Face face, boolean emissive) {
        Objects.requireNonNull(face, "face");
        if (emissive) {
            return new float[] {1f, 1f, 1f};
        }
        double lambert = Math.max(0.0, face.dx() * KEY[0] + face.dy() * KEY[1] + face.dz() * KEY[2]);
        double fill = Math.max(0.0, -face.dy()) * 0.25;
        float[] rgb = new float[3];
        for (int i = 0; i < 3; i++) {
            rgb[i] = (float) Math.min(1.0, AMBIENT + 0.65 * lambert + fill * COOL[i]);
        }
        return rgb;
    }

    private static double[] normalize(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / length, y / length, z / length};
    }
}
