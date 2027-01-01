package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Focus;
import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngageAllWords;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetChannel;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.render.PlayerViewFov;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.client.alert.ShipAlertBoard;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalBanksPresentation;
import dev.voidcraft.client.tactical.TacticalConsolePresentation;
import dev.voidcraft.client.tactical.TacticalSection;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.client.tactical.holo.ContactTrails;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.HoloPage;
import dev.voidcraft.client.tactical.holo.HoloRotation;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.client.tactical.holo.TacticalLayoutMode;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.client.tactical.holo.WeaponsBoard;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.lwjgl.glfw.GLFW;

/**
 * The Tactical console as a hologram (Issue #505, ADR-0135 Amendment 3): the whole window, six pages, every key a
 * classic Tactical key under its own button id.
 *
 * <p>It replaces {@link TacticalConsoleScreen} as the screen a Tactical console opens, and that screen stays one key
 * away for a release ({@link TacticalLayoutMode}). Like it, this class gathers and wires and decides nothing: what it
 * shows is this seat's own Science report, locks, bridge readout, readiness report and fire results, folded by the
 * presentations the classic console already draws from, and every command it sends is a button id through the same
 * station pipeline. Choosing a page, a weapon family or a camera, orbiting, zooming and looking around send nothing
 * of their own.
 *
 * <ul>
 *   <li><b>Battlespace</b> ({@link HoloBattlespace}): the 3D holotank, the seat's own ship and banks beside it, the
 *       target card and the contact stack.</li>
 *   <li><b>Target</b> ({@link HoloTargetPage}): the designated contact as a solid hologram in its shield shell.</li>
 *   <li><b>Weapons</b> ({@link HoloWeaponsPage}): the fire control board.</li>
 *   <li><b>Defense</b> ({@link HoloDefensePage}): the ship inside her six shield faces.</li>
 *   <li><b>View</b> ({@link HoloViewPage}): the view out, with the reticle.</li>
 * </ul>
 */
public final class TacticalHoloScreen extends AbstractContainerScreen<TacticalConsoleMenu> implements FocusSurface {

    /** How long the console takes to boot, milliseconds. */
    static final long BOOT_MS = 2_300;
    private final BridgeTactical bridge = new BridgeTactical(this);
    private TacticalFleetLinks.View fleet = TacticalFleetLinks.View.EMPTY;
    private long fleetAt;

    public static void registerFleet() {
        ClientPlayNetworking.registerGlobalReceiver(TacticalFleetChannel.CHANNEL, (client, handler, buf, sender) -> {
            if (buf.readableBytes() < 27 || buf.readableBytes() > 163) {
                return;
            }
            int menuId = buf.readInt();
            var report = TacticalFleetChannel.read(buf);
            client.execute(() -> {
                if (client.screen instanceof TacticalHoloScreen screen && screen.menu.containerId == menuId
                        && client.getConnection() == handler) {
                    screen.fleet = report;
                    screen.fleetAt = Util.getMillis();
                }
            });
        });
    }

    String vesselName() {
        return bound() ? menu.vesselName() : "";
    }

    TacticalFleetLinks.View fleet() {
        return bound() && Util.getMillis() - fleetAt < 10000 ? fleet : TacticalFleetLinks.View.EMPTY;
    }

    boolean fleetOrder(TacticalFleetLinks.Action action, long who, long target, int reply) {
        if (!bound() || legacy || !ClientPlayNetworking.canSend(TacticalFleetChannel.CHANNEL)) {
            return false;
        }
        var packet = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        packet.writeInt(menu.containerId);
        packet.writeByte(action.ordinal());
        packet.writeLong(who);
        packet.writeLong(target);
        packet.writeInt(reply);
        ClientPlayNetworking.send(TacticalFleetChannel.CHANNEL, packet);
        return true;
    }
    /** Only the current Tactical station has its own quiet mix. */
    public static boolean quietTable(net.minecraft.client.gui.screens.Screen screen) {
        return screen instanceof TacticalHoloScreen tactical && !tactical.legacy;
    }

    /** The same opaque fill used by render, never the optical feed or the previous console. */
    public static boolean coversTerrain(net.minecraft.client.gui.screens.Screen screen,
            boolean secondary, boolean overlay) {
        return TacticalLens.coversTerrain(page, quietTable(screen), secondary, overlay);
    }

    private boolean legacy;

    void openClassic() {
        legacy = true;
        show(HoloPage.TARGET);
    }

