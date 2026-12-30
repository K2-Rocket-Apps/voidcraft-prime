package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenPanelDetector;
import dev.voidcraft.client.viewscreen.ViewscreenPassTimings;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.client.viewscreen.ViewscreenPresentation;
import dev.voidcraft.client.viewscreen.ViewscreenRenderPlan;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.HashSet;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.ResourceLocation;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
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
 *
 * <p>ADR-0083: a panel is dealt with once per frame, by whichever of its tiles is drawn first. That tile
 * looks the panel up ({@link ViewscreenPanelFinder}, one map read), submits it, and draws the whole
 * panel's picture as one quad; every other tile of the panel is skipped with one more set read. Issue
 * #215's renderer flood-filled, submitted and drew per tile, which a 48×27 wall would have made 1,296
 * floods and 1,296 draws a frame.
 */
public final class ViewscreenRenderer {

    private static final ViewscreenRenderTargets TARGETS = new ViewscreenRenderTargets();
    private static Level observedLevel;
    /** The last picture decoded for tracking, so a frame decodes a picture once, not once per tile. */
    private static ScienceProjection decodedPicture;
    private static OverlayContacts decodedContacts = OverlayContacts.EMPTY;
    private static final double[] TARGET = new double[3];
    /** Panels already drawn this frame, by their detection key. */
    private static final Set<Long> DRAWN = new HashSet<>();

    private ViewscreenRenderer() {
    }

    /** Registers the frame boundaries for the shared render-target pool. */
    public static void registerAll() {
        WorldRenderEvents.START.register(ViewscreenRenderer::beginFrame);
        net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(
                net.minecraft.server.packs.PackType.CLIENT_RESOURCES).registerReloadListener(
                new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
                    @Override public ResourceLocation getFabricId() {
                        return new ResourceLocation("voidcraft", "viewscreen_targets");
                    }
                    @Override public void onResourceManagerReload(
                            net.minecraft.server.packs.resources.ResourceManager manager) {
                        Minecraft.getInstance().execute(TARGETS::resourcesReloaded);
                    }
                });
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
     * What one tile is to draw this frame.
     *
     * @param screen server-synchronized screen tile being drawn by the block-entity renderer
     * @return skip it (its panel is drawn), draw its own status (it is in no panel), or draw its panel
     */
    static TileFrame frameFor(ViewscreenBlockEntity screen) {
        if (ViewscreenWorldRenderer.isSecondaryPass()) {
            return TileFrame.SKIP;
        }
        Level level = screen.getLevel();
        if (level == null) {
            return TileFrame.OWN_STATUS;
        }
        BlockPos position = screen.getBlockPos();
        Direction screenFacing = screen.getBlockState().getValue(
                dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock.FACING);
        ViewscreenPanelDetector.Detection detection = ViewscreenPanelFinder.detect(
                level, position, screen.viewKey(), screenFacing);
        ViewscreenPanelFinder.PanelTile tile = ViewscreenPanelFinder.PanelTile.of(detection);
        if (tile == null) {
            return TileFrame.OWN_STATUS;
        }
        if (!DRAWN.add(detection.key())) {
            return TileFrame.SKIP;
        }
        return new TileFrame(tile, submit(screen, level, position, screenFacing, tile.panel()));
    }

    /**
     * The shape a tile's screens make, for the full-screen view to say why a panel shows static.
     *
     * @param level the client level
     * @param position a screen tile's position
     * @return the tile's shape, empty when no screen tile stands there
     */
    static Optional<ViewscreenPanel.Shape> shapeAt(Level level, BlockPos position) {
        if (level == null
                || !(level.getBlockEntity(position) instanceof ViewscreenBlockEntity screen)) {
            return Optional.empty();
        }
        Direction facing = screen.getBlockState().getValue(dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock.FACING);
        return Optional.of(ViewscreenPanelFinder.detect(level, position, screen.viewKey(), facing).shape());
    }

