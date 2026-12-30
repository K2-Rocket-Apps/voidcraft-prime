package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.viewscreen.ViewerControlPanel;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderTargets;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.vs.client.camera.VsChaseCameraCollision;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.helm.SeatExteriorCamera;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.tactical.holo.ExteriorViewRules;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Locale;
import java.util.Optional;
import java.util.function.IntUnaryOperator;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The View page's look outside (ADR-0135 Amendment 3, B6): the ship's own exterior cameras, when she has them, in
 * place of the operator's eyes on a bridge wall.
 *
 * <p>It obeys the main viewer's rules (ADR-0078). A view exists only while the ship's viewer, as this console's own
 * status words report it, has a working camera for it:
 *
 * <ul>
 *   <li><b>Chase.</b> Needs one working camera aboard, as the viewer's chase view does. It stands off the ship at the
 *       chase view's own distance. A drag swings it round her, all the way round and over her, looking at her
 *       middle. Designating a contact swings it to stand behind her on the line from that contact and look at the
 *       contact over her, which is the main viewer's TRACK (ADR-0078 D2), until the next drag.</li>
 *   <li><b>A hull camera.</b> One of the six sectors, only while that sector reports a live or degraded camera. It
 *       looks out from a camera block of the ship facing that way, and a drag turns it no further than the 45 degrees
 *       a hull camera turns off its axis ({@link ViewscreenPose#TRACK_GIMBAL_DEGREES}).</li>
 *   <li><b>Own eyes.</b> With no working camera, or where the picture cannot be taken, the page is what it was: the
 *       player's own view, and a drag turns their head.</li>
 * </ul>
 *
 * <p>The picture is this client's own local observer, the one the command seat's camera feed uses
 * ({@link ViewscreenRenderer#submitTacticalView}): it is rendered on this client from the world it already has loaded,
 * within the viewscreen pass's own budget (ADR-0083, ADR-0092), and it changes nothing aboard. The ship's main viewer,
 * what her screens show everyone, is untouched; that is the viewer console's to choose. Like the seat's feed, the
 * camera is refused when it would stand outside what this client has loaded or inside a block.
 */
final class HoloExteriorView {

    /** What the View page looks through. */
    enum Source {
        /** The chase camera, swung round the ship by hand. */
        CHASE(null),
        FWD(ViewerSector.FWD),
        AFT(ViewerSector.AFT),
        PORT(ViewerSector.PORT),
        STBD(ViewerSector.STBD),
        UP(ViewerSector.UP),
        DOWN(ViewerSector.DOWN),
        /** The operator's own eyes. */
        EYES(null);

        private final ViewerSector sector;

        Source(ViewerSector sector) {
            this.sector = sector;
        }

        String nameKey() {
            return "voidcraft.tactical.holo.view.source." + name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * What the page shows this frame.
     *
     * @param source what it looks through
     * @param picture the exterior picture, empty while it is the operator's own eyes or before the first is taken
     * @param pose where that picture was taken from, as a view to project marks through
     * @param eye that camera's place, to test what its line of sight is blocked by
     */
    record Shown(Source source, Optional<ViewscreenRenderTargets.Picture> picture, Optional<ViewPose> pose, Vec3 eye) {
    }

    private static Source wanted = Source.CHASE;
    /** The View page's frame asking for a picture, or null; read by the next world render. */
    private static volatile TacticalHoloFrame request;
    /** Whether the request is the Target page's track camera rather than the View page's chosen source. */
    private static volatile boolean trackRequest;
    private static long requestedShip, requestedContact;
    private static Source requestedSource;

    // The renderer can keep a picture across scheduler intervals. Never present that picture
    // as the first frame of a different source, ship or designated contact.
    private static void observer(TacticalHoloFrame frame, Source source, long contact) {
        long ship = frame.ship.orElseThrow();
        if (request == null || requestedShip != ship || requestedContact != contact || requestedSource != source) {
            ViewscreenRenderer.clearTacticalView();
            refused = false;
            requestedShip = ship;
            requestedContact = contact;
            requestedSource = source;
        }
        request = frame;
        requestedAtMs = Util.getMillis();
    }
    private static volatile long requestedAtMs;
    /** This frame's share of the glide for a hull camera, set by the page and spent in the world render. */
    private static volatile double pendingShare;
    /** Whether the last placing of the camera was refused (out of the loaded world, inside a block, no camera). */
    private static volatile boolean refused;
    /** What the last frame showed: the wanted source, or the operator's own eyes when it could not be taken. */
    private static Source showing = Source.EYES;
    /** The chase camera's swing round the ship from astern, and its climb, degrees. */
    private static double orbitYaw = 25.0;
    private static double orbitPitch = 18.0;
    private static double orbitRange = 1.0;
    /** A hull camera's turn off its axis, degrees. */
    private static double gimbalYaw;
    private static double gimbalPitch;
    /**
     * Whether the chase camera is following the designated contact: it swings to stand behind the ship on the line
     * from the contact and looks at the contact over her, as the main viewer's TRACK does (ADR-0078 D2). A new
     * designation starts it; a drag ends it, and the camera is the operator's until the next designation.
     */
    private static boolean tracking = true;
    private static long tracked = Long.MIN_VALUE;
    /** How far the chase camera has turned from looking at the ship to looking at the contact, 0 to 1. */
    private static double aim;
    private static long easedAtMs;
    /**
     * Until when the view glides onto the designated contact, as the mock does: for 1.6 s after a new designation or
     * after the page opens, the view turns toward it with {@code 1 - exp(-3.2 dt)} a frame; a drag ends it.
     */
    private static long followUntilMs;
    private static long followToken = Long.MIN_VALUE;
    private static long followEasedAtMs;
    private static long followFrameMs = Long.MIN_VALUE;
    private static double followFrameShare;
    static final long FOLLOW_MS = 1_600;

    private HoloExteriorView() {
    }

    /**
     * @param status the ship's viewer as this console reports it
     * @param source a source
     * @return whether the viewer's rules allow it now
     */
    static boolean allowed(Optional<ViewerStatus> status, Source source) {
        return source == Source.EYES || ExteriorViewRules.allowed(status, ViewscreenRenderer.supported(),
                source.sector);
    }

    /** The forward hull camera carries a clean picture. Off a viewer the operator still has their eyes. */
    static void requestBridge(IntUnaryOperator words) {
        leave();
        gimbalYaw = gimbalPitch = pendingShare = 0;
        wanted = allowed(ViewerControlPanel.statusOf(words), Source.FWD) ? Source.FWD : Source.EYES;
        startFollow();
    }

    /** Steps to the next source the viewer's rules allow, ending on the operator's own eyes and round again. */
    static void next(IntUnaryOperator words) {
        Optional<ViewerStatus> status = ViewerControlPanel.statusOf(words);
        Source[] all = Source.values();
        for (int step = 1; step <= all.length; step++) {
            Source candidate = all[(wanted.ordinal() + step) % all.length];
            if (allowed(status, candidate)) {
                wanted = candidate;
                gimbalYaw = 0.0;
                gimbalPitch = 0.0;
                pendingShare = 0.0;
                refused = false;
                return;
            }
        }
    }

    /** @return the source asked for; what shows may be the operator's own eyes when it cannot be taken */
    static Source wanted() {
        return wanted;
    }

    /** @return whether the camera asked for is allowed but could not be placed: out of range, or in a block */
    static boolean blocked() {
        return refused && wanted != Source.EYES;
    }

    /** @return what the last frame showed */
    static Source showing() {
        return showing;
    }

    /** Another ship: the chase camera's swing, the gimbal, the follow and the choice of camera start afresh. */
    static void reset() {
        leave();
        wanted = Source.CHASE;
        orbitYaw = 25.0;
        orbitPitch = 18.0;
        orbitRange = 1.0;
        gimbalYaw = 0.0;
        gimbalPitch = 0.0;
        tracking = true;
        tracked = Long.MIN_VALUE;
        aim = 0.0;
        followUntilMs = 0L;
        followToken = Long.MIN_VALUE;
        pendingShare = 0.0;
    }

    /** @return whether the last placing of a camera, the View's or the track camera's, was refused */
    static boolean refusedNow() {
        return refused;
    }

    /** The page is closed or left: the local observer is given back. */
    static void leave() {
        showing = Source.EYES;
        request = null;
        refused = false;
        ViewscreenRenderer.clearTacticalView();
    }

    /**
     * A drag on the view.
     *
     * @param showing what the view shows now
     * @param dx how far across, real pixels
     * @param dy how far down
     * @return whether an exterior camera took it; false leaves it to the player's own head
     */
    static boolean drag(Source showing, double dx, double dy) {
        stopFollow();
        if (showing == Source.EYES) {
            return false;
        }
        if (showing == Source.CHASE) {
            tracking = false;
            orbitYaw = (orbitYaw - dx * 0.25) % 360.0;
            orbitPitch = Math.max(-70.0, Math.min(85.0, orbitPitch + dy * 0.2));
        } else {
            // A hull camera turns no further than its gimbal allows, whichever way.
            double[] held = ExteriorViewRules.clampGimbal(gimbalYaw + dx * 0.12, gimbalPitch + dy * 0.12,
                    ViewscreenPose.TRACK_GIMBAL_DEGREES);
            gimbalYaw = held[0];
            gimbalPitch = held[1];
        }
        return true;
    }

    /** The wheel moves the chase camera in and out, between the hull filling the picture and twice as far. */
    static void scroll(double delta) {
        // Wheel up pulls the camera back from her, wheel down brings it in (the owner's direction, 2026-11-21).
        orbitRange = Math.max(0.6, Math.min(2.5, orbitRange * (delta > 0 ? 1.14 : 0.88)));
    }

    /** The view glides onto the designated contact for the next 1.6 s. */
    static void startFollow() {
        followUntilMs = Util.getMillis() + FOLLOW_MS;
    }

    /** The operator took the view: it stops gliding. */
    static void stopFollow() {
        followUntilMs = 0L;
    }

    /** @return whether the view is gliding onto the designated contact now */
    static boolean following() {
        return Util.getMillis() < followUntilMs;
    }

    /**
     * Notes the designation each frame: a new one starts the glide.
     *
     * @return this frame's share of the remaining turn, {@code 1 - exp(-3.2 dt)}, or zero when not gliding
     */
    static double followShare(TacticalHoloFrame f) {
        long token = f.designatedToken();
        if (token != followToken) {
            followToken = token;
            if (f.designated != null) {
                startFollow();
            }
        }
        if (f.nowMs == followFrameMs) {
            // Asked twice in one frame (a camera wanted, then refused): the same share, not a second, empty one.
            return followFrameShare;
        }
        long now = Util.getMillis();
        double seconds = Math.max(0.0, Math.min(0.1, (now - followEasedAtMs) / 1000.0));
        followEasedAtMs = now;
        followFrameMs = f.nowMs;
        followFrameShare = !following() || f.designated == null || !f.designated.positioned() ? 0.0
                : f.config.motionReduced() ? 1.0 : 1.0 - Math.exp(-seconds * 3.2);
        return followFrameShare;
    }

    /**
     * The operator's own eyes glide onto the designated contact while following: the player's own head, turned
     * on this client as a mouse turns it, toward where the seat believes the contact is.
     */
    static void followWithEyes(Minecraft minecraft, TacticalHoloFrame f, double share) {
        if (share <= 0.0 || minecraft.player == null || f.designated == null) {
            return;
        }
        // In the camera's own frame, and through Entity.turn as a mouse turns the head: a crew member held by her
        // artificial gravity looks in her frame (CrewGravityClient), and turn is the one way in that it honours.
        Optional<ViewPose> view = CameraViewPose.of(minecraft, 2, 2);
        if (view.isEmpty()) {
            return;
        }
        ViewPose pose = view.get();
        double dx = f.designated.positionX() - pose.eyeX();
        double dy = f.designated.positionY() - pose.eyeY();
        double dz = f.designated.positionZ() - pose.eyeZ();
        double ahead = dx * pose.forwardX() + dy * pose.forwardY() + dz * pose.forwardZ();
        double right = dx * pose.rightX() + dy * pose.rightY() + dz * pose.rightZ();
        double up = dx * pose.upX() + dy * pose.upY() + dz * pose.upZ();
        if (Math.abs(ahead) + Math.abs(right) + Math.abs(up) < 1.0e-6) {
            return;
        }
        double yawError = Math.toDegrees(Math.atan2(right, ahead));
        double pitchError = -Math.toDegrees(Math.atan2(up, Math.hypot(right, ahead)));
        // Entity.turn moves the head 0.15 degrees a unit: a positive x turns right, a positive y looks down.
        minecraft.player.turn(yawError * share / 0.15, pitchError * share / 0.15);
    }

    /** @return whether the chase camera is following the designated contact */
    static boolean tracking() {
        return tracking && showing == Source.CHASE;
    }

    /** @return how far a hull camera is turned off its axis, degrees */
    static double offAxis() {
        return Math.hypot(gimbalYaw, gimbalPitch);
    }

    /**
     * Asks for this frame's picture and answers with what the page shows: the picture last taken and where from, so
     * the marks are projected through the same camera the pixels came through.
     *
     * @param minecraft the client
     * @param f the frame
     * @param words the console's status words
     * @return what shows
     */
    static Shown prepare(Minecraft minecraft, TacticalHoloFrame f, IntUnaryOperator words) {
        Shown shown = take(minecraft, f, words);
        showing = shown.picture().isPresent() ? shown.source() : Source.EYES;
        return shown;
    }

    private static Shown take(Minecraft minecraft, TacticalHoloFrame f, IntUnaryOperator words) {
        Shown eyes = new Shown(Source.EYES, Optional.empty(), Optional.empty(), Vec3.ZERO);
        Optional<ViewerStatus> status = ViewerControlPanel.statusOf(words);
        if (minecraft.level == null || minecraft.player == null || f.ship.isEmpty() || wanted == Source.EYES
                || !allowed(status, wanted)) {
            request = null;
            ViewscreenRenderer.clearTacticalView();
            return eyes;
        }
        // The camera itself is placed inside the next world render (submit), where the viewscreen pass collects
        // its requests: a request made here, after this frame's pass has run, would always be a frame too late.
        pendingShare = Math.min(1.0, pendingShare + followShare(f));
        trackRequest = false;
        observer(f, wanted, 0);
        if (refused) {
            return eyes;
        }
        Optional<ViewscreenRenderTargets.Picture> picture = ViewscreenRenderer.tacticalPicture();
        Optional<ViewscreenPose> taken = ViewscreenRenderer.tacticalPose();
        if (picture.isEmpty() || taken.isEmpty()) {
            return new Shown(wanted, Optional.empty(), Optional.empty(), Vec3.ZERO);
        }
        ViewscreenPose from = taken.get();
        int[] box = pictureBox(f);
        ViewPose view = ViewPose.looking(from.eye().x(), from.eye().y(), from.eye().z(), from.forward().x(),
                from.forward().y(), from.forward().z(), from.up().x(), from.up().y(), from.up().z(),
                ViewscreenPose.VERTICAL_FOV_DEGREES, box[2], box[3]);
        return new Shown(wanted, picture, Optional.of(view), new Vec3(from.eye().x(), from.eye().y(), from.eye().z()));
    }

    /**
     * The Target page's track camera: the chase camera turned to the designated contact, which is the main viewer's
     * TRACK (ADR-0078 D2), under the same rule as the chase view: it exists only while one of her exterior cameras
     * works. Local, like the View page's, and it changes nothing aboard.
     *
     * @param box where the picture goes, in the console's units, for the marks' projection
     * @return what shows; the source is EYES when there is no picture to draw
     */
    static Shown prepareTrack(Minecraft minecraft, TacticalHoloFrame f, IntUnaryOperator words, HoloLayout.Box box) {
        Shown none = new Shown(Source.EYES, Optional.empty(), Optional.empty(), Vec3.ZERO);
        Optional<ViewerStatus> status = ViewerControlPanel.statusOf(words);
        if (minecraft.level == null || f.ship.isEmpty() || f.designated == null || !f.designated.positioned()
                || !allowed(status, Source.CHASE)) {
            if (trackRequest) {
                request = null;
                refused = false;
                ViewscreenRenderer.clearTacticalView();
            }
            return none;
        }
        trackRequest = true;
        observer(f, Source.CHASE, f.designated.token().value());
        if (refused) {
            return none;
        }
        Optional<ViewscreenRenderTargets.Picture> picture = ViewscreenRenderer.tacticalPicture();
        Optional<ViewscreenPose> taken = ViewscreenRenderer.tacticalPose();
        if (picture.isEmpty() || taken.isEmpty()) {
            return new Shown(Source.CHASE, Optional.empty(), Optional.empty(), Vec3.ZERO);
        }
        ViewscreenPose from = taken.get();
        ViewPose view = ViewPose.looking(from.eye().x(), from.eye().y(), from.eye().z(), from.forward().x(),
                from.forward().y(), from.forward().z(), from.up().x(), from.up().y(), from.up().z(),
                ViewscreenPose.VERTICAL_FOV_DEGREES, Math.max(1, box.w()), Math.max(1, box.h()));
        return new Shown(Source.CHASE, picture, Optional.of(view),
                new Vec3(from.eye().x(), from.eye().y(), from.eye().z()));
    }

    /**
     * Projects a world point through a view.
     *
     * @param out the point in the view's pixels, {@code x, y}
     * @return whether it is in front of the camera
     */
    static boolean project(ViewPose view, double x, double y, double z, double[] out) {
        return ExteriorViewRules.project(view, x, y, z, out);
    }

    /** Places the camera inside the world render, where the viewscreen pass takes its requests (ADR-0083). */
    static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> submit(Minecraft.getInstance()));
    }

    private static void submit(Minecraft minecraft) {
        TacticalHoloFrame f = request;
        if (f == null || RenderPass.secondary()) {
            return;
        }
        if (!(minecraft.screen instanceof TacticalHoloScreen) || Util.getMillis() - requestedAtMs > 500L) {
            // The page was left without saying so (a crash of the screen, a dimension change): give the slot back.
            request = null;
            ViewscreenRenderer.clearTacticalView();
            return;
        }
        ClientLevel level = minecraft.level;
        if (level == null || minecraft.player == null || f.ship.isEmpty()) {
            return;
        }
        long ship = f.ship.get();
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, ship);
        Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
        Optional<ViewscreenPose> pose;
        if (transform.isEmpty() || extent.isEmpty()) {
            pose = Optional.empty();
        } else if (trackRequest) {
            pose = f.designated == null || !f.designated.positioned() ? Optional.empty()
                    : Optional.of(TacticalHoloScreen.quietTable(minecraft.screen)
                            ? sightline(f, transform.get(), extent.get())
                            : ViewscreenPose.chaseToward(transform.get(), extent.get(),
                                    f.designated.positionX(), f.designated.positionY(), f.designated.positionZ()));
        } else {
            pose = wanted == Source.CHASE ? Optional.of(orbit(f, transform.get(), extent.get()))
                    : hullCamera(f, transform.get(), wanted.sector);
        }
        if (pose.isEmpty()) {
            refuse();
            return;
        }
        WorldPoint at = pose.get().eye();
        Vec3 eye = new Vec3(at.x(), at.y(), at.z());
        // The seat feed's own bounds: inside what this client has loaded, and, for a camera that stands off her, not
        // inside a block. A hull camera looks out from its own block's face, as the main viewer's does, so it is not
        // tested for clearance: its eye is flush with her plating by design.
        double limit = minecraft.options.getEffectiveRenderDistance() * 16.0 * 0.75;
        boolean standsOff = trackRequest || wanted == Source.CHASE;
        double clear = standsOff ? VsChaseCameraCollision.clearFraction(level, eye, eye, 0.2) : 1.0;
        if (eye.distanceToSqr(minecraft.player.position()) > limit * limit || !Double.isFinite(clear)
                || clear != 1.0) {
            refuse();
            return;
        }
        refused = false;
        // As sharp as the glass it fills: the whole window for the View page, about half of it for the TRACK CAM.
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        boolean inset = trackRequest && TacticalHoloScreen.page() != dev.voidcraft.client.tactical.holo.HoloPage.VIEW;
        ViewscreenRenderer.submitTacticalView(pose.get(), inset ? guiWidth / 2 : guiWidth,
                inset ? guiHeight / 2 : guiHeight);
    }

    /** Look across our own chase orbit from above and abeam, clearing our bow in the optical feed.
     * The range, loaded-chunk and collision checks in submit apply to this eye too. */
    private static ViewscreenPose sightline(TacticalHoloFrame f, Matrix4dc transform, BlockRegion extent) {
        var target = f.designated;
        Vector3d centre = transform.transformPosition(new Vector3d(
                (extent.min().x() + extent.max().x() + 1) * .5,
                (extent.min().y() + extent.max().y() + 1) * .5,
                (extent.min().z() + extent.max().z() + 1) * .5));
        Vector3d to = new Vector3d(target.positionX(), target.positionY(), target.positionZ()).sub(centre);
        Vector3d up = transform.transformDirection(new Vector3d(0, 1, 0)).normalize();
        Vector3d side = new Vector3d(up).cross(to);
        if (to.lengthSquared() < 1 || side.lengthSquared() < 1.0e-9) {
            return ViewscreenPose.chaseToward(transform, extent,
                    target.positionX(), target.positionY(), target.positionZ());
        }
        double size = Math.max(extent.max().x() - extent.min().x() + 1,
                Math.max(extent.max().y() - extent.min().y() + 1, extent.max().z() - extent.min().z() + 1));
        double radius = size * .9 + 4;
        // Orbit on the firing ship's existing camera sphere, inside the usual collision checks.
        // The ordinary chase zoom permits up to 2.5 times the default stand-off. Leave room
        // for the distance from the seat to our centre. submit still checks the actual eye.
        Minecraft client = Minecraft.getInstance();
        var player = client.player.position();
        double room = client.options.getEffectiveRenderDistance() * 12.0
                - centre.distance(player.x, player.y, player.z) - 1;
        double limit = Math.max(radius, Math.min(radius * 2.5, room));
        Vector3d offset = TacticalLens.offset(to, up, radius, limit, f.lensYaw, f.lensPitch);
        Vector3d eye = new Vector3d(centre).add(offset);
        Vector3d forward = to.sub(offset);
        if (forward.lengthSquared() < 1 || new Vector3d(up).cross(forward).lengthSquared() < 1.0e-9) {
            return ViewscreenPose.chaseToward(transform, extent,
                    target.positionX(), target.positionY(), target.positionZ());
        }
        forward.normalize();
        up.sub(new Vector3d(forward).mul(up.dot(forward))).normalize();
        return new ViewscreenPose(new WorldPoint(eye.x, eye.y, eye.z),
                new WorldVector(forward.x, forward.y, forward.z), new WorldVector(up.x, up.y, up.z));
    }

    private static void refuse() {
        refused = true;
        ViewscreenRenderer.clearTacticalView();
    }

    /**
     * @return where the exterior picture is drawn, {@code {x, y, width, height}} in the console's units: the smallest
     *     16:9 box that covers the window, centred on it, so the picture fills the glass at any window shape
     */
    static int[] pictureBox(TacticalHoloFrame f) {
        int width = f.layout.width();
        int height = (int) Math.ceil(width * 9 / 16.0);
        if (height < f.layout.height()) {
            height = f.layout.height();
            width = (int) Math.ceil(height * 16 / 9.0);
        }
        return new int[] {(f.layout.width() - width) / 2, (f.layout.height() - height) / 2, width, height};
    }

    /**
     * The chase camera: where the operator has swung it, looking at her middle, or, while it follows the designated
     * contact, behind her on the line from the contact and looking at it over her. Either way at the chase view's own
     * stand-off, and the contact's place is the believed one the seat was told, nothing more.
     */
    private static ViewscreenPose orbit(TacticalHoloFrame f, Matrix4dc shipToWorld, BlockRegion extent) {
        double centreX = (extent.min().x() + extent.max().x() + 1) / 2.0;
        double centreY = (extent.min().y() + extent.max().y() + 1) / 2.0;
        double centreZ = (extent.min().z() + extent.max().z() + 1) / 2.0;
        double size = Math.max(extent.max().x() - extent.min().x() + 1,
                Math.max(extent.max().y() - extent.min().y() + 1, extent.max().z() - extent.min().z() + 1));
        Vector3d centre = shipToWorld.transformPosition(new Vector3d(centreX, centreY, centreZ));
        long now = Util.getMillis();
        double seconds = Math.max(0.0, Math.min(0.1, (now - easedAtMs) / 1000.0));
        easedAtMs = now;
        double share = f.config.motionReduced() ? 1.0 : 1.0 - Math.exp(-seconds * 3.5);
        long token = f.designatedToken();
        if (token != tracked) {
            tracked = token;
            tracking = true;
        }
        Vector3d toTarget = null;
        if (tracking && f.designated != null && f.designated.positioned()) {
            toTarget = new Vector3d(f.designated.positionX() - centre.x, f.designated.positionY() - centre.y,
                    f.designated.positionZ() - centre.z);
            if (toTarget.lengthSquared() < 1.0) {
                toTarget = null;
            }
        }
        if (toTarget != null) {
            // In her own frame: the camera goes to the far side of her from the contact, and a little above.
            Vector3d local = new Matrix4d(shipToWorld).invert().transformDirection(new Vector3d(toTarget))
                    .normalize().negate();
            double goalYaw = Math.toDegrees(Math.atan2(local.x, -local.z));
            double goalPitch = Math.max(-70.0, Math.min(85.0,
                    Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, local.y)))) + 16.0));
            orbitYaw += ((goalYaw - orbitYaw + 540.0) % 360.0 - 180.0) * share;
            orbitPitch += (goalPitch - orbitPitch) * share;
            aim += (1.0 - aim) * share;
        } else {
            aim += (0.0 - aim) * share;
        }
        double range = (0.9 * size + 4.0) * orbitRange;
        double yaw = Math.toRadians(orbitYaw);
        double pitch = Math.toRadians(orbitPitch);
        // At no swing it stands astern (-Z), as the chase view does.
        Vector3d offset = new Vector3d(Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch),
                -Math.cos(yaw) * Math.cos(pitch)).mul(range);
        Vector3d eye = shipToWorld.transformPosition(new Vector3d(centreX, centreY, centreZ).add(offset));
        Vector3d forward = new Vector3d(centre).sub(eye).normalize();
        if (toTarget != null && aim > 0.0) {
            Vector3d atTarget = new Vector3d(centre).add(toTarget).sub(eye).normalize();
            forward.lerp(atTarget, aim).normalize();
        }
        Vector3d up = shipToWorld.transformDirection(new Vector3d(0.0, 1.0, 0.0));
        up.sub(new Vector3d(forward).mul(up.dot(forward)));
        if (up.lengthSquared() < 1.0e-9) {
            up = shipToWorld.transformDirection(new Vector3d(0.0, 0.0, 1.0));
            up.sub(new Vector3d(forward).mul(up.dot(forward)));
        }
        up.normalize();
        return new ViewscreenPose(new WorldPoint(eye.x, eye.y, eye.z),
                new WorldVector(forward.x, forward.y, forward.z), new WorldVector(up.x, up.y, up.z));
    }

    /** Turns a hull camera's gimbal toward the designated contact, by a share, no further than the gimbal allows. */
    private static void aimGimbal(ViewscreenPose straight, TacticalHoloFrame f, double share) {
        if (share <= 0.0 || f.designated == null || !f.designated.positioned()) {
            return;
        }
        double[] goal = ExteriorViewRules.aim(
                new double[] {straight.forward().x(), straight.forward().y(), straight.forward().z()},
                new double[] {straight.up().x(), straight.up().y(), straight.up().z()},
                new double[] {straight.eye().x(), straight.eye().y(), straight.eye().z()},
                new double[] {f.designated.positionX(), f.designated.positionY(), f.designated.positionZ()},
                ViewscreenPose.TRACK_GIMBAL_DEGREES);
        double goalYaw = goal[0];
        double goalPitch = goal[1];
        gimbalYaw += (goalYaw - gimbalYaw) * share;
        gimbalPitch += (goalPitch - gimbalPitch) * share;
    }

    /** A camera block of the ship's own that looks into the sector, turned as the operator has turned it. */
    private static Optional<ViewscreenPose> hullCamera(TacticalHoloFrame f, Matrix4dc shipToWorld,
            ViewerSector sector) {
        if (f.own.isEmpty()) {
            return Optional.empty();
        }
        for (OwnShipHull.Camera camera : f.own.get().cameras()) {
            BlockFacing facing = camera.facing();
            // The sector a camera serves is the one the viewer itself files it under.
            if (ViewerSector.of(facing) == sector) {
                ViewscreenPose straight = ViewscreenPose.from(shipToWorld, camera.cell(), facing);
                aimGimbal(straight, f, pendingShare);
                pendingShare = 0.0;
                return Optional.of(SeatExteriorCamera.look(straight, gimbalYaw, gimbalPitch));
            }
        }
        return Optional.empty();
    }
}
