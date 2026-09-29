package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.client.viewscreen.ViewscreenPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.ResourceLocation;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Client-local coordinator for the bounded viewscreen target pool.
 *
 * <p>All inputs originate either in server-synchronized block-entity fields or the already
 * client-visible level. In particular, this owns no networking and it cannot cause a chunk,
 * entity, or ship to be loaded merely because somebody placed a panel.
 *
 * <p>ADR-0078: a screen shows its ship's one viewer selection. A sector view is taken from the
 * synchronized camera cell and facing; the chase view from the ship's render transform and block
 * extent; and a tracking view turns toward the designated contact's believed position in the ship's own
 * bridge tactical picture — the same position the overlay brackets — and never toward anything else.
 */
public final class ViewscreenRenderer {

    private static final ViewscreenRenderTargets TARGETS = new ViewscreenRenderTargets();
    private static Level observedLevel;
    /** The last picture decoded for tracking, so a frame decodes a picture once, not once per tile. */
    private static ScienceProjection decodedPicture;
    private static OverlayContacts decodedContacts = OverlayContacts.EMPTY;
    private static final double[] TARGET = new double[3];

    private ViewscreenRenderer() {
    }

    /** Registers the frame boundaries for the shared render-target pool. */
    public static void registerAll() {
        WorldRenderEvents.START.register(ViewscreenRenderer::beginFrame);
        // In a phase after every default END listener: the nested pass re-prepares Fabric's shared
        // world-render context for the hull camera, so anything reading it after this listener would
        // read the hull camera's. Running last leaves nobody after it (ADR-0065 D5).
        WorldRenderEvents.END.addPhaseOrdering(Event.DEFAULT_PHASE, AFTER_EVERYTHING);
        WorldRenderEvents.END.register(AFTER_EVERYTHING, context -> {
            if (!ViewscreenWorldRenderer.isSecondaryPass()) {
                TARGETS.finishFrame(context.tickDelta());
            }
        });
    }

    private static final ResourceLocation AFTER_EVERYTHING = new ResourceLocation("voidcraft", "viewscreen_pass");

    /**
     * The magnification a view's image is rendered at.
     *
     * @param viewKey the view
     * @param shipZoom the ship's viewer zoom
     * @return the zoom
     */
    public static int zoomFor(long viewKey, int shipZoom) {
        return TARGETS.zoomFor(viewKey, shipZoom);
    }

    /**
     * Zooms one view's image while its full-screen view is open; zero hands every view back to its
     * ship's zoom.
     *
     * @param viewKey the view
     * @param magnification the zoom
     */
    public static void zoom(long viewKey, int magnification) {
        TARGETS.zoom(viewKey, magnification);
    }

    /** @return the field of view a view's current image was rendered with */
    public static OptionalDouble fovForView(long viewKey) {
        return TARGETS.fovForView(viewKey);
    }

    /** @return whether exterior images can be rendered under the current graphics setting */
    public static boolean supported() {
        return ViewscreenWorldRenderer.supported();
    }

    /**
     * Offers a visible tile to the current frame's bounded scheduler.
     *
     * @param screen server-synchronized screen tile being drawn by the block-entity renderer
     * @return a validated, currently eligible panel lease, or empty when no render request is valid
     */
    static Optional<SubmittedPanel> submit(ViewscreenBlockEntity screen) {
        if (ViewscreenWorldRenderer.isSecondaryPass()
                || ViewscreenPresentation.useStaticTreatment(screen.signal(), AccessibilityHolder.get())) {
            return Optional.empty();
        }
        Level level = screen.getLevel();
        ViewerView view = screen.view();
        Optional<BlockCell> cameraCell = screen.cameraCell();
        if (level == null || (view != ViewerView.CHASE && cameraCell.isEmpty())) {
            return Optional.empty();
        }
        long viewKey = screen.viewKey();
        BlockPos position = screen.getBlockPos();
        Direction screenFacing = screen.getBlockState().getValue(
                dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock.FACING);
        Optional<ViewscreenPanelFinder.PanelTile> panel = ViewscreenPanelFinder.find(
                level, position, viewKey, screenFacing);
        if (panel.isEmpty()) {
            return Optional.empty();
        }
        Optional<Long> shipId = VsClientShipTransforms.shipOwningPlacedBlock(level, position);
        if (shipId.isEmpty()) {
            return Optional.empty();
        }
        Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(level, shipId.get());
        if (shipToWorld.isEmpty()) {
            return Optional.empty();
        }
        Vector3d screenWorld = screenCentre(shipToWorld.get(), position);
        double distance = distanceToScreen(screenWorld);
        boolean visible = facesPlayer(shipToWorld.get(), screenFacing, screenWorld);
        if (!visible || distance > dev.voidcraft.client.viewscreen.ViewscreenRenderPlan.MAX_DISTANCE_METRES) {
            return Optional.empty();
        }
        Optional<Framed> framed = pose(level, shipId.get(), shipToWorld.get(), view, cameraCell, screen);
        if (framed.isEmpty()) {
            return Optional.empty();
        }
        long panelId = panelId(shipId.get(), viewKey, panel.orElseThrow().panel());
        TARGETS.submit(panelId, viewKey, shipId.get(), distance, screen.signal(), framed.get().pose(),
                screen.zoom(), view, framed.get().track());
        return panel.map(tile -> new SubmittedPanel(panelId, tile));
    }

