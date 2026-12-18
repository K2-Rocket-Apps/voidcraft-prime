package dev.voidcraft.adapter.vs.contact;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Rebuilding a Classic scalar body every callback must not accumulate frame-change drift. */
final class ScalarBody {
    public static void main(String[] args) {
        var zero = new Vector3d();
        var rotation = new Quaterniond().rotateXYZ(.019, -.231, .24);
        var tensor = new Matrix3d().scaling(8.315208029305035e8);
        for (int k = 0; k < 2000; k++) {
            var body = new Manifold.Body(zero, zero, rotation, zero, zero, 7265200, tensor);
            if (!tensor.equals(body.I)) throw new AssertionError("isotropic inertia drift at " + k);
            rotation.rotateXYZ(.01, .02, -.04).normalize();
        }
        var turn = new Quaterniond().rotationZ(.5*Math.PI);
        var other = new Manifold.Body(zero, zero, turn, zero, zero, 10, new Matrix3d().scaling(2,3,4));
        Replay.check(other.I.m00(), 3, 1e-12);
        Replay.check(other.I.m11(), 2, 1e-12);
        var shear = new Matrix3d().scaling(3).m01(.5).m10(.5);
        Replay.check(new Manifold.Body(zero, zero, turn, zero, zero, 10, shear).I.m01(), -.5, 1e-12);
    }
}
