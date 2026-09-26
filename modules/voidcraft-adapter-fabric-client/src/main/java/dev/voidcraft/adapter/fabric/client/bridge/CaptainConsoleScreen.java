package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-gold sci-fi console screen for Captain: this ship's own ambient alert severity,
 * and nothing else.
 *
 * <p>Read-only, deliberately the full extent of what a Captain seat sees here. Per ADR-0019
 * Decision D3, ship-wide severity is crew information every station shares, while the individual
 * causes behind it are role information gated to the domain each alert belongs to — Captain holds
 * none of {@code SHIELDS}, {@code POWER}, or {@code DAMAGE_CONTROL}, so {@link
 * BridgeAlertProjection#entries()} is empty here and stays that way; this screen does not draw it,
 * and does not attempt to widen what the seat may see. {@link CaptainConsoleMenu}'s own javadoc is
 * why nothing here reads its vanilla {@link net.minecraft.world.inventory.ContainerData}: this
 * screen carries no command buttons at all.
 */
public final class CaptainConsoleScreen extends AbstractContainerScreen<CaptainConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFFFFD060;
    private static final int HEADING_COLOR = 0xFFFFECB0;

    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public CaptainConsoleScreen(CaptainConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.captain_console.title"));
        this.imageWidth = 216;
        this.imageHeight = 90;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Optional<BridgeAlertProjection> alerts = currentAlerts();
        int shipAlertForBorder = alerts.map(a -> a.shipLevel().ordinal()).orElse(0);

        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, PANEL_BORDER, shipAlertForBorder);

        int left = leftPos + ConsoleSpacing.PANEL_PADDING;
        int top = topPos + 8;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, left, top, HEADING_COLOR);

        if (alerts.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), left, top + 20,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }

        int y = top + 22;
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                Component.translatable("voidcraft.captain.overview"), left, y);
        y += ConsoleSpacing.ROW_HEIGHT;

        int shipAlert = alerts.get().shipLevel().ordinal();
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, conditionLine(shipAlert), left, y,
                AlertPalette.levelArgb(shipAlert, accessibility));
    }

    private static Component conditionLine(int shipAlert) {
        Component value = Component.translatable(ALERT_KEYS[Math.min(shipAlert, ALERT_KEYS.length - 1)]);
        return Component.translatable(
                "voidcraft.console.label_value", Component.translatable("voidcraft.captain.condition"), value);
    }

    private Optional<BridgeAlertProjection> currentAlerts() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available)
                .map(BridgeReadoutProjection::alerts);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
    }
}