    /**
     * Offers a panel, through the first of its tiles drawn this frame, to the bounded scheduler.
     *
     * @return the panel's last completed picture, or empty when it has none or no render request is valid
     */
    private static Optional<ViewscreenRenderTargets.Picture> submit(ViewscreenBlockEntity screen, Level level,
            BlockPos position, Direction screenFacing, ViewscreenPanel panel) {
        ViewscreenSignalState signal = dev.voidcraft.adapter.fabric.client.warp.WarpHold.signal(
                panel.minimumCell(), screen.signal());
        if (ViewscreenPresentation.useStaticTreatment(signal, AccessibilityHolder.get())) {
            return Optional.empty();
        }
        ViewerView view = screen.view();
        Optional<BlockCell> cameraCell = screen.cameraCell();
        if (view != ViewerView.CHASE && cameraCell.isEmpty()) {
            return Optional.empty();
        }
        long viewKey = screen.viewKey();
        Optional<Long> shipId = VsClientShipTransforms.shipOwningPlacedBlock(level, position);
        if (shipId.isEmpty()) {
            return Optional.empty();
        }
        Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(level, shipId.get());
        if (shipToWorld.isEmpty()) {
            return Optional.empty();
        }
        Vec3 observer = observer();
        Vector3d centre = shipToWorld.get().transformPosition(panelCentre(panel));
        double distance = distanceToPanel(shipToWorld.get(), panel, observer);
        boolean visible = facesPlayer(shipToWorld.get(), screenFacing, centre, observer);
        if (!visible || distance > ViewscreenRenderPlan.MAX_DISTANCE_METRES) {
            return Optional.empty();
        }
        Optional<Framed> framed = pose(level, shipId.get(), shipToWorld.get(), view, cameraCell, screen);
        if (framed.isEmpty()) {
            return Optional.empty();
        }
        long panelId = panelId(shipId.get(), viewKey, panel);
        var graphics = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective();
        var targets = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get().profile().targets();
        ViewscreenImage seen = ViewscreenImage.forCoverage(panel.width(), panel.height(),
                graphics.viewscreenWidth(), graphics.viewscreenHeight(),
                coverage(panel, distance) * targets.coveragePercent() / 100.0);
        ViewscreenImage panelImage = seen;
        TARGETS.submit(panelId, viewKey, shipId.get(), distance, signal, framed.get().pose(),
                screen.zoom(), view, framed.get().track(), panelImage, seen);
        return TARGETS.pictureFor(panelId);
    }

