package dev.voidcraft.model.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/** Explicit frame boundaries. Linear velocities are metres/second; angular velocities are radians/second. */
public final class PlanetFrames {
    private PlanetFrames() { }

    /** Prevents mathematical derivatives and the chosen assisted pilot velocity from being interchanged. */
    public enum VelocityPolicy { COORDINATE_DERIVATIVE, ASSISTED_PILOT }

    /** Rotation takes body axes onto world axes. A quaternion supplies a proper orthonormal basis by construction. */
    public record BodyFrame(CelestialKey body, DimensionKey dimension, long tick, WorldPoint centre, Rotation rotation,
            WorldVector linearVelocity, WorldVector angularVelocity) {
        public BodyFrame {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(centre, "centre");
            Objects.requireNonNull(rotation, "rotation");
            Objects.requireNonNull(linearVelocity, "linearVelocity");
            Objects.requireNonNull(angularVelocity, "angularVelocity");
        }
    }

    /** Ship pose and velocities in the named world's axes, about its model anchor. */
    public record Motion(ShipFrame frame, WorldVector linearVelocity, WorldVector angularVelocity) {
        public Motion {
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(linearVelocity, "linearVelocity");
            Objects.requireNonNull(angularVelocity, "angularVelocity");
        }
    }

    /**
     * Chart location and ship-to-chart rotation. Carries the original ship anchor, never a scaled hull. Height is
     * above the nominal cube face, not terrain clearance. The velocity policy must survive saves and transport.
     */
    public record SurfaceMotion(PlanetAddress address, double height, ModelPoint modelAnchor, Rotation rotation,
            WorldVector linearVelocity, WorldVector angularVelocity, VelocityPolicy policy) {
        public SurfaceMotion {
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            Objects.requireNonNull(rotation, "rotation");
            Objects.requireNonNull(linearVelocity, "linearVelocity");
            Objects.requireNonNull(angularVelocity, "angularVelocity");
            Objects.requireNonNull(policy, "policy");
            if (!Double.isFinite(height)) {
                throw new IllegalArgumentException("surface height must be finite");
            }
        }
    }
}
