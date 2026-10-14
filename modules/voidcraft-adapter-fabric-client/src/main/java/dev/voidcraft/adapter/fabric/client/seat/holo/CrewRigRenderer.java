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
 * <p><b>Every value is this viewer's own.</b> What the SHARED projections show comes from this player's own copy of
 * the ship's bridge picture (ADR-0066). The server sends it through a chair only on a ship that already shows it on a
 * live screen, and only to someone aboard within six metres of the occupied chair. That is the same picture the
 * screen shows, so a chair narrows an entitlement and never opens one: on a hull with no screen, such as the
 * Halcyon, a bystander sees the chair's frames and no values at all. The radar globe and the target read-out are
 * painted from it. The PRIVATE projections, the two focus displays, are drawn as frames and noise, never a value. The
 * own-ship sheet's shield, power, plant and hull figures are this viewer's own crew status for that ship (ADR-0127
 * Amendment 3), which the server sends the same chair readers, in a match only her crew; without one it reads NO
 * FEED rather than borrowing anyone's. Unlike the picture, the crew status is an entitlement the chair opens: counts
 * only, never where anything is. The status strip lights the COMBAT tab whatever the occupant's focus
 * is, because a bystander is not told it: that tab is a known inaccuracy of version 1, not the occupant's focus.
 *
 * <p><b>Bounded.</b> At most one other chair is drawn: the nearest occupied one within
 * {@link #READ_RADIUS_METRES} of the player's feet (the server's own measure), and only while the viewer is not
 * seated themselves. A nearer chair takes over only when it is {@link #SWITCH_METRES} nearer, so a player between
 * two does not flicker between them. The shared sheets repaint when their own content changes and the private ones'
 * noise at the textures' animation cap, the stalest first within the per-frame budget, into a texture set of their
 * own; nothing is drawn beyond that radius. The radar globe and ranges are measured from the viewer's camera, not the
 * chair: at sensor ranges the difference is under a pixel.
 */
public final class CrewRigRenderer {

    /** The server's read radius for a chair's picture: the contract's own constant, so the two cannot drift. */
    public static final double READ_RADIUS_METRES = TacticalPictureProjection.CHAIR_READ_RADIUS_METRES;
    /** How much nearer another occupied chair must be to take over from the one drawn. */
    static final double SWITCH_METRES = 0.5;

    private static final RigPanel[] SHEETS = {RigPanel.STATUS, RigPanel.OWN_SHIP, RigPanel.TARGET,
        RigPanel.LEFT_MFD, RigPanel.RIGHT_MFD};
    private static final HoloRigLifecycle LIFECYCLE = new HoloRigLifecycle();
    private static final SeatPanelTextures TEXTURES = new SeatPanelTextures();
    private static final ShipAlertPresentation ALERTS = new ShipAlertPresentation();
    private static final RigPanel[] PAINT_ORDER = new RigPanel[SHEETS.length];
    private static Occupied shown;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("voidcraft/crew-rig");
    /** {@code -Dvoidcraft.bridgeDiagnostics=true} raises the drawn-chair line from DEBUG to INFO. */
    private static final boolean VERBOSE = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    private static String lastLogged = "";
    private static long noise;

    private CrewRigRenderer() {
    }

    /** Registers the pass. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(CrewRigRenderer::render);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(CrewRigRenderer::close));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null && shown != null) {
                close();
            }
        });
    }

    private static void close() {
        TEXTURES.close();
        shown = null;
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
                : nearest(level, minecraft.player, shown);
        if (nearest.isPresent()) {
            // The shared sheets show the ship's picture, whichever of her chairs they hang on: only another ship's
            // chair repaints them.
            if (shown != null && shown.ship() != nearest.get().ship()) {
                TEXTURES.invalidate();
            }
            shown = nearest.get();
        }
        LIFECYCLE.update(nearest.isPresent(), now, reduced, accessibility.flashReduced());
        if (!LIFECYCLE.visible() || shown == null) {
            return;
        }
        // While the rig folds away the chair it was drawn on is drawn on, where its ship is now.
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, shown.ship());
        if (transform.isEmpty()) {
            return;
        }
        Occupied chair = new Occupied(shown.chair(), shown.facing(), shown.ship(), transform.get());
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
        logDrawn(chair, picture, contacts.size());

        TEXTURES.beginFrame();
        noise++;
        int due = 0;
        for (int order = 0; order < SHEETS.length; order++) {
            if (LIFECYCLE.sheet(look, order, now, reduced).content() > 0.0) {
                PAINT_ORDER[due++] = SHEETS[order];
            }
        }
        // The stalest first, so a sheet whose content changes every frame cannot starve the others of the budget.
        TEXTURES.stalestFirst(PAINT_ORDER, due);
        for (int index = 0; index < due; index++) {
            RigPanel panel = PAINT_ORDER[index];
            if (panel.shared()) {
                TEXTURES.paintIfDue(panel, sheetHash(panel, inputs) * 31 + panel.ordinal(), false, now,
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
            SeatHoloRenderer.drawBeams(draw, look);
            SeatHoloRenderer.drawGlobe(draw, look, globe, accessibility, reduced ? 0.0 : now / 1000.0);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * The nearest chair someone else sits in, within the read radius of the player's feet, measured to the chair
     * cell's centre as the server measures it. The chair already drawn is kept unless another is
     * {@link #SWITCH_METRES} nearer.
     */
    private static Optional<Occupied> nearest(ClientLevel level, Player self, Occupied current) {
        Vec3 feet = self.position();
        Occupied best = null;
        double bestDistance = Double.MAX_VALUE;
        double currentDistance = Double.MAX_VALUE;
        Occupied kept = null;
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
            Optional<Matrix4dc> shipToWorld = VsClientShipTransforms.renderShipToWorld(level, ship.get());
            if (shipToWorld.isEmpty()) {
                continue;
            }
            Vector3d at = shipToWorld.get().transformPosition(new Vector3d(chair.getX() + 0.5, chair.getY() + 0.5,
                    chair.getZ() + 0.5));
            double distance = Math.sqrt(at.distanceSquared(feet.x, feet.y, feet.z));
            if (distance > READ_RADIUS_METRES) {
                continue;
            }
            Occupied candidate = new Occupied(chair, state.getValue(CommandSeatBlock.FACING), ship.get(),
                    shipToWorld.get());
            if (current != null && chair.equals(current.chair()) && ship.get() == current.ship()) {
                currentDistance = distance;
                kept = candidate;
            }
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        if (kept != null && bestDistance > currentDistance - SWITCH_METRES) {
            return Optional.of(kept);
        }
        return Optional.ofNullable(best);
    }

    /**
     * What one shared sheet's content depends on. The own-ship glass only its crew status; the status strip only its
     * alerts; the target glass everything in the picture.
     */
    private static int sheetHash(RigPanel panel, SeatPanelPainter.Inputs inputs) {
        return switch (panel) {
            case OWN_SHIP -> java.util.Objects.hash(inputs.own(), inputs.accessibility());
            case STATUS -> java.util.Objects.hash(inputs.alerts(), inputs.accessibility());
            default -> inputs.contentHash();
        };
    }

    /**
     * One line each time what is drawn changes: which chair, of which ship, and whether this viewer's own picture of
     * that ship is manned and how many contacts it holds, and whether it holds a crew status for her. What a live check
     * reads to show the bystander's sheets are filled from their own feeds, and empty where they hold none.
     */
    private static void logDrawn(Occupied chair, Optional<TacticalPictureProjection> picture, int contacts) {
        String line = "crew rig: drawing the chair at " + chair.chair().toShortString() + " of ship " + chair.ship()
                + ", own picture " + (picture.isPresent() ? "manned, " + contacts + " contacts" : "none")
                + ", crew status " + dev.voidcraft.adapter.fabric.client.systems.CrewStatusClientState
                        .status(chair.ship()).map(status -> "held").orElse("none");
        if (line.equals(lastLogged)) {
            return;
        }
        lastLogged = line;
        if (VERBOSE) {
            LOG.info(line);
        } else {
            LOG.debug(line);
        }
    }

    /** What the shared sheets show, from this viewer's own picture of that ship. */
    private static SeatPanelPainter.Inputs inputs(Occupied chair, Optional<TacticalPictureProjection> picture,
            Vec3 camera, AccessibilityConfig accessibility) {
        Optional<ScienceProjection> report = picture.map(TacticalPictureProjection::picture);
        // ADR-0127 Amendment 3: the own-ship glass from the crew status sent to this viewer, NO FEED without one.
        SeatHudModel.OwnShip own = dev.voidcraft.adapter.fabric.client.systems.CrewStatusClientState
                .status(chair.ship()).map(SeatHudModel::ownShip)
                .orElseGet(() -> SeatHudModel.ownShip(Optional.empty(), Optional.empty(), OptionalInt.empty(),
                        word -> new SeatHudModel.Pips(0, 0, 0)));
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
