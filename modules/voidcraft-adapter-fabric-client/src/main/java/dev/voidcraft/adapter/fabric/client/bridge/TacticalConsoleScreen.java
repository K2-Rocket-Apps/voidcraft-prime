package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPaging;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TacticalConsolePresentation;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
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
 * scoped to the ship this player is standing on ({@link VsClientShipTransforms#shipCarrying}). Where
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
 * <p>Issue #164 adds a <b>plot view</b>: the Plot button swaps the section boxes for the tactical
 * contact plot, drawn by {@link TacticalPlotView} with the same panel the corner HUD uses, from the same Science
 * report and the same lock tracker, over {@link TacticalConsolePanel#plotRegion}. It is a view, not a
 * command: nothing is sent to the server when it is opened or when its legend is paged, and the
 * alert band, the designation buttons and the command bar stay in place and keep working beside it.
 * The shield overcharge buttons belong to a section the plot covers, so they are hidden while it is
 * open. Unlike the HUD, the plot view draws a vacant report as an empty sky: whoever is looking at it
 * is seated here, and an empty sky is their answer.
 */
public final class TacticalConsoleScreen extends AbstractContainerScreen<TacticalConsoleMenu> {

    private Inputs lastInputs;
    private TacticalConsoleView lastView;

    /** Whether the plot view is showing in place of the section boxes. Local to this screen. */
    private boolean plotView;
    private Button plotButton;
    private Button pageButton;
    private final List<Button> coveredByPlot = new ArrayList<>();
    private final TacticalPlotView plotDrawer = new TacticalPlotView();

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
        coveredByPlot.clear();
        add(TacticalConsolePanel.fireSlot(), "voidcraft.tactical.fire_primary",
                "voidcraft.tactical.fire_primary.tooltip", BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_FIRE);
        add(TacticalConsolePanel.launchSlot(), "voidcraft.tactical.launch_primary",
                "voidcraft.tactical.launch_primary.tooltip", BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_FIRE);
        add(TacticalConsolePanel.pointDefenseSlot(0), "voidcraft.tactical.point_defense.button.off",
                "voidcraft.tactical.point_defense.set.tooltip",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_OFF);
        add(TacticalConsolePanel.pointDefenseSlot(1), "voidcraft.tactical.point_defense.button.auto",
                "voidcraft.tactical.point_defense.set.tooltip",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_AUTO);
        add(TacticalConsolePanel.pointDefenseSlot(2), "voidcraft.tactical.point_defense.button.manual",
                "voidcraft.tactical.point_defense.set.tooltip",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_MANUAL);
        for (ShieldRegion region : ShieldRegion.values()) {
            int nominalId = BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + region.ordinal() * 2;
            Component regionName = Component.translatable(keyOf("voidcraft.shields.region", region.name()));
            coveredByPlot.add(addButton(TacticalConsolePanel.overchargeSlot(region, false),
                    Component.translatable("voidcraft.tactical.overcharge.nominal_short"),
                    Component.translatable("voidcraft.tactical.overcharge.nominal.tooltip", regionName), nominalId));
            coveredByPlot.add(addButton(TacticalConsolePanel.overchargeSlot(region, true),
                    Component.translatable("voidcraft.tactical.overcharge.boost_short"),
                    Component.translatable("voidcraft.tactical.overcharge.boost.tooltip", regionName), nominalId + 1));
        }
        add(TacticalConsolePanel.designateSlot(), "voidcraft.tactical.designate_next",
                "voidcraft.tactical.designate_next.tooltip", BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT);
        add(TacticalConsolePanel.releaseSlot(), "voidcraft.tactical.release_target",
                "voidcraft.tactical.release_target.tooltip", BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET);
        plotButton = addRenderableWidget(localButton(TacticalConsolePanel.plotSlot(),
                Component.translatable(PLOT_SHOW_KEY), Component.translatable("voidcraft.tactical.plot.tooltip"),
                button -> showPlot(!plotView)));
        pageButton = addRenderableWidget(localButton(TacticalConsolePanel.plotPageSlot(),
                Component.translatable("voidcraft.tactical.plot.page"),
                Component.translatable("voidcraft.tactical.plot.page.tooltip", ContactPlotPaging.HINT),
                button -> ContactPlotPaging.next()));
        showPlot(plotView);
    }

    private static final String PLOT_SHOW_KEY = "voidcraft.tactical.plot.show";
    private static final String PLOT_HIDE_KEY = "voidcraft.tactical.plot.hide";

    /** Opens or closes the plot view: which buttons are live follows what is drawn under them. */
    private void showPlot(boolean show) {
        plotView = show;
        plotButton.setMessage(Component.translatable(show ? PLOT_HIDE_KEY : PLOT_SHOW_KEY));
        pageButton.visible = false;
        for (Button covered : coveredByPlot) {
            covered.visible = !show;
        }
    }

    /** A button that changes only what this screen shows; it sends nothing to the server. */
    private Button localButton(TacticalConsolePanel.Slot slot, Component label, Component tooltip,
            Button.OnPress action) {
        return Button.builder(label, action)
                .bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(tooltip))
                .build();
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private void add(TacticalConsolePanel.Slot slot, String labelKey, String tooltipKey, int buttonId) {
        addButton(slot, Component.translatable(labelKey), Component.translatable(tooltipKey), buttonId);
    }

    private Button addButton(TacticalConsolePanel.Slot slot, Component label, Component tooltip, int buttonId) {
        return addRenderableWidget(Button.builder(label, b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(tooltip))
                .build());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        LockTracker locks = ScienceClientState.locks();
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
        }
        TacticalConsoleView view = lastView;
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
                accessibility);
        if (plotView && menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0) {
            drawPlot(graphics, locks, accessibility);
        } else {
            pageButton.visible = false;
        }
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
        if (plotView && ContactPlotPaging.matches(keyCode, scanCode)) {
            ContactPlotPaging.next();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
        return VsClientShipTransforms.shipCarrying(minecraft.player);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