    /**
     * Where a view's picture is taken from this frame, and what tracking is doing: the camera's pose for a
     * sector, the chase pose for the chase view, turned toward the designated contact while tracking.
     */
    private static Optional<Framed> pose(Level level, long shipId, Matrix4dc shipToWorld, ViewerView view,
            Optional<BlockCell> cameraCell, ViewscreenBlockEntity screen) {
        boolean target = screen.track() && designated(shipId);
        if (view == ViewerView.CHASE) {
            Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, shipId);
            if (extent.isEmpty()) {
                return Optional.empty();
            }
            if (!screen.track()) {
                return Optional.of(new Framed(ViewscreenPose.chase(shipToWorld, extent.get()), ViewerHeader.Track.OFF));
            }
            if (!target) {
                return Optional.of(new Framed(ViewscreenPose.chase(shipToWorld, extent.get()),
                        ViewerHeader.Track.NO_TARGET));
            }
            return Optional.of(new Framed(ViewscreenPose.chaseToward(shipToWorld, extent.get(), TARGET[0], TARGET[1],
                    TARGET[2]), ViewerHeader.Track.CENTRED));
        }
        ViewscreenPose camera = ViewscreenPose.from(shipToWorld, cameraCell.orElseThrow(), screen.cameraFacing());
        if (!screen.track()) {
            return Optional.of(new Framed(camera, ViewerHeader.Track.OFF));
        }
        if (!target) {
            return Optional.of(new Framed(camera, ViewerHeader.Track.NO_TARGET));
        }
        ViewerHeader.Track track = camera.offAxisDegrees(TARGET[0], TARGET[1], TARGET[2])
                <= ViewscreenPose.TRACK_GIMBAL_DEGREES + 1.0e-6
                ? ViewerHeader.Track.CENTRED
                : ViewerHeader.Track.OUT_OF_ARC;
        return Optional.of(new Framed(camera.aimedAt(TARGET[0], TARGET[1], TARGET[2],
                ViewscreenPose.TRACK_GIMBAL_DEGREES), track));
    }

    /** Whether the ship's bridge picture has a designated contact with a believed position; into {@link #TARGET}. */
    private static boolean designated(long shipId) {
        Optional<TacticalPictureProjection> picture = TacticalPictureClientState.pictureFor(shipId);
        if (picture.isEmpty() || !picture.get().manned()) {
            return false;
        }
        ScienceProjection report = picture.get().picture();
        if (report != decodedPicture) {
            decodedPicture = report;
            decodedContacts = OverlayContacts.of(report);
        }
        return ViewerHeader.designatedPosition(decodedContacts, TacticalPictureClientState.ticksSincePicture(), TARGET);
    }

    /** A pose and what tracking did to it. */
    private record Framed(ViewscreenPose pose, ViewerHeader.Track track) {
    }

    /**
     * @param panelId client-local identity of the eligible physical panel
     * @return last completed target texture for that exact eligible panel
     */
    public static OptionalInt textureFor(long panelId) {
        return TARGETS.textureFor(panelId);
    }

    /** @return an active exterior target for a full-screen view's view */
    public static OptionalInt textureForView(long viewKey) {
        return TARGETS.textureForView(viewKey);
    }

    /** @return an active exterior target of one ship's main viewer, for a console preview */
    public static OptionalInt textureForShip(long shipId) {
        return TARGETS.textureForShip(shipId);
    }

    /** @return where the full-screen view's current image of a view was taken from */
    public static Optional<ViewscreenPose> poseForView(long viewKey) {
        return TARGETS.poseForView(viewKey);
    }

    /** @return the ship whose tactical picture the full-screen view's current image of a view carries */
    public static Optional<Long> shipForView(long viewKey) {
        return TARGETS.shipForView(viewKey);
    }

    /** @return the zoom the current image of a view was rendered at */
    public static OptionalInt renderedZoom(long viewKey) {
        return TARGETS.renderedZoom(viewKey);
    }

    /** Package-local scheduler evidence for the capture harness and renderer tests. */
    static int eligiblePanelCount() {
        return TARGETS.eligiblePanelCount();
    }

    /** Package-local scheduler evidence for the capture harness and renderer tests. */
    static int activeTargetCount() {
        return TARGETS.activeTargetCount();
    }

    /** Package-local evidence for the capture harness: every exterior pass's cost (ADR-0083 D1). */
    static dev.voidcraft.client.viewscreen.ViewscreenPassTimings passTimings() {
        return TARGETS.passTimings();
    }

    /** Package-local evidence for the capture harness: the pass rate the scheduler has chosen. */
    static dev.voidcraft.client.viewscreen.ViewscreenPassScheduler passScheduler() {
        return TARGETS.scheduler();
    }

    /** Package-local evidence for the capture harness: framebuffers created in this level. */
    static long allocations() {
        return TARGETS.allocations();
    }

    /** Package-local evidence for the capture harness: exterior passes in the last frame. */
    static int passesThisFrame() {
        return TARGETS.passesThisFrame();
    }

    /** Package-local switch for the capture harness, as {@code -Dvoidcraft.viewscreen.pass=off} at start-up. */
    static void passesEnabled(boolean enabled) {
        TARGETS.passesEnabled(enabled);
    }

    /** @return whether the exterior pass runs */
    static boolean passesEnabled() {
        return TARGETS.passesEnabled();
    }

    /** Package-local switch for the capture harness: time each pass with the GPU finished on both sides. */
    static void syncTiming(boolean sync) {
        TARGETS.syncTiming(sync);
    }

    /** Releases GPU buffers when the current world is unloaded or the client exits. */
    public static void close() {
        TARGETS.close();
        observedLevel = null;
        decodedPicture = null;
        decodedContacts = OverlayContacts.EMPTY;
    }

    private static void beginFrame(WorldRenderContext context) {
        if (ViewscreenWorldRenderer.isSecondaryPass()) {
            return;
        }
        if (observedLevel != context.world()) {
            TARGETS.close();
            observedLevel = context.world();
        }
        TARGETS.beginFrame();
    }

    private static double distanceToScreen(Vector3d world) {
        Minecraft client = Minecraft.getInstance();
        // The contract budgets by the player's distance, not a detached spectator/free-camera
        // position. A client can move the latter arbitrarily without changing which local panel
        // it has made relevant to the server-authoritative player.
        Vec3 camera = client.player != null
                ? client.player.position()
                : client.gameRenderer.getMainCamera().getPosition();
        return world.distance(camera.x, camera.y, camera.z);
    }

    private static Vector3d screenCentre(Matrix4dc shipToWorld, BlockPos screen) {
        return shipToWorld.transformPosition(
                new Vector3d(screen.getX() + 0.5, screen.getY() + 0.5, screen.getZ() + 0.5));
    }

    private static boolean facesPlayer(
            Matrix4dc shipToWorld, Direction facing, Vector3d screenWorld) {
        Minecraft client = Minecraft.getInstance();
        Vec3 observer = client.player != null
                ? client.player.position()
                : client.gameRenderer.getMainCamera().getPosition();
        Vector3d normal = shipToWorld.transformDirection(localFacing(facing)).normalize();
        return normal.dot(observer.x - screenWorld.x, observer.y - screenWorld.y, observer.z - screenWorld.z) > 0.0;
    }

    private static Vector3d localFacing(Direction direction) {
        return switch (direction) {
            case NORTH -> new Vector3d(0.0, 0.0, -1.0);
            case SOUTH -> new Vector3d(0.0, 0.0, 1.0);
            case EAST -> new Vector3d(1.0, 0.0, 0.0);
            case WEST -> new Vector3d(-1.0, 0.0, 0.0);
            case UP, DOWN -> throw new IllegalArgumentException("viewscreen face must be horizontal");
        };
    }

    private static long panelId(long shipId, long viewKey, ViewscreenPanel panel) {
        long hash = 0x9E3779B97F4A7C15L;
        hash = mix(hash, shipId);
        hash = mix(hash, viewKey);
        hash = mix(hash, panel.minimumCell().x());
        hash = mix(hash, panel.minimumCell().y());
        hash = mix(hash, panel.minimumCell().z());
        hash = mix(hash, panel.facing().ordinal());
        hash = mix(hash, panel.width());
        hash = mix(hash, panel.height());
        long positive = hash & Long.MAX_VALUE;
        return positive == 0L ? 1L : positive;
    }

    private static long mix(long current, long value) {
        long mixed = current ^ (value + 0x9E3779B97F4A7C15L + (current << 6) + (current >>> 2));
        return mixed ^ mixed >>> 33;
    }

    /** One eligible tile layout and its client-local pooled-target identity. */
    record SubmittedPanel(long panelId, ViewscreenPanelFinder.PanelTile tile) {
    }
}
