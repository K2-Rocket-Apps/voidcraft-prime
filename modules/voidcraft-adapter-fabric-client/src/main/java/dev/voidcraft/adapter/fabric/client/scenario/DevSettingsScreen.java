package dev.voidcraft.adapter.fabric.client.scenario;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.devcommand.DevSettingsMenu;
import dev.voidcraft.adapter.fabric.devcommand.DevUiSettings;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * Voidcraft-styled settings panel. The first toggle controls the *automatic* block orientation
 * chooser, not the sneak-right-click editor. Remaining toggles use the existing live accessibility
 * configuration instead of introducing unused developer flags.
 */
public final class DevSettingsScreen extends AbstractContainerScreen<DevSettingsMenu> {

    private static final int WIDTH = 368;
    private static final int HEIGHT = 242;
    private static final int FIRST_ROW = 51;
    private static final int ROW_HEIGHT = 29;
    private static final int ACCENT = 0xFF5FA8D3;
    private static final int TEXT = 0xFFE8F1F8;
    private static final int MUTED = 0xFF9FB3C2;
    private static final String[] LABELS = {
        "Orientation popup on block placement",
        "Reduce interface motion",
        "Reduce alert flashing",
        "Color-safe alert palette",
        "Show text labels on alerts"
    };

    private final Button[] switches = new Button[LABELS.length];
    /** While a request is in flight, another click must not send a duplicate toggle. */
    private long waitingForSync = -1;

    public DevSettingsScreen(DevSettingsMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = WIDTH;
        imageHeight = HEIGHT;
        inventoryLabelY = Integer.MIN_VALUE;
        titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        for (int index = 0; index < switches.length; index++) {
            int chosen = index;
            switches[index] = addRenderableWidget(HoloButton.holo(Component.empty(),
                    pressed -> toggle(chosen))
                    .bounds(leftPos + WIDTH - 84, topPos + FIRST_ROW + index * ROW_HEIGHT + 3,
                            70, 18).build());
        }
        addRenderableWidget(HoloButton.holo(Component.literal("CLOSE"),
                pressed -> onClose()).bounds(leftPos + WIDTH - 94, topPos + HEIGHT - 29, 80, 18)
                .build());
        refreshLabels();
    }

    private void toggle(int index) {
        if (index == 0) {
            if (minecraft == null || minecraft.gameMode == null || waitingForSync != -1) {
                return;
            }
            // No optimistic state: a refused request must not change placement behavior.
            waitingForSync = DevUiSettings.clientSyncVersion();
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0);
        } else {
            AccessibilityConfig old = AccessibilityHolder.get();
            AccessibilityConfig next = new AccessibilityConfig(
                    index == 1 ? !old.motionReduced() : old.motionReduced(),
                    index == 2 ? !old.flashReduced() : old.flashReduced(),
                    old.shakeReduced(),
                    old.volumeScale(),
                    index == 3 ? !old.colorSafePalette() : old.colorSafePalette(),
                    index == 4 ? !old.textAlternatives() : old.textAlternatives());
            AccessibilityHolder.set(next);
        }
        refreshLabels();
    }

    private void refreshLabels() {
        if (waitingForSync != -1 && DevUiSettings.clientSyncVersion() != waitingForSync) {
            waitingForSync = -1;
        }
        switches[0].active = waitingForSync == -1;
        AccessibilityConfig access = AccessibilityHolder.get();
        boolean[] states = {
            DevUiSettings.clientPlacementPopupEnabled(),
            access.motionReduced(),
            access.flashReduced(),
            access.colorSafePalette(),
            access.textAlternatives()
        };
        for (int index = 0; index < switches.length; index++) {
            switches[index].setMessage(Component.literal(states[index] ? "ON" : "OFF"));
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // The packet receiver changes the authoritative client state on the main thread.
        refreshLabels();
        HoloChrome.panel(graphics, leftPos, topPos, WIDTH, HEIGHT, ACCENT);
        graphics.drawString(font, "VOIDCRAFT  /  DEVELOPER SETTINGS",
                leftPos + 12, topPos + 11, TEXT, false);
        graphics.drawString(font, "Personal controls  //  changes take effect immediately",
                leftPos + 12, topPos + 27, MUTED, false);
        for (int index = 0; index < LABELS.length; index++) {
            int y = topPos + FIRST_ROW + index * ROW_HEIGHT;
            graphics.fill(leftPos + 10, y, leftPos + WIDTH - 10, y + 24, 0xB0121A24);
            graphics.renderOutline(leftPos + 10, y, WIDTH - 20, 24, 0xFF2C4E66);
            graphics.drawString(font, LABELS[index], leftPos + 17, y + 8, TEXT, false);
        }
        graphics.drawString(font, "Popup OFF: place directional blocks normally.",
                leftPos + 12, topPos + 201, MUTED, false);
        graphics.drawString(font, "Sneak-right-click still opens the block orientation editor.",
                leftPos + 12, topPos + 212, MUTED, false);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // All text is drawn with the panel in renderBg.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}
