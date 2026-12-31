package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.SeatShipHologram;
import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatChaseView;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.seat.SeatMode;
import dev.voidcraft.adapter.fabric.client.seat.SeatHelmWords;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.fabric.seat.CommandSeatBlock;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.seat.holo.HoloRigLayout;
import dev.voidcraft.client.seat.holo.HoloRigLifecycle;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.seat.holo.RigPanel;
import dev.voidcraft.client.seat.holo.SeatFrame;
import dev.voidcraft.client.seat.holo.SeatHudModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * The seat's hologram rig in the world (ADR-0131): its chair-anchored Class A projections, drawn in the world pass
 * after translucent geometry, in the seat's own space carried through the ship's render transform.
 *
 * <p><b>What is drawn.</b> The sheets of {@link RigPanel}, each a curved strip of its painted texture with a frame,
 * corner brackets and glass drawn as geometry so the boot can stage them; the floor ring's ripple and the scan
 * planes while booting; the radar globe ({@link RadarGlobe}) as rings, meridians, blips and stalks; the emitter
 * lenses; and the own-ship miniature ({@link SeatShipHologram}). Everything is additive light, depth-tested against
 * the world and writing no depth, so a bulkhead between the eye and a sheet hides it and nothing needs sorting.
 *
 * <p><b>When.</b> Only for the local player's own seat, and only in first person: the rig is lit while they ride a
 * Voidcraft seat and the server has sent their seat's status ({@link HoloRigLifecycle}), and it shuts down when
 * either stops. Nobody seated and no rig shutting down costs one early return a frame.
 *
 * <p><b>Coordinates.</b> Every point is built in double from seat-local metres ({@link HoloRigLayout}) through the
 * one named conversion to ship block space ({@link SeatFrame}), the ship's render transform, and the camera's
 * position, before it is cast to float for the vertex buffer.
 */
public final class SeatHoloRenderer {

    /** The sheets in their boot order. */
    private static final RigPanel[] SHEETS = {RigPanel.STATUS, RigPanel.OWN_SHIP, RigPanel.TARGET,
        RigPanel.LEFT_MFD, RigPanel.RIGHT_MFD, RigPanel.CAMERA};
    /** The sheets offered for painting this frame, stalest first (render thread only). */
    private static final RigPanel[] PAINT_ORDER = new RigPanel[SHEETS.length];

    /** The own-ship miniature's keel, seat-local: outboard of the left glass and below it (HoloRigLayout). */
    static final double[] HULL_ANCHOR = anchor(HoloRigLayout.HULL_YAW_DEGREES, HoloRigLayout.HULL_PITCH_DEGREES,
            HoloRigLayout.HULL_DISTANCE_METRES);

    /** The own-ship miniature's longest side, metres. */
    static final double HULL_LENGTH = HoloRigLayout.HULL_LENGTH_METRES;

    /**
     * The emitter lenses at the headrest's corners, seat-local: just in front of the lens boxes' faces in the chair's
     * model (scripts/chair_design.py), so the depth-tested glow is not buried in them.
     */
    private static final double[][] LENSES = {{-0.28, 1.535, -0.12}, {0.28, 1.535, -0.12}};

    private static final int CYAN = 0x38E1FF;
    private static final int HOT = 0x9FF3FF;
    private static final int HOSTILE = 0xFF4D5E;
    private static final int FRIENDLY = 0x6CFFA8;
    private static final int CAUTION = 0xFFB347;
    private static final int UNKNOWN = 0xC8D2DC;

    private static final HoloRigLifecycle LIFECYCLE = new HoloRigLifecycle();
    private static final SeatPanelTextures TEXTURES = new SeatPanelTextures();
    private static final ShipAlertPresentation ALERTS = new ShipAlertPresentation();
    private static ClientBlock lastChair;
    private static long hullFrames;
    /** What the screen HUD draws from, folded by this frame's world pass (render thread only). */
    private static HudScene hudScene;
    /** What the seat last showed while seated, which the fold after standing up draws. */
    private static Inputs lastSeatedInputs;

    private SeatHoloRenderer() {
    }

    /** Registers the world pass. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(SeatHoloRenderer::render);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            TEXTURES.close();
            lastChair = null;
        }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (lastChair != null && !lastChair.current(client.level)) {
                TEXTURES.close();
                lastChair = null;
            }
        });
    }

    /** @return whether the local player's rig is drawn at all this frame */
    public static boolean visible() {
        return LIFECYCLE.visible();
    }

