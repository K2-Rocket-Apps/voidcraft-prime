package dev.voidcraft.contract.shield;

import dev.voidcraft.model.shield.ShieldOccupancy;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;

/**
 * A committed classified hit an entitled observer may see.
 *
 * @param region the server-selected face
 * @param occupancy interior, surface, or exterior
 * @param frameVersion the frame version the server classified against
 * @param sequence per-ship hit sequence
 */
public record ShieldHitProjection(
        ShieldRegion region,
        ShieldOccupancy occupancy,
        long frameVersion,
        long sequence) {

    public ShieldHitProjection {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(occupancy, "occupancy");
        if (frameVersion <= 0L || sequence <= 0L) {
            throw new IllegalArgumentException("frame version and sequence must be positive");
        }
    }
}
