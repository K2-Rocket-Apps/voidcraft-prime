package dev.voidcraft.adapter.fabric.client.tractor.look;

import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * The small lights round an emitter, as the approved page has them (tractor handoff, em.js): lightning from the arms'
 * tips to the field, gravitons falling in and a ripple a beat while it charges, one shock ring as it trips and sparks
 * past 800 of heat. Pure, in the emitter's own measure.
 */
final class EmitterSparks {

    /** Numbers a corner in {@link #mesh}: place, texture, colour and the root of its strength's part. */
    static final int FLOATS = 9;
    /** The strongest a sprite may be: its strength travels in eight bits. */
    static final double STRONGEST = 8.0;

    private EmitterSparks() {
    }

    /** In the order {@code tractor_glow.fsh} knows them. */
    enum Kind { GLOW, STREAK, RING, WAVE, FLARE }

    /**
     * One light: a square that faces the eye, or lies across {@code facing}.
     *
     * @param kind its shape
     * @param at its middle, or where a streak begins
     * @param to where a streak ends
     * @param size half its width
     * @param red its colour
     * @param green its colour
     * @param blue its colour
     * @param strength how bright it is
     * @param facing what a ring lies across, unit; nothing for the eye
     * @param stretch how many times as wide as high it is, along the screen
     */
    record Sprite(Kind kind, Vector3d at, @Nullable Vector3d to, double size, double red, double green, double blue,
            double strength, @Nullable Vector3d facing, double stretch) {

        Sprite(Kind kind, Vector3d at, @Nullable Vector3d to, double size, double red, double green, double blue,
                double strength) {
            this(kind, at, to, size, red, green, blue, strength, null, 1.0);
        }
    }

    static List<Sprite> of(GravitonPose pose, GravitonPose.State state, double t) {
        List<Sprite> sprites = new ArrayList<>();
        List<Vector3d> tips = pose.tips();
        boolean busy = state.charging() || state.beam();
        // The page waits for more than half of the field.
        if (busy && pose.field() != null && pose.radius() > 0.19) {
            for (int i = 0; i < tips.size(); i++) {
                lightning(sprites, pose, state, tips.get(i), Math.floor(t * (8.0
                        + (state.charging() ? state.charge() * 20.0 : 4.0))) + i * 13);
            }
        }
        if (state.charging()) {
            charge(sprites, pose, state.charge(), t);
        }
        if (state.tripped() && state.sinceTripped() < 0.6) {
            double q = state.sinceTripped();
            sprites.add(new Sprite(Kind.WAVE, new Vector3d(pose.core()), null, pose.radius() + q * 2.5, 1.0, 0.7, 0.4,
                    1.5 * Math.exp(-q * 5.0)));
        }
        if (state.heat() >= 800.0) {
            for (int i = 0; i < tips.size(); i++) {
                double seed = Math.floor(t * 12.0) + i * 31;
                if (GravitonPose.chance(seed) <= 0.4) {
                    Vector3d way = new Vector3d(GravitonPose.chance(seed) - 0.5, 0.8,
                            GravitonPose.chance(seed * 3.0) - 0.5).normalize();
                    sprites.add(new Sprite(Kind.STREAK, tips.get(i), way.mul(0.25).add(tips.get(i)), 0.02, 1.0, 0.7,
                            0.3, 2.5));
                }
            }
        }
        return sprites;
    }

    private static void lightning(List<Sprite> sprites, GravitonPose pose, GravitonPose.State state, Vector3d tip,
            double seed) {
        if (GravitonPose.chance(seed) > (state.charging() ? 0.25 + 0.6 * state.charge() : 0.18)) {
            return;
        }
        Vector3d end = new Vector3d(tip).sub(pose.core()).normalize().mul(pose.radius()).add(pose.core());
        Vector3d from = tip;
        for (int j = 1; j <= 4; j++) {
            Vector3d to = new Vector3d(from).lerp(end, 1.0 / (5 - j));
            if (j < 4) {
                to.add((GravitonPose.chance(seed + j * 3) - 0.5) * 0.05, (GravitonPose.chance(seed + j * 5) - 0.5)
                        * 0.05, (GravitonPose.chance(seed + j * 7) - 0.5) * 0.05);
            }
            sprites.add(new Sprite(Kind.STREAK, from, to, 0.008, 0.6 * pose.colour().x + 0.4,
                    0.6 * pose.colour().y + 0.4, 0.6 * pose.colour().z + 0.4, 2.0));
            from = to;
        }
    }