    /** @return whether the rig is lit with content, for the HUD's own decisions */
    public static boolean lit() {
        return LIFECYCLE.state() == HoloRigLifecycle.State.ON || LIFECYCLE.state() == HoloRigLifecycle.State.BOOTING;
    }

    /**
     * What the first-person screen HUD draws this frame (ADR-0131 Amendment 1).
     *
     * @param painter every value the displays show, folded from the seat's own feeds
     * @param globe the radar globe's picture, in seat-local axes
     * @param look the rig's lifecycle at this frame
     * @param ship the pilot's ship, by its Valkyrien Skies id
     * @param worldToSeat the rotation from world axes to seat-local axes, row-major 3x3
     */
    record HudScene(SeatPanelPainter.Inputs painter, RadarGlobe.Picture globe, HoloRigLifecycle.Frame look,
            Optional<Long> ship, double[] worldToSeat) {

        /**
         * @return the chair's forward as a world unit vector (east, up, south): where her bow guns bear. A rotation's
         *         inverse is its transpose, so the seat's +Z in world axes is the third row of world-to-seat.
         */
        double[] nose() {
            return new double[] {worldToSeat[6], worldToSeat[7], worldToSeat[8]};
        }
    }

    /** @return whether the seat's screen HUD owns the screen: seated, rig drawn, first person */
    public static boolean cockpitHud() {
        // Seated, or folding away in the moment after standing up: the fold is the HUD's own to draw.
        return LIFECYCLE.visible()
                && (SeatClientState.seated() || LIFECYCLE.state() == HoloRigLifecycle.State.SHUTTING_DOWN)
                && Minecraft.getInstance().options.getCameraType().isFirstPerson()
                && (!HelmFlightView.chasing() || SeatChaseView.exteriorFpvResolved());
    }

    /** @return this frame's HUD scene, empty while no rig is drawn */
    static Optional<HudScene> hudScene() {
        return Optional.ofNullable(hudScene);
    }

