package dev.voidcraft.model.transporter;

import java.util.Objects;

/**
 * One reserved standing position: where a passenger's feet go and which way they face.
 *
 * @param anchor the feet position in its own space
 * @param yawDegrees the facing, in degrees, finite
 */
public record LandingSlot(TransportAnchor anchor, double yawDegrees) {

    public LandingSlot {
        Objects.requireNonNull(anchor, "anchor");
        if (!Double.isFinite(yawDegrees)) {
            throw new IllegalArgumentException("yaw must be finite, got " + yawDegrees);
        }
    }
}
