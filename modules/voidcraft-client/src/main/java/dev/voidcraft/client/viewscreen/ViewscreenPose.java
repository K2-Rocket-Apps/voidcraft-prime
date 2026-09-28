package dev.voidcraft.client.viewscreen;

import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.viewscreen.HullCameraOptics;
import dev.voidcraft.model.viewscreen.ViewerSector;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * A hull camera's immutable world-space eye and forward axis for one rendered client frame.
 *
 * <p>The transform discipline is explicit: the camera cell centre is a position and includes the
 * ship translation; the facing is a free direction and uses rotation only. Treating the latter as
 * a position is the subtle failure that pins an exterior view to the wrong place as its ship moves.
 *
 * <p>ADR-0078 adds the two views that are not a fixed camera axis: the chase view, placed behind and
 * above the ship from her own block extent ({@link #chase}), and a tracked view, which turns a camera's
 * axis toward the designated contact as far as its mount allows ({@link #aimedAt}). Both keep the same
 * discipline, and both are pure functions of the committed render transform and synchronized cells.
 *
 * @param eye world-space view origin, just outside the camera face
 * @param forward normalized world-space optical axis
 * @param up normalized world-space camera up axis
 */
public record ViewscreenPose(WorldPoint eye, WorldVector forward, WorldVector up) {

    private static final double FACE_OFFSET_METRES = HullCameraOptics.EYE_OFFSET_METRES;

    /**
     * The exterior camera's vertical field of view. The world pass is projected with it and the
     * viewscreen's tactical overlay is projected with it, so the two can never disagree about where
     * a believed position lies in the picture.
     */
    public static final double VERTICAL_FOV_DEGREES = HullCameraOptics.VERTICAL_FOV_DEGREES;

    /** How far a tracking camera's mount turns its view off the camera's own axis, in degrees. */
    public static final double TRACK_GIMBAL_DEGREES = 45.0;

    /** How far below the horizon the chase camera looks, in degrees. */
    public static final double CHASE_PITCH_DEGREES = 12.0;

    public ViewscreenPose {
        Objects.requireNonNull(eye, "eye");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
        if (forward.length() == 0.0 || up.length() == 0.0 || Math.abs(forward.dot(up)) > 1.0e-9) {
            throw new IllegalArgumentException("camera axes must be non-zero and perpendicular");
        }
    }

    /**
     * Converts a camera's ship-local cell and horizontal block-facing axis to a rendered world pose.
     *
     * @param renderShipToWorld frame-interpolated ship-local to world transform
     * @param cameraCell camera's ship-local placed-block cell
     * @param facing server-synchronized horizontal optical axis
     * @return world eye and forward axis for this frame
     */
    public static ViewscreenPose from(
            Matrix4dc renderShipToWorld, BlockCell cameraCell, ViewscreenPanel.Facing facing) {
        Objects.requireNonNull(facing, "facing");
        return from(renderShipToWorld, cameraCell, switch (facing) {
            case NORTH -> BlockFacing.NORTH;
            case SOUTH -> BlockFacing.SOUTH;
            case EAST -> BlockFacing.EAST;
            case WEST -> BlockFacing.WEST;
        });
    }

    /**
     * Converts a camera's ship-local cell and six-way block-facing axis to a rendered world pose. A
     * camera looking up or down keeps starboard on the right of its picture
     * ({@link ViewerSector#imageUp}).
     *
     * @param renderShipToWorld frame-interpolated ship-local to world transform
     * @param cameraCell camera's ship-local placed-block cell
     * @param facing server-synchronized optical axis
     * @return world eye and forward axis for this frame
     */
    public static ViewscreenPose from(Matrix4dc renderShipToWorld, BlockCell cameraCell, BlockFacing facing) {
        Objects.requireNonNull(renderShipToWorld, "renderShipToWorld");
        Objects.requireNonNull(cameraCell, "cameraCell");
        Objects.requireNonNull(facing, "facing");
        ViewerSector sector = ViewerSector.of(facing);
        Vector3d localCentre = new Vector3d(
                cameraCell.x() + 0.5, cameraCell.y() + 0.5, cameraCell.z() + 0.5);
        Vector3d worldCentre = renderShipToWorld.transformPosition(localCentre);
        Vector3d worldForward = renderShipToWorld.transformDirection(vector(sector.axis())).normalize();
        Vector3d worldUp = renderShipToWorld.transformDirection(vector(sector.imageUp()));
        worldUp.sub(new Vector3d(worldForward).mul(worldUp.dot(worldForward))).normalize();
        return new ViewscreenPose(
                new WorldPoint(
                        worldCentre.x + worldForward.x * FACE_OFFSET_METRES,
                        worldCentre.y + worldForward.y * FACE_OFFSET_METRES,
                        worldCentre.z + worldForward.z * FACE_OFFSET_METRES),
                new WorldVector(worldForward.x, worldForward.y, worldForward.z),
                new WorldVector(worldUp.x, worldUp.y, worldUp.z));
    }

    /**
     * The chase view: behind and above the ship, looking along her bow and a little down, far enough
     * back that the whole hull is in the picture (ADR-0078 D2).
     *
     * <p>Placed in the ship's own frame from her block extent, then carried into the world by the render
     * transform, so the camera rides with her: she stays put in the picture while the world turns
     * behind her. The distance is 0.9 of her largest dimension plus four metres from her centre.
     *
     * @param renderShipToWorld frame-interpolated ship-local to world transform
     * @param extent the ship's inclusive block extent in her own frame
     * @return the chase pose for this frame
     */
    public static ViewscreenPose chase(Matrix4dc renderShipToWorld, BlockRegion extent) {
        Objects.requireNonNull(renderShipToWorld, "renderShipToWorld");
        Objects.requireNonNull(extent, "extent");
        double centreX = (extent.min().x() + extent.max().x() + 1) / 2.0;
        double centreY = (extent.min().y() + extent.max().y() + 1) / 2.0;
        double centreZ = (extent.min().z() + extent.max().z() + 1) / 2.0;
        double size = Math.max(extent.max().x() - extent.min().x() + 1,
                Math.max(extent.max().y() - extent.min().y() + 1, extent.max().z() - extent.min().z() + 1));
        double range = 0.9 * size + 4.0;
        double elevation = Math.toRadians(18.0);
        Vector3d localEye = new Vector3d(centreX, centreY + range * Math.sin(elevation),
                centreZ - range * Math.cos(elevation));
        double pitch = Math.toRadians(CHASE_PITCH_DEGREES);
        Vector3d localForward = new Vector3d(0.0, -Math.sin(pitch), Math.cos(pitch));
        Vector3d eye = renderShipToWorld.transformPosition(localEye);
        Vector3d forward = renderShipToWorld.transformDirection(localForward).normalize();
        Vector3d up = renderShipToWorld.transformDirection(new Vector3d(0.0, 1.0, 0.0));
        up.sub(new Vector3d(forward).mul(up.dot(forward))).normalize();
        return new ViewscreenPose(new WorldPoint(eye.x, eye.y, eye.z),
                new WorldVector(forward.x, forward.y, forward.z), new WorldVector(up.x, up.y, up.z));
    }

    /**
     * The chase view tracking a world point (ADR-0078 D2): the camera swings round the ship to stand
     * behind her on the line from the point through her centre, above her by the same angle as the plain
     * chase view, and looks at the point over her. The ship stays in the lower middle of the picture and
     * the target in its centre, wherever the target is.
     *
     * @param renderShipToWorld frame-interpolated ship-local to world transform
     * @param extent the ship's inclusive block extent in her own frame
     * @param targetX the point, metres east
     * @param targetY the point, metres up
     * @param targetZ the point, metres south
     * @return the pose; the plain chase pose when the point is at the ship's centre
     */
    public static ViewscreenPose chaseToward(Matrix4dc renderShipToWorld, BlockRegion extent, double targetX,
            double targetY, double targetZ) {
        Objects.requireNonNull(renderShipToWorld, "renderShipToWorld");
        Objects.requireNonNull(extent, "extent");
        Vector3d centre = renderShipToWorld.transformPosition(new Vector3d(
                (extent.min().x() + extent.max().x() + 1) / 2.0,
                (extent.min().y() + extent.max().y() + 1) / 2.0,
                (extent.min().z() + extent.max().z() + 1) / 2.0));
        Vector3d toTarget = new Vector3d(targetX, targetY, targetZ).sub(centre);
        Vector3d shipUp = renderShipToWorld.transformDirection(new Vector3d(0.0, 1.0, 0.0)).normalize();
        double length = toTarget.length();
        if (!(length > 1.0) || !Double.isFinite(length)) {
            return chase(renderShipToWorld, extent);
        }
        toTarget.div(length);
        double size = Math.max(extent.max().x() - extent.min().x() + 1,
                Math.max(extent.max().y() - extent.min().y() + 1, extent.max().z() - extent.min().z() + 1));
        double range = 0.9 * size + 4.0;
        double elevation = Math.toRadians(18.0);
        Vector3d eye = new Vector3d(centre)
                .sub(new Vector3d(toTarget).mul(range * Math.cos(elevation)))
                .add(new Vector3d(shipUp).mul(range * Math.sin(elevation)));
        Vector3d forward = new Vector3d(targetX, targetY, targetZ).sub(eye).normalize();
        Vector3d up = new Vector3d(shipUp).sub(new Vector3d(forward).mul(shipUp.dot(forward)));
        if (up.lengthSquared() < 1.0e-12) {
            return chase(renderShipToWorld, extent);
        }
        up.normalize();
        return new ViewscreenPose(new WorldPoint(eye.x, eye.y, eye.z),
                new WorldVector(forward.x, forward.y, forward.z), new WorldVector(up.x, up.y, up.z));
    }

    /**
     * This camera turned toward a world point, as far as {@code limitDegrees} off its own axis: the
     * tracking view (ADR-0078 D2). The eye does not move. A point beyond the limit leaves the view at
     * the limit, turned toward it; a point behind the eye turns the view toward the nearer edge.
     *
     * @param targetX the point, metres east
     * @param targetY the point, metres up
     * @param targetZ the point, metres south
     * @param limitDegrees how far the mount turns, degrees
     * @return the tracked pose, or this pose when the point is at the eye
     */
    public ViewscreenPose aimedAt(double targetX, double targetY, double targetZ, double limitDegrees) {
        Vector3d axis = new Vector3d(forward.x(), forward.y(), forward.z()).normalize();
        Vector3d toTarget = new Vector3d(targetX - eye.x(), targetY - eye.y(), targetZ - eye.z());
        double distance = toTarget.length();
        if (!(distance > 1.0e-6) || !Double.isFinite(distance)) {
            return this;
        }
        toTarget.div(distance);
        double angle = Math.acos(Math.max(-1.0, Math.min(1.0, axis.dot(toTarget))));
        double limit = Math.toRadians(Math.max(0.0, limitDegrees));
        if (angle <= 1.0e-9) {
            return this;
        }
        Vector3d turnAxis = new Vector3d(axis).cross(toTarget);
        if (turnAxis.lengthSquared() < 1.0e-18) {
            // Dead astern: any turn is as good as another; turn about the picture's own up.
            turnAxis.set(up.x(), up.y(), up.z());
        }
        turnAxis.normalize();
        double turn = Math.min(angle, limit);
        Vector3d aimed = new Vector3d(axis).rotateAxis(turn, turnAxis.x, turnAxis.y, turnAxis.z).normalize();
        Vector3d newUp = new Vector3d(up.x(), up.y(), up.z()).rotateAxis(turn, turnAxis.x, turnAxis.y, turnAxis.z);
        newUp.sub(new Vector3d(aimed).mul(newUp.dot(aimed))).normalize();
        return new ViewscreenPose(eye, new WorldVector(aimed.x, aimed.y, aimed.z),
                new WorldVector(newUp.x, newUp.y, newUp.z));
    }

    /**
     * How far a world point lies off this camera's axis.
     *
     * @param worldX the point, metres east
     * @param worldY the point, metres up
     * @param worldZ the point, metres south
     * @return degrees from the optical axis, 0 to 180; zero for a point at the eye
     */
    public double offAxisDegrees(double worldX, double worldY, double worldZ) {
        Vector3d toTarget = new Vector3d(worldX - eye.x(), worldY - eye.y(), worldZ - eye.z());
        double distance = toTarget.length();
        if (!(distance > 1.0e-6)) {
            return 0.0;
        }
        double cosine = (toTarget.x * forward.x() + toTarget.y * forward.y() + toTarget.z * forward.z())
                / distance / forward.length();
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosine))));
    }

    /**
     * The conformal overlay's view of this image: the same eye, axes and field of view the exterior pass
     * projected the world with, over a viewport of the overlay's own size. Drawing the overlay through
     * this, into the image, is what keeps a reticle on the ship in the picture (ADR-0066 D3).
     *
     * @param verticalFovDegrees the field of view the image was rendered with, zoom included
     * @param width the overlay viewport's width, in the image's aspect
     * @param height the overlay viewport's height
     * @return the view, with no observer velocity yet
     */
    public ViewPose overlayView(double verticalFovDegrees, int width, int height) {
        return ViewPose.looking(eye.x(), eye.y(), eye.z(), forward.x(), forward.y(), forward.z(),
                up.x(), up.y(), up.z(), verticalFovDegrees, width, height);
    }

    private static Vector3d vector(ModelVector vector) {
        return new Vector3d(vector.x(), vector.y(), vector.z());
    }
}
