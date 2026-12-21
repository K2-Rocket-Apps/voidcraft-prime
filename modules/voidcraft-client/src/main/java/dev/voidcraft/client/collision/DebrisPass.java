package dev.voidcraft.client.collision;

import dev.voidcraft.model.space.WorldVector;

/** A short near-miss prediction for cosmetic fragments. Distances in metres and velocities in metres per tick. */
public final class DebrisPass {
    private DebrisPass() { }

    public static boolean nearMiss(WorldVector toListener, WorldVector velocity) {
        double speedSquared = velocity.dot(velocity);
        if (speedSquared < 1) {
            return false;
        }
        double approach = toListener.dot(velocity) / speedSquared;
        return approach > 0 && approach <= 6 && toListener.minus(velocity.scaled(approach)).length() <= 2;
    }

    /** Doppler ratio for an air path, bounded by the sample's voice budget. */
    public static float pitch(WorldVector toListener, WorldVector velocity) {
        double distance = toListener.length();
        double radial = distance > 1e-6 ? 20 * toListener.dot(velocity) / distance : 0;
        return (float) (343 / Math.max(343 / 1.3, Math.min(343 / 0.8, 343 - radial)));
    }
}
