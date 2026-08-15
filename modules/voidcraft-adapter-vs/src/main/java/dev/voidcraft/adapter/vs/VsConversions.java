package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.joml.Matrix3dc;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.bodies.properties.BodyInertia;
import org.valkyrienskies.core.api.bodies.properties.BodyTransform;

/**
 * The one place a Valkyrien Skies value becomes a Voidcraft value.
 *
 * <p>Every conversion here can <b>refuse</b>, and that is the whole design. ADR-0006 D2 made
 * non-finite components impossible to construct: {@code ModelVector}, {@code WorldPoint} and
 * {@code Rotation} all throw in their constructors. That is the right place for the rule, but it
 * means a NaN arriving from a physics backend would surface as an {@link IllegalArgumentException}
 * thrown from inside a conversion — on the physics thread, in a Valkyrien Skies callback, where
 * ADR-0002 says Voidcraft may not be. So the boundary converts defensively and returns
 * {@code ADAPTER_CONTRACT_BROKEN} instead, which ADR-0006 D9 defines as "the adapter returned a
 * value its contract forbids" and classes as {@code FATAL_FOR_SHIP}.
 *
 * <p>This is also what makes that fault code reachable. ADR-0006's review deleted three codes no
 * operation could produce; a fourth that survived only because nothing had implemented an adapter
 * yet would have been the same defect one issue later.
 *
 * <p>Package-private on purpose. Every method here names an engine type, and the boundary rules are
 * explicit that a Valkyrien Skies type may never appear in a public or protected declaration.
 */
final class VsConversions {

    private VsConversions() {
    }

    /**
     * Builds a {@link ShipFrame} from Valkyrien Skies' own parameterisation.
     *
     * <p>ADR-0006 D3 keeps the anchored form — {@code position}, {@code positionInModel},
     * {@code rotation}, {@code scaling} — rather than collapsing it to a translation, because
     * shipyard coordinates sit far from the origin and taking the difference first is measurably
     * better there. This is a field-for-field copy, which is the point: the adapter is not doing
     * arithmetic that could be wrong.
     */
    static ShipResult<ShipFrame> frameOf(ShipHandle handle, DimensionKey dimension, BodyTransform transform) {
        Vector3dc worldAnchor = transform.getPosition();
        Vector3dc modelAnchor = transform.getPositionInModel();
        Quaterniondc rotation = transform.getRotation();
        Vector3dc scaling = transform.getScaling();

        if (!finite(worldAnchor) || !finite(modelAnchor) || !finite(scaling)
                || !Double.isFinite(rotation.x()) || !Double.isFinite(rotation.y())
                || !Double.isFinite(rotation.z()) || !Double.isFinite(rotation.w())) {
            return broken(handle);
        }

        // ADR-0006 D3 refuses a ship whose scale is not exactly one, and a non-uniform scale is a
        // stronger form of the same thing: ShipFrame carries a single factor, so there is no honest
        // way to record (1, 2, 1) at all. Both refuse with the same code, because the consequence is
        // the same — wrong hit mapping and wrong thrust, invisible until a shield absorbs a shot it
        // should not have.
        if (scaling.x() != scaling.y() || scaling.y() != scaling.z() || scaling.x() != 1.0) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.UNSUPPORTED_SHIP_SCALE, handle));
        }

        double norm = Math.sqrt(rotation.x() * rotation.x() + rotation.y() * rotation.y()
                + rotation.z() * rotation.z() + rotation.w() * rotation.w());
        if (norm == 0.0 || !Double.isFinite(norm)) {
            return broken(handle);
        }
        // Normalising is a deliberate act the adapter performs on a backend's value, which is
        // exactly why ADR-0006 D3 put Rotation.normalized on the type and kept the constructor
        // strict: a quaternion that drifted off the unit sphere in a solver is not a gameplay bug
        // to be repaired quietly, but a backend value to be conditioned once, here.
        Rotation conditioned = Rotation.normalized(
                rotation.x(), rotation.y(), rotation.z(), rotation.w());

        return ShipResult.of(new ShipFrame(
                dimension,
                new ModelPoint(modelAnchor.x(), modelAnchor.y(), modelAnchor.z()),
                new WorldPoint(worldAnchor.x(), worldAnchor.y(), worldAnchor.z()),
                conditioned,
                1.0));
    }

    /**
     * Takes mass and centre of mass, and nothing else.
     *
     * <p>ADR-0006 D4 leaves the inertia tensor out of {@code MassProperties} deliberately: the
     * getter is stable but a wrong convention is invisible wrong angular control rather than a
     * visible error. Issue #12 consumed the tensor with a written-down convention on
     * {@code ShipKinematics} — see {@link #inertiaOf} and ADR-0014 — and it still does not belong
     * here, because {@code MassProperties} also names ships outside the physics view.
     */
    static ShipResult<MassProperties> massOf(ShipHandle handle, BodyInertia inertia) {
        double mass = inertia.getMass();
        Vector3dc centre = inertia.getCenterOfMass();
        if (!Double.isFinite(mass) || mass <= 0.0 || !finite(centre)) {
            return broken(handle);
        }
        return ShipResult.of(new MassProperties(mass, new ModelPoint(centre.x(), centre.y(), centre.z())));
    }

    /**
     * The engine's inertia tensor as the row-major model-axes value ADR-0014 consumes.
     *
     * <p>{@code BodyInertia.getInertiaTensor} is on the Issue #1 approved surface. A non-finite
     * component is refused the way a non-finite mass is: the adapter declines to manufacture a
     * physics view it cannot legally build, rather than throwing from a value constructor.
     */
    static ShipResult<InertiaTensor> inertiaOf(ShipHandle handle, Matrix3dc tensor) {
        if (tensor == null || !finite(tensor)) {
            return broken(handle);
        }
        return ShipResult.of(InertiaTensor.rowMajor(
                tensor.m00(), tensor.m01(), tensor.m02(),
                tensor.m10(), tensor.m11(), tensor.m12(),
                tensor.m20(), tensor.m21(), tensor.m22()));
    }

    static boolean finite(Matrix3dc tensor) {
        return Double.isFinite(tensor.m00()) && Double.isFinite(tensor.m01()) && Double.isFinite(tensor.m02())
                && Double.isFinite(tensor.m10()) && Double.isFinite(tensor.m11()) && Double.isFinite(tensor.m12())
                && Double.isFinite(tensor.m20()) && Double.isFinite(tensor.m21()) && Double.isFinite(tensor.m22());
    }

    /** A world-axis velocity, refused rather than thrown when the backend reports a non-finite one. */
    static ShipResult<WorldVector> worldVector(ShipHandle handle, Vector3dc vector) {
        if (!finite(vector)) {
            return broken(handle);
        }
        return ShipResult.of(new WorldVector(vector.x(), vector.y(), vector.z()));
    }

    static boolean finite(Vector3dc vector) {
        return Double.isFinite(vector.x()) && Double.isFinite(vector.y()) && Double.isFinite(vector.z());
    }

    private static <T> ShipResult<T> broken(ShipHandle handle) {
        return ShipResult.unavailable(ShipFault.of(FaultCode.ADAPTER_CONTRACT_BROKEN, handle));
    }
}
