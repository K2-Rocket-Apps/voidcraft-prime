package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState;
import dev.voidcraft.adapter.fabric.seat.CommandSeatBlock;
import dev.voidcraft.adapter.fabric.seat.VoidcraftSeatEntity;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.seat.SeatMode;
import dev.voidcraft.client.seat.holo.HoloRigLifecycle;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.seat.holo.RigPanel;
import dev.voidcraft.client.seat.holo.SeatFrame;
import dev.voidcraft.client.seat.holo.SeatHudModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Another crew member's chair, as this player sees it standing beside it (plan §6.5, D14).
 *
 * <p><b>Every value is this viewer's own.</b> The occupant's feeds never reach anyone else. What the SHARED projections
 * show comes from this player's own copy of the ship's bridge picture (ADR-0066), which the server sends only to a
 * crew member standing within six metres of an occupied chair, as a wall screen's picture is sent to whoever can read
 * the screen. The radar globe and the target read-out are painted from it. The PRIVATE projections, the two focus
 * displays, are drawn as frames and noise, never a value. The own-ship sheet's shield, damage and power figures belong
 * to the crew status projection, which does not exist yet, so it reads NO FEED rather than borrowing anyone's.
 *
 * <p><b>Bounded.</b> At most one other chair is drawn: the nearest occupied one within
 * {@link #READ_RADIUS_METRES}, and only while the viewer is not seated themselves. Its sheets repaint only when their
 * content changes, into a texture set of their own; nothing is drawn beyond that radius.
 */
public final class CrewRigRenderer {

    /** The server's read radius for a chair's picture, {@code TacticalPictures.CHAIR_READ_RADIUS_METRES}. */
    public static final double READ_RADIUS_METRES = 6.0;

    private static final RigPanel[] SHEETS = {RigPanel.STATUS, RigPanel.OWN_SHIP, RigPanel.TARGET,
        RigPanel.LEFT_MFD, RigPanel.RIGHT_MFD};
    private static final HoloRigLifecycle LIFECYCLE = new HoloRigLifecycle();
    private static final SeatPanelTextures TEXTURES = new SeatPanelTextures();
    private static final ShipAlertPresentation ALERTS = new ShipAlertPresentation();
    private static BlockPos lastChair;
    private static long noise;

    private CrewRigRenderer() {
    }

    /** Registers the pass. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(CrewRigRenderer::render);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(CrewRigRenderer::close));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null && lastChair != null) {
                close();
            }
        });
    }

    private static void close() {
        TEXTURES.close();
        lastChair = null;
    }

    /** One chair someone else sits in. */
    private record Occupied(BlockPos chair, Direction facing, long ship, Matrix4dc shipToWorld) {
    }

    private static void render(WorldRenderContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = context.world();
        if (level == null || context.matrixStack() == null || context.camera() == null || minecraft.player == null) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean reduced = accessibility.motionReduced();
        long now = Util.getMillis();
        Vec3 camera = context.camera().getPosition();
        Optional<Occupied> nearest = SeatClientState.seated() ? Optional.empty()
                : nearest(level, minecraft.player, camera);
        if (nearest.isPresent() && !nearest.get().chair().equals(lastChair)) {
            TEXTURES.invalidate();
            lastChair = nearest.get().chair();
        }
        LIFECYCLE.update(nearest.isPresent(), now, reduced, accessibility.flashReduced());
        if (!LIFECYCLE.visible() || nearest.isEmpty()) {
            return;
        }
        Occupied chair = nearest.get();
        SeatFrame frame = new SeatFrame(chair.chair().getX(), chair.chair().getY(), chair.chair().getZ(),
                chair.facing().getStepX(), chair.facing().getStepZ());
        HoloRigLifecycle.Frame look = LIFECYCLE.frame(now, reduced);
        Optional<TacticalPictureProjection> picture = TacticalPictureClientState.pictureFor(chair.ship())
                .filter(TacticalPictureProjection::manned);
        SeatPanelPainter.Inputs inputs = inputs(chair, picture, camera, accessibility);
        double[] worldToSeat = SeatHoloRenderer.worldToSeat(frame, chair.shipToWorld());
        List<OverlayContact> contacts = picture.map(p -> OverlayContacts.of(p.picture()).contacts())
                .orElse(List.of());
        RadarGlobe.Picture globe = RadarGlobe.of(contacts, camera.x, camera.y, camera.z, worldToSeat);

        TEXTURES.beginFrame();
        int hash = inputs.contentHash();
        noise++;
        for (int order = 0; order < SHEETS.length; order++) {
            RigPanel panel = SHEETS[order];
            if (LIFECYCLE.sheet(look, order, now, reduced).content() <= 0.0) {
                continue;
            }
            if (panel.shared()) {
                TEXTURES.paintIfDue(panel, hash * 31 + panel.ordinal(), false, now,
                        graphics -> SeatPanelPainter.paint(panel, graphics, minecraft.font, inputs));
            } else {
                // A private sheet is frames and noise to a bystander; the noise moves, so it repaints at the
                // textures' own animation cap, never with a value.
                long seed = reduced ? 0L : noise / 6;
                TEXTURES.paintIfDue(panel, (int) seed * 31 + panel.ordinal(), !reduced, now,
                        graphics -> SeatPanelPainter.paintShapeOnly(panel, graphics, seed));
            }
        }

        PoseStack poses = context.matrixStack();
        Matrix4f view = new Matrix4f(poses.last().pose());
        SeatHoloRenderer.Draw draw = new SeatHoloRenderer.Draw(frame, chair.shipToWorld(), camera.x, camera.y,
                camera.z, view);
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
                SeatHoloRenderer.drawSheet(draw, TEXTURES, panel, sheet, look, accessibility);
            }
            SeatHoloRenderer.drawLenses(draw, look);
            SeatHoloRenderer.drawRing(draw, look);
            SeatHoloRenderer.drawGlobe(draw, look, globe, accessibility, reduced ? 0.0 : now / 1000.0);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /** The nearest chair someone else sits in, within the read radius of the camera. */
    private static Optional<Occupied> nearest(ClientLevel level, Player self, Vec3 camera) {
        Occupied best = null;
        double bestDistance = READ_RADIUS_METRES * READ_RADIUS_METRES;
        for (Player other : level.players()) {
            if (other == self || !(other.getVehicle() instanceof VoidcraftSeatEntity seat)) {
                continue;
            }
            BlockPos chair = seat.blockPosition();
            BlockState state = level.getBlockState(chair);
            if (!(state.getBlock() instanceof CommandSeatBlock)) {
                continue;
            }
            Optional<Long> ship = VsClientShipTransforms.shipOwningPlacedBlock(level, chair);
            if (ship.isEmpty()) {
                continue;
            }
            Matrix4dc shipToWorld = VsClientShipTransforms.renderShipToWorld(level, ship.get()).orElse(null);
            if (shipToWorld == null) {
                continue;
            }
            Vector3d at = shipToWorld.transformPosition(new Vector3d(chair.getX() + 0.5, chair.getY() + 1.0,
                    chair.getZ() + 0.5));
            double distance = at.distanceSquared(camera.x, camera.y, camera.z);
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = new Occupied(chair, state.getValue(CommandSeatBlock.FACING), ship.get(), shipToWorld);
            }
        }
        return Optional.ofNullable(best);
    }

    /** What the shared sheets show, from this viewer's own picture of that ship. */
    private static SeatPanelPainter.Inputs inputs(Occupied chair, Optional<TacticalPictureProjection> picture,
            Vec3 camera, AccessibilityConfig accessibility) {
        Optional<ScienceProjection> report = picture.map(TacticalPictureProjection::picture);
        SeatHudModel.OwnShip own = SeatHudModel.ownShip(Optional.empty(), Optional.empty(), OptionalInt.empty(),
                word -> new SeatHudModel.Pips(0, 0, 0));
        LockTracker locks = TacticalPictureClientState.locks();
        List<Readout> readouts = new ArrayList<>(locks.size());
        int live = 0;
        for (int index = 0; index < locks.size(); index++) {
            Readout readout = locks.track(index).readout();
            readouts.add(readout);
            if (readout.state() != dev.voidcraft.model.lock.LockState.RELEASED) {
                live++;
            }
        }
        TargetStatus target = TargetStatus.of(report, picture.isPresent() ? readouts : List.of(),
                Optional.of(new TargetStatus.Viewpoint(camera.x, camera.y, camera.z, false, 0, 0, 0)),
                TacticalPictureClientState.ticksSincePicture());
        List<OverlayContact> contacts = report.map(r -> OverlayContacts.of(r).contacts()).orElse(List.of());
        List<SeatHudModel.ContactRow> rows = SeatHudModel.contacts(contacts, camera.x, camera.y, camera.z);
        Optional<SeatHudModel.Band> size = contacts.stream().filter(OverlayContact::selected)
                .filter(OverlayContact::sized).findFirst()
                .map(contact -> new SeatHudModel.Band(contact.sizeBucket(), contact.sizeBucketCount()));
        Optional<ShipAlertPresentation.Frame> alerts = ShipAlertClientState.display(chair.ship(), 2)
                .map(display -> ALERTS.frame(display, accessibility, ShipAlertClientState.tick()));
        Optional<String> interference = report.map(r -> r.interference().name());
        return new SeatPanelPainter.Inputs(own, target, rows, size, Optional.empty(), Optional.empty(),
                index -> OptionalInt.empty(), 0L, SeatMode.COMBAT, alerts, picture.isPresent() ? live : 0,
                interference, accessibility);
    }
}