    /** How many picture pixels across the panel covers in the player's window, from where they stand. */
    private static double coverage(ViewscreenPanel panel, double distance) {
        Minecraft client = Minecraft.getInstance();
        return ViewscreenImage.coverage(panel.width(), panel.height(), distance, client.getWindow().getWidth(),
                client.getWindow().getHeight(), client.options.fov().get());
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

    /** @return an active exterior picture for a full-screen view's view */
    public static Optional<ViewscreenRenderTargets.Picture> pictureForView(long viewKey) {
        return TARGETS.pictureForView(viewKey);
    }

    /** @return an active exterior picture of one ship's main viewer, for a console preview */
    public static Optional<ViewscreenRenderTargets.Picture> pictureForShip(long shipId) {
        return TARGETS.pictureForShip(shipId);
    }

    /** GUI demand in real framebuffer pixels, independently of Minecraft's GUI scale. */
    public static void requestView(long viewKey, int guiWidth, int guiHeight) {
        TARGETS.requestView(viewKey, guiDemand(guiWidth, guiHeight));
    }

    public static void requestShip(long shipId, int guiWidth, int guiHeight) {
        TARGETS.requestShip(shipId, guiDemand(guiWidth, guiHeight));
    }

    private static double guiDemand(int width, int height) {
        return ViewscreenImage.guiCoverage(width, height, Minecraft.getInstance().getWindow().getGuiScale(),
                dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get().profile().targets()
                        .coveragePercent());
    }

    public static java.util.List<ViewscreenRenderTargets.TargetStatus> targetStatus() {
        return TARGETS.status();
    }

    /** One client-local exterior observer; never requests world data or supplies a tactical picture. */
    public static void submitSeatView(ViewscreenPose pose) {
        if (!ViewscreenWorldRenderer.isSecondaryPass()) {
            TARGETS.submitVisual(pose, 0.0);
        }
    }

    /**
     * The local exterior observer, rendered as sharp as the box it fills on screen needs, up to the player's own
     * viewscreen cap (their graphics preset), as a demanded viewscreen view is: a picture drawn over the whole window
     * is not the smallest preset stretched to it.
     *
     * @param guiWidth the width it fills, GUI pixels
     * @param guiHeight the height it fills, GUI pixels
     */
    public static void submitSeatView(ViewscreenPose pose, int guiWidth, int guiHeight) {
        if (!ViewscreenWorldRenderer.isSecondaryPass()) {
            TARGETS.submitVisual(pose, guiDemand(guiWidth, guiHeight));
        }
    }

    /** @return the local exterior image, separate from every ship's authoritative viewer */
    public static Optional<ViewscreenRenderTargets.Picture> seatPicture() {
        return TARGETS.tacticalOwner() ? Optional.empty() : TARGETS.pictureFor(Long.MAX_VALUE);
    }

    /** @return where the retained local exterior image was rendered, for camera diagnostics */
    public static Optional<ViewscreenPose> seatPose() {
        return TARGETS.tacticalOwner() ? Optional.empty() : TARGETS.visualPose();
    }

    /** Drops only the local exterior image, preserving ordinary viewscreens. */
    public static void clearSeatView() {
        TARGETS.clearSeat();
    }

    /** Requests the existing local observer for Tactical, subject to the same render budget and coverage cap. */
    public static void submitTacticalView(ViewscreenPose pose, int guiWidth, int guiHeight) {
        if (!ViewscreenWorldRenderer.isSecondaryPass()) {
            TARGETS.submitTactical(pose, guiDemand(guiWidth, guiHeight));
        }
    }

    /** @return only the image captured for Tactical */
    public static Optional<ViewscreenRenderTargets.Picture> tacticalPicture() {
        return TARGETS.tacticalOwner() ? TARGETS.pictureFor(Long.MAX_VALUE) : Optional.empty();
    }

    /** @return the actual pose of the Tactical image */
    public static Optional<ViewscreenPose> tacticalPose() {
        return TARGETS.tacticalOwner() ? TARGETS.visualPose() : Optional.empty();
    }

    /** Releases the Tactical observer without clearing a subsequent seat view. */
    public static void clearTacticalView() {
        TARGETS.clearTactical();
    }

    /** Samples a retained image into a HUD or a hologram texture; it schedules no render. */
    public static void drawPicture(net.minecraft.client.gui.GuiGraphics graphics, int x, int y, int width,
            int height, ViewscreenRenderTargets.Picture picture) {
        graphics.flush();
        ViewscreenFullscreenScreen.drawTarget(graphics, x, y, width, height, picture);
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
    static ViewscreenPassTimings passTimings() {
        return TARGETS.passTimings();
    }

    /** Package-local evidence for the capture harness: the pass rate the scheduler has chosen. */
    static dev.voidcraft.client.viewscreen.ViewscreenPassScheduler passScheduler() {
        return TARGETS.scheduler();
    }

    /** Package-local evidence for the capture harness: framebuffers created or grown in this level. */
    static long allocations() {
        return TARGETS.allocations();
    }

    /** Package-local evidence for the capture harness: exterior passes in the last frame. */
    static int passesThisFrame() {
        return TARGETS.passesThisFrame();
    }

    /** Package-local evidence for the capture harness: each slot's framebuffer and last picture size. */
    static int[][] slotSizes() {
        return TARGETS.slotSizes();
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

    /** Package-local evidence for the capture harness: how many panel floods have run. */
    static long panelFloods() {
        return ViewscreenPanelFinder.detector().floods();
    }

    /** Releases GPU buffers when the current world is unloaded or the client exits. */
    public static void close() {
        TARGETS.close();
        ViewscreenPanelFinder.clear();
        DRAWN.clear();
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
            ViewscreenPanelFinder.clear();
            observedLevel = context.world();
        }
        DRAWN.clear();
        TARGETS.beginFrame();
    }

    /**
     * Where the player stands. The contract budgets by the player's distance, not a detached
     * spectator/free-camera position: a client can move the latter arbitrarily without changing which
     * local panel it has made relevant to the server-authoritative player.
     */
    private static Vec3 observer() {
        Minecraft client = Minecraft.getInstance();
        // A warp jump parts a player from their ship for a few frames; the view is held in her room, and so is this.
        Optional<Vec3> held = dev.voidcraft.adapter.fabric.client.warp.WarpHold.place();
        if (held.isPresent()) {
            return held.get();
        }
        return client.player != null
                ? client.player.position()
                : client.gameRenderer.getMainCamera().getPosition();
    }

    /**
     * The player's distance from the nearest point of a panel's face: a wall of screens is as near as its
     * nearest edge, wherever along it the player stands (ADR-0083).
     */
    static double distanceToPanel(Matrix4dc shipToWorld, ViewscreenPanel panel, Vec3 observer) {
        Vector3d local = shipToWorld.invert(new Matrix4d())
                .transformPosition(new Vector3d(observer.x, observer.y, observer.z));
        double[] face = faceBounds(panel);
        Vector3d nearest = new Vector3d(
                clamp(local.x, face[0], face[3]), clamp(local.y, face[1], face[4]), clamp(local.z, face[2], face[5]));
        return shipToWorld.transformPosition(nearest).distance(observer.x, observer.y, observer.z);
    }

    /** @return the panel's outer face as {minX, minY, minZ, maxX, maxY, maxZ} in its level's block space */
    static double[] faceBounds(ViewscreenPanel panel) {
        BlockCell min = panel.minimumCell();
        return switch (panel.facing()) {
            case NORTH -> new double[] {min.x(), min.y(), min.z(), min.x() + panel.width(), min.y() + panel.height(),
                min.z()};
            case SOUTH -> new double[] {min.x(), min.y(), min.z() + 1, min.x() + panel.width(),
                min.y() + panel.height(), min.z() + 1};
            case WEST -> new double[] {min.x(), min.y(), min.z(), min.x(), min.y() + panel.height(),
                min.z() + panel.width()};
            case EAST -> new double[] {min.x() + 1, min.y(), min.z(), min.x() + 1, min.y() + panel.height(),
                min.z() + panel.width()};
        };
    }

    private static Vector3d panelCentre(ViewscreenPanel panel) {
        double[] face = faceBounds(panel);
        return new Vector3d((face[0] + face[3]) / 2.0, (face[1] + face[4]) / 2.0, (face[2] + face[5]) / 2.0);
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }

    private static boolean facesPlayer(
            Matrix4dc shipToWorld, Direction facing, Vector3d panelWorld, Vec3 observer) {
        Vector3d normal = shipToWorld.transformDirection(localFacing(facing)).normalize();
        return normal.dot(observer.x - panelWorld.x, observer.y - panelWorld.y, observer.z - panelWorld.z) > 0.0;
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
        return positive == 0L ? 1L : positive == Long.MAX_VALUE ? Long.MAX_VALUE - 1 : positive;
    }

    private static long mix(long current, long value) {
        long mixed = current ^ (value + 0x9E3779B97F4A7C15L + (current << 6) + (current >>> 2));
        return mixed ^ mixed >>> 33;
    }

    /**
     * What one tile draws this frame.
     *
     * @param tile the tile's slot in its panel, null when it draws nothing or only its own status
     * @param picture the panel's picture, when it has one
     * @param kind which of the three it is
     */
    record TileFrame(ViewscreenPanelFinder.PanelTile tile, Optional<ViewscreenRenderTargets.Picture> picture,
            Kind kind) {

        /** Another tile of its panel drew the panel this frame. */
        static final TileFrame SKIP = new TileFrame(null, Optional.empty(), Kind.SKIP);

        /** The tile is in no legal panel: it shows its own status field. */
        static final TileFrame OWN_STATUS = new TileFrame(null, Optional.empty(), Kind.OWN_STATUS);

        TileFrame(ViewscreenPanelFinder.PanelTile tile, Optional<ViewscreenRenderTargets.Picture> picture) {
            this(tile, picture, Kind.PANEL);
        }

        /** Which of the three a tile draws. */
        enum Kind {
            SKIP,
            OWN_STATUS,
            PANEL
        }
    }
}
