package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.hud.ViewProjection;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.BlockCell;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0066 D3: the viewscreen's reticle is drawn with exactly the projection the exterior pass drew the
 * world with, so it is on the ship in the picture — at every zoom, for every hull attitude.
 *
 * <p>The "world pass" pixel is computed the way {@link ViewscreenWorldRenderer} sets the pass up: the
 * camera's view rotation ({@link ViewscreenWorldCamera#viewRotation}) on the pose stack and a JOML
 * perspective with the zoomed field of view and the target's aspect. The "overlay" pixel is
 * {@link ViewProjection} through {@link ViewscreenPose#overlayView}, scaled from the overlay's logical
 * viewport to the image's pixels. They must agree to a fraction of a pixel.
 */
class ViewscreenOverlayProjectionTest {

    private static final int IMAGE_WIDTH = ViewscreenRenderTargets.TARGET_WIDTH;
    private static final int IMAGE_HEIGHT = ViewscreenRenderTargets.TARGET_HEIGHT;
    private static final int OVERLAY_WIDTH = ViewscreenTacticalOverlay.WIDTH;
    private static final int OVERLAY_HEIGHT = ViewscreenTacticalOverlay.HEIGHT;

    @Test
    @DisplayName("the overlay projects a believed position where the exterior pass draws it, at any zoom and attitude")
    void overlayMatchesTheWorldPass() {
        Matrix4d[] attitudes = {
            new Matrix4d().translation(100.0, 70.0, -40.0),
            new Matrix4d().translation(-30.0, 64.0, 12.0).rotateY(Math.PI / 2.0),
            new Matrix4d().translation(5.0, 80.0, 5.0).rotateY(Math.toRadians(37.0)).rotateZ(Math.toRadians(12.0)),
            new Matrix4d().translation(0.0, 90.0, 0.0).rotateX(Math.toRadians(-8.0)).rotateY(Math.toRadians(200.0)),
        };
        for (Matrix4d shipToWorld : attitudes) {
            ViewscreenPose pose =
                    ViewscreenPose.from(shipToWorld, new BlockCell(2, 3, -7), ViewscreenPanel.Facing.NORTH);
            for (int zoom = ViewZoom.minimum(); zoom <= ViewZoom.maximum(); zoom *= 2) {
                double fov = ViewZoom.fovDegrees(ViewscreenPose.VERTICAL_FOV_DEGREES, zoom);
                // Points the camera sees at this zoom: ahead, and off to the side and up a little.
                double reach = 300.0;
                double spread = 60.0 / zoom;
                double[][] offsets = {{0, 0}, {spread, 0}, {-spread, spread / 2}, {spread / 3, -spread}};
                for (double[] local : offsets) {
                    Vector3d world = ahead(pose, reach, local[0], local[1]);
                    double[] pass = worldPassPixel(pose, fov, world);
                    ViewPose view = pose.overlayView(fov, OVERLAY_WIDTH, OVERLAY_HEIGHT);
                    ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
                    assertTrue(ViewProjection.toView(view, world.x, world.y, world.z, point),
                            "on screen at zoom " + zoom);
                    double scale = IMAGE_WIDTH / (double) OVERLAY_WIDTH;
                    assertEquals(pass[0], point.screenX() * scale, 0.5, "x at zoom " + zoom);
                    assertEquals(pass[1], point.screenY() * scale, 0.5, "y at zoom " + zoom);
                }
            }
        }
    }

    @Test
    @DisplayName("ADR-0083: at every picture size and overlay layout, the overlay lands where the pass draws the world")
    void overlayMatchesTheWorldPassAtEveryImageSize() {
        Matrix4d shipToWorld = new Matrix4d().translation(5.0, 80.0, 5.0).rotateY(Math.toRadians(37.0))
                .rotateZ(Math.toRadians(12.0));
        ViewscreenPose pose = ViewscreenPose.from(shipToWorld, new BlockCell(2, 3, -7), ViewscreenPanel.Facing.NORTH);
        int checked = 0;
        for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
            int maxScale = layout.maxScaleWithin(ViewscreenImage.HARD_MAX_WIDTH, ViewscreenImage.HARD_MAX_HEIGHT);
            for (int scale = ViewscreenImage.MIN_SCALE; scale <= maxScale; scale++) {
                ViewscreenImage image = new ViewscreenImage(layout, scale);
                for (int zoom = ViewZoom.minimum(); zoom <= ViewZoom.maximum(); zoom *= 2) {
                    double fov = ViewZoom.fovDegrees(ViewscreenPose.VERTICAL_FOV_DEGREES, zoom);
                    double spread = 60.0 / zoom;
                    for (double[] local : new double[][] {{0, 0}, {spread, 0}, {-spread, spread / 2}}) {
                        Vector3d world = ahead(pose, 300.0, local[0], local[1]);
                        double[] pass = worldPassPixel(pose, fov, world, image.width(), image.height());
                        ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
                        assertTrue(ViewProjection.toView(pose.overlayView(fov, image.overlayWidth(),
                                image.overlayHeight()), world.x, world.y, world.z, point));
                        assertEquals(pass[0], point.screenX() * image.scale(), 0.5, image + " x");
                        assertEquals(pass[1], point.screenY() * image.scale(), 0.5, image + " y");
                        checked++;
                    }
                }
            }
        }
        int images = 0;
        for (ViewscreenImage.Layout layout : ViewscreenImage.Layout.values()) {
            images += layout.maxScaleWithin(ViewscreenImage.HARD_MAX_WIDTH, ViewscreenImage.HARD_MAX_HEIGHT)
                    - ViewscreenImage.MIN_SCALE + 1;
        }
        assertEquals(images * 4 * 3, checked, "every image, zoom and point");
        assertTrue(images >= 9, "images " + images);
    }

    @Test
    @DisplayName("zooming magnifies about the centre by exactly the zoom: a mark moves with the picture")
    void zoomMagnifiesAboutTheCentre() {
        ViewscreenPose pose = ViewscreenPose.from(new Matrix4d(), new BlockCell(0, 0, 0), ViewscreenPanel.Facing.SOUTH);
        Vector3d target = ahead(pose, 500.0, 12.0, -5.0);
        ViewProjection.ViewPoint base = new ViewProjection.ViewPoint();
        assertTrue(ViewProjection.toView(pose.overlayView(ViewscreenPose.VERTICAL_FOV_DEGREES, OVERLAY_WIDTH,
                OVERLAY_HEIGHT), target.x, target.y, target.z, base));
        for (int zoom : new int[] {2, 4, 8}) {
            ViewProjection.ViewPoint zoomed = new ViewProjection.ViewPoint();
            ViewProjection.toView(pose.overlayView(ViewZoom.fovDegrees(ViewscreenPose.VERTICAL_FOV_DEGREES, zoom),
                    OVERLAY_WIDTH, OVERLAY_HEIGHT), target.x, target.y, target.z, zoomed);
            assertEquals(OVERLAY_WIDTH / 2.0 + (base.screenX() - OVERLAY_WIDTH / 2.0) * zoom, zoomed.screenX(), 1e-6);
            assertEquals(OVERLAY_HEIGHT / 2.0 + (base.screenY() - OVERLAY_HEIGHT / 2.0) * zoom, zoomed.screenY(), 1e-6);
        }
    }

    @Test
    @DisplayName("a point fixed to the hull stays at one pixel as the hull turns; a world-fixed one sweeps across")
    void shipRotationMovesWorldFixedMarksOnly() {
        ViewPose[] views = new ViewPose[2];
        double[] angles = {0.0, Math.toRadians(10.0)};
        Vector3d worldFixed = null;
        double[] shipFixedX = new double[2];
        double[] worldFixedX = new double[2];
        for (int index = 0; index < 2; index++) {
            Matrix4d shipToWorld = new Matrix4d().translation(0.0, 64.0, 0.0).rotateY(angles[index]);
            ViewscreenPose pose =
                    ViewscreenPose.from(shipToWorld, new BlockCell(0, 0, -10), ViewscreenPanel.Facing.NORTH);
            views[index] = pose.overlayView(ViewscreenPose.VERTICAL_FOV_DEGREES, OVERLAY_WIDTH, OVERLAY_HEIGHT);
            Vector3d onHull = shipToWorld.transformPosition(new Vector3d(20.5, 3.5, -200.0));
            if (worldFixed == null) {
                worldFixed = new Vector3d(onHull);
            }
            ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
            ViewProjection.toView(views[index], onHull.x, onHull.y, onHull.z, point);
            shipFixedX[index] = point.screenX();
            ViewProjection.toView(views[index], worldFixed.x, worldFixed.y, worldFixed.z, point);
            worldFixedX[index] = point.screenX();
        }
        assertEquals(shipFixedX[0], shipFixedX[1], 1e-6, "a hull-fixed point does not move on its own camera");
        assertTrue(Math.abs(worldFixedX[1] - worldFixedX[0]) > 5.0, "a world-fixed point sweeps as the hull turns");
    }

    @Test
    @DisplayName("a contact behind the hull camera has no place on the picture and is pointed at from the edge")
    void behindTheCameraIsNotOnScreen() {
        ViewscreenPose pose = ViewscreenPose.from(new Matrix4d(), new BlockCell(0, 0, 0), ViewscreenPanel.Facing.NORTH);
        Vector3d behind = ahead(pose, -200.0, 0.0, 0.0);
        ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
        assertFalse(ViewProjection.toView(pose.overlayView(ViewscreenPose.VERTICAL_FOV_DEGREES, OVERLAY_WIDTH,
                OVERLAY_HEIGHT), behind.x, behind.y, behind.z, point));
        assertFalse(point.inFront());
        assertTrue(point.depth() < 0.0);
    }

    @Test
    @DisplayName("ADR-0078: all six hull views, the chase view and a tracked view project as the world pass draws")
    void everyViewerPoseMatchesTheWorldPass() {
        Matrix4d[] attitudes = {
            new Matrix4d().translation(40.0, 70.0, -40.0),
            new Matrix4d().translation(-30.0, 64.0, 12.0).rotateY(Math.toRadians(135.0)).rotateX(Math.toRadians(20.0)),
            new Matrix4d().translation(5.0, 80.0, 5.0).rotateZ(Math.toRadians(70.0)).rotateY(Math.toRadians(-30.0)),
        };
        dev.voidcraft.model.space.BlockRegion extent = dev.voidcraft.model.space.BlockRegion.between(
                new BlockCell(-12, 0, -16), new BlockCell(12, 8, 26));
        int checked = 0;
        for (Matrix4d shipToWorld : attitudes) {
            java.util.List<ViewscreenPose> poses = new java.util.ArrayList<>();
            for (dev.voidcraft.model.space.BlockFacing facing : dev.voidcraft.model.space.BlockFacing.values()) {
                poses.add(ViewscreenPose.from(shipToWorld, new BlockCell(1, 4, 20), facing));
            }
            poses.add(ViewscreenPose.chase(shipToWorld, extent));
            Vector3d contact = shipToWorld.transformPosition(new Vector3d(300.0, 40.0, 900.0));
            poses.add(ViewscreenPose.chaseToward(shipToWorld, extent, contact.x, contact.y, contact.z));
            ViewscreenPose bow = ViewscreenPose.from(shipToWorld, new BlockCell(0, 4, 26),
                    dev.voidcraft.model.space.BlockFacing.SOUTH);
            poses.add(bow.aimedAt(contact.x, contact.y, contact.z, ViewscreenPose.TRACK_GIMBAL_DEGREES));
            for (ViewscreenPose pose : poses) {
                assertEquals(0.0, pose.forward().x() * pose.up().x() + pose.forward().y() * pose.up().y()
                        + pose.forward().z() * pose.up().z(), 1e-9, "the axes are square");
                for (int zoom = ViewZoom.minimum(); zoom <= ViewZoom.maximum(); zoom *= 2) {
                    double fov = ViewZoom.fovDegrees(ViewscreenPose.VERTICAL_FOV_DEGREES, zoom);
                    double spread = 50.0 / zoom;
                    for (double[] local : new double[][] {{0, 0}, {spread, spread / 3}, {-spread / 2, -spread}}) {
                        Vector3d world = ahead(pose, 400.0, local[0], local[1]);
                        double[] pass = worldPassPixel(pose, fov, world);
                        ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
                        assertTrue(ViewProjection.toView(pose.overlayView(fov, OVERLAY_WIDTH, OVERLAY_HEIGHT),
                                world.x, world.y, world.z, point));
                        double scale = IMAGE_WIDTH / (double) OVERLAY_WIDTH;
                        assertEquals(pass[0], point.screenX() * scale, 0.5, pose + " x at zoom " + zoom);
                        assertEquals(pass[1], point.screenY() * scale, 0.5, pose + " y at zoom " + zoom);
                        checked++;
                    }
                }
            }
        }
        assertEquals(3 * 9 * 4 * 3, checked);
    }

    @Test
    @DisplayName("tracking centres a contact inside the gimbal and stops at the gimbal outside it")
    void trackingTurnsAsFarAsTheGimbal() {
        ViewscreenPose bow = ViewscreenPose.from(new Matrix4d(), new BlockCell(0, 0, 0),
                dev.voidcraft.model.space.BlockFacing.SOUTH);
        Vector3d inside = ahead(bow, 500.0, 200.0, 80.0);
        ViewscreenPose centred = bow.aimedAt(inside.x, inside.y, inside.z, ViewscreenPose.TRACK_GIMBAL_DEGREES);
        assertEquals(0.0, centred.offAxisDegrees(inside.x, inside.y, inside.z), 1e-6, "inside the gimbal: centred");
        Vector3d outside = ahead(bow, 100.0, 400.0, 0.0);
        double off = bow.offAxisDegrees(outside.x, outside.y, outside.z);
        assertTrue(off > ViewscreenPose.TRACK_GIMBAL_DEGREES, "the test's point is beyond the gimbal: " + off);
        ViewscreenPose held = bow.aimedAt(outside.x, outside.y, outside.z, ViewscreenPose.TRACK_GIMBAL_DEGREES);
        assertEquals(ViewscreenPose.TRACK_GIMBAL_DEGREES, bow.offAxisDegrees(
                bow.eye().x() + held.forward().x(), bow.eye().y() + held.forward().y(),
                bow.eye().z() + held.forward().z()), 1e-6, "turned exactly as far as the mount goes");
        assertEquals(off - ViewscreenPose.TRACK_GIMBAL_DEGREES, held.offAxisDegrees(outside.x, outside.y, outside.z),
                1e-6, "and toward the contact");
        assertEquals(bow.eye(), held.eye(), "tracking turns the view; the camera does not move");
    }

    @Test
    @DisplayName("the chase view keeps the whole ship in the picture and puts a tracked contact in its centre")
    void theChaseViewFramesTheShip() {
        dev.voidcraft.model.space.BlockRegion extent = dev.voidcraft.model.space.BlockRegion.between(
                new BlockCell(-12, 0, -16), new BlockCell(12, 8, 26));
        Matrix4d shipToWorld = new Matrix4d().translation(0.0, 70.0, 0.0).rotateY(Math.toRadians(63.0));
        ViewscreenPose chase = ViewscreenPose.chase(shipToWorld, extent);
        ViewPose view = chase.overlayView(ViewscreenPose.VERTICAL_FOV_DEGREES, OVERLAY_WIDTH, OVERLAY_HEIGHT);
        for (int corner = 0; corner < 8; corner++) {
            Vector3d local = new Vector3d((corner & 1) == 0 ? -12 : 13, (corner & 2) == 0 ? 0 : 9,
                    (corner & 4) == 0 ? -16 : 27);
            Vector3d world = shipToWorld.transformPosition(local);
            ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();
            assertTrue(ViewProjection.toView(view, world.x, world.y, world.z, point), "corner " + corner);
            assertTrue(point.screenX() >= 0 && point.screenX() <= OVERLAY_WIDTH
                    && point.screenY() >= 0 && point.screenY() <= OVERLAY_HEIGHT, "corner " + corner + " in frame");
        }
        Vector3d contact = shipToWorld.transformPosition(new Vector3d(-400.0, 90.0, -300.0));
        ViewscreenPose toward = ViewscreenPose.chaseToward(shipToWorld, extent, contact.x, contact.y, contact.z);
        assertEquals(0.0, toward.offAxisDegrees(contact.x, contact.y, contact.z), 1e-6, "the contact is centred");
    }

    /** A world point {@code forwardMetres} ahead of the camera, offset right and up in its own axes. */
    private static Vector3d ahead(ViewscreenPose pose, double forwardMetres, double rightMetres, double upMetres) {
        Vector3d forward = new Vector3d(pose.forward().x(), pose.forward().y(), pose.forward().z());
        Vector3d up = new Vector3d(pose.up().x(), pose.up().y(), pose.up().z());
        Vector3d right = new Vector3d(forward).cross(up);
        return new Vector3d(pose.eye().x(), pose.eye().y(), pose.eye().z())
                .add(new Vector3d(forward).mul(forwardMetres))
                .add(new Vector3d(right).mul(rightMetres))
                .add(new Vector3d(up).mul(upMetres));
    }

    /** Where the exterior pass draws a world point, in the image's pixels from its top-left. */
    private static double[] worldPassPixel(ViewscreenPose pose, double fovDegrees, Vector3d world) {
        return worldPassPixel(pose, fovDegrees, world, IMAGE_WIDTH, IMAGE_HEIGHT);
    }

    private static double[] worldPassPixel(ViewscreenPose pose, double fovDegrees, Vector3d world, int imageWidth,
            int imageHeight) {
        Vector3f forward =
                new Vector3f((float) pose.forward().x(), (float) pose.forward().y(), (float) pose.forward().z());
        Vector3f up = new Vector3f((float) pose.up().x(), (float) pose.up().y(), (float) pose.up().z());
        Quaternionf view = ViewscreenWorldCamera.viewRotation(
                ViewscreenWorldCamera.orientationFor(forward, up), new Quaternionf());
        Vector3f relative = new Vector3f(
                (float) (world.x - pose.eye().x()), (float) (world.y - pose.eye().y()),
                (float) (world.z - pose.eye().z()))
                .rotate(view);
        Matrix4f projection = new Matrix4f().setPerspective(
                (float) Math.toRadians(fovDegrees), imageWidth / (float) imageHeight, 0.05f, 1024.0f);
        Vector4f clip = new Vector4f(relative, 1.0f).mul(projection);
        double ndcX = clip.x / clip.w;
        double ndcY = clip.y / clip.w;
        return new double[] {(ndcX + 1.0) / 2.0 * imageWidth, (1.0 - ndcY) / 2.0 * imageHeight};
    }
}
