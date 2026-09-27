package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.client.viewscreen.ViewscreenPresentation;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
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
 */
public final class ViewscreenRenderer {

    private static final ViewscreenRenderTargets TARGETS = new ViewscreenRenderTargets();
    private static Level observedLevel;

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
     * The magnification a camera's image is rendered at.
     *
     * @param cameraKey the camera
     * @return the zoom
     */
    public static int zoomFor(long cameraKey) {
        return TARGETS.zoomFor(cameraKey);
    }

    /**
     * Zooms one camera's image while its full-screen view is open; zero puts every camera back to 1x.
     *
     * @param cameraKey the camera
     * @param magnification the zoom
     */
    public static void zoom(long cameraKey, int magnification) {
        TARGETS.zoom(cameraKey, magnification);
    }

    /** @return the field of view a camera's current image was rendered with */
    public static java.util.OptionalDouble fovForCamera(long cameraKey) {
        return TARGETS.fovForCamera(cameraKey);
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
        Optional<BlockCell> cameraCell = screen.cameraCell();
        if (level == null || cameraCell.isEmpty() || screen.linkedCamera() <= 0L) {
            return Optional.empty();
        }
        BlockPos position = screen.getBlockPos();
        Direction screenFacing = screen.getBlockState().getValue(
                dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock.FACING);
        Optional<ViewscreenPanelFinder.PanelTile> panel = ViewscreenPanelFinder.find(
                level, position, screen.linkedCamera(), screenFacing);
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
        ViewscreenPose pose = ViewscreenPose.from(
                shipToWorld.get(), cameraCell.orElseThrow(), facingOf(screen.cameraFacing()));
        Vector3d screenWorld = screenCentre(shipToWorld.get(), position);
        double distance = distanceToScreen(screenWorld);
        boolean visible = facesPlayer(shipToWorld.get(), screenFacing, screenWorld);
        if (!visible || distance > dev.voidcraft.client.viewscreen.ViewscreenRenderPlan.MAX_DISTANCE_METRES) {
            return Optional.empty();
        }
        long panelId = panelId(shipId.get(), screen.linkedCamera(), panel.orElseThrow().panel());
        TARGETS.submit(panelId, screen.linkedCamera(), shipId.get(), distance, screen.signal(), pose);
        return panel.map(tile -> new SubmittedPanel(panelId, tile));
    }

    /**
     * @param panelId client-local identity of the eligible physical panel
     * @return last completed target texture for that exact eligible panel
     */
    public static OptionalInt textureFor(long cameraKey) {
        return TARGETS.textureFor(cameraKey);
    }

    /** @return an active exterior target for a full-screen view's server-selected camera */
    public static OptionalInt textureForCamera(long cameraKey) {
        return TARGETS.textureForCamera(cameraKey);
    }

    /** @return where the full-screen view's current image of a camera was taken from */
    public static Optional<ViewscreenPose> poseForCamera(long cameraKey) {
        return TARGETS.poseForCamera(cameraKey);
    }

    /** @return the ship whose tactical picture the full-screen view's current image of a camera carries */
    public static Optional<Long> shipForCamera(long cameraKey) {
        return TARGETS.shipForCamera(cameraKey);
    }

    /** Package-local scheduler evidence for the capture harness and renderer tests. */
    static int eligiblePanelCount() {
        return TARGETS.eligiblePanelCount();
    }

    /** Package-local scheduler evidence for the capture harness and renderer tests. */
    static int activeTargetCount() {
        return TARGETS.activeTargetCount();
    }

    /** Releases GPU buffers when the current world is unloaded or the client exits. */
    public static void close() {
        TARGETS.close();
        observedLevel = null;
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

    private static long panelId(long shipId, long cameraKey, ViewscreenPanel panel) {
        long hash = 0x9E3779B97F4A7C15L;
        hash = mix(hash, shipId);
        hash = mix(hash, cameraKey);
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

    private static ViewscreenPanel.Facing facingOf(Direction direction) {
        return switch (direction) {
            case NORTH -> ViewscreenPanel.Facing.NORTH;
            case SOUTH -> ViewscreenPanel.Facing.SOUTH;
            case EAST -> ViewscreenPanel.Facing.EAST;
            case WEST -> ViewscreenPanel.Facing.WEST;
            case UP, DOWN -> throw new IllegalArgumentException("hull camera facing must be horizontal");
        };
    }

    /** One eligible tile layout and its client-local pooled-target identity. */
    record SubmittedPanel(long panelId, ViewscreenPanelFinder.PanelTile tile) {
    }
}
