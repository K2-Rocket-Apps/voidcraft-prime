package dev.voidcraft.client.helm;

import dev.voidcraft.client.seat.holo.SeatFrame;
import dev.voidcraft.client.seat.holo.HoloRigLayout;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/** Pure chair-relative exterior optics. */
public final class SeatExteriorCamera {
    /** Local presentation angles; none is a component or a sensor. */
    public enum Angle {
        CHASE, BOW, PORT, STARBOARD, ABOVE;

        public Angle next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    private SeatExteriorCamera() {
    }

    /** Positions the near plane outside the inclusive hull extent in the chair's facing direction. */
    public static ViewscreenPose forward(Matrix4dc render, BlockRegion hull, SeatFrame chair, double clearance) {
        if (!Double.isFinite(clearance) || clearance < 0) {
            throw new IllegalArgumentException("camera clearance must be finite and non-negative");
        }
        Vector3d eye = new Vector3d(chair.x() + 0.5, chair.y() + HoloRigLayout.EYE_HEIGHT, chair.z() + 0.5);
        if (chair.facingX() != 0) {
            eye.x = chair.facingX() > 0 ? (double) hull.max().x() + 1 + clearance : hull.min().x() - clearance;
        } else {
            eye.z = chair.facingZ() > 0 ? (double) hull.max().z() + 1 + clearance : hull.min().z() - clearance;
        }
        return world(render, eye, new Vector3d(chair.facingX(), 0, chair.facingZ()), new Vector3d(0, 1, 0));
    }

    /** A bounded exterior angle looking back at the hull, carried through the full render attitude. */
    public static ViewscreenPose feed(Matrix4dc render, BlockRegion hull, SeatFrame chair, Angle angle) {
        Vector3d centre = new Vector3d(((double) hull.min().x() + hull.max().x() + 1) / 2,
                ((double) hull.min().y() + hull.max().y() + 1) / 2,
                ((double) hull.min().z() + hull.max().z() + 1) / 2);
        double radius = new Vector3d((double) hull.max().x() - hull.min().x() + 1,
                (double) hull.max().y() - hull.min().y() + 1,
                (double) hull.max().z() - hull.min().z() + 1).length() * 0.75 + 4;
        Vector3d forward = new Vector3d(chair.facingX(), 0, chair.facingZ());
        Vector3d right = new Vector3d(-chair.facingZ(), 0, chair.facingX());
        Vector3d offset = switch (angle) {
            case CHASE -> new Vector3d(forward).negate().add(0, 0.35, 0);
            case BOW -> new Vector3d(forward).add(0, 0.2, 0);
            case PORT -> new Vector3d(right).negate().add(0, 0.2, 0);
            case STARBOARD -> new Vector3d(right).add(0, 0.2, 0);
            case ABOVE -> new Vector3d(0, 1, 0);
        };
        Vector3d eye = new Vector3d(centre).add(offset.normalize().mul(radius));
        Vector3d look = new Vector3d(centre).sub(eye).normalize();
        Vector3d up = angle == Angle.ABOVE ? forward : new Vector3d(0, 1, 0);
        up.sub(new Vector3d(look).mul(up.dot(look))).normalize();
        return world(render, eye, look, up);
    }

    /** Converts full optical forward/up to the main camera's existing yaw/pitch/local-roll contract. */
    public static ChaseCamera.Pose mainPose(ViewscreenPose pose) {
        Vector3d look = new Vector3d(pose.forward().x(), pose.forward().y(), pose.forward().z());
        Vector3d up = new Vector3d(pose.up().x(), pose.up().y(), pose.up().z());
        double horizontal = Math.hypot(look.x, look.z);
        double yaw = horizontal < 1e-9 ? Math.atan2(up.x, -up.z) : Math.atan2(-look.x, look.z);
        double pitch = -Math.atan2(look.y, horizontal);
        Vector3d baseLeft = new Vector3d(Math.cos(yaw), 0, Math.sin(yaw));
        Vector3d baseUp = new Vector3d(-Math.sin(yaw) * Math.sin(pitch), Math.cos(pitch),
                Math.cos(yaw) * Math.sin(pitch));
        double roll = Math.atan2(-up.dot(baseLeft), up.dot(baseUp));
        return new ChaseCamera.Pose(pose.eye().x(), pose.eye().y(), pose.eye().z(),
                (float) Math.toDegrees(yaw), (float) Math.toDegrees(pitch), 0, (float) Math.toDegrees(roll));
    }

    /** Free-look is local to the optical axes, including while the ship is inverted. */
    public static ViewscreenPose look(ViewscreenPose pose, double yawDegrees, double pitchDegrees) {
        Vector3d forward = new Vector3d(pose.forward().x(), pose.forward().y(), pose.forward().z());
        Vector3d up = new Vector3d(pose.up().x(), pose.up().y(), pose.up().z());
        Vector3d left = new Vector3d(up).cross(forward).normalize();
        double yaw = Math.toRadians(yawDegrees);
        double pitch = Math.toRadians(pitchDegrees);
        Vector3d heading = forward.mul(Math.cos(yaw)).add(left.mul(-Math.sin(yaw)));
        Vector3d look = new Vector3d(heading).mul(Math.cos(pitch)).add(new Vector3d(up).mul(-Math.sin(pitch)));
        up.mul(Math.cos(pitch)).add(heading.mul(Math.sin(pitch)));
        return new ViewscreenPose(pose.eye(), new WorldVector(look.x, look.y, look.z),
                new WorldVector(up.x, up.y, up.z));
    }

    private static ViewscreenPose world(Matrix4dc render, Vector3d eye, Vector3d forward, Vector3d up) {
        render.transformPosition(eye);
        render.transformDirection(forward).normalize();
        render.transformDirection(up);
        up.sub(new Vector3d(forward).mul(up.dot(forward))).normalize();
        return new ViewscreenPose(new WorldPoint(eye.x, eye.y, eye.z),
                new WorldVector(forward.x, forward.y, forward.z), new WorldVector(up.x, up.y, up.z));
    }
}
