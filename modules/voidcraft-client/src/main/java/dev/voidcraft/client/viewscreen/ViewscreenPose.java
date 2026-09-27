package dev.voidcraft.client.viewscreen;

import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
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
 * @param eye world-space view origin, just outside the camera face
 * @param forward normalized world-space optical axis
 * @param up normalized world-space camera up axis
 */
public record ViewscreenPose(WorldPoint eye, WorldVector forward, WorldVector up) {

    private static final double FACE_OFFSET_METRES = 0.51;

    /**
     * The exterior camera's vertical field of view. The world pass is projected with it and the
     * viewscreen's tactical overlay is projected with it, so the two can never disagree about where
     * a believed position lies in the picture.
     */
    public static final double VERTICAL_FOV_DEGREES = 70.0;

    public ViewscreenPose {
        Objects.requireNonNull(eye, "eye");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
        if (forward.length() == 0.0 || up.length() == 0.0 || Math.abs(forward.dot(up)) > 1.0e-9) {
            throw new IllegalArgumentException("camera axes must be non-zero and perpendicular");
        }
    }

    /**
     * Converts a camera's ship-local cell and block-facing axis to a rendered world pose.
     *
     * @param renderShipToWorld frame-interpolated ship-local to world transform
     * @param cameraCell camera's ship-local placed-block cell
     * @param facing server-synchronized horizontal optical axis
     * @return world eye and forward axis for this frame
     */
    public static ViewscreenPose from(
            Matrix4dc renderShipToWorld, BlockCell cameraCell, ViewscreenPanel.Facing facing) {
        Objects.requireNonNull(renderShipToWorld, "renderShipToWorld");
        Objects.requireNonNull(cameraCell, "cameraCell");
        Objects.requireNonNull(facing, "facing");
        Vector3d localCentre = new Vector3d(
                cameraCell.x() + 0.5, cameraCell.y() + 0.5, cameraCell.z() + 0.5);
        Vector3d worldCentre = renderShipToWorld.transformPosition(localCentre);
        Vector3d worldForward = renderShipToWorld.transformDirection(localFacing(facing)).normalize();
        Vector3d worldUp = renderShipToWorld.transformDirection(new Vector3d(0.0, 1.0, 0.0));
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

    private static Vector3d localFacing(ViewscreenPanel.Facing facing) {
        return switch (facing) {
            case NORTH -> new Vector3d(0.0, 0.0, -1.0);
            case SOUTH -> new Vector3d(0.0, 0.0, 1.0);
            case EAST -> new Vector3d(1.0, 0.0, 0.0);
            case WEST -> new Vector3d(-1.0, 0.0, 0.0);
        };
    }
}
