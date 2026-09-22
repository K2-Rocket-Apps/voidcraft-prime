package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Tactical console: this seat's target locks on top, and this hull's own shield/weapon command
 * surface below.
 *
 * <p>The top panel is Issue #163's: this seat's locks, drawn by the one shared {@code
 * LockIndicator} — the corner HUD ({@code ScienceHud}) calls it with the screen's own origin, and
 * {@link TacticalConsolePanel} calls the same method with this panel's, so the two surfaces can
 * never disagree about a lock. The locks never travel through this screen's menu; they arrive on
 * {@code voidcraft:science_report}, per observer, read from {@link ScienceClientState} — the same
 * store the HUD reads. That drawing is entirely {@link TacticalConsolePanel}'s, unchanged here.
 *
 * <p>The bottom panel is Issue #135's: every shield region's commanded and live state, the weapon
 * and launcher command surface, and this hull's own point-defense array setting. None of this comes
 * from {@link TacticalConsoleMenu}'s vanilla {@link net.minecraft.world.inventory.ContainerData} —
 * region detail is Tactical's own share of {@link BridgeReadoutProjection} ({@link
 * BridgeReadoutClientState}), scoped to whichever ship this player is currently standing on ({@link
 * VsClientShipTransforms#shipCarrying}), and the point-defense mount counts are this seat's own
 * {@code voidcraft:science} report ({@link ScienceClientState}) — the same source the Science HUD
 * and console read, per Issue #156. Chrome, colour and accessibility come from Issue #148's one
 * console visual language, exactly as {@link HelmConsoleScreen} and {@link EngineeringConsoleScreen}
 * already draw through it.
 *
 * <p>Every command button is added once in {@link #init()}, independent of whatever readout has or
 * has not arrived yet, matching {@link EngineeringConsoleScreen}'s own unconditional button layout;
 * only the status text drawn in {@link #renderBg} is gated on the readout being present.
 */
public final class TacticalConsoleScreen extends AbstractContainerScreen<TacticalConsoleMenu> {

    private static final int PANEL_BORDER = 0xFFFF5050;
    private static final int HEADING_COLOR = 0xFFFFB0B0;

    /** The lock panel occupies the top of the screen, unchanged from Issue #163. */
    private static final int COMMAND_PANEL_TOP = TacticalConsolePanel.HEIGHT + ConsoleSpacing.SECTION_GAP;

    private static final int COMMAND_PANEL_WIDTH = 320;

    private static final int HEADING_OFFSET = 8;
    private static final int SHIELDS_LABEL_OFFSET = HEADING_OFFSET + 22;
    private static final int REGIONS_START_OFFSET = SHIELDS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int REGION_BLOCK_HEIGHT = 24;
    private static final int REGIONS_END_OFFSET =
            REGIONS_START_OFFSET + REGION_BLOCK_HEIGHT * ShieldRegion.values().length;
    private static final int WEAPONS_LABEL_OFFSET = REGIONS_END_OFFSET + ConsoleSpacing.SECTION_GAP;
    private static final int WEAPONS_BUTTON_OFFSET = WEAPONS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int BUTTON_HEIGHT = 20;
    private static final int POINT_DEFENSE_LABEL_OFFSET =
            WEAPONS_BUTTON_OFFSET + BUTTON_HEIGHT + ConsoleSpacing.SECTION_GAP;
    private static final int POINT_DEFENSE_BUTTON_OFFSET =
            POINT_DEFENSE_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int COMMAND_PANEL_HEIGHT =
            POINT_DEFENSE_BUTTON_OFFSET + BUTTON_HEIGHT + ConsoleSpacing.PANEL_PADDING;

    private static final int REGION_BUTTON_WIDTH = 40;
    private static final int REGION_BUTTON_GAP = 2;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public TacticalConsoleScreen(TacticalConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.tactical_console.title"));
        this.imageWidth = Math.max(TacticalConsolePanel.WIDTH, COMMAND_PANEL_WIDTH);
        this.imageHeight = COMMAND_PANEL_TOP + COMMAND_PANEL_HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        int left = leftPos;
        int top = topPos + COMMAND_PANEL_TOP;
        int regionButtonX = left + imageWidth - ConsoleSpacing.PANEL_PADDING
                - (2 * REGION_BUTTON_WIDTH + REGION_BUTTON_GAP);
        for (ShieldRegion region : ShieldRegion.values()) {
            int blockTop = top + REGIONS_START_OFFSET + region.ordinal() * REGION_BLOCK_HEIGHT;
            int buttonY = blockTop + (REGION_BLOCK_HEIGHT - BUTTON_HEIGHT) / 2;
            int nominalId = BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + region.ordinal() * 2;
            int boostId = nominalId + 1;
            addRenderableWidget(commandButton(
                    regionButtonX, buttonY, REGION_BUTTON_WIDTH, "voidcraft.tactical.overcharge.nominal", nominalId));
            addRenderableWidget(commandButton(regionButtonX + REGION_BUTTON_WIDTH + REGION_BUTTON_GAP, buttonY,
                    REGION_BUTTON_WIDTH, "voidcraft.tactical.overcharge.boost", boostId));
        }

        int weaponsButtonY = top + WEAPONS_BUTTON_OFFSET;
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING, weaponsButtonY, 96,
                "voidcraft.tactical.weapon_fire", BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_FIRE));
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING + 100, weaponsButtonY, 96,
                "voidcraft.tactical.launcher_fire", BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_FIRE));

        int pdButtonY = top + POINT_DEFENSE_BUTTON_OFFSET;
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING, pdButtonY, 62,
                "voidcraft.pointdefense.headline.off", BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_OFF));
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING + 66, pdButtonY, 62,
                "voidcraft.pointdefense.headline.auto", BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_AUTO));
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING + 132, pdButtonY, 62,
                "voidcraft.pointdefense.headline.manual",
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_MANUAL));
    }

    private Button commandButton(int x, int y, int width, String translationKey, int buttonId) {
        return Button.builder(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, width, BUTTON_HEIGHT).build();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Optional<InterferenceBand> interference =
                ScienceClientState.current().flatMap(ScienceHudPresentation::interferenceRowOf);
        TacticalConsolePanel.render(
                new TacticalConsoleSurface(graphics, font),
                leftPos,
                topPos,
                title,
                menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0,
                menu.status(BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT),
                ScienceClientState.locks(),
                ScienceClientState.tick(),
                interference,
                accessibility);

        Optional<BridgeReadoutProjection> readout = currentReadout();
        int shipAlertForBorder = readout.map(r -> r.alerts().shipLevel().ordinal()).orElse(0);

        int left = leftPos;
        int top = topPos + COMMAND_PANEL_TOP;
        ConsoleChrome.panel(
                graphics, left, top, COMMAND_PANEL_WIDTH, COMMAND_PANEL_HEIGHT, PANEL_BORDER, shipAlertForBorder);

        int textLeft = left + ConsoleSpacing.PANEL_PADDING;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING,
                Component.translatable("voidcraft.tactical.shields"), textLeft, top + HEADING_OFFSET,
                HEADING_COLOR);

        Optional<TacticalStationProjection> tactical = readout
                .map(BridgeReadoutProjection::tactical)
                .filter(TacticalStationProjection::present);
        if (tactical.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), textLeft, top + SHIELDS_LABEL_OFFSET,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }

        for (TacticalStationProjection.ShieldRegionRow row : tactical.get().regions()) {
            int blockTop = top + REGIONS_START_OFFSET + row.region().ordinal() * REGION_BLOCK_HEIGHT;
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, regionStatusLine(row), textLeft, blockTop);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    regionDetailLine(row), textLeft, blockTop + ConsoleSpacing.ROW_HEIGHT);
        }

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.tactical.weapons"), textLeft, top + WEAPONS_LABEL_OFFSET);

        Component pointDefenseLine = Component.translatable("voidcraft.tactical.point_defense");
        Optional<ScienceHudPresentation.PointDefenseRow> pointDefense = ScienceClientState.current()
                .flatMap(ScienceHudPresentation::pointDefenseRowOf);
        if (pointDefense.isPresent()) {
            ScienceHudPresentation.PointDefenseRow row = pointDefense.get();
            Component headline = Component.translatable(
                    keyOf("voidcraft.pointdefense.headline", row.headline().name()));
            Component counts = Component.translatable(
                    "voidcraft.tactical.point_defense.counts", row.auto(), row.manual(), row.off());
            pointDefenseLine = pointDefenseLine.copy().append("  ").append(headline).append("  ").append(counts);
        }
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, pointDefenseLine, textLeft,
                top + POINT_DEFENSE_LABEL_OFFSET);
    }

    private static Component regionStatusLine(TacticalStationProjection.ShieldRegionRow row) {
        Component name = Component.translatable(keyOf("voidcraft.shields.region", row.region().name()));
        Component charge = Component.translatable("voidcraft.console.permille_percent",
                permillePercent(row.chargePermille()));
        Component line = Component.translatable("voidcraft.console.label_value_plain", name, charge);
        Component status = Component.translatable(
                row.enabled() ? "voidcraft.tactical.region.online" : "voidcraft.tactical.region.offline");
        line = line.copy().append("  ").append(status);
        if (row.collapsed()) {
            line = line.copy().append("  ").append(Component.translatable("voidcraft.tactical.region.collapsed"));
        }
        return line;
    }

    private static Component regionDetailLine(TacticalStationProjection.ShieldRegionRow row) {
        Component overcharge = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.tactical.region.overcharge_target"),
                Component.translatable(
                        "voidcraft.console.permille_percent", permillePercent(row.overchargeTargetPermille())));
        Component frequency = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.tactical.region.frequency"),
                Component.translatable(
                        "voidcraft.tactical.region.frequency_value", format(row.targetFrequencyDeciGhz() / 10.0)));
        Component reinforcement = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.tactical.region.reinforcement"),
                Component.translatable(
                        "voidcraft.console.permille_percent", permillePercent(row.reinforcementPermille())));
        return overcharge.copy().append("  ").append(frequency).append("  ").append(reinforcement);
    }

    private Optional<BridgeReadoutProjection> currentReadout() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available);
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static int permillePercent(int permille) {
        return permille / 10;
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
