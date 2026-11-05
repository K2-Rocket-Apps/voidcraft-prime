package dev.voidcraft.application.weapon;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;

/**
 * Presentation progress of a Nullstar terrain wave, every second tick.
 *
 * @param key the detonating round
 * @param radius cells the wave has reached
 * @param brokenSinceLast blocks broken since the previous progress event
 * @param sampled up to {@link #MAX_SAMPLES} of those cells, for client debris
 */
public record NullstarWaveProgress(ProjectileKey key, int radius, int brokenSinceLast, List<BlockCell> sampled) {

    public static final int MAX_SAMPLES = 64;

    public NullstarWaveProgress {
        Objects.requireNonNull(key, "key");
        sampled = List.copyOf(sampled);
        if (sampled.size() > MAX_SAMPLES) {
            throw new IllegalArgumentException("at most " + MAX_SAMPLES + " samples");
        }
    }
}
