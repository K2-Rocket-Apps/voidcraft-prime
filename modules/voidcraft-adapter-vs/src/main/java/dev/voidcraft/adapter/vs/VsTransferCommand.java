package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.space.Rotation;
import java.util.Locale;
import java.util.Objects;

/** Encodes the qualified VS 2.4.11 teleport route; execution and ownership verification belong to VsShipTransfer. */
final class VsTransferCommand {
    private VsTransferCommand() { }

    static String encode(long engineId, Motion target) {
        Objects.requireNonNull(target, "target");
        if (engineId < 0) { throw new IllegalArgumentException("negative engine ship identity"); }
        Rotation rotation = target.frame().rotation();
        // In q = Rz(z) Ry(y) Rx(x), these pairs encode half(z+x) and half(z-x), scaled by
        // cos(y/2)-sin(y/2) and cos(y/2)+sin(y/2). Their lengths recover pitch without asin's
        // loss near +/-pi/2; at a singularity the vanishing pair may pick any equivalent roll/yaw.
        // The pinned JOML 1.10.4 getEulerAnglesZYX also has the wrong sign in its roll denominator.
        double sum = Math.atan2(rotation.z() + rotation.x(), rotation.w() - rotation.y());
        double difference = Math.atan2(rotation.z() - rotation.x(), rotation.w() + rotation.y());
        double pitch = 2 * Math.atan2(Math.hypot(rotation.w() + rotation.y(), rotation.z() - rotation.x()),
                Math.hypot(rotation.w() - rotation.y(), rotation.z() + rotation.x())) - Math.PI / 2;
        var position = target.frame().worldAnchor();
        var velocity = target.linearVelocity();
        var omega = target.angularVelocity();
        // Scientific notation is not accepted by the pinned command's relative-vector parser. Absolute angles
        // are x/y/z in degrees, composed by its RelativeVector3 as rotateZYX(z, y, x), not Minecraft yaw/pitch.
        return String.format(Locale.ROOT,
                "vs teleport @v[id=%d] %.17f %.17f %.17f (%.17f %.17f %.17f) (%.17f %.17f %.17f) (%.17f %.17f %.17f)",
                engineId, position.x(), position.y(), position.z(), Math.toDegrees(sum - difference),
                Math.toDegrees(pitch), Math.toDegrees(sum + difference), velocity.x(), velocity.y(), velocity.z(),
                omega.x(), omega.y(), omega.z());
    }
}
