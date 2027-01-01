package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenConsoleMenu;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleAlertStrip;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.viewscreen.ViewerKeys;
import dev.voidcraft.client.viewscreen.ViewerPanelLayout;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The viewscreen console (ADR-0078 D8): the main viewer's own station. One click shows a hull view — FWD,
 * AFT, PORT, STBD, UP, DOWN — or the chase view, tracks the designated contact, zooms or resets, for every
 * screen aboard at once; the live selection is lit, a view with no working camera is disabled and says
 * why, and a live preview shows what the screens show.
 *
 * <p><b>Full view</b> ({@code F}, or the key at the panel's top right) puts the main viewer's picture
 * across the whole window, with the same shortcuts: {@code 1}–{@code 6} the hull views, {@code C} chase,
 * {@code T} track, {@code +}/{@code −} zoom, {@code R} reset. Every press goes to the server through the
 * seat's own lease; the console changes nothing itself.
 */
public final class ViewscreenConsoleScreen extends AbstractContainerScreen<ViewscreenConsoleMenu>
        implements FocusSurface {

    private static final int PANEL_BORDER = 0xFF40C8E0;
    private static final int HEADING_COLOR = 0xFFA0E8F8;
    private static final int FULL_KEY_WIDTH = 64;

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();
    private final ViewerControlPanel panel = new ViewerControlPanel(true);
    private boolean full;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public ViewscreenConsoleScreen(ViewscreenConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable(ViewerKeys.TITLE));
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        Rect window = ViewerPanelLayout.consoleWindow(width, height);
        this.imageWidth = window.width();
        this.imageHeight = window.height();
        super.init();
        this.leftPos = window.x();
        this.topPos = window.y();
        panel.layout(leftPos, topPos + ViewerPanelLayout.CONSOLE_HEADING, imageWidth,
                imageHeight - ViewerPanelLayout.CONSOLE_HEADING);
    }

    /** @return the panel, for a harness that photographs or audits it */
    public ViewerControlPanel panel() {
        return panel;
    }

    /** @return whether the full view is showing */
    public boolean fullView() {
        return full;
    }

    /**
     * Shows or hides the full view.
     *
     * @param show whether to show it
     */
    public void setFullView(boolean show) {
        full = show;
    }

    private Optional<ViewerStatus> status() {
        return ViewerControlPanel.statusOf(menu::status);
    }

    private Optional<Long> ship() {
        return minecraft == null || minecraft.player == null
                ? Optional.empty()
                : ClientShips.engine().shipCarrying(minecraft.player);
    }

    private void send(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        if (full) {
            renderFull(graphics, accessibility);
            return;
        }
        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, PANEL_BORDER, 0);
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, leftPos + 8, topPos + 6, HEADING_COLOR);
        int keyX = leftPos + imageWidth - FULL_KEY_WIDTH - 6;
        boolean hover = mouseX >= keyX && mouseX < keyX + FULL_KEY_WIDTH && mouseY >= topPos + 3
                && mouseY < topPos + 15;
        HoloChrome.key(graphics, font, keyX, topPos + 3, FULL_KEY_WIDTH, 12,
                Component.translatable(ViewerKeys.FULL_VIEW), true, hover, PANEL_BORDER);
        panel.render(graphics, font, mouseX, mouseY, status(), ship(), accessibility);
    }

    /**
     * The full view: the main viewer's picture across the window at 16:9, a line saying what it is, and
     * the shortcuts along the foot.
     */
    private void renderFull(GuiGraphics graphics, AccessibilityConfig accessibility) {
        graphics.fill(0, 0, width, height, 0xFF000000);
        int pictureWidth = Math.min(width, (height - 24) * 16 / 9);
        int pictureHeight = pictureWidth * 9 / 16;
        int x = (width - pictureWidth) / 2;
        int y = Math.max(0, (height - 24 - pictureHeight) / 2);
        Optional<ViewerStatus> status = status();
        ship().ifPresent(id -> ViewscreenRenderer.requestShip(id, pictureWidth, pictureHeight));
        Optional<ViewscreenRenderTargets.Picture> texture = ship().filter(ignored -> status
                        .map(viewer -> viewer.signal().ordinal() >= 2).orElse(false))
                .flatMap(ViewscreenRenderer::pictureForShip);
        if (texture.isPresent()) {
            ViewscreenFullscreenScreen.drawTarget(graphics, x, y, pictureWidth, pictureHeight, texture.get());
        } else {
            graphics.fill(x, y, x + pictureWidth, y + pictureHeight, 0xFF07131D);
            Component note = Component.translatable(status.map(viewer -> viewer.signal().ordinal() >= 2
                    ? ViewerKeys.NO_PREVIEW
                    : dev.voidcraft.client.viewscreen.ViewscreenPresentation.textKey(viewer.signal()))
                    .orElse(ViewerKeys.NO_SHIP));
            graphics.drawCenteredString(font, note, width / 2, y + pictureHeight / 2 - 4,
                    ConsolePalette.TEXT_PRIMARY);
        }
        Component keys = ConsoleChrome.fit(font, Gamepad.active() ? Gamepad.prompt(ViewerKeys.CONTROLS, Action.BACK)
                : Component.translatable(ViewerKeys.HOTKEYS).copy()
                        .append("  ·  ").append(Component.translatable(ViewerKeys.CONTROLS)), width - 8);
        graphics.fill(0, height - 20, width, height, 0xC0081018);
        graphics.drawString(font, keys, 4, height - 14, ConsolePalette.TEXT_INFO, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!full) {
            renderBackground(graphics);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (!full) {
            alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && !full) {
            int keyX = leftPos + imageWidth - FULL_KEY_WIDTH - 6;
            if (mouseX >= keyX && mouseX < keyX + FULL_KEY_WIDTH && mouseY >= topPos + 3 && mouseY < topPos + 15) {
                full = true;
                return true;
            }
            if (panel.mouseClicked(mouseX, mouseY, status(), this::send)) {
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_F) {
            full = !full;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && full) {
            full = false;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_KP_ADD) {
            return panel.charTyped('+', status(), this::send);
        }
        if (keyCode == GLFW.GLFW_KEY_KP_SUBTRACT) {
            return panel.charTyped('-', status(), this::send);
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (panel.charTyped(character, status(), this::send)) {
            return true;
        }
        return super.charTyped(character, modifiers);
    }

    @Override
    public void controls(java.util.List<Focus> targets) {
        if (!full) {
            panel.controls(targets);
            targets.add(new Focus(leftPos + imageWidth - FULL_KEY_WIDTH - 6, topPos + 3, FULL_KEY_WIDTH, 12));
        }
    }
}