    private static void charge(List<Sprite> sprites, GravitonPose pose, double charge, double t) {
        double strong = charge * charge;
        double life = 1.0 - charge * 0.45;
        double shown = BeamFilm.ease(0.0, 0.08, charge);
        int many = 20 + (int) Math.floor(36.0 * charge);
        for (int i = 0; i < many; i++) {
            double age = t / life + GravitonPose.chance(i * 7.1);
            double u = age - Math.floor(age);
            double one = Math.floor(age);
            Vector3d way = new Vector3d(GravitonPose.chance(one * 3.3 + i) - 0.5, GravitonPose.chance(one * 5.7 + i)
                    - 0.3, GravitonPose.chance(one * 9.1 + i) - 0.5).normalize();
            Vector3d side = new Vector3d(way).cross(0.0, 1.0, 0.0);
            side = side.lengthSquared() < 1e-9 ? new Vector3d(1.0, 0.0, 0.0) : side.normalize();
            Vector3d at = way.mul(0.7 * (1.0 - u) * (1.0 - u) + pose.radius()).add(pose.core())
                    .add(side.mul(Math.sin(u * 9.0) * 0.06 * (1.0 - u)));
            sprites.add(new Sprite(Kind.GLOW, at, null, 0.018 + 0.02 * u, 0.6, 0.82, 1.0, (0.4 + u * 1.3) * shown));
        }
        sprites.add(new Sprite(Kind.GLOW, new Vector3d(pose.core()), null, pose.radius() * 1.4 + strong * 0.3, 0.45,
                0.7, 1.0, (0.3 + strong * 1.6) * 0.25));
        double beat = t * (1.5 + 4.0 * charge);
        beat -= Math.floor(beat);
        sprites.add(new Sprite(Kind.RING, new Vector3d(pose.core()), null, pose.radius() * (1.0 + beat * 0.6), 0.6,
                0.85, 1.0, (1.0 - beat) * (0.4 + strong)));
    }

    /**
     * @param sprites lights, placed from the eye
     * @param right what is right on the screen, unit
     * @param up what is up on it, unit
     * @return four corners each, {@link #FLOATS} numbers a corner
     */
    static float[] mesh(List<Sprite> sprites, Vector3d right, Vector3d up) {
        float[] mesh = new float[sprites.size() * 4 * FLOATS];
        int n = 0;
        for (Sprite sprite : sprites) {
            Vector3d middle = sprite.at();
            Vector3d wide = new Vector3d(right).mul(sprite.size() * sprite.stretch());
            Vector3d high = new Vector3d(up).mul(sprite.size());
            if (sprite.to() != null) {
                wide = new Vector3d(sprite.to()).sub(sprite.at()).mul(0.5);
                middle = new Vector3d(sprite.at()).add(wide);
                high = new Vector3d(wide).cross(new Vector3d(middle).negate());
                high = high.lengthSquared() < 1e-18 ? new Vector3d(up) : high.normalize();
                high.mul(sprite.size());
            } else if (sprite.facing() != null) {
                Vector3d facing = sprite.facing();
                wide = new Vector3d(facing).cross(Math.abs(facing.y) < 0.9 ? new Vector3d(0.0, 1.0, 0.0)
                        : new Vector3d(1.0, 0.0, 0.0)).normalize();
                high = new Vector3d(facing).cross(wide).normalize().mul(sprite.size());
                wide.mul(sprite.size());
            }
            float strength = (float) Math.sqrt(Math.min(1.0, Math.max(0.0, sprite.strength() / STRONGEST)));
            for (int k = 0; k < 4; k++) {
                double u = k == 1 || k == 2 ? 1.0 : -1.0;
                double v = k >= 2 ? 1.0 : -1.0;
                mesh[n++] = (float) (middle.x + wide.x * u + high.x * v);
                mesh[n++] = (float) (middle.y + wide.y * u + high.y * v);
                mesh[n++] = (float) (middle.z + wide.z * u + high.z * v);
                // Its kind goes with the corner, so that all of them are one mesh.
                mesh[n++] = (float) (u + 4.0 * sprite.kind().ordinal());
                mesh[n++] = (float) v;
                mesh[n++] = (float) sprite.red();
                mesh[n++] = (float) sprite.green();
                mesh[n++] = (float) sprite.blue();
                mesh[n++] = strength;
            }
        }
        return mesh;
    }
}