    private static void render(WorldRenderContext context) {
        if (RenderPass.secondary()) {
            return;
        }
        SeatCameraFeed.beginMainFrame();
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = context.world();
        if (level == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean reduced = accessibility.motionReduced();
        long now = Util.getMillis();
        Optional<ClientBlock> chair = SeatClientState.placedChair().filter(block -> block.current(level));
        // The chase view stands outside her, as third person does: the rig is drawn round the chair, not as the HUD.
        // Only while this frame's camera really is the chase camera: asked for, but with her not yet rendered, the
        // camera is still the seat's, and so is the HUD.
        boolean firstPerson = minecraft.options.getCameraType().isFirstPerson()
                && (!HelmFlightView.chasing() || SeatChaseView.exteriorFpvResolved());
        // Lit whatever the camera: in first person the rig is the screen HUD, in third person it stands round the
        // chair.
        boolean lit = chair.isPresent() && SeatClientState.status().isPresent();
        if (chair.isPresent()) {
            if (!chair.get().equals(lastChair)) {
                TEXTURES.invalidate();
                SeatCameraFeed.reset();
            }
            lastChair = chair.get();
        }
        LIFECYCLE.update(lit, now, reduced, accessibility.flashReduced());
        hudScene = null;
        if (!LIFECYCLE.visible() || lastChair == null || !lastChair.current(level)) {
            if (chair.isEmpty()) {
                lastChair = null;
            }
            lastSeatedInputs = null;
            return;
        }
        BlockPos pos = lastChair.pos();
        BlockState state = lastChair.level().getBlockState(pos);
        if (!(state.getBlock() instanceof CommandSeatBlock)) {
            return;
        }
        Direction facing = state.getValue(CommandSeatBlock.FACING);
        SeatFrame frame = new SeatFrame(pos.getX(), pos.getY(), pos.getZ(), facing.getStepX(),
                facing.getStepZ());
        Optional<Long> ship = lastChair.owner();
        Optional<Matrix4dc> renderTransform = ship.flatMap(id -> ClientShips.engine().renderShipToWorld(level, id));
        if (ship.isPresent() && renderTransform.isEmpty()) {
            return;
        }
        Matrix4dc shipToWorld = renderTransform.orElse(new Matrix4d());
        renderTransform.ifPresent(render -> SeatCameraFeed.prepare(level, ship, frame, render));
        Vec3 camera = context.camera().getPosition();
        HoloRigLifecycle.Frame look = LIFECYCLE.frame(now, reduced);
        Inputs inputs = inputs(ship, camera, accessibility, frame, shipToWorld);
        // The seat's feeds end the moment it lets go, so the fold that follows shows what the pilot last saw rather
        // than a flash of NO FEED: the last seated picture, folding away.
        if (SeatClientState.seated()) {
            lastSeatedInputs = inputs;
        } else if (LIFECYCLE.state() == HoloRigLifecycle.State.SHUTTING_DOWN && lastSeatedInputs != null) {
            inputs = lastSeatedInputs;
        }
        hudScene = new HudScene(inputs.painter(), inputs.globe(), look, ship, inputs.worldToSeat());
        // In first person the readouts are the screen HUD (SeatScreenHud), crisp at the screen's own pixels; what
        // stands in the cockpit is the physical projection: the dash's radar globe and its emitters. The flat sheets
        // and the miniature are what the chair projects for a camera behind it.
        boolean sheets = !firstPerson;
        boolean cameraSheet = SeatClientState.seated() && SeatClientState.mode() == SeatMode.FLIGHT
                && !SeatChaseView.exteriorFpvResolved();

        TEXTURES.beginFrame();
        if ((sheets || cameraSheet) && look.content() > 0.0) {
            int due = 0;
            for (int order = 0; order < SHEETS.length; order++) {
                RigPanel panel = SHEETS[order];
                if ((panel == RigPanel.CAMERA ? cameraSheet : sheets)
                        && LIFECYCLE.sheet(look, order, now, reduced).content() > 0.0) {
                    PAINT_ORDER[due++] = SHEETS[order];
                }
            }
            TEXTURES.stalestFirst(PAINT_ORDER, due);
            SeatPanelPainter.Inputs painted = inputs.painter();
            int hash = painted.contentHash();
            for (int index = 0; index < due; index++) {
                RigPanel panel = PAINT_ORDER[index];
                boolean image = panel == RigPanel.CAMERA;
                TEXTURES.paintIfDue(panel, hash * 31 + panel.ordinal(), image, now, graphics -> {
                    if (image) {
                        SeatCameraFeed.paint(graphics, 0, 0, panel.pixelsWide(), panel.pixelsHigh(), true);
                    } else {
                        SeatPanelPainter.paint(panel, graphics, minecraft.font, painted);
                    }
                });
            }
        }

        PoseStack poses = context.matrixStack();
        Matrix4f view = new Matrix4f(poses.last().pose());
        Draw draw = new Draw(frame, shipToWorld, camera.x, camera.y, camera.z, view);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        try {
            int order = 0;
            for (RigPanel panel : SHEETS) {
                HoloRigLifecycle.Frame sheet = LIFECYCLE.sheet(look, order++, now, reduced);
                if (panel == RigPanel.CAMERA ? cameraSheet : sheets) {
                    drawSheet(draw, panel, sheet, look, accessibility);
                }
            }
            drawLenses(draw, look);
            drawRing(draw, look);
            drawBeams(draw, look);
            // In first person the dash's Tactical Map and Sensor Radar stand where the globe would (ADR-0131
            // Amendment 2), and the globe drawn through them read as clutter; it still stands on the dash for every
            // camera behind the chair.
            if (!firstPerson) {
                drawGlobe(draw, look, inputs.globe(), accessibility, reduced ? 0.0 : now / 1000.0);
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
        if (sheets && ship.isPresent() && look.hull() > 0.0) {
            double[] keel = new double[3];
            frame.toShip(HULL_ANCHOR, keel);
            float flicker = (float) (reduced || accessibility.flashReduced() ? 1.0
                    : 0.92 + 0.08 * Math.sin((hullFrames++) * 0.21));
            SeatShipHologram.draw(level, ship.get(), shipToWorld, camera.x, camera.y, camera.z, view,
                    RenderSystem.getProjectionMatrix(), keel, HULL_LENGTH, (float) (0.32 * look.hull()) * flicker,
                    look.hull());
        }
    }

    // ------------------------------------------------------------------ inputs

    /** Everything the rig shows this frame, folded once. */
    private record Inputs(SeatPanelPainter.Inputs painter, RadarGlobe.Picture globe, double[] worldToSeat) {
    }

    private static Inputs inputs(Optional<Long> ship, Vec3 camera, AccessibilityConfig accessibility, SeatFrame frame,
            Matrix4dc shipToWorld) {
        Optional<ShipSystemsProjection> systems = ship.flatMap(ShipSystemsClientState::projection);
        Optional<TacticalReadinessProjection> readiness = ship.flatMap(TacticalReadinessClientState::report);
        Optional<ScienceProjection> report = ScienceClientState.current();
        SeatHudModel.OwnShip own = SeatHudModel.ownShip(systems, readiness, SeatHelmWords.powerWord(),
                word -> {
                    PowerDistribution pips = BridgeStationBlockEntity.powerOf(word);
                    return new SeatHudModel.Pips(pips.pips(PowerFamily.ENGINES), pips.pips(PowerFamily.SHIELDS),
                            pips.pips(PowerFamily.WEAPONS));
                });
        LockTracker locks = ScienceClientState.locks();
        List<Readout> readouts = new ArrayList<>(locks.size());
        int live = 0;
        for (int index = 0; index < locks.size(); index++) {
            Readout readout = locks.track(index).readout();
            readouts.add(readout);
            if (readout.state() != LockState.RELEASED) {
                live++;
            }
        }
        TargetStatus target = TargetStatus.of(report, readouts, Optional.of(new TargetStatus.Viewpoint(camera.x,
                camera.y, camera.z, false, 0, 0, 0)), ScienceClientState.ticksSinceReport());
        List<OverlayContact> contacts = report.map(r -> OverlayContacts.of(r).contacts()).orElse(List.of());
        List<SeatHudModel.ContactRow> rows = SeatHudModel.contacts(contacts, camera.x, camera.y, camera.z);
        Optional<SeatHudModel.Band> size = contacts.stream().filter(OverlayContact::selected)
                .filter(OverlayContact::sized).findFirst()
                .map(contact -> new SeatHudModel.Band(contact.sizeBucket(), contact.sizeBucketCount()));
        Optional<ShipAlertPresentation.Frame> alerts = ship.flatMap(id -> ShipAlertClientState.display(id, 2))
                .map(display -> ALERTS.frame(display, accessibility, ShipAlertClientState.tick()));
        Optional<String> interference = report.map(r -> r.interference().name());
        SeatPanelPainter.Inputs painter = new SeatPanelPainter.Inputs(own, target, rows, size, systems, readiness,
                SeatHelmWords::word, SeatClientState.statusSerial(), SeatClientState.mode(), alerts, live, interference,
                accessibility);
        double[] worldToSeat = worldToSeat(frame, shipToWorld);
        RadarGlobe.Picture globe = RadarGlobe.of(contacts, camera.x, camera.y, camera.z, worldToSeat);
        return new Inputs(painter, globe, worldToSeat);
    }

    /** The rotation from world axes to seat-local axes: the ship's rotation undone, then the chair's quarter-turn. */
    static double[] worldToSeat(SeatFrame frame, Matrix4dc shipToWorld) {
        Matrix3d rotation = new Matrix3d();
        shipToWorld.get3x3(rotation);
        rotation.invert();
        double[] out = new double[9];
        double[] ship = new double[3];
        double[] seat = new double[3];
        double[][] axes = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        // Columns: where each world axis lands in seat-local space.
        for (int column = 0; column < 3; column++) {
            Vector3d inShip = rotation.transform(new Vector3d(axes[column][0], axes[column][1], axes[column][2]));
            ship[0] = inShip.x;
            ship[1] = inShip.y;
            ship[2] = inShip.z;
            shipToSeat(frame, ship, seat);
            out[column] = seat[0];
            out[3 + column] = seat[1];
            out[6 + column] = seat[2];
        }
        return out;
    }

    /** Undoes {@link SeatFrame#directionToShip}: a ship-space direction in seat-local axes. */
    private static void shipToSeat(SeatFrame frame, double[] ship, double[] out) {
        int fx = frame.facingX();
        int fz = frame.facingZ();
        // forward = (fx, 0, fz), right = (-fz, 0, fx), both unit and orthogonal.
        out[0] = -fz * ship[0] + fx * ship[2];
        out[1] = ship[1];
        out[2] = fx * ship[0] + fz * ship[2];
    }

    // ------------------------------------------------------------------ drawing

    /** One frame's way from seat-local metres to the vertex buffer. */
    private static final class Draw {
        final SeatFrame frame;
        final Matrix4dc shipToWorld;
        final double cameraX;
        final double cameraY;
        final double cameraZ;
        final Matrix4f view;
        private final double[] ship = new double[3];
        private final Vector3d world = new Vector3d();

        Draw(SeatFrame frame, Matrix4dc shipToWorld, double cameraX, double cameraY, double cameraZ, Matrix4f view) {
            this.frame = frame;
            this.shipToWorld = shipToWorld;
            this.cameraX = cameraX;
            this.cameraY = cameraY;
            this.cameraZ = cameraZ;
            this.view = view;
        }

        /** A seat-local point, camera-relative, as floats. */
        float[] at(double x, double y, double z) {
            frame.toShip(new double[] {x, y, z}, ship);
            shipToWorld.transformPosition(world.set(ship[0], ship[1], ship[2]));
            return new float[] {(float) (world.x - cameraX), (float) (world.y - cameraY), (float) (world.z - cameraZ)};
        }

        float[] at(double[] local) {
            return at(local[0], local[1], local[2]);
        }
    }

    private static void drawSheet(Draw draw, RigPanel panel, HoloRigLifecycle.Frame sheet, HoloRigLifecycle.Frame rig,
            AccessibilityConfig accessibility) {
        if (sheet.brackets() <= 0.0 && sheet.content() <= 0.0) {
            return;
        }
        int segments = 8;
        double squash = 1.0 - sheet.collapse();
        double[] point = new double[3];
        // Glass, then content.
        Tesselator tesselator = Tesselator.getInstance();
        int texture = TEXTURES.texture(panel);
        if (texture != 0 && sheet.content() > 0.0) {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, texture);
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            int alpha = (int) Math.round(255 * Math.min(1.0, sheet.content()));
            for (int i = 0; i < segments; i++) {
                double u0 = i / (double) segments;
                double u1 = (i + 1) / (double) segments;
                double top = 0.5 - 0.5 * squash;
                double bottom = 0.5 + 0.5 * squash;
                vertexTex(buffer, draw, panel, u0, top, u0, 1.0 - top, alpha, point);
                vertexTex(buffer, draw, panel, u0, bottom, u0, 1.0 - bottom, alpha, point);
                vertexTex(buffer, draw, panel, u1, bottom, u1, 1.0 - bottom, alpha, point);
                vertexTex(buffer, draw, panel, u1, top, u1, 1.0 - top, alpha, point);
            }
            drawBuffer(buffer, draw.view);
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        // The target glass is amber, the palette's colour for a selected target (plan §3), whatever the contact is:
        // its relation is painted on the glass only where the seat's report disclosed it.
        int accent = panel == RigPanel.TARGET ? (accessibility.colorSafePalette() ? 0xE69F00 : CAUTION) : CYAN;
        if (sheet.fill() > 0.0 && texture == 0) {
            band(buffer, draw, panel, 0.0, 1.0, 0.0, 1.0, accent, (int) (20 * sheet.fill()), point);
        }
        int frameAlpha = (int) (170 * sheet.frames());
        double edgeU = 0.004 / panel.widthMetres() * 1.5;
        double edgeV = 0.004 / panel.heightMetres() * 1.5;
        if (frameAlpha > 0) {
            band(buffer, draw, panel, 0.0, 1.0, 0.0, edgeV, accent, frameAlpha, point);
            band(buffer, draw, panel, 0.0, 1.0, 1.0 - edgeV, 1.0, accent, frameAlpha, point);
            band(buffer, draw, panel, 0.0, edgeU, 0.0, 1.0, accent, frameAlpha, point);
            band(buffer, draw, panel, 1.0 - edgeU, 1.0, 0.0, 1.0, accent, frameAlpha, point);
        }
        int bracketAlpha = (int) (255 * sheet.brackets());
        if (bracketAlpha > 0) {
            double armU = 0.08;
            double armV = 0.08 * panel.widthMetres() / panel.heightMetres();
            double thickU = edgeU * 2.0;
            double thickV = edgeV * 2.0;
            for (double[] corner : new double[][] {{0, 0, 1, 1}, {1, 0, -1, 1}, {0, 1, 1, -1}, {1, 1, -1, -1}}) {
                double u = corner[0];
                double v = corner[1];
                double du = corner[2];
                double dv = corner[3];
                band(buffer, draw, panel, Math.min(u, u + du * armU), Math.max(u, u + du * armU),
                        Math.min(v, v + dv * thickV), Math.max(v, v + dv * thickV), HOT, bracketAlpha, point);
                band(buffer, draw, panel, Math.min(u, u + du * thickU), Math.max(u, u + du * thickU),
                        Math.min(v, v + dv * Math.min(0.5, armV)), Math.max(v, v + dv * Math.min(0.5, armV)), HOT,
                        bracketAlpha, point);
            }
        }
        if (rig.scan() >= 0.0 && !accessibility.motionReduced()) {
            double v = 1.0 - rig.scan();
            band(buffer, draw, panel, 0.0, 1.0, Math.max(0.0, v - 0.02), Math.min(1.0, v + 0.02), HOT, 200, point);
        }
        drawBuffer(buffer, draw.view);
    }

    private static void vertexTex(BufferBuilder buffer, Draw draw, RigPanel panel, double u, double v, double texU,
            double texV, int alpha, double[] point) {
        HoloRigLayout.point(panel, u, v, point);
        float[] at = draw.at(point);
        buffer.vertex(draw.view, at[0], at[1], at[2]).uv((float) texU, (float) texV).color(255, 255, 255, alpha)
                .endVertex();
    }

    /** A rectangle of a sheet in its own coordinates, curved with it. */
    private static void band(BufferBuilder buffer, Draw draw, RigPanel panel, double u0, double u1, double v0,
            double v1, int rgb, int alpha, double[] point) {
        int steps = Math.max(1, (int) Math.ceil((u1 - u0) * 8));
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        for (int i = 0; i < steps; i++) {
            double a = u0 + (u1 - u0) * i / steps;
            double c = u0 + (u1 - u0) * (i + 1) / steps;
            float[] p0 = corner(draw, panel, a, v0, point);
            float[] p1 = corner(draw, panel, a, v1, point);
            float[] p2 = corner(draw, panel, c, v1, point);
            float[] p3 = corner(draw, panel, c, v0, point);
            buffer.vertex(draw.view, p0[0], p0[1], p0[2]).color(r, g, b, alpha).endVertex();
            buffer.vertex(draw.view, p1[0], p1[1], p1[2]).color(r, g, b, alpha).endVertex();
            buffer.vertex(draw.view, p2[0], p2[1], p2[2]).color(r, g, b, alpha).endVertex();
            buffer.vertex(draw.view, p3[0], p3[1], p3[2]).color(r, g, b, alpha).endVertex();
        }
    }

    private static float[] corner(Draw draw, RigPanel panel, double u, double v, double[] point) {
        HoloRigLayout.point(panel, u, v, point);
        return draw.at(point);
    }

    private static void drawLenses(Draw draw, HoloRigLifecycle.Frame look) {
        if (look.lens() <= 0.0) {
            return;
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int alpha = (int) (220 * look.lens());
        for (double[] lens : LENSES) {
            double size = 0.025;
            diamond(buffer, draw, lens[0], lens[1], lens[2], size, HOT, alpha);
            diamond(buffer, draw, lens[0], lens[1], lens[2], size * 2.4, CYAN, alpha / 4);
        }
        drawBuffer(buffer, draw.view);
    }

    private static void diamond(BufferBuilder buffer, Draw draw, double x, double y, double z, double size, int rgb,
            int alpha) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        float[] top = draw.at(x, y + size, z);
        float[] right = draw.at(x + size, y, z);
        float[] bottom = draw.at(x, y - size, z);
        float[] left = draw.at(x - size, y, z);
        for (float[] p : new float[][] {top, right, bottom, left}) {
            buffer.vertex(draw.view, p[0], p[1], p[2]).color(r, g, b, alpha).endVertex();
        }
    }

    private static void drawRing(Draw draw, HoloRigLifecycle.Frame look) {
        if (look.ring() < 0.0 || look.ringAlpha() <= 0.0) {
            return;
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        annulus(buffer, draw, 0.0, 0.02, 0.0, look.ring(), 0.03, CYAN, (int) (200 * look.ringAlpha()), 40);
        drawBuffer(buffer, draw.view);
    }

    /** A flat ring about a seat-local point, in the seat's horizontal plane. */
    private static void annulus(BufferBuilder buffer, Draw draw, double cx, double cy, double cz, double radius,
            double width, int rgb, int alpha, int segments) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        double inner = Math.max(0.0, radius - width / 2);
        double outer = radius + width / 2;
        for (int i = 0; i < segments; i++) {
            double a0 = 2 * Math.PI * i / segments;
            double a1 = 2 * Math.PI * (i + 1) / segments;
            float[] p0 = draw.at(cx + inner * Math.cos(a0), cy, cz + inner * Math.sin(a0));
            float[] p1 = draw.at(cx + outer * Math.cos(a0), cy, cz + outer * Math.sin(a0));
            float[] p2 = draw.at(cx + outer * Math.cos(a1), cy, cz + outer * Math.sin(a1));
            float[] p3 = draw.at(cx + inner * Math.cos(a1), cy, cz + inner * Math.sin(a1));
            for (float[] p : new float[][] {p0, p1, p2, p3}) {
                buffer.vertex(draw.view, p[0], p[1], p[2]).color(r, g, b, alpha).endVertex();
            }
        }
    }

    /**
     * The boot's projection beams: from the emitter in the dash below the globe, a fan of light rising to the globe's
     * equator while the rig projects itself, fading as it settles.
     */
    private static void drawBeams(Draw draw, HoloRigLifecycle.Frame look) {
        double strength = look.globe() > 0.0 && look.globe() < 1.0 ? 1.0 - look.globe() : look.scan() >= 0.0 ? 0.6
                : 0.0;
        if (strength <= 0.0) {
            return;
        }
        double[] centre = HoloRigLayout.centre(RigPanel.GLOBE);
        double radius = RigPanel.GLOBE.widthMetres() / 2.0;
        double baseY = centre[1] - radius * 1.25;
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int alpha = (int) (150 * strength);
        for (int i = 0; i < 12; i++) {
            double a = 2.0 * Math.PI * i / 12.0;
            beam(buffer, draw, centre[0], baseY, centre[2], centre[0] + radius * Math.cos(a), centre[1],
                    centre[2] + radius * Math.sin(a), CYAN, alpha);
        }
        annulus(buffer, draw, centre[0], baseY, centre[2], radius * 0.18, 0.006, HOT, alpha, 20);
        drawBuffer(buffer, draw.view);
    }

    /** A thin line between two seat-local points, as a cross of two quads. */
    private static void beam(BufferBuilder buffer, Draw draw, double x0, double y0, double z0, double x1, double y1,
            double z1, int rgb, int alpha) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        double half = 0.0011;
        for (double[] offset : new double[][] {{half, 0}, {0, half}}) {
            float[] p0 = draw.at(x0 - offset[0], y0, z0 - offset[1]);
            float[] p1 = draw.at(x0 + offset[0], y0, z0 + offset[1]);
            float[] p2 = draw.at(x1 + offset[0], y1, z1 + offset[1]);
            float[] p3 = draw.at(x1 - offset[0], y1, z1 - offset[1]);
            for (float[] p : new float[][] {p0, p1, p2, p3}) {
                buffer.vertex(draw.view, p[0], p[1], p[2]).color(r, g, b, alpha).endVertex();
            }
        }
    }

    /** A vertical great circle of the globe, at a heading about its vertical axis. */
    private static void meridian(BufferBuilder buffer, Draw draw, double[] centre, double radius, double heading,
            int rgb, int alpha) {
        int segments = 40;
        double ux = Math.cos(heading);
        double uz = Math.sin(heading);
        for (int i = 0; i < segments; i++) {
            double a0 = 2 * Math.PI * i / segments;
            double a1 = 2 * Math.PI * (i + 1) / segments;
            beam(buffer, draw, centre[0] + radius * Math.cos(a0) * ux, centre[1] + radius * Math.sin(a0),
                    centre[2] + radius * Math.cos(a0) * uz, centre[0] + radius * Math.cos(a1) * ux,
                    centre[1] + radius * Math.sin(a1), centre[2] + radius * Math.cos(a1) * uz, rgb, alpha);
        }
    }

    private static void drawGlobe(Draw draw, HoloRigLifecycle.Frame look, RadarGlobe.Picture picture,
            AccessibilityConfig accessibility, double seconds) {
        if (look.globe() <= 0.0) {
            return;
        }
        double[] centre = HoloRigLayout.centre(RigPanel.GLOBE);
        double radius = RigPanel.GLOBE.widthMetres() / 2.0;
        int alpha = (int) (150 * look.globe());
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        // Rings draw from the equator outwards as the globe boots.
        double drawn = look.globe();
        annulus(buffer, draw, centre[0], centre[1], centre[2], radius, 0.004, CYAN, alpha, 48);
        for (double latitude : new double[] {-50, -25, 25, 50}) {
            if (Math.abs(latitude) / 50.0 > drawn) {
                continue;
            }
            double lat = Math.toRadians(latitude);
            annulus(buffer, draw, centre[0], centre[1] + radius * Math.sin(lat), centre[2], radius * Math.cos(lat),
                    0.003, CYAN, alpha / 2, 40);
        }
        annulus(buffer, draw, centre[0], centre[1], centre[2], radius * 0.5, 0.002, CYAN, alpha / 3, 32);
        // Two meridians, turning slowly, so the globe reads as a sphere and not a stack of rings; and a sweep on the
        // equator, the radar's beam going round.
        if (drawn >= 0.6) {
            double turn = seconds * 0.25;
            meridian(buffer, draw, centre, radius, turn, CYAN, alpha / 3);
            meridian(buffer, draw, centre, radius, turn + Math.PI / 2.0, CYAN, alpha / 3);
            double sweep = seconds * 1.6;
            beam(buffer, draw, centre[0], centre[1], centre[2], centre[0] + radius * Math.sin(sweep), centre[1],
                    centre[2] + radius * Math.cos(sweep), HOT, alpha);
        }
        // A heading tick at the globe's front: the way the chair faces.
        double[] front = {centre[0], centre[1], centre[2] + radius};
        diamond(buffer, draw, front[0], front[1], front[2], 0.008, HOT, alpha);
        // The own-ship mark at its centre.
        diamond(buffer, draw, centre[0], centre[1], centre[2], 0.007, HOT, alpha);
        if (drawn >= 1.0) {
            for (RadarGlobe.Blip blip : picture.blips()) {
                double x = centre[0] + blip.x() * radius;
                double y = centre[1] + blip.y() * radius;
                double z = centre[2] + blip.z() * radius;
                int rgb = colourOf(blip.relation(), accessibility);
                // Aged and degraded tracks dim as they do on the 2D plot.
                int blipAlpha = (int) ((blip.beyond() ? alpha / 2 : alpha + 80) * blip.fade()
                        * (blip.dashed() ? 0.6 : 1.0));
                diamond(buffer, draw, x, y, z, blip.selected() ? 0.011 : 0.007, rgb, Math.min(255, blipAlpha));
                if (blip.kind() == RadarGlobe.Kind.POSITIONED && Math.abs(blip.y()) > 0.02) {
                    stalk(buffer, draw, x, centre[1], y, z, rgb, blipAlpha / 2);
                }
                if (blip.selected()) {
                    annulus(buffer, draw, x, centre[1], z, 0.016, 0.003, CAUTION, 220, 16);
                }
                if (blip.locked()) {
                    diamond(buffer, draw, x, y, z, 0.016, rgb, 60);
                }
            }
        }
        drawBuffer(buffer, draw.view);
    }

    /** A thin vertical line from the equator to a blip, as a cross of two quads so it reads from any side. */
    private static void stalk(BufferBuilder buffer, Draw draw, double x, double y0, double y1, double z, int rgb,
            int alpha) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        double half = 0.0012;
        for (double[] offset : new double[][] {{half, 0}, {0, half}}) {
            float[] p0 = draw.at(x - offset[0], y0, z - offset[1]);
            float[] p1 = draw.at(x + offset[0], y0, z + offset[1]);
            float[] p2 = draw.at(x + offset[0], y1, z + offset[1]);
            float[] p3 = draw.at(x - offset[0], y1, z - offset[1]);
            for (float[] p : new float[][] {p0, p1, p2, p3}) {
                buffer.vertex(draw.view, p[0], p[1], p[2]).color(r, g, b, alpha).endVertex();
            }
        }
    }

    private static int colourOf(Optional<IffRelation> relation, AccessibilityConfig accessibility) {
        if (relation.isEmpty()) {
            return UNKNOWN;
        }
        if (accessibility.colorSafePalette()) {
            return switch (relation.get()) {
                case HOSTILE -> 0xD55E00;
                case FRIENDLY -> 0x56B4E9;
                default -> 0xE69F00;
            };
        }
        return switch (relation.get()) {
            case HOSTILE -> HOSTILE;
            case FRIENDLY -> FRIENDLY;
            case NEUTRAL -> UNKNOWN;
            default -> CAUTION;
        };
    }

    /** Draws what a buffer holds: its vertices were transformed by the camera's rotation as they were written. */
    private static void drawBuffer(BufferBuilder buffer, Matrix4f view) {
        BufferBuilder.RenderedBuffer rendered = buffer.endOrDiscardIfEmpty();
        if (rendered != null) {
            com.mojang.blaze3d.vertex.BufferUploader.drawWithShader(rendered);
        }
    }

    private static double[] anchor(double yawDegrees, double pitchDegrees, double distance) {
        double yaw = Math.toRadians(yawDegrees);
        double pitch = Math.toRadians(pitchDegrees);
        return new double[] {distance * Math.sin(yaw) * Math.cos(pitch),
            HoloRigLayout.EYE_HEIGHT + distance * Math.sin(pitch), distance * Math.cos(yaw) * Math.cos(pitch)};
    }

}