    void designate(long token) {
        if (!legacy) {
            bridge.selecting(token, Util.getMillis());
        }
        var packet = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        packet.writeInt(menu.containerId);
        packet.writeLong(token);
        packet.writeInt(0);
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                dev.voidcraft.adapter.fabric.bridge.TargetSetPacket.CHANNEL, packet);
    }


    /** The page and the weapon family last shown: kept for the session, so reopening the console returns to them. */
    private static HoloPage page = HoloPage.TARGET;
    private static WeaponFamily family = WeaponFamily.PHASERS;

    /** The holotank's camera, the reticle's tank.motion, the tank.trails and the fire results' effects. */
    final HoloTank tank = new HoloTank();
    private final long openedAt = Util.getMillis();
    private long pageAt = openedAt;

    /** The Weapons and Defense pages' cameras. */
    double ownZoom = 1;
    double defenseYaw = 0.8;
    double defensePitch = 0.35;
    double targetYaw = 0.68;
    double targetPitch = 0.35;
    double targetZoom = 1.0;
    double panX;
    double panY;
    double cut = 1.0;
    int tab;
    long confirmToken = -1;
    long confirmUntil;
    boolean slicing;
    boolean trackView;
    boolean boxMode;
    double dragStartX;
    double dragStartY;
    long dragToken;
    int lastPick = -1;
    long pickAt;
    long framedToken = -1;
    dev.voidcraft.model.targeting.AimSpec framedAim;
    dev.voidcraft.client.tactical.holo.TargetFrame goal;
    long focusAt;
    double fromYaw;
    double fromPitch;
    double fromZoom;
    long pickToken;
    dev.voidcraft.model.targeting.HullArea picked;

    /** The waves crossing the seat's own shield shell and the target's, and when its hull was last struck. */
    final List<HoloSolids.Ripple> ownRipples = new ArrayList<>();
    private final int[] chargeHeld = new int[6];
    private boolean chargesKnown;

    /** The View page's magnification. */
    int zoom = ViewZoom.minimum();

    private ScienceProjection decoded;
    private OverlayContacts contacts = OverlayContacts.EMPTY;
    private ScienceProjection shipDecoded;
    private OverlayContacts shipContacts = OverlayContacts.EMPTY;
    /** The ship's target last followed, and this seat's own contact found for it, so the match holds frame to frame. */
    private long followedShipTarget = ReticleMotion.NONE;
    private dev.voidcraft.model.sensor.ContactToken followedOwn;
    private TacticalHoloFrame frame;
    boolean dragging;
    private final Set<Integer> held = new HashSet<>();
    private final ShipAlertPresentation alerts = new ShipAlertPresentation();

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public TacticalHoloScreen(TacticalConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.tactical_console.title"));
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        this.imageWidth = width;
        this.imageHeight = height;
        super.init();
        if (!initialised) {
            initialised = true;
            if (!swapping) {
                // Opened afresh, not by a swap: an H released while no console was open is not still down.
                swapKeyDown = false;
                page = HoloPage.TARGET;
            }
            swapping = false;
            HoloWeaponsPage.reset();
            long ship = minecraft == null || minecraft.player == null ? Long.MIN_VALUE
                    : ClientShips.engine().shipCarrying(minecraft.player).orElse(Long.MIN_VALUE);
            if (ship != lastShip) {
                // Another ship: her cameras, their turn and the glide start afresh.
                lastShip = ship;
                HoloExteriorView.reset();
            }
            // Opened on the View page: it glides onto the target and takes its zoom, as opening the tab does.
            if (page == HoloPage.VIEW) {
                HoloExteriorView.startFollow();
            }
            PlayerViewFov.zoom(page == HoloPage.VIEW ? zoom : ViewZoom.minimum());
        }
    }

    /** The ship the console was last opened on, so another ship's camera state is not carried over. */
    private static long lastShip = Long.MIN_VALUE;
    /** Whether H is down: a held key swaps the consoles once, not at the key's repeat rate. */
    static boolean swapKeyDown;
    /** Set by a swap from the classic console, so the screen it opens knows H is genuinely still down. */
    static boolean swapping;
    private boolean initialised;
    /** When each of her own faces' charge last fell and last rose, kept on every page. */
    final long[] faceFellAt = new long[6];
    final long[] faceRoseAt = new long[6];

    /** @return the page showing */
    public static HoloPage page() {
        return page;
    }

    /**
     * Shows a page.
     *
     * @param shown the page
     */
    public void show(HoloPage shown) {
        if (page != shown) {
            if (page == HoloPage.VIEW || page == HoloPage.TARGET || page == HoloPage.FLEET) {
                HoloExteriorView.leave();
            }
            page = shown;
            pageAt = Util.getMillis();
            if (page == HoloPage.VIEW) {
                HoloExteriorView.startFollow();
            }
        }
        PlayerViewFov.zoom(page == HoloPage.VIEW ? zoom : ViewZoom.minimum());
    }

    /** @return the weapon family the fire control board shows */
    static WeaponFamily family() {
        return family;
    }

    static void family(WeaponFamily chosen) {
        family = chosen;
    }

    /**
     * @return whether the open screen is this console on its View page, when the game's hotbar, crosshair, action bar
     *     and chat step aside (GuiTacticalViewMixin, ChatComponentTacticalViewMixin)
     */
    public static boolean showsView(net.minecraft.client.gui.screens.Screen screen) {
        return screen instanceof TacticalHoloScreen && page == HoloPage.VIEW;
    }

    void fireFamily(dev.voidcraft.model.firecontrol.BankFamily family) {
        if (!bound() || frame == null || !frame.seatDesignates() || frame.foreignTarget) {
            return;
        }
        var packet = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        packet.writeInt(menu.containerId);
        packet.writeLong(frame.designated.token().value());
        packet.writeByte(dev.voidcraft.adapter.fabric.bridge.TacticalGunPacket.key(family));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                dev.voidcraft.adapter.fabric.bridge.TacticalGunPacket.CHANNEL, packet);
    }

    void submitSet(long token, int bits) {
        submitSet(token, bits, null);
    }

    void submitSet(long token, int bits, dev.voidcraft.model.targeting.AimSpec.Salvo picks) {
        if (frame == null || !frame.seatDesignates() || frame.designated.token().value() != token) {
            return;
        }
        if (bits == 0) {
            send(dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons.CENTRE);
            return;
        }
        var packet = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        packet.writeInt(menu.containerId);
        packet.writeLong(token);
        packet.writeInt(bits);
        if (picks != null) {
            packet.writeLong(picks.picks());
            if ((picks.upper() | picks.tail()) != 0) {
                packet.writeLong(picks.upper());
                packet.writeShort((int) picks.tail());
            }
        }
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                dev.voidcraft.adapter.fabric.bridge.TargetSetPacket.CHANNEL, packet);
    }

    void send(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
            if (!legacy && buttonId == BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT) {
                bridge.selecting(0, Util.getMillis());
            }
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        }
    }

    EngageAllWords.Status engage() {
        return EngageAllWords.read(index -> menu.status(BridgeStationBlockEntity.TAC_IDX_ENGAGE + index), 0);
    }

    boolean bound() {
        return menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
    }

    boolean nullstarAuto() {
        return menu.status(BridgeStationBlockEntity.TAC_IDX_NULLSTAR_AUTO) != 0;
    }

    /** The ship's fire-control arrays: how many and the mode they share (ADR-0192). */
    dev.voidcraft.adapter.fabric.bridge.FireControlStatusWord fireControl() {
        return dev.voidcraft.adapter.fabric.bridge.FireControlStatusWord.decode(
                menu.status(BridgeStationBlockEntity.TAC_IDX_FIRE_CONTROL));
    }

    // ------------------------------------------------------------------------------------------ frame

    /**
     * While this seat designates nothing and the ship's Tactical seat has a target (ENGAGE ALL fighting from its own
     * seat, or a crewmate at another Tactical console), the console shows that target, as the main viewscreen does
     * (ADR-0066), titled as the ship's: its lock, range, rate, shield and hull from the ship's picture this client is
     * already sent, and, when this seat holds the same hull, this seat's own number and disclosed shell for it
     * (ADR-0135 Amendment 3 B9). Every key still acts for this seat alone.
     */
    private void followShipTarget(TacticalHoloFrame f, Optional<TargetStatus.Viewpoint> eye) {
        Optional<ScienceProjection> picture = ClientHoloFrame.shipPicture(f.ship);
        ScienceProjection current = picture.orElse(null);
        if (current != shipDecoded) {
            shipDecoded = current;
            shipContacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
        }
        OverlayContact target = null;
        for (OverlayContact contact : shipContacts.contacts()) {
            if (contact.selected()) {
                target = contact;
            }
        }
        if (target == null) {
            followedShipTarget = ReticleMotion.NONE;
            followedOwn = null;
            return;
        }
        if (target.token().value() != followedShipTarget) {
            followedShipTarget = target.token().value();
            followedOwn = null;
        }
        LockTracker shipLocks = dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState.locks();
        List<Readout> readouts = new ArrayList<>(shipLocks.size());
        f.lock = target.lock().orElse(LockState.UNLOCKED);
        f.lockProgress = target.lockProgressPermille() / 1000.0;
        for (int index = 0; index < shipLocks.size(); index++) {
            LockTracker.Track track = shipLocks.track(index);
            readouts.add(track.readout());
            if (track.readout().contact().equals(target.token()) && f.lock == LockState.ACQUIRING) {
                f.lockProgress = Math.max(0.0, Math.min(1.0, track.shownProgress()));
            }
        }
        f.target = TargetPageModel.of(picture, readouts, eye,
                dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState.ticksSincePicture());
        Optional<OverlayContact> own = dev.voidcraft.client.hud.SameContact.in(contacts, target, followedOwn);
        followedOwn = own.map(OverlayContact::token).orElse(null);
        f.designated = own.orElse(target);
        f.shipTarget = true;
        f.foreignTarget = own.isEmpty();
    }

    private TacticalHoloFrame gather(GuiGraphics graphics, int mouseX, int mouseY) {
        Window window = minecraft.getWindow();
        TacticalHoloFrame f = new TacticalHoloFrame();
        f.layout = HoloLayout.of(window.getWidth(), window.getHeight(), window.getGuiScale());
        f.pen = new HoloPen(graphics, font, f.layout.unit(), window.getGuiScale());
        f.nowMs = Util.getMillis();
        f.config = AccessibilityHolder.get();
        double toUnits = window.getGuiScale() / f.layout.unit();
        f.mouseX = mouseX * toUnits;
        f.mouseY = mouseY * toUnits;
        f.boot = f.config.motionReduced() ? 1.0 : Math.min(1.0, (f.nowMs - openedAt) / (double) BOOT_MS);
        f.send = this::send;
        f.motion = tank.motion;
        f.trails = tank.trails;
        f.ownRipples = ownRipples;
        f.science = ScienceClientState.current();
        ScienceProjection current = f.science.orElse(null);
        if (current != decoded) {
            decoded = current;
            contacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
            tank.trails.observe(contacts);
        }
        f.contacts = contacts;
        f.locks = ScienceClientState.locks();
        List<Readout> readouts = new ArrayList<>(f.locks.size());
        for (int index = 0; index < f.locks.size(); index++) {
            readouts.add(f.locks.track(index).readout());
        }
        f.readouts = readouts;
        f.reportHeldTicks = ScienceClientState.ticksSinceReport();
        f.ship = minecraft.player == null ? Optional.empty() : ClientShips.engine().shipCarrying(minecraft.player);
        f.readout = f.ship.flatMap(BridgeReadoutClientState::readout).filter(BridgeReadoutProjection::available);
        f.readiness = f.ship.flatMap(TacticalReadinessClientState::report);
        Optional<ViewPose> pose = CameraViewPose.of(minecraft, f.layout.width(), f.layout.height());
        Optional<TargetStatus.Viewpoint> eye = pose.map(p -> new TargetStatus.Viewpoint(p.eyeX(), p.eyeY(), p.eyeZ(),
                p.observerVelocityKnown(), p.observerVelocityX(), p.observerVelocityY(), p.observerVelocityZ()));
        f.status = TargetStatus.of(f.science, readouts, eye, f.reportHeldTicks);
        f.target = TargetPageModel.of(f.science, readouts, eye, f.reportHeldTicks);
        f.latest = f.ship.flatMap(FireResultClientState::latest);
        long tick = ScienceClientState.tick();
        f.feedback = FireFeedbackPresentation.lineOf(f.latest,
                f.ship.map(id -> FireResultClientState.ageOfLatest(id, tick)).orElse(0L));
        f.banks = TacticalBanksPresentation.viewOf(f.readiness, f.ship.flatMap(FireResultClientState::salvo), f.latest,
                f.feedback, f.status);
        f.board = WeaponsBoard.of(f.readiness, f.banks, family);
        f.combat = TacticalConsolePresentation.viewOf(f.science, readouts, f.readout, f.readiness);
        ownShip(minecraft, f);
        for (OverlayContact contact : contacts.contacts()) {
            if (contact.selected()) {
                f.designated = contact;
                f.lock = contact.lock().orElse(LockState.UNLOCKED);
                f.lockProgress = contact.lockProgressPermille() / 1000.0;
            }
        }
        for (int index = 0; index < f.locks.size(); index++) {
            LockTracker.Track track = f.locks.track(index);
            if (f.designated != null && track.readout().contact().equals(f.designated.token())
                    && f.lock == LockState.ACQUIRING) {
                // The lock component's own eased progress, so the rings close as its meter fills.
                f.lockProgress = Math.max(0.0, Math.min(1.0, track.shownProgress()));
            }
        }
        if (f.designated == null) {
            followShipTarget(f, eye);
        }
        long token = f.designatedToken();
        Set<ReticleMotion.Cue> cues = tank.motion.update(token, f.lock, f.nowMs);
        if (cues.contains(ReticleMotion.Cue.DESIGNATED) && f.designated != null && f.designated.positioned()) {
            tank.swing(f);
        }
        effects(f);
        return f;
    }

    /**
     * Where the seat's own ship is and how she lies, from the transform this client renders her with.
     *
     * @param minecraft the client
     * @param f the frame, whose {@code ship} is already set
     */
    static void ownShip(Minecraft minecraft, TacticalHoloFrame f) {
        ClientLevel level = minecraft.level;
        if (minecraft.player != null) {
            f.ownX = minecraft.player.getX();
            f.ownY = minecraft.player.getEyeY();
            f.ownZ = minecraft.player.getZ();
        }
        if (level == null || f.ship.isEmpty()) {
            return;
        }
        long id = f.ship.get();
        f.own = OwnShipHull.of(level, id);
        Optional<Matrix4dc> transform = ClientShips.engine().renderShipToWorld(level, id);
        Optional<BlockRegion> extent = ClientShips.engine().blockExtent(level, id);
        if (transform.isEmpty() || extent.isEmpty()) {
            return;
        }
        Matrix4dc m = transform.get();
        BlockRegion box = extent.get();
        Vector3d middle = m.transformPosition(new Vector3d((box.min().x() + box.max().x() + 1) / 2.0,
                (box.min().y() + box.max().y() + 1) / 2.0, (box.min().z() + box.max().z() + 1) / 2.0));
        f.ownX = middle.x;
        f.ownY = middle.y;
        f.ownZ = middle.z;
        f.ownRotation = HoloRotation.rowMajor(m.m00(), m.m10(), m.m20(), m.m01(), m.m11(), m.m21(), m.m02(),
                m.m12(), m.m22());
    }

    /**
     * What this seat's own reports say just happened, turned into what the holograms show: a wave across the face of
     * the seat's own shield whose charge fell, and across the target's shell or a flash of its hull when a fire
     * result says this seat's shot struck it.
     */
    private void effects(TacticalHoloFrame f) {
        ownRipples.removeIf(ripple -> f.nowMs - ripple.atMs() > HoloSolids.Ripple.LIFE_MS);
        f.readout.ifPresent(readout -> {
            for (var row : readout.tactical().regions()) {
                int face = row.region().ordinal();
                int charge = row.enabled() && !row.collapsed() ? row.chargePermille() : 0;
                if (chargesKnown && charge < chargeHeld[face] - 20) {
                    double[] axis = HoloDefensePage.AXES[face];
                    ownRipples.add(new HoloSolids.Ripple(axis[0], axis[1], axis[2], f.nowMs, 1.3));
                }
                if (chargesKnown && charge < chargeHeld[face] - 5) {
                    // A fall of more than half a percent: a hit, not a face settling back from an overcharge.
                    faceFellAt[face] = f.nowMs;
                } else if (chargesKnown && charge > chargeHeld[face]) {
                    faceRoseAt[face] = f.nowMs;
                }
                chargeHeld[face] = charge;
            }
            chargesKnown = true;
        });
        tank.observe(f);
    }

    // ------------------------------------------------------------------------------------------ render

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null) {
            return;
        }
        if (page != HoloPage.VIEW) {
            // The pages are instruments, not a view: the glass is solid, and nothing of the bridge shows through.
            graphics.fill(0, 0, width, height, 0xFF02070D);
            graphics.flush();
        }
        Focus focus = Gamepad.focus(this);
        TacticalHoloFrame f = gather(graphics, focus == null ? mouseX : focus.cx(),
                focus == null ? mouseY : focus.cy());
        frame = f;
        tank.ease(f);
        double scale = f.layout.unit() / minecraft.getWindow().getGuiScale();
        graphics.pose().pushPose();
        graphics.pose().scale((float) scale, (float) scale, 1.0f);
        try {
            if (!legacy) {
                f.latest = f.ship.flatMap(FireResultClientState::tacticalImpact);
                bridge.render(f, minecraft);
                return;
            }
            f.pen.alpha = Math.min(1.0, f.boot * 2.2);
            if (f.boot < 0.35 && !f.config.motionReduced() && !f.config.flashReduced() && (f.nowMs / 33) % 3 == 0) {
                // The glass flickers as it comes up.
                f.pen.alpha *= 0.5;
            }
            if (page != HoloPage.VIEW) {
                f.pen.program(f, BridgePrograms.SIGNAL);
                backdrop(f);
                f.pen.program(f, BridgePrograms.GLASS);
            }
            if (!bound()) {
                f.pen.text(Component.translatable("voidcraft.tactical.holo.unbound"), f.layout.width() / 2.0,
                        f.layout.height() / 2.0, HoloPen.AMBER, HoloPen.CENTRE);
            } else {
                switch (page) {
                    case BATTLESPACE -> HoloBattlespace.render(this, f);
                    case TARGET -> TargetDesk.render(this, f, minecraft);
                    case FLEET -> TargetDesk.fleet(this, f, minecraft);
                    case WEAPONS -> HoloWeaponsPage.render(this, f);
                    case DEFENSE -> HoloDefensePage.render(this, f);
                    case VIEW -> HoloViewPage.render(this, f, minecraft);
                    default -> throw new IllegalStateException("unhandled page " + page);
                }
            }
            f.pen.flushText();
            f.pen.program(f, BridgePrograms.GLASS);
            titleBar(f);
            commandBar(f);
            follow(f);
            f.pen.flushText();
            f.pen.program(f, null);
            dressing(f);
            f.pen.flushText();
        } finally {
            f.pen.reset();
            graphics.pose().popPose();
        }
        for (TacticalHoloFrame.Key key : f.keys) {
            if (key.tooltip() != null && key.box().holds(f.mouseX, f.mouseY)) {
                graphics.renderTooltip(font, key.tooltip(), mouseX, mouseY);
                break;
            }
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Everything is drawn by render: this console has no slots and no panel texture.
    }

    // ------------------------------------------------------------------------------------------ chrome

    private void titleBar(TacticalHoloFrame f) {
        HoloPen pen = f.pen;
        HoloLayout.Box bar = f.layout.bar();
        pen.normal();
        pen.rect(0, 0, bar.w(), bar.h(), 0x030A12, page == HoloPage.VIEW ? 0.55 : 0.82);
        pen.additive();
        pen.line(0, bar.h(), bar.w(), bar.h(), HoloPen.CYAN, 0.5);
        // The wordmark, large, and the ship's condition: its label dim, its value in its state's colour.
        Component wordmark = Component.translatable("voidcraft.tactical.holo.title");
        pen.title(wordmark, 8, (bar.h() - pen.titleHeight()) / 2.0, HoloPen.INK, HoloPen.LEFT);
        int x = 8 + pen.titleWidth(wordmark) + 14;
        double textY = (bar.h() - pen.captionHeight()) / 2.0;
        double valueY = (bar.h() - pen.lineHeight()) / 2.0;
        int limit = f.layout.tab(0, HoloPage.values().length).x() - 8;
        for (TacticalSection section : f.combat.sections()) {
            if (section.id() != TacticalSection.Id.ALERTS) {
                continue;
            }
            for (TacticalSection.Cell cell : section.cells()) {
                Component label = upper(TacticalConsolePanel.componentOf(cell.label()));
                Component value = upper(f.words(cell.value()));
                // The label a caption, its value at the data size: the ship's condition is read, not deciphered.
                int width = pen.captionWidth(label) + 6 + pen.width(value);
                if (x + width > limit) {
                    break;
                }
                pen.caption(label, x, textY, HoloPen.DIM, HoloPen.LEFT);
                pen.text(value, x + pen.captionWidth(label) + 6, valueY, f.rgbOf(cell.value()), HoloPen.LEFT);
                x += width + 14;
            }
        }
        HoloPage[] pages = HoloPage.values();
        for (int index = 0; index < pages.length; index++) {
            HoloPage each = pages[index];
            HoloLayout.Box tab = f.layout.tab(index, pages.length);
            f.key(tab, Component.translatable(each.nameKey()), HoloPen.CYAN, true,
                    each == page, () -> show(each),
                    Component.translatable("voidcraft.tactical.holo.page.tooltip",
                            Component.translatable(each.nameKey()), index + 1));
            f.hint(tab, "page_" + (index + 1));
        }
    }

    /** @return words in capitals, as the whole console words itself */
    static Component upper(Component words) {
        return Component.literal(words.getString().toUpperCase(java.util.Locale.ROOT));
    }

    private ShipAlertPresentation.Row newestAlert(TacticalHoloFrame f) {
        if (minecraft == null || minecraft.player == null) {
            return null;
        }
        Optional<ShipAlertBoard.Display> display = ClientShips.engine().shipCarrying(minecraft.player)
                .flatMap(ship -> ShipAlertClientState.display(ship, 1));
        if (display.isEmpty() || display.get().rows().isEmpty()) {
            return null;
        }
        ShipAlertPresentation.Frame shown = alerts.frame(display.get(), f.config, ShipAlertClientState.tick());
        return shown.rows().isEmpty() ? null : shown.rows().get(0);
    }

    /** The card of a follow through warp, over the command bar, while it is what matters. */
    private void follow(TacticalHoloFrame f) {
        WarpFollowReport report = WarpFollowLine.read(menu::status);
        if (bound() && WarpFollowLine.leads(report, engage().phase())) {
            WarpFollowLine.card(f, report);
        }
    }

    private void commandBar(TacticalHoloFrame f) {
        HoloPen pen = f.pen;
        HoloLayout.Box row = f.layout.commands();
        pen.panel(row.x(), row.y(), row.w(), row.h(), null, HoloPen.CYAN);
        // RELEASE acts on this seat's own designation: under the ship's target it would only take the console back.
        boolean has = f.seatDesignates();
        EngageAllWords.Status engage = engage();
        boolean engaged = engage.phase() != EngagementPhase.OFF;
        int count = 8;
        HoloLayout.Box[] at = new HoloLayout.Box[count];
        for (int index = 0; index < count; index++) {
            at[index] = f.layout.command(index, count);
        }
        f.command(at[0], Component.translatable("voidcraft.tactical.holo.key.next"),
                HoloPen.VIOLET, true, false, BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT,
                Component.translatable("voidcraft.tactical.designate_next.tooltip"));
        f.command(at[1], Component.translatable("voidcraft.tactical.holo.key.release"),
                HoloPen.CYAN, has, false, BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET,
                Component.translatable("voidcraft.tactical.release_target.tooltip"));
        f.command(at[2], Component.translatable("voidcraft.tactical.holo.key.fire_all"),
                HoloPen.AMBER, f.banks.fireAllBearing().enabled(), false, TacticalBankButtons.FIRE_ALL_BEARING,
                TacticalConsolePanel.componentOf(f.banks.fireAllBearing().tooltip()));
        f.command(at[3], Component.translatable("voidcraft.tactical.holo.key.salvo"),
                HoloPen.AMBER, f.banks.torpedoSalvo().enabled(), false, TacticalBankButtons.TORPEDO_SALVO,
                TacticalConsolePanel.componentOf(f.banks.torpedoSalvo().tooltip()));
        f.command(at[4], Component.translatable(engaged
                        ? TacticalConsoleScreen.DISENGAGE_KEY : TacticalConsoleScreen.ENGAGE_KEY),
                HoloPen.RED, true, engaged, BridgeStationBlockEntity.BUTTON_TACTICAL_ENGAGE_ALL,
                Component.translatable("voidcraft.tactical.holo.key.engage.tooltip"));
        if (page == HoloPage.VIEW) {
            // Which of her cameras the glass looks through; the wheel zooms the operator's own eyes as before.
            f.key(at[5], Component.translatable("voidcraft.tactical.holo.key.view_camera",
                    Component.translatable(HoloExteriorView.showing().nameKey())), HoloPen.CYAN, true,
                    HoloExteriorView.showing() != HoloExteriorView.Source.EYES,
                    () -> HoloExteriorView.next(menu::status),
                    Component.translatable("voidcraft.tactical.holo.key.view_camera.tooltip"));
        } else if (page != HoloPage.BATTLESPACE) {
            f.key(at[5], Component.translatable(HoloPage.VIEW.nameKey()), HoloPen.CYAN, true,
                    false, () -> show(HoloPage.VIEW), null);
        } else {
            f.key(at[5], Component.translatable("voidcraft.tactical.holo.key.camera." + tank.tankMode), HoloPen.CYAN,
                    page == HoloPage.BATTLESPACE, tank.tankMode != 0, () -> tank.tankMode = (tank.tankMode + 1) % 4,
                    Component.translatable("voidcraft.tactical.holo.key.camera.tooltip"));
        }
        f.key(at[6], Component.translatable("voidcraft.tactical.holo.key.classic"),
                HoloPen.DIM, true, false, this::classic,
                Component.translatable("voidcraft.tactical.holo.key.classic.tooltip"));
        f.key(at[7], Component.translatable("voidcraft.tactical.holo.key.leave"),
                HoloPen.DIM, true, false, this::onClose,
                Component.translatable("voidcraft.tactical.holo.key.leave.tooltip"));
        String[] hints = {"t", "r", "space", "g", "e", "c", "h", "escape"};
        for (int index = 0; index < count; index++) {
            if (!hints[index].isEmpty()) {
                f.hint(at[index], hints[index]);
            }
        }
        // The server's answer to this seat's newest press on the left (ADR-0067, ADR-0071); the newest of her alerts
        // this seat is told on the right, in its own colour, as every console's alert strip words it.
        Component answer = Component.translatable("voidcraft.tactical.holo.answer", upper(f.words(f.banks.salvo())));
        int half = (row.w() - 16) / 2;
        // Both at the data size: they are the console's feedback, the first words read after a press.
        double lineY = row.y() + 24 + (row.h() - 24 - pen.lineHeight()) / 2.0;
        pen.fitted(answer, row.x() + 8, lineY, half - 6, f.rgbOf(f.banks.salvo()), HoloPen.LEFT);
        ShipAlertPresentation.Row newest = newestAlert(f);
        if (newest != null) {
            Component text = upper(Component.translatable("voidcraft.tactical.holo.alert",
                    ShipAlertDrawing.rowText(newest)));
            pen.fitted(text, row.right() - 8, lineY, half - 6, newest.colorArgb() & 0xFFFFFF, HoloPen.RIGHT);
        }
    }

    /**
     * What lies behind every instrument page: a quiet field of stars that drifts, and a soft light behind the middle
     * of the glass, so the holograms hang in something and not on a flat black sheet.
     */
    private void backdrop(TacticalHoloFrame f) {
        HoloPen pen = f.pen;
        int w = f.layout.width();
        int h = f.layout.height();
        pen.additive();
        pen.bloom(w / 2.0, h * 0.48, w * 0.55, 0x0B3A5C, 0.5);
        pen.bloom(w * 0.2, h * 0.85, w * 0.35, 0x1A1440, 0.35);
        double drift = f.config.motionReduced() ? 0.0 : f.nowMs / 1000.0;
        for (int i = 0; i < 150; i++) {
            long seed = i * 0x9E3779B97F4A7C15L;
            double depth = 0.3 + ((seed >>> 20) & 0xFF) / 255.0 * 0.7;
            double x = (((seed >>> 32) & 0xFFFF) / 65535.0 * w + drift * depth * 1.6) % w;
            double y = ((seed >>> 48) & 0xFFFF) / 65535.0 * h;
            double twinkle = f.config.flashReduced() ? 1.0 : 0.75 + 0.25 * Math.sin(drift * (0.6 + depth) + i);
            double size = depth > 0.85 ? 1.2 : 0.7;
            pen.rect(x, y, x + size, y + size, depth > 0.6 ? HoloPen.INK : HoloPen.DIM, 0.55 * depth * twinkle);
        }
        pen.flush();
    }

    /** The boot's trace line, a page change's wipe, and the frame's pulse while the ship is critical. */
    private void dressing(TacticalHoloFrame f) {
        HoloPen pen = f.pen;
        pen.alpha = 1.0;
        pen.additive();
        int w = f.layout.width();
        int h = f.layout.height();
        // The glass: a dark edge round it, and a scanline on every other real pixel row.
        pen.normal();
        double edge = Math.min(w, h) * 0.12;
        pen.shade(0, 0, w, edge, 0x000000, 0.45, 0.45, 0.0, 0.0);
        pen.shade(0, h - edge, w, h, 0x000000, 0.0, 0.0, 0.45, 0.45);
        pen.shade(0, 0, edge, h, 0x000000, 0.45, 0.0, 0.0, 0.45);
        pen.shade(w - edge, 0, w, h, 0x000000, 0.0, 0.45, 0.45, 0.0);
        double row = 2.0 * pen.px;
        for (double y = 0; y < h; y += row) {
            pen.rect(0, y, w, y + pen.px, 0x000000, 0.055);
        }
        pen.additive();
        if (f.boot < 0.4) {
            double y = f.boot / 0.4 * h;
            pen.line(0, y, w, y, HoloPen.WHITE, 0.8, 1.2);
            pen.bloom(w / 2.0, y, w * 0.4, HoloPen.CYAN, 0.2);
        }
        long sincePage = f.nowMs - pageAt;
        if (sincePage < 220 && !f.config.motionReduced() && f.boot >= 1.0) {
            double k = sincePage / 220.0;
            // A page change washes the glass with light and a line runs down it.
            pen.rect(0, HoloLayout.BAR, w, h, HoloPen.CYAN, 0.12 * (1 - k));
            double y = HoloLayout.BAR + k * (h - HoloLayout.BAR - HoloLayout.COMMANDS);
            pen.line(0, y, w, y, HoloPen.INK, 1 - k, 1.0);
        }
        if (page == HoloPage.VIEW && !f.config.flashReduced()) {
            // She is hit: the view flashes red for half a second, as a face's charge falls.
            for (HoloSolids.Ripple ripple : f.ownRipples) {
                long age = f.nowMs - ripple.atMs();
                if (age >= 0 && age < 500) {
                    pen.rect(0, 0, w, h, HoloPen.RED, 0.18 * (1 - age / 500.0));
                    break;
                }
            }
        }
        if (menu.status(BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT) >= 2) {
            double pulse = f.config.flashReduced() ? 0.5 : 0.5 + 0.5 * Math.sin(f.nowMs / 160.0);
            pen.line(1, 1, w - 1, 1, HoloPen.RED, 0.35 + 0.4 * pulse, 2.0);
            pen.line(w - 1, 1, w - 1, h - 1, HoloPen.RED, 0.35 + 0.4 * pulse, 2.0);
            pen.line(w - 1, h - 1, 1, h - 1, HoloPen.RED, 0.35 + 0.4 * pulse, 2.0);
            pen.line(1, h - 1, 1, 1, HoloPen.RED, 0.35 + 0.4 * pulse, 2.0);
        }
    }

    private void zoom(int magnification) {
        zoom = magnification;
        PlayerViewFov.zoom(page == HoloPage.VIEW ? zoom : ViewZoom.minimum());
    }

    /** Opens the classic console in this one's place, on the same menu, for the rest of the session. */
    private void classic() {
        TacticalLayoutMode.choose(TacticalLayoutMode.CLASSIC);
        PlayerViewFov.zoom(ViewZoom.minimum());
        if (minecraft != null && minecraft.player != null) {
            minecraft.setScreen(new TacticalConsoleScreen(menu, minecraft.player.getInventory(), title));
        }
    }

    // ------------------------------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        TacticalHoloFrame f = frame;
        if (f == null || button != 0) {
            dragging = button == 1 && page == HoloPage.TARGET;
            return true;
        }
        double toUnits = minecraft.getWindow().getGuiScale() / f.layout.unit();
        double x = mouseX * toUnits;
        double y = mouseY * toUnits;
        for (int index = f.keys.size() - 1; index >= 0; index--) {
            TacticalHoloFrame.Key key = f.keys.get(index);
            if (key.box().holds(x, y)) {
                if (key.press() != null) {
                    if (!legacy) {
                        bridge.motion.press(key.box(), Util.getMillis());
                        bridge.beginOrder(key.box(), x, y);
                    }
                    key.press().run();
                }
                return true;
            }
        }
        dragStartX = x;
        dragStartY = y;
        dragToken = f.seatDesignates() ? f.designated.token().value() : -1;
        HoloLayout.Box table = legacy ? f.layout.hero() : bridge.tableBounds();
        if (page == HoloPage.TARGET && table.holds(x, y)
                && (legacy ? x >= table.right() - 18 : bridge.overCut(x, y))) {
            slicing = true;
            cut = legacy ? TargetDesk.cut(table, y) : bridge.cutAt(y);
        }
        // A press on no key belongs to the page: it orbits a hologram or looks around. It is consumed here, so the
        // container screen never reads it as a click outside its panel.
        dragging = true;
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        bridge.motion.release();
        if (!legacy && button == 0 && frame != null && minecraft != null && page == HoloPage.FLEET) {
            double unit = minecraft.getWindow().getGuiScale() / frame.layout.unit();
            bridge.dropOrder(mouseX * unit, mouseY * unit);
        }
        if (dragging && button == 0 && !slicing && page == HoloPage.TARGET && frame != null
                && minecraft != null && frame.seatDesignates() && dragToken == frame.designated.token().value()
                && (legacy ? frame.layout.hero() : bridge.tableBounds()).holds(dragStartX, dragStartY)) {
            double unit = minecraft.getWindow().getGuiScale() / frame.layout.unit();
            if (legacy) {
                TargetDesk.release(this, frame, mouseX * unit, mouseY * unit);
            } else {
                bridge.release(mouseX * unit, mouseY * unit);
            }
        }
        dragging = false;
        slicing = false;
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!dragging || minecraft == null) {
            return true;
        }
        double scale = minecraft.getWindow().getGuiScale();
        if (!legacy && (page == HoloPage.WEAPONS || page == HoloPage.DEFENSE)) {
            bridge.hand();
            double step = scale / (frame.layout.unit() * bridge.unit());
            defenseYaw -= dragX * step * .0125;
            defensePitch = Math.max(-.65, Math.min(1.4, defensePitch + dragY * step * .010));
            return true;
        }
        if (!legacy && bridge.dragCamera(dragX, dragY)) {
            return true;
        }
        switch (page) {
            case BATTLESPACE, FLEET -> {
                tank.tankMode = 0;
                tank.tankYaw += dragX * scale * 0.0035;
                tank.tankYawGoal = tank.tankYaw;
                tank.tankPitch = Math.max(0.08, Math.min(1.5, tank.tankPitch + dragY * scale * 0.003));
                tank.tankPitchGoal = tank.tankPitch;
            }
            case TARGET -> {
                goal = null;
                if (slicing && frame != null) {
                    double y = mouseY * scale / frame.layout.unit();
                    cut = legacy ? TargetDesk.cut(frame.layout.hero(), y) : bridge.cutAt(y);
                } else if (boxMode && button == 0) {
                    return true;
                } else if (button == 1) {
                    panX = Math.max(-100, Math.min(100, panX + dragX * scale / frame.layout.unit()));
                    panY = Math.max(-90, Math.min(90, panY + dragY * scale / frame.layout.unit()));
                } else {
                    if (legacy) {
                        targetYaw += dragX * scale * 0.004;
                        targetPitch = Math.max(-1.45, Math.min(1.45, targetPitch + dragY * scale * 0.004));
                    } else {
                        double step = scale / (frame.layout.unit() * bridge.unit());
                        targetYaw -= dragX * step * .0125;
                        targetPitch = Math.max(-.6, Math.min(1.45, targetPitch + dragY * step * .010));
                    }
                }
            }
            case WEAPONS -> {
                // The fire control board is a plan: there is nothing to orbit.
            }
            case DEFENSE -> {
                defenseYaw += dragX * scale * 0.0035;
                defensePitch = Math.max(-0.9, Math.min(1.4, defensePitch + dragY * scale * 0.003));
            }
            case VIEW -> {
                // Her exterior camera takes the drag while it is what shows: round the ship, or within its gimbal.
                if (HoloExteriorView.drag(HoloExteriorView.showing(), dragX * scale, dragY * scale)) {
                    return true;
                }
                HoloExteriorView.stopFollow();
                if (minecraft.player != null) {
                    // The player's own head, on the curve the game applies to a captured mouse (Issue #216).
                    double sensitivity = minecraft.options.sensitivity().get() * 0.6 + 0.2;
                    double perPixel = sensitivity * sensitivity * sensitivity * 8.0 / zoom;
                    double invert = minecraft.options.invertYMouse().get() ? -1.0 : 1.0;
                    minecraft.player.turn(dragX * scale * perPixel, dragY * scale * perPixel * invert);
                }
            }
            default -> {
            }
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!legacy && (page == HoloPage.WEAPONS || page == HoloPage.DEFENSE)) {
            bridge.hand();
            ownZoom = Math.max(.6, Math.min(7, ownZoom * Math.pow(1.14, delta)));
            return true;
        }
        if (!legacy && bridge.zoomCamera(delta)) {
            return true;
        }
        if (delta == 0.0) {
            return true;
        }
        if (page == HoloPage.VIEW && HoloExteriorView.showing() == HoloExteriorView.Source.CHASE) {
            HoloExteriorView.scroll(delta);
        } else if (page == HoloPage.VIEW) {
            zoom(delta > 0.0 ? ViewZoom.in(zoom) : ViewZoom.out(zoom));
        } else if (page == HoloPage.TARGET) {
            goal = null;
            targetZoom = Math.max(legacy ? .65 : .6, Math.min(legacy ? 4.2 : 7,
                    targetZoom * Math.pow(1.14, delta)));
        } else if (page == HoloPage.BATTLESPACE || !legacy && page == HoloPage.FLEET) {
            tank.tankZoomGoal = Math.max(0.6, Math.min(3.2, tank.tankZoomGoal * (delta > 0.0 ? 1.14 : 0.88)));
        } else if (page == HoloPage.WEAPONS) {
            HoloWeaponsPage.scroll(delta);
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!held.add(keyCode)) {
            // A held key repeats; a command key is one press.
            return keyCode != GLFW.GLFW_KEY_ESCAPE || super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (!legacy && bridge.shortcut(keyCode)) {
            return true;
        }
        HoloPage[] pages = HoloPage.values();
        if (page == HoloPage.TARGET && hasShiftDown() && keyCode >= GLFW.GLFW_KEY_1
                && keyCode <= GLFW.GLFW_KEY_5) {
            send(dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons.GROUP + keyCode - GLFW.GLFW_KEY_1);
            return true;
        }
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode < GLFW.GLFW_KEY_1 + pages.length) {
            show(pages[keyCode - GLFW.GLFW_KEY_1]);
            return true;
        }
        TacticalHoloFrame f = frame;
        switch (keyCode) {
            case GLFW.GLFW_KEY_T -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT);
            case GLFW.GLFW_KEY_R -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET);
            case GLFW.GLFW_KEY_SPACE -> {
                if (f != null && f.banks.fireAllBearing().enabled()) {
                    send(TacticalBankButtons.FIRE_ALL_BEARING);
                }
            }
            case GLFW.GLFW_KEY_G -> {
                if (f != null && f.banks.torpedoSalvo().enabled()) {
                    send(TacticalBankButtons.TORPEDO_SALVO);
                }
            }
            case GLFW.GLFW_KEY_E -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_ENGAGE_ALL);
            case GLFW.GLFW_KEY_V -> show(pages[(page.ordinal() + 1) % pages.length]);
            case GLFW.GLFW_KEY_C -> {
                if (!legacy && page == HoloPage.VIEW) {
                    bridge.cycleCamera();
                } else if (page == HoloPage.VIEW) {
                    HoloExteriorView.next(menu::status);
                } else if (page == HoloPage.BATTLESPACE) {
                    tank.tankMode = (tank.tankMode + 1) % 4;
                } else {
                    show(HoloPage.VIEW);
                }
            }
            case GLFW.GLFW_KEY_H -> {
                if (!swapKeyDown) {
                    swapKeyDown = true;
                    classic();
                }
            }
            default -> {
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
        }
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        held.remove(keyCode);
        if (keyCode == GLFW.GLFW_KEY_H) {
            swapKeyDown = false;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        // The zoom belongs to the View page: leaving the console gives the player their own eyes back.
        PlayerViewFov.zoom(ViewZoom.minimum());
        HoloExteriorView.leave();
        bridge.releaseSurfaces();
        super.removed();
    }

    /** Select the nearest disclosed echo within the playtest's staging tolerance. */
    public boolean harnessPickNear(double dx, double dz) {
        if (frame == null) {
            return false;
        }
        double best = 22;
        long chosen = 0;
        for (var echo : frame.contacts.contacts()) {
            if (echo.positioned()) {
                double distance = Math.hypot(echo.positionX() - frame.ownX - dx, echo.positionZ() - frame.ownZ - dz);
                if (distance < best) {
                    best = distance;
                    chosen = echo.token().value();
                }
            }
        }
        if (chosen > 0) {
            designate(chosen);
        }
        return chosen > 0;
    }

    /** Exercise a visible DEEP marker with a real mouse press, skipping markers covered by other controls. */
    public int harnessPickMarker() {
        var f = frame;
        if (f == null || minecraft == null || legacy || page != HoloPage.TARGET || tab != 2) {
            return -1;
        }
        double factor = f.layout.unit() / minecraft.getWindow().getGuiScale();
        var parts = TargetDesk.tableParts(f);
        for (int i = parts.size() - 1; i >= 16; i--) {
            var box = f.partBoxes[i];
            if (box == null || parts.get(i).hp() <= 0) {
                continue;
            }
            double x = box.x() + box.w() * .5, y = box.y() + box.h() * .5;
            for (int k = f.keys.size() - 1; k >= 0; k--) {
                var key = f.keys.get(k);
                if (key.box().holds(x, y)) {
                    if (key.box() == box && key.press() != null) {
                        mouseClicked(x * factor, y * factor, 0);
                        mouseReleased(x * factor, y * factor, 0);
                        return i;
                    }
                    break;
                }
            }
        }
        return -1;
    }

    /** Whether the returned order contains exactly the currently disclosed matching parts. */
    public boolean harnessMatchesLike(int selected) {
        if (frame == null || !frame.seatDesignates() || frame.science.isEmpty()) {
            return false;
        }
        var parts = TargetDesk.tableParts(frame);
        if (selected < 0 || selected >= parts.size() || !(TargetDesk.aim(frame) instanceof AimSpec.Salvo aim)) {
            return false;
        }
        var first = parts.get(selected);
        var expected = new java.util.BitSet();
        for (var part : parts) {
            if (part.type() == first.type() && part.function() == first.function()) {
                expected.set(part.index());
            }
        }
        return aim.selectedSet().equals(expected);
    }

    /** Drive the existing hit regions, including the ordinary mouse-release path. */
    public long harnessFleetDrag() {
        if (legacy || page != HoloPage.FLEET || minecraft == null || frame == null) {
            return -1;
        }
        double[] p = new double[4];
        long target = bridge.dragTest(p);
        if (target > 0) {
            double k = frame.layout.unit() / minecraft.getWindow().getGuiScale();
            mouseClicked(k * p[0], k * p[1], 0);
            mouseDragged(k * p[2], k * p[3], 0, k * (p[2] - p[0]), k * (p[3] - p[1]));
            mouseReleased(k * p[2], k * p[3], 0);
        }
        return target;
    }

    /** Exercise the actual map switch hit box in the playtest. */
    public boolean harnessSwitchPlot(boolean fromScience) {
        var button = bridge.mapSwitch(fromScience);
        if (legacy || button == null || minecraft == null || frame == null) {
            return false;
        }
        double k = frame.layout.unit() / minecraft.getWindow().getGuiScale();
        double x = (button.x() + button.w() * .5) * k, y = (button.y() + button.h() * .5) * k;
        mouseClicked(x, y, 0);
        mouseReleased(x, y, 0);
        return bridge.mapSwitch(!fromScience) != null;
    }

    /**
     * @param expected the contact whose assembly the harness is recording
     * @return time in the requested reveal, or a negative value until its mesh arrives
     */
    public long harnessBuildMillis(long expected) {
        return bridge.buildMillis(expected);
    }

    /** @return the seat's observed aim and health for the live fight log */
    public String harnessAim() {
        var f = frame;
        if (f == null || f.designated == null || !f.seatDesignates() || f.reportHeldTicks > 40) {
            return "unavailable";
        }
        var rows = TargetDesk.tableParts(f);
        int index = TargetDesk.focused(f, rows);
        if (index < 0 || index >= rows.size()) {
            return "unresolved " + index;
        }
        var part = rows.get(index);
        return "slot=" + index + " name=" + part.name().getString() + " health=" + part.hp()
                + " observedCell=" + part.cell();
    }

    /** @return the frame last drawn, for the live harness, empty before the first */
    public String harnessState() {
        TacticalHoloFrame f = frame;
        if (f == null) {
            return "";
        }
        return page.name() + " designated=" + (f.designated == null ? "none" : f.designated.token().value())
                + " lock=" + f.lock + " contacts=" + f.contacts.contacts().size() + " keys=" + f.keys.size()
                + " faces=" + (f.tableMesh == null ? 0 : f.tableMesh.faces())
                + " detail=" + (f.designated == null ? 0 : f.science.map(report ->
                        dev.voidcraft.adapter.fabric.client.sensor.TacticalMapClient.parts(
                                report, f.designated.token().value()).size()).orElse(0))
                + " wires=" + (f.designated == null ? 0 : f.science.map(report ->
                        dev.voidcraft.adapter.fabric.client.sensor.TacticalMapClient.wires(
                                report, f.designated.token().value()).size()).orElse(0))
                + " cut=" + Math.round(cut * 100) + " firing=" + bridge.firing() + " stopped=" + bridge.fireStop()
                + " own=" + f.own.isPresent() + " camera=" + HoloExteriorView.showing()
                + " cameras=" + f.own.map(own -> own.cameras().size()).orElse(0)
                + " engaged=" + (engage().phase() != EngagementPhase.OFF);
    }

    @Override
    public void controls(java.util.List<Focus> targets) {
        if (frame == null || minecraft == null) {
            return;
        }
        // A modal sheet inserts a full-window dismissal hit after the page. Ignore the controls it covers.
        int start = targets.size();
        for (int i = frame.keys.size() - 1; i >= 0; i--) {
            var key = frame.keys.get(i);
            var box = key.box();
            if (box.w() >= frame.layout.width() && box.h() >= frame.layout.height()) {
                break;
            }
            if (key.press() != null) {
                targets.add(guiBox(box));
            }
        }
        java.util.Collections.reverse(targets.subList(start, targets.size()));
    }

    private Focus guiBox(HoloLayout.Box box) {
        double k = frame.layout.unit() / minecraft.getWindow().getGuiScale();
        return new Focus((int) Math.round(box.x() * k), (int) Math.round(box.y() * k),
                (int) Math.round(box.w() * k), (int) Math.round(box.h() * k));
    }

    @Override
    public Focus hologram() {
        if (frame == null || minecraft == null) {
            return null;
        }
        var box = legacy ? frame.layout.hero() : bridge.tableBounds();
        return box == null ? null : guiBox(box);
    }

    public void startOrbit() {
        dragging = true;
        slicing = false;
    }

    public void endOrbit() {
        dragging = false;
    }
}
