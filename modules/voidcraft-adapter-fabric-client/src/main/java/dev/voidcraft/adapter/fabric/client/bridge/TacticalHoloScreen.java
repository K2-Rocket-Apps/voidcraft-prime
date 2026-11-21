package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngageAllWords;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.render.PlayerViewFov;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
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
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.lwjgl.glfw.GLFW;

/**
 * The Tactical console as a hologram (Issue #505, ADR-0135 Amendment 3): the whole window, five pages, every key a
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
public final class TacticalHoloScreen extends AbstractContainerScreen<TacticalConsoleMenu> {

    /** How long the console takes to boot, milliseconds. */
    static final long BOOT_MS = 2_300;

    /** The page and the weapon family last shown: kept for the session, so reopening the console returns to them. */
    private static HoloPage page = HoloPage.BATTLESPACE;
    private static WeaponFamily family = WeaponFamily.PHASERS;

    final ReticleMotion motion = new ReticleMotion();
    final ContactTrails trails = new ContactTrails();
    private final long openedAt = Util.getMillis();
    private long pageAt = openedAt;

    /** The holotank's camera: where it is, and where it is easing to. */
    double tankYaw = -0.55;
    double tankPitch = 0.5;
    double tankZoom = 1.0;
    final double[] tankFocus = new double[3];
    double tankYawGoal = -0.55;
    double tankPitchGoal = 0.5;
    double tankZoomGoal = 1.0;
    final double[] tankFocusGoal = new double[3];
    /** 0 free, 1 top, 2 chase, 3 duel. */
    int tankMode;
    /** The Weapons and Defense pages' cameras. */
    double defenseYaw = 0.8;
    double defensePitch = 0.35;
    double targetYaw;

    /** The waves crossing the seat's own shield shell and the target's, and when its hull was last struck. */
    final List<HoloSolids.Ripple> ownRipples = new ArrayList<>();
    final List<HoloSolids.Ripple> targetRipples = new ArrayList<>();
    long targetStruckAt = Long.MIN_VALUE / 2;
    long firedAt = Long.MIN_VALUE / 2;
    private final int[] chargeHeld = new int[6];
    private boolean chargesKnown;
    private long resultSeen = Long.MIN_VALUE;

    /** The View page's magnification. */
    int zoom = ViewZoom.minimum();

    private ScienceProjection decoded;
    private OverlayContacts contacts = OverlayContacts.EMPTY;
    private TacticalHoloFrame frame;
    private boolean dragging;
    private final Set<Integer> held = new HashSet<>();
    private final ShipAlertPresentation alerts = new ShipAlertPresentation();
    private long lastFrameMs = openedAt;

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
            }
            swapping = false;
            HoloWeaponsPage.reset();
            long ship = minecraft == null || minecraft.player == null ? Long.MIN_VALUE
                    : VsClientShipTransforms.shipCarrying(minecraft.player).orElse(Long.MIN_VALUE);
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
    private final boolean[] collapsedHeld = new boolean[6];
    private boolean collapsedNow;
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
            if (page == HoloPage.VIEW || page == HoloPage.TARGET) {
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

    void send(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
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

    // ------------------------------------------------------------------------------------------ frame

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
        f.motion = motion;
        f.trails = trails;
        f.ownRipples = ownRipples;
        f.science = ScienceClientState.current();
        ScienceProjection current = f.science.orElse(null);
        if (current != decoded) {
            decoded = current;
            contacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
            trails.observe(contacts);
        }
        f.contacts = contacts;
        f.locks = ScienceClientState.locks();
        List<Readout> readouts = new ArrayList<>(f.locks.size());
        for (int index = 0; index < f.locks.size(); index++) {
            readouts.add(f.locks.track(index).readout());
        }
        f.readouts = readouts;
        f.reportHeldTicks = ScienceClientState.ticksSinceReport();
        f.ship = minecraft.player == null ? Optional.empty() : VsClientShipTransforms.shipCarrying(minecraft.player);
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
        ownShip(f);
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
        long token = f.designated == null ? ReticleMotion.NONE : f.designated.token().value();
        Set<ReticleMotion.Cue> cues = motion.update(token, f.lock, f.nowMs);
        if (cues.contains(ReticleMotion.Cue.DESIGNATED) && f.designated != null && f.designated.positioned()) {
            swing(f);
        }
        HoloSounds.play(minecraft, cues);
        sounds(f);
        effects(f);
        return f;
    }

    /** Where the seat's own ship is and how she lies, from the transform this client renders her with. */
    private void ownShip(TacticalHoloFrame f) {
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
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, id);
        Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, id);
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

    /** The holotank's camera swings to put a newly designated contact on the far side of the seat's own ship. */
    private void swing(TacticalHoloFrame f) {
        if (tankMode != 0) {
            return;
        }
        double dx = f.designated.positionX() - f.ownX;
        double dy = f.designated.positionY() - f.ownY;
        double dz = f.designated.positionZ() - f.ownZ;
        tankYawGoal = -Math.atan2(dx, dz) + 0.5;
        tankPitchGoal = 0.42;
        tankFocusGoal[0] = dx * 0.28;
        tankFocusGoal[1] = dy * 0.28;
        tankFocusGoal[2] = dz * 0.28;
    }

    /**
     * What this seat's own reports say just happened, turned into what the holograms show: a wave across the face of
     * the seat's own shield whose charge fell, and across the target's shell or a flash of its hull when a fire
     * result says this seat's shot struck it.
     */
    private void effects(TacticalHoloFrame f) {
        ownRipples.removeIf(ripple -> f.nowMs - ripple.atMs() > HoloSolids.Ripple.LIFE_MS);
        targetRipples.removeIf(ripple -> f.nowMs - ripple.atMs() > HoloSolids.Ripple.LIFE_MS);
        collapsedNow = false;
        f.readout.ifPresent(readout -> {
            for (var row : readout.tactical().regions()) {
                int face = row.region().ordinal();
                int charge = row.enabled() && !row.collapsed() ? row.chargePermille() : 0;
                if (chargesKnown && charge < chargeHeld[face] - 20) {
                    double[] axis = HoloDefensePage.AXES[face];
                    ownRipples.add(new HoloSolids.Ripple(axis[0], axis[1], axis[2], f.nowMs, 1.3));
                }
                if (chargesKnown && row.collapsed() && !collapsedHeld[face]) {
                    // A face has collapsed (the readout's own word, not shields switched off): the mock's alarm.
                    collapsedNow = true;
                }
                collapsedHeld[face] = row.collapsed();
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
        if (collapsedNow && minecraft != null) {
            // Once a frame however many faces went together.
            HoloSounds.alarm(minecraft);
        }
        f.latest.ifPresent(result -> {
            if (result.sequence() == resultSeen) {
                return;
            }
            boolean first = resultSeen == Long.MIN_VALUE;
            resultSeen = result.sequence();
            if (first) {
                // What was answered before the console opened is history, not something to replay.
                return;
            }
            FireOutcome outcome = result.outcome();
            if (outcome == FireOutcome.FIRED || outcome == FireOutcome.LAUNCHED || outcome == FireOutcome.HIT_SHIELD
                    || outcome == FireOutcome.HIT_HULL || outcome == FireOutcome.MISS) {
                firedAt = f.nowMs;
            }
            if (result.relation() != FireTargetRelation.DESIGNATED) {
                return;
            }
            if (outcome == FireOutcome.HIT_SHIELD) {
                double[] axis = HoloDefensePage.AXES[result.face().map(Enum::ordinal).orElse(0)];
                targetRipples.add(new HoloSolids.Ripple(axis[0], axis[1], axis[2], f.nowMs, 1.2));
            } else if (outcome == FireOutcome.HIT_HULL) {
                targetStruckAt = f.nowMs;
            }
        });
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
        TacticalHoloFrame f = gather(graphics, mouseX, mouseY);
        frame = f;
        easeCamera(f);
        double scale = f.layout.unit() / minecraft.getWindow().getGuiScale();
        graphics.pose().pushPose();
        graphics.pose().scale((float) scale, (float) scale, 1.0f);
        try {
            f.pen.alpha = Math.min(1.0, f.boot * 2.2);
            if (f.boot < 0.35 && !f.config.motionReduced() && !f.config.flashReduced() && (f.nowMs / 33) % 3 == 0) {
                // The glass flickers as it comes up.
                f.pen.alpha *= 0.5;
            }
            if (page != HoloPage.VIEW) {
                backdrop(f);
            }
            if (!bound()) {
                f.pen.text(Component.translatable("voidcraft.tactical.holo.unbound"), f.layout.width() / 2.0,
                        f.layout.height() / 2.0, HoloPen.AMBER, HoloPen.CENTRE);
            } else {
                switch (page) {
                    case BATTLESPACE -> HoloBattlespace.render(this, f);
                    case TARGET -> HoloTargetPage.render(this, f, minecraft);
                    case WEAPONS -> HoloWeaponsPage.render(this, f);
                    case DEFENSE -> HoloDefensePage.render(this, f);
                    case VIEW -> HoloViewPage.render(this, f, minecraft);
                    default -> throw new IllegalStateException("unhandled page " + page);
                }
            }
            f.pen.flushText();
            titleBar(f);
            commandBar(f);
            f.pen.flushText();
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

    private void easeCamera(TacticalHoloFrame f) {
        double seconds = Math.min(0.1, (f.nowMs - lastFrameMs) / 1000.0);
        lastFrameMs = f.nowMs;
        double share = f.config.motionReduced() ? 1.0 : 1.0 - Math.exp(-seconds * 4.5);
        if (tankMode == 1) {
            tankPitchGoal = 1.5;
            tankYawGoal = 0.0;
            java.util.Arrays.fill(tankFocusGoal, 0.0);
        } else if (tankMode == 2) {
            double[] bow = new double[3];
            HoloSolids.apply(f.ownRotation, 0, 0, 1, bow);
            tankPitchGoal = 0.32;
            tankYawGoal = -Math.atan2(bow[0], bow[2]);
            tankFocusGoal[0] = bow[0] * 260;
            tankFocusGoal[1] = 0;
            tankFocusGoal[2] = bow[2] * 260;
        } else if (tankMode == 3 && f.designated != null && f.designated.positioned()) {
            double dx = f.designated.positionX() - f.ownX;
            double dy = f.designated.positionY() - f.ownY;
            double dz = f.designated.positionZ() - f.ownZ;
            tankFocusGoal[0] = dx * 0.5;
            tankFocusGoal[1] = dy * 0.5;
            tankFocusGoal[2] = dz * 0.5;
            tankYawGoal = -Math.atan2(dx, dz) + Math.PI / 2;
            tankPitchGoal = 0.3;
        }
        tankYaw = HoloCam.turnToward(tankYaw, tankYawGoal, share);
        tankPitch += (tankPitchGoal - tankPitch) * share;
        tankZoom += (tankZoomGoal - tankZoom) * share;
        for (int axis = 0; axis < 3; axis++) {
            tankFocus[axis] += (tankFocusGoal[axis] - tankFocus[axis]) * share;
        }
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

    /** The sounds that follow the frame: the boot, the acquisition beep, a new contact and a refused press. */
    private void sounds(TacticalHoloFrame f) {
        if (minecraft == null) {
            return;
        }
        if (!booted) {
            booted = true;
            HoloSounds.boot(minecraft);
        }
        if (f.lock == LockState.ACQUIRING && f.designated != null) {
            if (HoloSounds.acquiring(minecraft, f.lockProgress, f.nowMs - lastBeepMs)) {
                lastBeepMs = f.nowMs;
            }
        }
        if (contactsSeen.size() > 512) {
            // Bounded: one console's opening never holds more than a few hundred tokens.
            contactsSeen.clear();
            contactsSeeded = false;
        }
        boolean first = contactsSeen.isEmpty() && !contactsSeeded;
        boolean fresh = false;
        for (OverlayContact contact : f.contacts.contacts()) {
            fresh |= contactsSeen.add(contact.token().value());
        }
        contactsSeeded = true;
        if (fresh && !first) {
            HoloSounds.ping(minecraft);
        }
        f.latest.ifPresent(result -> {
            if (result.sequence() != deniedSeen && result.outcome() == FireOutcome.REFUSED
                    && deniedSeen != Long.MIN_VALUE) {
                HoloSounds.deny(minecraft);
            }
            deniedSeen = result.sequence();
        });
    }

    private boolean booted;
    private long lastBeepMs = Long.MIN_VALUE / 2;
    private final Set<Long> contactsSeen = new HashSet<>();
    private boolean contactsSeeded;
    private long deniedSeen = Long.MIN_VALUE;

    /** @return words in capitals, as the whole console words itself */
    static Component upper(Component words) {
        return Component.literal(words.getString().toUpperCase(java.util.Locale.ROOT));
    }

    private ShipAlertPresentation.Row newestAlert(TacticalHoloFrame f) {
        if (minecraft == null || minecraft.player == null) {
            return null;
        }
        Optional<ShipAlertBoard.Display> display = VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(ship -> ShipAlertClientState.display(ship, 1));
        if (display.isEmpty() || display.get().rows().isEmpty()) {
            return null;
        }
        ShipAlertPresentation.Frame shown = alerts.frame(display.get(), f.config, ShipAlertClientState.tick());
        return shown.rows().isEmpty() ? null : shown.rows().get(0);
    }

    private void commandBar(TacticalHoloFrame f) {
        HoloPen pen = f.pen;
        HoloLayout.Box row = f.layout.commands();
        pen.panel(row.x(), row.y(), row.w(), row.h(), null, HoloPen.CYAN);
        boolean has = f.designated != null;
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
        } else {
            f.key(at[5], Component.translatable("voidcraft.tactical.holo.key.camera." + tankMode), HoloPen.CYAN,
                    page == HoloPage.BATTLESPACE, tankMode != 0, () -> tankMode = (tankMode + 1) % 4,
                    Component.translatable("voidcraft.tactical.holo.key.camera.tooltip"));
        }
        f.key(at[6], Component.translatable("voidcraft.tactical.holo.key.classic"),
                HoloPen.DIM, true, false, this::classic,
                Component.translatable("voidcraft.tactical.holo.key.classic.tooltip"));
        f.key(at[7], Component.translatable("voidcraft.tactical.holo.key.leave"),
                HoloPen.DIM, true, false, this::onClose,
                Component.translatable("voidcraft.tactical.holo.key.leave.tooltip"));
        String[] hints = {"t", "r", "space", "g", "", "c", "h", "escape"};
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
        double edge = Math.min(w, h) * 0.22;
        pen.shade(0, 0, w, edge, 0x000000, 0.45, 0.45, 0.0, 0.0);
        pen.shade(0, h - edge, w, h, 0x000000, 0.0, 0.0, 0.45, 0.45);
        pen.shade(0, 0, edge, h, 0x000000, 0.45, 0.0, 0.0, 0.45);
        pen.shade(w - edge, 0, w, h, 0x000000, 0.0, 0.45, 0.45, 0.0);
        double row = 2.0 * pen.px;
        for (double y = 0; y < h; y += row) {
            pen.rect(0, y, w, y + pen.px, 0x000000, 0.22);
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
            return true;
        }
        double toUnits = minecraft.getWindow().getGuiScale() / f.layout.unit();
        double x = mouseX * toUnits;
        double y = mouseY * toUnits;
        for (int index = f.keys.size() - 1; index >= 0; index--) {
            TacticalHoloFrame.Key key = f.keys.get(index);
            if (key.box().holds(x, y)) {
                if (key.press() != null) {
                    HoloSounds.click(minecraft);
                    key.press().run();
                }
                return true;
            }
        }
        // A press on no key belongs to the page: it orbits a hologram or looks around. It is consumed here, so the
        // container screen never reads it as a click outside its panel.
        dragging = true;
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragging = false;
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!dragging || button != 0 || minecraft == null) {
            return true;
        }
        double scale = minecraft.getWindow().getGuiScale();
        switch (page) {
            case BATTLESPACE -> {
                tankMode = 0;
                tankYaw += dragX * scale * 0.0035;
                tankYawGoal = tankYaw;
                tankPitch = Math.max(0.08, Math.min(1.5, tankPitch + dragY * scale * 0.003));
                tankPitchGoal = tankPitch;
            }
            case TARGET -> targetYaw += dragX * scale * 0.004;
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
        if (delta == 0.0) {
            return true;
        }
        if (page == HoloPage.VIEW && HoloExteriorView.showing() == HoloExteriorView.Source.CHASE) {
            HoloExteriorView.scroll(delta);
        } else if (page == HoloPage.VIEW) {
            zoom(delta > 0.0 ? ViewZoom.in(zoom) : ViewZoom.out(zoom));
        } else if (page == HoloPage.BATTLESPACE) {
            tankZoomGoal = Math.max(0.6, Math.min(3.2, tankZoomGoal * (delta > 0.0 ? 1.14 : 0.88)));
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
        HoloPage[] pages = HoloPage.values();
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
            case GLFW.GLFW_KEY_C -> {
                if (page == HoloPage.VIEW) {
                    HoloExteriorView.next(menu::status);
                } else {
                    tankMode = (tankMode + 1) % 4;
                }
                if (minecraft != null) {
                    HoloSounds.swing(minecraft);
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
        super.removed();
    }

    /** @return the frame last drawn, for the live harness; empty before the first */
    public String harnessState() {
        TacticalHoloFrame f = frame;
        if (f == null) {
            return "";
        }
        return page.name() + " designated=" + (f.designated == null ? "none" : f.designated.token().value())
                + " lock=" + f.lock + " contacts=" + f.contacts.contacts().size() + " keys=" + f.keys.size()
                + " own=" + f.own.isPresent() + " camera=" + HoloExteriorView.showing()
                + " cameras=" + f.own.map(own -> own.cameras().size()).orElse(0);
    }
}
