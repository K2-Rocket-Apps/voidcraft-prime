package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;

/** Conservatively encloses the carrier-induced world movement between two consecutive authoritative frames. */
public final class DroneCarrierMotion {
    private DroneCarrierMotion() {
    }

    /** Both endpoints are expressed in the current model frame for the ordinary world collision adapter. */
    public record Segment(ModelPoint from, ModelPoint to, DroneAirframeBounds body) {
    }

    public static Segment segment(ShipFrame previous, ShipFrame current, ModelPoint pose, DroneAirframeBounds body) {
        if (!previous.dimension().equals(current.dimension()) || !previous.isUnitScale() || !current.isUnitScale()) {
            throw new IllegalArgumentException("carrier motion needs consecutive unit-scale frames in one dimension");
        }
        ModelPoint from = current.toModel(previous.toWorld(pose));
        Rotation a = previous.rotation(), b = current.rotation();
        double cosine = Math.min(1, Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w()));
        double angle = 2 * Math.acos(cosine);
        if (angle < 1e-7) {
            return new Segment(from, pose, body);
        }
        double radius = Math.max(pose.minus(previous.modelAnchor()).length(),
                pose.minus(current.modelAnchor()).length());
        double centreDrift = previous.modelAnchor().minus(current.modelAnchor()).length();
        double arcMargin = radius * (1 - Math.cos(angle * .5)) + centreDrift * Math.sin(angle * .5);
        // The sphere contains every intermediate airframe orientation; arcMargin encloses the centre's
        // shortest-rotation arc about the carrier anchor, including a changing mass-centre anchor.
        double height = Math.max(body.below(), body.above());
        double enclosing = Math.sqrt(body.radius() * body.radius() + height * height) + arcMargin;
        return new Segment(from, pose, new DroneAirframeBounds(enclosing, enclosing, enclosing));
    }
}
