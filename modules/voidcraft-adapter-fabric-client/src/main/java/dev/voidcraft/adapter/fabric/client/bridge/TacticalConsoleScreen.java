package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngageAllWords;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.model.automation.EngagementEnd;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.hud.OverlayLineOfSight;
import dev.voidcraft.adapter.fabric.client.render.PlayerViewFov;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPaging;
import dev.voidcraft.adapter.fabric.client.seat.holo.TargetProjector;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.adapter.fabric.client.seat.holo.RadarProjector;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.ShieldColourControl;
import dev.voidcraft.client.tactical.ShieldPowerControl;
import dev.voidcraft.client.tactical.TacticalBanksPresentation;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.TacticalConsolePresentation;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.client.tactical.PlotRadar;
import dev.voidcraft.client.tactical.TacticalPage;
import dev.voidcraft.client.tactical.TargetHoloMotion;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.TargetViewportCaption;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Tactical console: Issue #162's one screen from which a Tactical operator fights the ship.
 *
 * <p>This class gathers and wires; it decides nothing. What the console says is
 * {@link TacticalConsolePresentation}'s, from exactly three per-observer projections: this seat's
 * own {@code voidcraft:science_report} ({@link ScienceClientState}), its own
 * {@code voidcraft:bridge_readout} ({@link BridgeReadoutClientState}), and its own
 * {@code voidcraft:tactical_readiness} ({@link TacticalReadinessClientState}) — the latter two
 * scoped to the ship this player is standing on ({@link ClientShipEngine#shipCarrying}). Where
 * it is drawn is {@link TacticalConsolePanel}'s. None of it travels through
 * {@link TacticalConsoleMenu}'s vanilla {@code ContainerData}, which carries only whether the
 * console is bound and the ship's alert level for the physical light.
 *
 * <p>Every command button submits an already-merged station command through the ten-stage
 * pipeline, by button id, exactly as before this issue: shield overcharge presets, primary weapon
 * fire, primary launcher launch, point-defense mode, and — new here, but on the merged
 * {@code targeting.select_target} and {@code targeting.release_target} kinds — stepping the seat's
 * designation through its own contacts and releasing it. No new command kind is added. Each button
 * sits beside the section it acts on, at a place {@link TacticalConsolePanel} names.
 *
 * <p>ADR-0063 D13 adds the one control that is a new command, {@code voidcraft:shield.set_colour}:
 * the ship's shield colour, at the right end of the title row. It reads the colour from this seat's
 * own bridge readout ({@link ShieldColourControl}), shows it on its face, and a press asks for the
 * next colour by button id; the server applies it through the same pipeline as every other button
 * here, and the readout then shows what the server holds. It is inert until the readout has
 * reported a colour, and it is hidden with the rest of the panel in the overlay view.
 *
 * <p>Issue #164 adds a <b>plot view</b>: the Plot button swaps the section boxes for the tactical
 * contact plot, drawn by {@link TacticalPlotView} with the same panel the corner HUD uses, from the same Science
 * report and the same lock tracker, over {@link TacticalConsolePanel#plotRegion}. It is a view, not a
 * command: nothing is sent to the server when it is opened or when its legend is paged, and the
 * alert band, the designation buttons and the command bar stay in place and keep working beside it.
 * The shield overcharge buttons belong to a section the plot covers, so they are hidden while it is
 * open. Unlike the HUD, the plot view draws a vacant report as an empty sky: whoever is looking at it
 * is seated here, and an empty sky is their answer.
 *
 * <p>Issue #216 adds the <b>overlay view</b>, the seated screen-space HUD of the conformal tactical
 * overlay: the View button hides the whole panel, stops dimming the world behind the screen, and draws
 * {@link TacticalOverlayView} over it from the game's own camera ({@link CameraViewPose}) — a box around
 * every contact this seat believes it can see, a strobe along every bearing it cannot place, and a
 * chevron at the edge for everything outside the view. Dragging with the left button turns the
 * player's head, so the operator can look around without standing up (closing this screen leaves the
 * seat), with the player's own sensitivity and inverted-look settings. The designation, release, fire
 * and launch buttons stay live over the view, on one command row at its foot with the read-out standing
 * on it ({@link TacticalConsolePanel#viewFoot}). Opening, closing and looking around send no packet of
 * their own: the head turn travels as ordinary player movement, and a click on the view is consumed
 * rather than read as a container click. The corner HUD makes way while the view is showing
 * ({@link #showsOverlay}), and the view draws only while the console is bound, as the plot view does.
 *
 * <p>Issue #272 (ADR-0071) gave the console its pages — Sections, Plot, Banks ({@link TacticalPage}) — behind
 * one key that stepped through them; ADR-0119 gives each page its own <b>tab</b> on the title row, and the
 * number keys 1 to 3 choose them, so any page is one press. The <b>Banks page</b> swaps the section boxes for
 * {@link TacticalBanksPanel}, decided by
 * {@link TacticalBanksPresentation} from this seat's readiness report, its last bank fire and its target
 * read-out. Its keys ({@link TacticalBanksControls})
 * send the bank keys {@code TacticalBankButtons} pins — fire a bank, fire everything bearing, a torpedo
 * salvo, one mount from the mount list, point defense on or off across the ship — each naming this
 * seat's own ship and nothing else. Turning a page of the bank table or the mount list sends nothing.
 *
 * <p>Issue #276's <b>Tractor page</b> (ADR-0073) is the Operations console's now ({@link OperationsConsoleScreen},
 * ADR-0119), so this console is weapons, shields and fire control only.
 */
public final class TacticalConsoleScreen extends AbstractContainerScreen<TacticalConsoleMenu> {

    /** The Target page's projector's share of the page's width, in percent (ADR-0135 Amendment 1). */
    private static final int TARGET_VIEWPORT_PERCENT = 65;

    /** The Plot radar's row pitch, GUI pixels. */
    private static final int PLOT_ROW_STEP = 11;

    /**
     * A report older than this many ticks (two seconds) dims the radar and its corner says so. The 2D plot does not dim
     * on a report's age; it fades each contact by its own observation's age, as the radar does too.
     */
    private static final int RADAR_STALE_TICKS = 40;

    /** The Target page's projector boot-in: restarted whenever what it draws changes. */
    private final TargetHoloMotion targetMotion = new TargetHoloMotion();

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();
    /**
     * The overlay view's foot as last laid out: its command row and the read-out standing on it
     * ({@link TacticalConsolePanel#viewFoot}).
     */
    private TacticalConsolePanel.ViewFoot viewFoot = TacticalConsolePanel.viewFoot(0, 0);
    /** The keys the overlay view keeps, in {@link TacticalConsolePanel#viewRowSlots}'s order. */
    private final List<Button> viewRowKeys = new ArrayList<>();
    /** The overlay view's read-out as last drawn: its line count and its backing's right edge. */
    private int viewReadoutLines;
    private int viewReadoutRight;

    private Inputs lastInputs;
    private TacticalConsoleView lastView;

    /**
     * Which page shows over the section boxes (Issue #272's view selector steps through them). Local to
     * this screen, and kept across a window resize, which re-runs {@link #init}.
     */
    private TacticalPage page = TacticalPage.SECTIONS;
    /** One tab per page, on the title row (ADR-0119), in {@link TacticalPage} order. */
    private final List<HoloButton> tabs = new ArrayList<>();
    private Button pageButton;
    private final List<Button> coveredByPage = new ArrayList<>();
    private final TacticalPlotView plotDrawer = new TacticalPlotView();

    /** Whether the conformal overlay is showing over the world in place of the whole panel. */
    private boolean overlayView;
    private Button viewButton;
    private final List<Button> coveredByOverlay = new ArrayList<>();
    private final TacticalOverlayView overlayDrawer = new TacticalOverlayView();

    /** The view's magnification, applied to the player's own field of view while the view shows. */
    private int zoom = ViewZoom.minimum();
    private Button zoomButton;
    /**
     * The Plot page's 2D/3D key (ADR-0135 Amendment 1), in the zoom's place, which only the View shows: the plot
     * page is never open under the View, so the two never show together.
     */
    private Button radarButton;
    /** Whether the Plot page draws the radar instead of the 2D plot; local to this screen, sent nowhere. */
    private boolean plotRadar;
    /**
     * How many contacts the last frame's radar drew, 0 for an empty sky, or -1 when no radar was drawn or it had no
     * report (NO FEED); read by the live harness.
     */
    private int radarDrawn = -1;
    /** What was up the last frame's radar ({@code HEADING} or {@code NORTH}), or empty; read by the live harness. */
    private String radarUp = "";
    /** The heading up the last frame's radar, degrees; read by the live harness. */
    private double radarHeading = Double.NaN;
    /** Whose ship turned the last frame's radar; read by the live harness. */
    private RadarShip radarShip = RadarShip.NONE;
    /** What is up the radar from frame to frame: her heading, held over a frame without her transform. */
    private final PlotRadar.Keeper radarKeeper = new PlotRadar.Keeper();
    /** The radar's last picture, made again only when the report, the frame or the eye's block changes. */
    private final PlotRadar.Cache radarCache = new PlotRadar.Cache();
    /** The console's own ship, from the block it was opened at; null until looked for, empty when not found. */
    private Optional<Long> consoleShip;
    private final OverlayLineOfSight lineOfSight = new OverlayLineOfSight();

    /** Whether the left button went down on the view itself, not on a button: a drag then looks around. */
    private boolean lookingAround;

    private final TacticalBanksControls banks = new TacticalBanksControls();
    private BanksInputs lastBanksInputs;
    private TacticalBanksView lastBanks;

    /** The ENGAGE ALL key and the state it last showed (ADR-0087); see {@link #refreshEngage}. */
    private Button engageButton;
    private EngageAllWords.Status engageShown;

    /** The shield colour control and what it last showed; see {@link #refreshShieldColour}. */
    private Button shieldColourButton;
    private ShieldColourControl shieldColour;

    /** The shield ON/OFF control and what it last showed; see {@link #refreshShieldPower}. */
    private Button shieldPowerButton;
    /** The Windows page's keys (plan section 12.3): OPEN a region, AUTO, APPROVE and DENY. */
    private final List<Button> windowKeys = new ArrayList<>();
    /** WINDOWS on the Banks page, and BANKS in its place on the Windows page. */
    private Button windowsKey;
    private Button banksKey;
    private ShieldPowerControl shieldPower;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public TacticalConsoleScreen(TacticalConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.tactical_console.title"));
        this.imageWidth = TacticalConsolePanel.WIDTH;
        this.imageHeight = TacticalConsolePanel.HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        // init runs again on every window resize, after the old widgets were cleared.
        coveredByPage.clear();
        coveredByOverlay.clear();
        viewRowKeys.clear();
        // ADR-0067: every mount can be fired, not only W1 and L1. The fire and launch keys name the
        // selected slot by button id; the server resolves the slot through the readiness rows' own
        // numbering, so the id carries nothing the client could not know.
        fireButton = addRenderableWidget(firingButton(TacticalConsolePanel.fireSlot(), Component.empty(),
                Component.translatable("voidcraft.tactical.fire_slot.tooltip"),
                () -> BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_SLOT_BASE + weaponSlot - 1));
        weaponCycleButton = addRenderableWidget(localButton(TacticalConsolePanel.weaponCycleSlot(),
                Component.translatable("voidcraft.tactical.cycle"),
                Component.translatable("voidcraft.tactical.cycle_weapon.tooltip"),
                button -> weaponSlot = weaponSlot % Math.max(1, weaponCount()) + 1));
        Button fireAllButton = addRenderableWidget(firingButton(TacticalConsolePanel.fireAllSlot(),
                Component.translatable("voidcraft.tactical.fire_all"),
                Component.translatable("voidcraft.tactical.fire_all.tooltip"),
                () -> BridgeStationBlockEntity.BUTTON_TACTICAL_FIRE_ALL));
        launchButton = addRenderableWidget(firingButton(TacticalConsolePanel.launchSlot(), Component.empty(),
                Component.translatable("voidcraft.tactical.launch_slot.tooltip"),
                () -> BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_SLOT_BASE + launcherSlot - 1));
        launcherCycleButton = addRenderableWidget(localButton(TacticalConsolePanel.launcherCycleSlot(),
                Component.translatable("voidcraft.tactical.cycle"),
                Component.translatable("voidcraft.tactical.cycle_launcher.tooltip"),
                button -> launcherSlot = launcherSlot % Math.max(1, launcherCount()) + 1));
        refreshFiringLabels();
        coveredByOverlay.add(add(TacticalConsolePanel.pointDefenseSlot(0),
                "voidcraft.tactical.point_defense.button.off", "voidcraft.tactical.point_defense.set.tooltip",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_OFF));
        coveredByOverlay.add(add(TacticalConsolePanel.pointDefenseSlot(1),
                "voidcraft.tactical.point_defense.button.auto", "voidcraft.tactical.point_defense.set.tooltip",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_AUTO));
        coveredByOverlay.add(add(TacticalConsolePanel.pointDefenseSlot(2),
                "voidcraft.tactical.point_defense.button.manual", "voidcraft.tactical.point_defense.set.tooltip",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_MANUAL));
        for (ShieldRegion region : ShieldRegion.values()) {
            int nominalId = BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + region.ordinal() * 2;
            Component regionName = Component.translatable(keyOf("voidcraft.shields.region", region.name()));
            coveredByPage.add(addButton(TacticalConsolePanel.overchargeSlot(region, false),
                    Component.translatable("voidcraft.tactical.overcharge.nominal_short"),
                    Component.translatable("voidcraft.tactical.overcharge.nominal.tooltip", regionName), nominalId));
            coveredByPage.add(addButton(TacticalConsolePanel.overchargeSlot(region, true),
                    Component.translatable("voidcraft.tactical.overcharge.boost_short"),
                    Component.translatable("voidcraft.tactical.overcharge.boost.tooltip", regionName), nominalId + 1));
        }
        Button designateButton = add(TacticalConsolePanel.designateSlot(), "voidcraft.tactical.designate_next",
                "voidcraft.tactical.designate_next.tooltip", BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT);
        Button releaseButton = add(TacticalConsolePanel.releaseSlot(), "voidcraft.tactical.release_target",
                "voidcraft.tactical.release_target.tooltip", BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET);
        TacticalConsolePanel.Slot colourSlot = TacticalConsolePanel.shieldColourSlot();
        shieldColourButton = addRenderableWidget(ConsoleButton.command(Component.empty(),
                        button -> requestNextColour())
                .bounds(leftPos + colourSlot.x(), topPos + colourSlot.y(), colourSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        coveredByOverlay.add(shieldColourButton);
        TacticalConsolePanel.Slot powerSlot = TacticalConsolePanel.shieldPowerSlot();
        shieldPowerButton = addRenderableWidget(ConsoleButton.command(Component.empty(),
                        button -> requestShieldPower())
                .bounds(leftPos + powerSlot.x(), topPos + powerSlot.y(), powerSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        coveredByPage.add(shieldPowerButton);
        TacticalConsolePanel.Slot engageSlot = TacticalConsolePanel.engageSlot();
        engageButton = addRenderableWidget(ConsoleButton.command(Component.translatable(ENGAGE_KEY),
                        button -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_ENGAGE_ALL))
                .bounds(leftPos + engageSlot.x(), topPos + engageSlot.y(), engageSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        coveredByOverlay.add(engageButton);
        engageShown = null;
        refreshEngage();
        shieldColour = null;
        refreshShieldColour(currentShip().flatMap(BridgeReadoutClientState::readout));
        shieldPower = null;
        refreshShieldPower(currentShip().flatMap(BridgeReadoutClientState::readout));
        windowKeys.clear();
        TacticalConsolePanel.PlotRegion windowArea = TacticalConsolePanel.plotRegion();
        for (ShieldRegion region : ShieldRegion.values()) {
            // Plan section 12.3: OPEN stands that region down for a transport for 200 ticks.
            int id = BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_BASE + region.ordinal();
            windowKeys.add(addRenderableWidget(HoloButton.holo(
                            Component.translatable("voidcraft.tactical.window.open"), button -> send(id))
                    .bounds(leftPos + windowArea.x() + windowArea.width() - 70,
                            topPos + windowArea.y() + 22 + region.ordinal() * 14, 60, 12)
                    .build()));
        }
        int windowKeyY = topPos + windowArea.y() + 22 + ShieldRegion.values().length * 14 + 10;
        windowKeys.add(addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.tactical.window.auto"),
                        button -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_AUTO))
                .bounds(leftPos + windowArea.x() + 10, windowKeyY, 90, 12).build()));
        windowKeys.add(addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.tactical.window.approve"),
                        button -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_APPROVE))
                .bounds(leftPos + windowArea.x() + 106, windowKeyY, 70, 12).build()));
        windowKeys.add(addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.tactical.window.deny"),
                        button -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_DENY))
                .bounds(leftPos + windowArea.x() + 182, windowKeyY, 70, 12).build()));
        // ADR-0152 Amendment 16: the Windows page has no tab; WINDOWS on the Banks page opens it, BANKS comes back.
        TacticalConsolePanel.Slot windowsSlot = TacticalBanksPanel.windowsSlot();
        windowsKey = addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.tactical.window.page_key"),
                        button -> showPage(TacticalPage.WINDOWS))
                .bounds(leftPos + windowsSlot.x(), topPos + windowsSlot.y(), windowsSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable(TacticalPage.TAB_TOOLTIP_KEY,
                        Component.translatable(TacticalPage.WINDOWS.nameKey()), TacticalPage.WINDOWS.ordinal() + 1)))
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        banksKey = addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.tactical.window.back"),
                        button -> showPage(TacticalPage.BANKS))
                .bounds(leftPos + windowsSlot.x(), topPos + windowsSlot.y(), windowsSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        tabs.clear();
        for (TacticalPage each : TacticalPage.TABBED) {
            TacticalConsolePanel.Slot slot = TacticalConsolePanel.tabSlot(each.ordinal());
            HoloButton tab = HoloButton.holo(Component.translatable(each.nameKey()), button -> showPage(each))
                    .bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalConsolePanel.BUTTON_HEIGHT)
                    .tooltip(Tooltip.create(Component.translatable(TacticalPage.TAB_TOOLTIP_KEY,
                            Component.translatable(each.nameKey()), each.ordinal() + 1)))
                    .accent(HoloChrome.CONSOLE_TACTICAL).build();
            tabs.add(addRenderableWidget(tab));
        }
        pageButton = addRenderableWidget(localButton(TacticalConsolePanel.plotPageSlot(),
                Component.translatable("voidcraft.tactical.plot.page"),
                Component.translatable("voidcraft.tactical.plot.page.tooltip", ContactPlotPaging.HINT),
                button -> ContactPlotPaging.next()));
        viewButton = addRenderableWidget(localButton(TacticalConsolePanel.viewSlot(),
                Component.translatable(VIEW_SHOW_KEY), Component.translatable("voidcraft.tactical.view.tooltip"),
                button -> showOverlay(!overlayView)));
        // The zoom lives in the plot button's place, which the view hides: shown only in the view.
        zoomButton = addRenderableWidget(localButton(TacticalConsolePanel.plotSlot(), zoomLabel(),
                Component.translatable("voidcraft.tactical.view.zoom.tooltip"),
                button -> setZoom(ViewZoom.cycle(zoom))));
        radarButton = addRenderableWidget(localButton(TacticalConsolePanel.plotSlot(), radarLabel(),
                Component.translatable("voidcraft.tactical.radar.tooltip"), button -> {
                    plotRadar = !plotRadar;
                    button.setMessage(radarLabel());
                }));
        banks.create(leftPos, topPos, this::addRenderableWidget, this::send);
        viewRowKeys.addAll(List.of(designateButton, releaseButton, zoomButton, viewButton, fireButton,
                weaponCycleButton, fireAllButton, launchButton, launcherCycleButton));
        viewFoot = TacticalConsolePanel.viewFoot(height, 0);
        // A resize re-runs init: the page and the overlay view it had stay as they were.
        refreshButtons();
    }

    /**
     * Puts the keys the overlay view keeps on its command row at the foot of the screen, or back at their
     * panel rows when the panel shows (ADR-0078). Their columns never change.
     */
    private void placeViewRow() {
        List<TacticalConsolePanel.Slot> slots = TacticalConsolePanel.viewRowSlots();
        for (int index = 0; index < viewRowKeys.size(); index++) {
            viewRowKeys.get(index).setY(overlayView ? viewFoot.rowY() : topPos + slots.get(index).y());
        }
    }

    /** The weapon slot the fire key fires, 1-based; local to this screen. */
    private int weaponSlot = 1;
    /** The launcher slot the launch key launches from, 1-based; local to this screen. */
    private int launcherSlot = 1;
    private Button fireButton;
    private Button weaponCycleButton;
    private Button launchButton;
    private Button launcherCycleButton;

    /**
     * A key that sends a fire or launch press. Like every command key here it answers the mouse only
     * ({@link ConsoleButton}): a key pressed with the console open once re-sent the last Fire or Launch —
     * a launch nobody meant, which is how a torpedo seemed to fire on its own. Every such press now
     * reaches the seat's fire results, named by slot, too.
     */
    private Button firingButton(TacticalConsolePanel.Slot slot, Component label, Component tooltip,
            java.util.function.IntSupplier buttonId) {
        return ConsoleButton.command(label, pressed -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId.getAsInt());
            }
        }).bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(tooltip))
                .accent(HoloChrome.CONSOLE_TACTICAL).build();
    }

    /** How many weapon rows the seat's readiness report lists: the slots the fire key can cycle through. */
    private int weaponCount() {
        return currentShip().flatMap(TacticalReadinessClientState::report)
                .map(report -> Math.min(BridgeStationBlockEntity.TACTICAL_WEAPON_SLOTS, report.weapons().size()))
                .orElse(1);
    }

    /** How many launcher rows the seat's readiness report lists. */
    private int launcherCount() {
        return currentShip().flatMap(TacticalReadinessClientState::report)
                .map(report -> Math.min(BridgeStationBlockEntity.TACTICAL_LAUNCHER_SLOTS, report.launchers().size()))
                .orElse(1);
    }

    /** The fire and launch keys say which slot they fire; a slot the hull no longer has falls back to 1. */
    private void refreshFiringLabels() {
        if (weaponSlot > weaponCount()) {
            weaponSlot = 1;
        }
        if (launcherSlot > launcherCount()) {
            launcherSlot = 1;
        }
        fireButton.setMessage(Component.translatable("voidcraft.tactical.fire_slot", weaponSlot));
        launchButton.setMessage(Component.translatable("voidcraft.tactical.launch_slot", launcherSlot));
        weaponCycleButton.active = weaponCount() > 1;
        launcherCycleButton.active = launcherCount() > 1;
    }

    private static final String VIEW_SHOW_KEY = "voidcraft.tactical.view.show";
    /** The ENGAGE ALL key's label while the automation is off (ADR-0087). */
    static final String ENGAGE_KEY = "voidcraft.tactical.engage_all";
    /** Its tooltip then. */
    static final String ENGAGE_TOOLTIP_KEY = "voidcraft.tactical.engage_all.tooltip";
    /** Its label while the automation holds the console. */
    static final String DISENGAGE_KEY = "voidcraft.tactical.disengage";
    /** Its tooltip then. */
    static final String DISENGAGE_TOOLTIP_KEY = "voidcraft.tactical.disengage.tooltip";
    private static final String VIEW_HIDE_KEY = "voidcraft.tactical.view.hide";
    /** The PURSUE &amp; DESTROY key's label while no pursuit runs (ADR-0106). */
    static final String PURSUE_KEY = "voidcraft.tactical.pursue";
    /** Its tooltip then. */
    static final String PURSUE_TOOLTIP_KEY = "voidcraft.tactical.pursue.tooltip";
    /** Its tooltip while a pursuit holds the console; its label is DISENGAGE. */
    static final String PURSUE_DISENGAGE_TOOLTIP_KEY = "voidcraft.tactical.pursue.disengage.tooltip";

    /**
     * Shows one page over the section boxes: which buttons are live follows what is drawn under them. The
     * selector is hidden under the overlay view, so a page is only ever chosen with the panel showing.
     */
    private void showPage(TacticalPage shown) {
        page = shown;
        refreshButtons();
    }

    /** Sends one key's button id through the station pipeline, as every command key here does. */
    private void send(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        }
    }

    /** Opens or closes the overlay view, which replaces the whole panel, the plot view included. */
    private void showOverlay(boolean show) {
        overlayView = show;
        if (show && page == TacticalPage.PLOT) {
            // The view key shares its place with the plot's page key, so it is never pressed from the plot;
            // should it be, closing the view comes back to the sections, as it always has.
            page = TacticalPage.SECTIONS;
        }
        PlayerViewFov.zoom(overlayView ? zoom : ViewZoom.minimum());
        refreshButtons();
    }

    /**
     * Zooms the view: the player's own field of view narrows (the world is rendered magnified) and the
     * overlay is projected with the same narrowed field of view, so every mark stays on its target.
     */
    private void setZoom(int magnification) {
        zoom = magnification;
        PlayerViewFov.zoom(overlayView ? zoom : ViewZoom.minimum());
        if (zoomButton != null) {
            zoomButton.setMessage(zoomLabel());
        }
    }

    private Component zoomLabel() {
        return TacticalConsolePanel.componentOf(ConsoleText.of(OverlayKeys.ZOOM, zoom));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (overlayView && delta != 0.0) {
            setZoom(delta > 0.0 ? ViewZoom.in(zoom) : ViewZoom.out(zoom));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void removed() {
        // The zoom belongs to this view: leaving the console gives the player their own eyes back.
        PlayerViewFov.zoom(ViewZoom.minimum());
        super.removed();
    }

    /**
     * Which buttons are live follows what is drawn under them. The page button and the view button share
     * a place, and never show together: the page button only in plot view, the view button only outside
     * it.
     */
    private void refreshButtons() {
        viewButton.setMessage(Component.translatable(overlayView ? VIEW_HIDE_KEY : VIEW_SHOW_KEY));
        pageButton.visible = false;
        for (HoloButton tab : tabs) {
            tab.visible = !overlayView;
            tab.selected(TacticalPage.TABBED.get(tabs.indexOf(tab)) == page.tab());
        }
        if (radarButton != null) {
            radarButton.visible = page == TacticalPage.PLOT && !overlayView;
        }
        if (zoomButton != null) {
            zoomButton.visible = overlayView;
        }
        viewButton.visible = page != TacticalPage.PLOT;
        for (Button covered : coveredByPage) {
            covered.visible = !page.coversSections() && !overlayView;
        }
        for (Button key : banks.buttons()) {
            key.visible = page == TacticalPage.BANKS && !overlayView;
        }
        for (Button key : windowKeys) {
            key.visible = page == TacticalPage.WINDOWS && !overlayView;
        }
        if (windowsKey != null) {
            windowsKey.visible = page == TacticalPage.BANKS && !overlayView;
            banksKey.visible = page == TacticalPage.WINDOWS && !overlayView;
        }
        for (Button covered : coveredByOverlay) {
            covered.visible = !overlayView;
        }
        placeViewRow();
    }

    /** A button that changes only what this screen shows; it sends nothing to the server. */
    private Button localButton(TacticalConsolePanel.Slot slot, Component label, Component tooltip,
            Button.OnPress action) {
        return HoloButton.holo(label, action)
                .bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(tooltip))
                .accent(HoloChrome.CONSOLE_TACTICAL).build();
    }

    /**
     * Shows the colour this seat's readout reports and what a press would ask for. Re-derived only
     * when the control would say something different, which is a few times a session.
     */
    private void refreshShieldColour(Optional<BridgeReadoutProjection> readout) {
        ShieldColourControl control = ShieldColourControl.of(readout);
        if (control.equals(shieldColour)) {
            return;
        }
        shieldColour = control;
        shieldColourButton.setMessage(TacticalConsolePanel.componentOf(control.label()));
        shieldColourButton.setTooltip(Tooltip.create(TacticalConsolePanel.componentOf(control.tooltip())));
        shieldColourButton.active = control.offered().isPresent();
    }

    /** ENGAGE ALL's state, as this console's status words carry it (ADR-0087). */
    private EngageAllWords.Status engageStatus() {
        return EngageAllWords.read(index -> menu.status(BridgeStationBlockEntity.TAC_IDX_ENGAGE + index), 0);
    }

    /** The ENGAGE ALL key reads DISENGAGE while the automation holds the console, and says why in its tooltip. */
    private void refreshEngage() {
        EngageAllWords.Status status = engageStatus();
        if (status.equals(engageShown)) {
            return;
        }
        engageShown = status;
        engageButton.setMessage(Component.translatable(status.active() ? DISENGAGE_KEY : ENGAGE_KEY));
        engageButton.setTooltip(Tooltip.create(Component.translatable(
                status.active() ? DISENGAGE_TOOLTIP_KEY : ENGAGE_TOOLTIP_KEY)));
        banks.pursuing(status.active() && status.rules() == EngagementRules.PURSUIT);
    }

    /** The band's first line: a follow through warp while it is what matters, else ENGAGE ALL's own. */
    private Optional<TacticalConsolePanel.EngageLine> automationLine() {
        WarpFollowReport follow = WarpFollowLine.read(menu::status);
        return WarpFollowLine.leads(follow, engageShown.phase()) ? WarpFollowLine.line(follow)
                : engageLine(engageShown);
    }

    /**
     * ENGAGE ALL's line at the head of the alert band (ADR-0087): what the automation is doing, or why it last
     * stood down; nothing on a ship that has never engaged.
     *
     * @param status the automation's state
     * @return the line
     */
    static Optional<TacticalConsolePanel.EngageLine> engageLine(EngageAllWords.Status status) {
        String done = Integer.toString(status.targetsEngaged());
        String held = Integer.toString(status.hostilesHeld());
        return switch (status.phase()) {
            case OFF -> status.lastEnd().map(end -> new TacticalConsolePanel.EngageLine(
                    Component.translatable("voidcraft.tactical.engage.ended",
                            Component.translatable(endKey(end))), ConsoleState.DISABLED));
            case STARTING -> Optional.of(new TacticalConsolePanel.EngageLine(
                    Component.translatable("voidcraft.tactical.engage.starting"), ConsoleState.WARNING));
            case SEARCHING -> Optional.of(new TacticalConsolePanel.EngageLine(
                    Component.translatable("voidcraft.tactical.engage.searching", held), ConsoleState.WARNING));
            case ENGAGING -> Optional.of(new TacticalConsolePanel.EngageLine(engagingText(status, done, held),
                    ConsoleState.CRITICAL));
            case COMPLETE -> Optional.of(new TacticalConsolePanel.EngageLine(
                    Component.translatable("voidcraft.tactical.engage.complete", done), ConsoleState.NORMAL));
        };
    }

    /**
     * The lang key naming why ENGAGE ALL stood down.
     *
     * @param end why
     * @return the key
     */
    /** What the automation says while it is on a target: a pursuit names only the chase (ADR-0106). */
    private static Component engagingText(EngageAllWords.Status status, String done, String held) {
        if (status.rules() == EngagementRules.PURSUIT) {
            return status.rangeMetres().isPresent()
                    ? Component.translatable("voidcraft.tactical.engage.pursuing",
                            Integer.toString(status.rangeMetres().getAsInt()))
                    : Component.translatable("voidcraft.tactical.engage.pursuing_unknown");
        }
        return status.rangeMetres().isPresent()
                ? Component.translatable("voidcraft.tactical.engage.engaging",
                        Integer.toString(status.rangeMetres().getAsInt()), done, held)
                : Component.translatable("voidcraft.tactical.engage.engaging_unknown", done, held);
    }

    /**
     * Shows whether this seat's readout reports the shield raised and what a press would ask for.
     * Re-derived only when the control would say something different.
     */
    private void refreshShieldPower(Optional<BridgeReadoutProjection> readout) {
        ShieldPowerControl control = ShieldPowerControl.of(readout);
        if (control.equals(shieldPower)) {
            return;
        }
        shieldPower = control;
        shieldPowerButton.setMessage(TacticalConsolePanel.componentOf(control.label()));
        shieldPowerButton.setTooltip(Tooltip.create(TacticalConsolePanel.componentOf(control.tooltip())));
        shieldPowerButton.active = control.offered().isPresent();
    }

    static String endKey(EngagementEnd end) {
        return keyOf("voidcraft.engage.end", end.name());
    }

    /** Asks the server for the colour after the one this seat's readout shows, by its button id. */
    private void requestNextColour() {
        if (shieldColour == null || minecraft == null || minecraft.gameMode == null) {
            return;
        }
        shieldColour.offered().ifPresent(next -> minecraft.gameMode.handleInventoryButtonClick(
                menu.containerId, BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_COLOUR_BASE + next.wireId()));
    }

    /** Asks the server to stand the shield down, or raise it again, by the button id of the state offered. */
    private void requestShieldPower() {
        if (shieldPower == null || minecraft == null || minecraft.gameMode == null) {
            return;
        }
        shieldPower.offered().ifPresent(raise -> minecraft.gameMode.handleInventoryButtonClick(
                menu.containerId, raise
                        ? BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_ON
                        : BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_OFF));
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private Button add(TacticalConsolePanel.Slot slot, String labelKey, String tooltipKey, int buttonId) {
        return addButton(slot, Component.translatable(labelKey), Component.translatable(tooltipKey), buttonId);
    }

    private Button addButton(TacticalConsolePanel.Slot slot, Component label, Component tooltip, int buttonId) {
        return addRenderableWidget(ConsoleButton.command(label, b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(tooltip))
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        LockTracker locks = ScienceClientState.locks();
        refreshFiringLabels();
        if (overlayView) {
            if (menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0) {
                // The firing feedback is a line of the view's own read-out here (drawViewStatus): the panel
                // is hidden, and its feedback row would float mid-view, over the main viewscreen's picture.
                drawOverlay(graphics, locks, accessibility);
            }
            return;
        }
        List<Readout> readouts = new ArrayList<>(locks.size());
        for (int index = 0; index < locks.size(); index++) {
            readouts.add(locks.track(index).readout());
        }
        Optional<Long> ship = currentShip();
        Inputs inputs = new Inputs(
                ScienceClientState.current(),
                readouts,
                ship.flatMap(BridgeReadoutClientState::readout).filter(BridgeReadoutProjection::available),
                ship.flatMap(TacticalReadinessClientState::report));
        if (!inputs.equals(lastInputs)) {
            // The inputs change a few times a second at most; the frame rate does not re-derive.
            lastInputs = inputs;
            lastView = TacticalConsolePresentation.viewOf(
                    inputs.science(), inputs.locks(), inputs.readout(), inputs.readiness());
            refreshShieldColour(inputs.readout());
            refreshShieldPower(inputs.readout());
        }
        TacticalConsoleView view = lastView;
        refreshEngage();
        TacticalConsolePanel.render(
                new TacticalConsoleSurface(graphics, font),
                leftPos,
                topPos,
                title,
                menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0,
                menu.status(BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT),
                view,
                locks,
                ScienceClientState.tick(),
                accessibility,
                !page.coversSections(),
                automationLine());
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        banks.update(banksViewOf(readouts), page == TacticalPage.BANKS && present);
        banks.nullstarAuto(menu.status(BridgeStationBlockEntity.TAC_IDX_NULLSTAR_AUTO) != 0);
        radarDrawn = -1;
        radarUp = "";
        radarHeading = Double.NaN;
        if (page == TacticalPage.PLOT && present && plotRadar) {
            pageButton.visible = false;
            drawRadar(graphics, accessibility);
        } else if (page == TacticalPage.PLOT && present) {
            drawPlot(graphics, locks, accessibility);
        } else if (page == TacticalPage.BANKS && present) {
            pageButton.visible = false;
            drawBanks(graphics, accessibility);
        } else if (page == TacticalPage.TARGET && present) {
            pageButton.visible = false;
            drawTarget(graphics, locks, readouts, accessibility);
        } else if (page == TacticalPage.WINDOWS && present) {
            pageButton.visible = false;
            drawWindows(graphics);
        } else {
            pageButton.visible = false;
            if (menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0) {
                drawFireFeedback(graphics, accessibility);
            }
        }
    }

    /**
     * The Banks page as this seat's own projections decide it, re-derived only when one of them changed.
     */
    private TacticalBanksView banksViewOf(List<Readout> readouts) {
        Optional<Long> ship = currentShip();
        long now = ScienceClientState.tick();
        Optional<FireResult> latest = ship.flatMap(FireResultClientState::latest);
        // No viewpoint: the page names the target and the lock, and leaves range and bearing to the
        // sections and the view, so the read-out does not change with every step the operator takes.
        TargetStatus target = TargetStatus.of(ScienceClientState.current(), readouts, Optional.empty(),
                ScienceClientState.ticksSinceReport());
        BanksInputs inputs = new BanksInputs(
                ship.flatMap(TacticalReadinessClientState::report),
                ship.flatMap(FireResultClientState::salvo),
                latest,
                FireFeedbackPresentation.lineOf(latest,
                        ship.map(id -> FireResultClientState.ageOfLatest(id, now)).orElse(0L)),
                target.lines(),
                target.target().isPresent() && target.targetHeld());
        if (!inputs.equals(lastBanksInputs) || lastBanks == null) {
            lastBanksInputs = inputs;
            lastBanks = TacticalBanksPresentation.viewOf(inputs.readiness(), inputs.salvo(), inputs.latest(),
                    inputs.latestLine(), target);
        }
        return lastBanks;
    }

    /**
     * The Windows page (plan section 12.3, D-07): each region of her shield and whether a transport window holds it
     * down, with an OPEN key; her policy (AUTO approves a friendly request at once, by default outside a match); and
     * the oldest request waiting on this console, which APPROVE or DENY answers. All of it is the server's status.
     */
    private void drawWindows(GuiGraphics graphics) {
        TacticalPlotView.cover(graphics, leftPos, topPos);
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        int x0 = leftPos + region.x() + 10;
        int y = topPos + region.y() + 8;
        int heading = ConsoleAccent.TACTICAL.headingArgb();
        int warning = ConsolePalette.stateArgb(ConsoleState.WARNING, AccessibilityHolder.get());
        graphics.drawString(font, Component.translatable("voidcraft.tactical.window.title"), x0, y, heading, false);
        java.util.Optional<dev.voidcraft.model.transporter.TransporterShipStatus> status =
                dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient.status();
        for (ShieldRegion each : ShieldRegion.values()) {
            int rowY = topPos + region.y() + 24 + each.ordinal() * 14;
            java.util.Optional<dev.voidcraft.model.transporter.TransporterShipStatus.Window> open = status
                    .flatMap(found -> found.windows().stream().filter(window -> window.region() == each).findFirst());
            Component name = Component.translatable(keyOf("voidcraft.shields.region", each.name()));
            Component state = open.map(window -> Component.translatable(window.forTransport()
                    ? "voidcraft.tactical.window.open_for_transport" : "voidcraft.tactical.window.open_for",
                    (window.ticksLeft() + 19) / 20))
                    .orElse(Component.translatable("voidcraft.tactical.window.closed"));
            graphics.drawString(font, name, x0, rowY, ConsolePalette.TEXT_PRIMARY, false);
            graphics.drawString(font, state, x0 + 70, rowY, open.isPresent() ? warning : ConsolePalette.TEXT_UNIT,
                    false);
        }
        int textY = topPos + region.y() + 24 + ShieldRegion.values().length * 14 + 26;
        boolean auto = status.map(dev.voidcraft.model.transporter.TransporterShipStatus::autoApprove).orElse(false);
        graphics.drawString(font, Component.translatable(auto ? "voidcraft.tactical.window.policy_auto"
                : "voidcraft.tactical.window.policy_ask"), x0, textY, ConsolePalette.TEXT_UNIT, false);
        java.util.List<dev.voidcraft.model.transporter.TransporterShipStatus.Request> requests =
                status.map(dev.voidcraft.model.transporter.TransporterShipStatus::requests)
                        .orElse(java.util.List.of());
        Component waiting = requests.isEmpty() ? Component.translatable("voidcraft.tactical.window.no_request")
                : Component.translatable(requests.get(0).fromOwnShip() ? "voidcraft.tactical.window.request_own"
                        : "voidcraft.tactical.window.request_friend",
                        Component.translatable(keyOf("voidcraft.shields.region", requests.get(0).region().name())),
                        (requests.get(0).ticksLeft() + 19) / 20, requests.size());
        graphics.drawString(font, waiting, x0, textY + 12, requests.isEmpty() ? ConsolePalette.TEXT_UNIT : warning,
                false);
    }

    /** The Banks page over the section boxes, opaque, as the plot view is. */
    private void drawBanks(GuiGraphics graphics, AccessibilityConfig accessibility) {
        TacticalPlotView.cover(graphics, leftPos, topPos);
        TacticalBanksPanel.render(new TacticalConsoleSurface(graphics, font), leftPos, topPos, lastBanks,
                banks.bankPage(), banks.mountPage(), accessibility);
    }

    /**
     * The Target page (plan Phase 4b, Tactical v3; ADR-0135 Amendment 1): the designated contact as a turning hologram
     * across most of the page, and beside it the lock, range and closing rate in large type over the target's
     * shields, hull and damage, with the full read-out under them. Everything is this seat's own report, locks and eye,
     * folded once by {@link TargetPageModel}; the hologram is its disclosed shell or, until one is disclosed, its class
     * shape, labelled so.
     */
    private void drawTarget(GuiGraphics graphics, LockTracker locks, List<Readout> readouts,
            AccessibilityConfig accessibility) {
        TacticalPlotView.cover(graphics, leftPos, topPos);
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        int x0 = leftPos + region.x();
        int y0 = topPos + region.y();
        int bottom = y0 + region.height();
        int split = x0 + region.width() * TARGET_VIEWPORT_PERCENT / 100;
        Optional<ScienceProjection> report = ScienceClientState.current();
        // Range and closing rate are measured from the operator's own eye, as the overlay view's read-out is.
        Optional<TargetStatus.Viewpoint> eye = minecraft == null ? Optional.empty()
                : CameraViewPose.of(minecraft, width, height).map(pose -> new TargetStatus.Viewpoint(pose.eyeX(),
                        pose.eyeY(), pose.eyeZ(), pose.observerVelocityKnown(), pose.observerVelocityX(),
                        pose.observerVelocityY(), pose.observerVelocityZ()));
        TargetPageModel model = TargetPageModel.of(report, readouts, eye, ScienceClientState.ticksSinceReport());
        if (minecraft != null) {
            TargetViewportCaption caption = TargetProjector.draw(graphics, font, minecraft.getWindow(), x0 + 2, y0 + 2,
                    split - 4, bottom - 6, report, model, ScienceClientState.ticksSinceReport() > 40, accessibility,
                    net.minecraft.Util.getMillis(), targetMotion);
            Component text = ConsoleChrome.fit(font, Component.translatable(caption.key()), split - x0 - 24);
            graphics.drawString(font, text, x0 + 12, y0 + 7, ConsoleAccent.TACTICAL.headingArgb(), false);
        }
        int x = split + 4;
        // The column stops above the command bar, which reaches under the page's right side.
        int columnBottom = Math.min(bottom, topPos + TacticalConsolePanel.fireSlot().y() - 2);
        TargetPagePanel.render(graphics, font, x, y0 + 4, x0 + region.width() - x, columnBottom, model, locks,
                ScienceClientState.tick(), accessibility);
    }

    /**
     * The firing-feedback line (ADR-0067): the server's answer to this seat's last fire or launch
     * press, from {@code voidcraft:fire_result} and nothing else.
     */
    private void drawFireFeedback(GuiGraphics graphics, AccessibilityConfig accessibility) {
        Optional<Long> ship = currentShip();
        long now = ScienceClientState.tick();
        FireFeedbackPresentation.Line line = FireFeedbackPresentation.lineOf(
                ship.flatMap(FireResultClientState::latest),
                ship.map(id -> FireResultClientState.ageOfLatest(id, now)).orElse(0L));
        TacticalConsolePanel.renderFireFeedback(
                new TacticalConsoleSurface(graphics, font), leftPos, topPos, line, accessibility);
        lastFeedback = line;
    }

    /** The feedback line last drawn, whose whole text the hover tooltip shows when the row cuts it short. */
    private FireFeedbackPresentation.Line lastFeedback;

    /** The whole feedback line under the pointer, since its row may cut the detail short. */
    private void feedbackTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        TacticalConsolePanel.Slot slot = TacticalConsolePanel.feedbackSlot();
        if (lastFeedback == null || lastFeedback.age().isEmpty() || page.coversSections() || overlayView
                || mouseX < leftPos + slot.x() || mouseX >= leftPos + slot.x() + slot.width()
                || mouseY < topPos + slot.y() || mouseY >= topPos + slot.y() + TacticalConsolePanel.BUTTON_HEIGHT) {
            return;
        }
        graphics.renderTooltip(font, Component.translatable("voidcraft.fire.tooltip",
                TacticalConsolePanel.componentOf(lastFeedback.age().get()),
                TacticalConsolePanel.componentOf(lastFeedback.text())), mouseX, mouseY);
    }

    /**
     * The overlay over the whole screen, from the camera the world behind it was just rendered with. With
     * no camera to take a view from there is nothing to project onto, so nothing is drawn.
     */
    private void drawOverlay(GuiGraphics graphics, LockTracker locks, AccessibilityConfig accessibility) {
        if (minecraft == null) {
            return;
        }
        Optional<ViewPose> pose = CameraViewPose.of(minecraft, width, height);
        if (pose.isEmpty()) {
            return;
        }
        // The pip leads for the mount this console's fire control commands (Issue #224), read from the
        // seat's own readiness report, until #211 lets the crew select another.
        double roundSpeed = FireControlMount.roundSpeed(currentShip().flatMap(TacticalReadinessClientState::report));
        // ADR-0066 D5: from inside the hull, a believed position the eye cannot see directly is drawn
        // ghosted, so a bracket over a bulkhead — or over the main viewscreen's picture — is never read as
        // one on a ship in plain sight. The viewscreen's own picture carries the reticle on target.
        lineOfSight.from(minecraft.gameRenderer.getMainCamera().getPosition(), currentShip());
        // The overlay's words stay above the view's own foot — the command row, the read-out on it and the
        // alert strip on that, as last drawn — so no tag, ladder label or listing line lies under a key, a
        // read-out line or an alert (ADR-0078).
        int wordsBottom = Math.min(viewFoot.readoutTop(), alertStrip.lastTop()) - TacticalConsolePanel.VIEW_ROW_GAP;
        overlayDrawer.render(graphics, font, 0, 0, pose.get(), ScienceClientState.current(), locks,
                ScienceClientState.tick(), accessibility, roundSpeed, ScienceClientState.ticksSinceReport(),
                lineOfSight, -1, height - wordsBottom);
        drawViewStatus(graphics, pose.get(), locks);
    }

    /**
     * The view's own read-out at the bottom left, standing on its command row: the target, the lock on it
     * and why, where it is — the same {@link TargetStatus} the panel and the viewscreens show — plus, when
     * any mark is ghosted, what that means, the zoom, and the firing feedback.
     */
    private void drawViewStatus(GuiGraphics graphics, ViewPose pose, LockTracker locks) {
        List<Readout> readouts = new ArrayList<>(locks.size());
        for (int index = 0; index < locks.size(); index++) {
            readouts.add(locks.track(index).readout());
        }
        TargetStatus status = TargetStatus.of(ScienceClientState.current(), readouts,
                Optional.of(new TargetStatus.Viewpoint(pose.eyeX(), pose.eyeY(), pose.eyeZ(),
                        pose.observerVelocityKnown(), pose.observerVelocityX(), pose.observerVelocityY(),
                        pose.observerVelocityZ())),
                ScienceClientState.ticksSinceReport());
        List<Component> lines = new ArrayList<>();
        for (ConsoleText text : status.lines()) {
            lines.add(TacticalConsolePanel.componentOf(text));
        }
        boolean ghosted = false;
        for (int index = 0; index < overlayDrawer.frame().size(); index++) {
            ghosted |= overlayDrawer.frame().mark(index).occluded();
        }
        if (ghosted) {
            lines.add(TacticalConsolePanel.componentOf(ConsoleText.of(OverlayKeys.THROUGH_HULL)));
        }
        if (zoom > ViewZoom.minimum()) {
            lines.add(zoomLabel());
        }
        // The firing feedback (ADR-0067), as the last line of the read-out rather than at the hidden panel's
        // row, which lies mid-view: live, it ran into the tags over the main viewscreen (ADR-0078).
        Optional<Long> ship = currentShip();
        FireFeedbackPresentation.Line feedback = FireFeedbackPresentation.lineOf(
                ship.flatMap(FireResultClientState::latest),
                ship.map(id -> FireResultClientState.ageOfLatest(id, ScienceClientState.tick())).orElse(0L));
        lines.add(Component.translatable(TacticalConsolePanel.FEEDBACK_LABEL_KEY).copy().append(" ")
                .append(TacticalConsolePanel.valueOf(TacticalReading.known(feedback.text(), feedback.state()),
                        AccessibilityHolder.get())));
        // The read-out stands on the command row and grows upward; the row itself depends on the screen's
        // height alone, so it was placed when the screen was laid out and never moves.
        TacticalConsolePanel.ViewFoot foot = TacticalConsolePanel.viewFoot(height, lines.size());
        viewFoot = foot;
        int widest = 0;
        for (Component line : lines) {
            widest = Math.max(widest, font.width(line));
        }
        viewReadoutLines = lines.size();
        viewReadoutRight = 10 + widest;
        graphics.fill(4, foot.readoutTop(), viewReadoutRight, foot.readoutBottom(), ConsolePalette.BACKGROUND);
        int y = foot.firstLineY();
        for (Component line : lines) {
            graphics.drawString(font, line, 7, y, ConsolePalette.TEXT_PRIMARY, true);
            y += TacticalConsolePanel.VIEW_LINE;
        }
    }

    /**
     * In the overlay view a click that lands on no button belongs to the view: it starts looking around.
     * It is consumed here, so the container screen underneath never reads it as a click outside its
     * panel, which would send the server a container click for nothing, and focus is cleared, so a
     * button clicked earlier does not keep swallowing the drags that follow.
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!overlayView) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        for (GuiEventListener child : children()) {
            if (child.mouseClicked(mouseX, mouseY, button)) {
                setFocused(child);
                if (button == 0) {
                    setDragging(true);
                }
                return true;
            }
        }
        setFocused(null);
        lookingAround = button == 0;
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (overlayView && lookingAround && button == 0) {
            lookingAround = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    /**
     * Looking around by dragging, with the player's own mouse settings: the same sensitivity curve and
     * the same inverted-look choice the game applies to a captured mouse, over the real pixels dragged.
     * Turning the head is the player's own input and travels as ordinary player movement; the overlay
     * view sends nothing of its own.
     */
    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (overlayView && lookingAround && button == 0 && minecraft != null && minecraft.player != null) {
            double scale = minecraft.getWindow().getGuiScale();
            double sensitivity = minecraft.options.sensitivity().get() * 0.6 + 0.2;
            // At a magnification the same drag turns the head proportionally less, so a target under the
            // cursor stays under it.
            double perPixel = sensitivity * sensitivity * sensitivity * 8.0 / zoom;
            double invert = minecraft.options.invertYMouse().get() ? -1.0 : 1.0;
            minecraft.player.turn(dragX * scale * perPixel, dragY * scale * perPixel * invert);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    /**
     * The overlay view's read-out's backing as last drawn, in GUI pixels, for a harness that audits it
     * against the keys under it (ADR-0078): no visible key may reach into it.
     *
     * @return {left, top, right, bottom, lines}, or empty when the overlay view is not showing
     */
    public Optional<int[]> lastViewReadout() {
        if (!overlayView || viewReadoutLines == 0) {
            return Optional.empty();
        }
        return Optional.of(new int[] {4, viewFoot.readoutTop(), viewReadoutRight, viewFoot.readoutBottom(),
                viewReadoutLines});
    }

    /**
     * Whether a screen is the Tactical console showing its overlay view, which the corner HUD makes way
     * for: its plot would otherwise sit, undimmed, under the overlay's own marks and listing.
     *
     * @param screen the open screen, or null
     * @return true while the overlay view is showing
     */
    public static boolean showsOverlay(Screen screen) {
        return screen instanceof TacticalConsoleScreen tactical && tactical.overlayView;
    }

    /** The radar/2D key's label: what a press shows. */
    private Component radarLabel() {
        return Component.translatable(plotRadar ? "voidcraft.tactical.radar.flat" : "voidcraft.tactical.radar.show");
    }

    /**
     * The Plot page as a radar (ADR-0135 Amendment 2): this seat's own report on a flat disc about the operator, her
     * heading up, on the left, and its contacts as rows on the right, the designated and the locked first. It is the
     * same report the 2D plot draws, placed only where its disclosed fields put each contact. Her heading is read off
     * the transform this client renders her with, as the Helm reads it ({@link PlotRadar.Keeper}); without one the disc
     * is north up and its caption says so.
     */
    private void drawRadar(GuiGraphics graphics, AccessibilityConfig accessibility) {
        TacticalPlotView.cover(graphics, leftPos, topPos);
        if (minecraft == null || minecraft.player == null || minecraft.level == null) {
            return;
        }
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        int x0 = leftPos + region.x();
        int y0 = topPos + region.y();
        int bottom = y0 + region.height();
        int split = x0 + region.width() * 3 / 5;
        TacticalConsoleSurface surface = new TacticalConsoleSurface(graphics, font);
        Optional<ScienceProjection> report = ScienceClientState.current();
        net.minecraft.world.phys.Vec3 eye = minecraft.gameRenderer.getMainCamera().getPosition();
        Optional<Long> ship = radarShip();
        PlotRadar.Frame frame = radarKeeper.frame(ship,
                ship.flatMap(id -> ClientShips.engine().renderShipToWorld(minecraft.level, id)));
        // No report is NO FEED, never an empty sky.
        Optional<PlotRadar.Picture> picture = report.map(r -> radarCache.picture(r,
                () -> dev.voidcraft.client.hud.OverlayContacts.of(r).contacts(), eye.x, eye.y, eye.z, frame));
        List<dev.voidcraft.client.hud.OverlayContact> contacts = report.isPresent() ? radarCache.contacts()
                : List.of();
        boolean stale = ScienceClientState.ticksSinceReport() > RADAR_STALE_TICKS;
        int captionY = bottom - PLOT_ROW_STEP;
        RadarProjector.Disc disc = RadarProjector.draw(graphics, font, minecraft.getWindow(), x0 + 2, y0 + 2,
                split - 4, captionY - 2, picture, stale, accessibility, net.minecraft.Util.getMillis());
        radarDrawn = picture.map(p -> p.marks().size()).orElse(-1);
        radarUp = frame.up().name();
        radarHeading = frame.headingDegrees();
        radarWords(surface, disc, picture, stale, accessibility, x0, y0, split, captionY);
        int x = split + 4;
        int width = x0 + region.width() - x;
        int y = y0 + 4;
        surface.text(ConsoleTypography.LABEL, Component.translatable("voidcraft.tactical.radar.contacts",
                contacts.size()), x, y, ConsoleAccent.TACTICAL.headingArgb());
        y += PLOT_ROW_STEP + 2;
        List<dev.voidcraft.client.seat.holo.SeatHudModel.ContactRow> rows =
                dev.voidcraft.client.seat.holo.SeatHudModel.contacts(contacts, eye.x, eye.y, eye.z);
        // Every row is drawn whole or not at all, and the rest are counted, as on the Target page.
        int index = 0;
        for (; index < rows.size(); index++) {
            int room = bottom - y - (index + 1 < contacts.size() ? PLOT_ROW_STEP : 0);
            if (PLOT_ROW_STEP > room) {
                break;
            }
            dev.voidcraft.client.seat.holo.SeatHudModel.ContactRow row = rows.get(index);
            ConsoleState state = row.selected() ? ConsoleState.SELECTED
                    : dev.voidcraft.client.hud.TacticalOverlay.colourStateOf(row.relation().orElse(null));
            Component range = row.rangeMetres().isPresent()
                    ? Component.translatable("voidcraft.seat.holo.range", row.rangeMetres().getAsInt())
                    : row.rangeBand().map(band -> Component.translatable("voidcraft.seat.holo.band",
                            band.bucket() + 1, band.count()))
                            .orElse(Component.translatable("voidcraft.target_status.range.unknown"));
            // The lock's own state, by name: an acquisition or a broken lock never reads as a lock made.
            Component lock = row.lock().filter(state1 -> state1 != dev.voidcraft.model.lock.LockState.RELEASED)
                    .<Component>map(state1 -> Component.translatable(keyOf("voidcraft.tactical.radar.lock",
                            state1.name()), row.lockPermille() / 10))
                    .orElse(Component.empty());
            Component text = Component.translatable("voidcraft.tactical.radar.row", row.selected() ? ">" : " ",
                    row.token(), Component.translatable(row.relation()
                            .map(r -> keyOf("voidcraft.overlay.relation", r.name()))
                            .orElse("voidcraft.overlay.relation.unknown")), range, lock);
            surface.text(ConsoleTypography.VALUE, surface.clip(text, width), x, y,
                    ConsolePalette.stateArgb(state, accessibility));
            y += PLOT_ROW_STEP;
        }
        if (index < contacts.size()) {
            surface.text(ConsoleTypography.UNIT, Component.translatable(TacticalConsolePanel.MORE_ROWS_KEY,
                    contacts.size() - index), x, y, ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
    }

    /**
     * The ship whose heading turns the radar: the console's own, found once from the block the console was opened at
     * (the block under the crosshair, when it is a bridge station), or the ship carrying the player, which is how every
     * other value on this screen finds her, when that block could not be read.
     */
    private Optional<Long> radarShip() {
        if (consoleShip == null && minecraft != null && minecraft.level != null) {
            consoleShip = Optional.empty();
            if (minecraft.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit) {
                ClientBlock block = ClientBlock.hit(minecraft.level, hit);
                if (block.level().getBlockEntity(block.pos()) instanceof BridgeStationBlockEntity) {
                    consoleShip = block.owner();
                }
            }
        }
        if (consoleShip != null && consoleShip.isPresent()) {
            radarShip = RadarShip.CONSOLE;
            return consoleShip;
        }
        Optional<Long> carrying = currentShip();
        radarShip = carrying.isPresent() ? RadarShip.CARRYING : RadarShip.NONE;
        return carrying;
    }

    /** Where the radar's ship came from. */
    private enum RadarShip {
        /** The ship owning the console block it was opened at. */
        CONSOLE,
        /** The ship carrying the player, as the screen's other values find her. */
        CARRYING,
        /** Neither: the disc is north up. */
        NONE
    }

    /** The radar's words, in the console's own type: north, the two labelled rings, NO FEED, and the caption. */
    private void radarWords(TacticalConsoleSurface surface, RadarProjector.Disc disc,
            Optional<PlotRadar.Picture> picture, boolean stale, AccessibilityConfig accessibility, int x0, int y0,
            int split, int captionY) {
        int heading = ConsoleAccent.TACTICAL.headingArgb();
        int unit = ConsolePalette.textArgb(ConsoleTypography.UNIT);
        int half = font.lineHeight / 2;
        if (picture.isEmpty()) {
            Component none = Component.translatable("voidcraft.tactical.radar.no_feed");
            surface.text(ConsoleTypography.HEADING, none, (int) Math.round(disc.cx() - surface.width(none) / 2.0),
                    (int) Math.round(disc.cy() + disc.radius() * 0.3), ConsolePalette.stateArgb(
                            ConsoleState.CRITICAL, accessibility));
            Component caption = surface.clip(Component.translatable("voidcraft.tactical.radar.caption.no_feed"),
                    split - x0 - 8);
            surface.text(ConsoleTypography.LABEL, caption, (x0 + split - surface.width(caption)) / 2, captionY,
                    heading);
            return;
        }
        PlotRadar.Picture radar = picture.get();
        double[] north = radar.north();
        Component northMark = Component.translatable("voidcraft.plot.north");
        // Just outside the triangle, clear of the rim, whichever way north lies.
        double out = disc.radius() * 1.09 + font.lineHeight * 0.7;
        surface.text(ConsoleTypography.LABEL, northMark,
                (int) Math.round(disc.cx() + north[0] * out - surface.width(northMark) / 2.0),
                (int) Math.round(disc.cy() + north[1] * out) - half, heading);
        // The half-range and full-range rings are labelled down and right of her, where ahead is not.
        double diagonal = Math.sqrt(0.5);
        for (int ring : new int[] {2, 4}) {
            Component label = Component.literal(PlotRadar.rangeLabel(radar.rangeMetres() * ring / 4.0));
            double rr = disc.radius() * ring / 4.0;
            surface.text(ConsoleTypography.UNIT, label, (int) Math.round(disc.cx() + rr * diagonal + 2),
                    (int) Math.round(disc.cy() + rr * diagonal - 2), unit);
        }
        // Notes stand in the frame's top left corner, which the round disc leaves clear.
        int noteY = y0 + 6;
        int noteX = x0 + 6;
        if (radar.strobes()) {
            surface.text(ConsoleTypography.UNIT, Component.translatable("voidcraft.tactical.radar.note.strobes"),
                    noteX, noteY, unit);
            noteY += PLOT_ROW_STEP - 2;
        }
        // What the disc leaves off is counted, never silently dropped; the designated one is named.
        if (radar.targetOffDisc()) {
            surface.text(ConsoleTypography.UNIT, Component.translatable("voidcraft.tactical.radar.note.target_off"),
                    noteX, noteY, ConsolePalette.stateArgb(ConsoleState.SELECTED, accessibility));
            noteY += PLOT_ROW_STEP - 2;
        }
        if (radar.notOnDisc() > 0) {
            surface.text(ConsoleTypography.UNIT, Component.translatable("voidcraft.tactical.radar.note.off_disc",
                    radar.notOnDisc()), noteX, noteY, unit);
            noteY += PLOT_ROW_STEP - 2;
        }
        if (stale) {
            surface.text(ConsoleTypography.UNIT, Component.translatable("voidcraft.tactical.radar.note.stale"),
                    noteX, noteY, ConsolePalette.stateArgb(ConsoleState.STALE, accessibility));
        }
        Component caption = surface.clip(Component.translatable(keyOf("voidcraft.tactical.radar.caption",
                radar.up().name()), PlotRadar.rangeLabel(radar.rangeMetres())), split - x0 - 8);
        surface.text(ConsoleTypography.LABEL, caption, (x0 + split - surface.width(caption)) / 2, captionY,
                stale ? ConsolePalette.stateArgb(ConsoleState.STALE, accessibility) : heading);
    }

    private void drawPlot(GuiGraphics graphics, LockTracker locks, AccessibilityConfig accessibility) {
        plotDrawer.render(graphics, font, leftPos, topPos, ScienceClientState.current(), locks,
                ScienceClientState.tick(), accessibility, ContactPlotPaging.page());
        // Only a legend that actually has another page offers the button that turns to it.
        pageButton.visible = plotDrawer.pages() > 1;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // The game turns key presses into key-mapping clicks only while no screen is open, so the page
        // key the legend names would do nothing here unless this screen answers it itself.
        if (page == TacticalPage.PLOT && !overlayView && !plotRadar && ContactPlotPaging.matches(keyCode, scanCode)) {
            ContactPlotPaging.next();
            return true;
        }
        // ADR-0119: the number keys choose a page, as its tab does; 1 is the first tab.
        int tab = keyCode - org.lwjgl.glfw.GLFW.GLFW_KEY_1;
        if (!overlayView && tab >= 0 && tab < TacticalPage.values().length) {
            showPage(TacticalPage.values()[tab]);
            return true;
        }
        // Issue #505: H opens the holographic console in this one's place, on the same menu, for the session.
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_H && minecraft != null && minecraft.player != null) {
            if (TacticalHoloScreen.swapKeyDown) {
                // H still held from the swap that opened this screen: one press swaps once.
                return true;
            }
            TacticalHoloScreen.swapKeyDown = true;
            TacticalHoloScreen.swapping = true;
            dev.voidcraft.client.tactical.holo.TacticalLayoutMode.choose(
                    dev.voidcraft.client.tactical.holo.TacticalLayoutMode.HOLO);
            PlayerViewFov.zoom(ViewZoom.minimum());
            minecraft.setScreen(new TacticalHoloScreen(menu, minecraft.player.getInventory(), title));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_H) {
            TacticalHoloScreen.swapKeyDown = false;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    /** What the Banks page was last derived from, compared by value. */
    private record BanksInputs(
            Optional<TacticalReadinessProjection> readiness,
            Optional<SalvoResult> salvo,
            Optional<FireResult> latest,
            FireFeedbackPresentation.Line latestLine,
            List<ConsoleText> targetLines,
            boolean targetHeld) {
    }

    /** What the view was last derived from, compared by value to skip re-deriving an unchanged view. */
    private record Inputs(
            Optional<ScienceProjection> science,
            List<Readout> locks,
            Optional<BridgeReadoutProjection> readout,
            Optional<TacticalReadinessProjection> readiness) {
    }

    private Optional<Long> currentShip() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return ClientShips.engine().shipCarrying(minecraft.player);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!overlayView) {
            // The overlay view looks out at the world, so the world behind it is not dimmed.
            renderBackground(graphics);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (overlayView) {
            // The panel is hidden, so its rectangle would put the strip over the view's own read-out
            // (live: the ship condition line ran through the target line). It stands on the read-out
            // instead, which stands on the command row.
            int edge = viewFoot.readoutTop();
            alertStrip.draw(graphics, minecraft, 4, edge, width - 8, height - edge);
        } else {
            alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
        }
        feedbackTooltip(graphics, mouseX, mouseY);
    }
}
