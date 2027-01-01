package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ViewerButtons;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.viewscreen.ViewerControl;
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewerKeys;
import dev.voidcraft.client.viewscreen.ViewerPanelLayout;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The main viewer's controls as one reusable panel (ADR-0078 D8): big labelled one-click keys for the six
 * hull views, the chase view, tracking, zoom and reset, the live selection lit, a disabled key saying why,
 * and — where there is room — a live preview of the main viewer.
 *
 * <p>Any console page hosts it with a few lines, because every console's status words carry the viewer
 * ({@link BridgeStationBlockEntity#VIEWER_IDX}) and every console forwards a viewer button id to the
 * station pipeline ({@link ViewerButtons}):
 * <pre>{@code
 * ViewerControlPanel viewer = new ViewerControlPanel(true);
 * viewer.layout(x, y, width, height);                                   // in init()
 * viewer.render(graphics, font, mouseX, mouseY, status(), ship(), cfg); // in renderBg()
 * viewer.mouseClicked(mouseX, mouseY, status(), this::send);            // in mouseClicked()
 * viewer.charTyped(character, status(), this::send);                    // in charTyped()
 * }</pre>
 * where {@code status()} is {@link #statusOf} over the menu's words and {@code send} is
 * {@code minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id)}. The server decides every
 * press: the seat's role must hold the {@code VIEWSCREEN} domain and the seat its own lease.
 */
public final class ViewerControlPanel {

    private static final int KEY_BACK = 0xC0061826;
    private static final int KEY_HOVER = 0xD00C3040;
    private static final int KEY_BORDER = 0xA038A0C0;
    private static final int KEY_DISABLED_BACK = 0xB0101418;
    private static final int PREVIEW_FRAME = 0xFF6D8CA0;
    private static final int DIM = 0xFF6F7F8C;

    private final boolean withPreview;
    private ViewerPanelLayout layout = ViewerPanelLayout.of(0, 0, 1, 1, false);

    /**
     * @param withPreview whether to draw a live preview of the main viewer where there is room
     */
    public ViewerControlPanel(boolean withPreview) {
        this.withPreview = withPreview;
    }

    /**
     * The ship's viewer from a console menu's status words.
     *
     * @param status the menu's status reader, by index
     * @return the viewer, empty before it has arrived or while the console has no ship
     */
    public static Optional<ViewerStatus> statusOf(IntUnaryOperator status) {
        int base = BridgeStationBlockEntity.VIEWER_IDX;
        return ViewerStatus.read(status.applyAsInt(base), status.applyAsInt(base + 1), status.applyAsInt(base + 2));
    }

    /**
     * Places the panel.
     *
     * @param x the left edge
     * @param y the top edge
     * @param width the width
     * @param height the height
     */
    public void layout(int x, int y, int width, int height) {
        layout = ViewerPanelLayout.of(x, y, width, height, withPreview);
    }

    /** @return where everything is, for a caller that audits or photographs it */
    public ViewerPanelLayout currentLayout() {
        return layout;
    }

    /**
     * Draws the panel.
     *
     * @param graphics this frame's graphics
     * @param font the font
     * @param mouseX the pointer
     * @param mouseY the pointer
     * @param status the ship's viewer
     * @param shipId the engine id of the ship the console is on, for the preview
     * @param config the viewer's accessibility settings
     */
    public void render(GuiGraphics graphics, Font font, int mouseX, int mouseY, Optional<ViewerStatus> status,
            Optional<Long> shipId, AccessibilityConfig config) {
        Rect title = layout.title();
        Component heading = status.map(viewer -> Component.translatable(ViewerKeys.SHOWING,
                        TacticalConsolePanel.componentOf(ViewerHeader.left(viewer.view(), viewer.zoom(),
                                viewer.track() ? ViewerHeader.Track.CENTRED : ViewerHeader.Track.OFF)),
                        viewer.chosen() ? Component.empty() : Component.translatable(ViewerKeys.DEFAULT)))
                .orElse(Component.translatable(ViewerKeys.NO_SHIP));
        graphics.drawString(font, fit(font, heading, title.width()), title.x(), title.y(), ConsolePalette.TEXT_INFO,
                false);
        layout.preview().ifPresent(preview -> drawPreview(graphics, font, preview, status, shipId, config));
        Optional<ViewerControl> hovered = layout.keyAt(mouseX, mouseY);
        for (Map.Entry<ViewerControl, Rect> entry : layout.keys().entrySet()) {
            drawKey(graphics, font, entry.getKey(), entry.getValue(), status, hovered.orElse(null) == entry.getKey(),
                    config);
        }
        drawShip(graphics, layout.ship());
        Rect footer = layout.footer();
        Component footerText = hovered.flatMap(control -> reason(control, status))
                .orElse(Gamepad.prompt(ViewerKeys.HOTKEYS, Action.ACCEPT));
        graphics.drawString(font, fit(font, footerText, footer.width()), footer.x(), footer.y(), DIM, false);
    }

    /**
     * A click on the panel: sends the key's request when it is enabled.
     *
     * @param mouseX the pointer
     * @param mouseY the pointer
     * @param status the ship's viewer
     * @param send sends a menu button id
     * @return whether the click was on a key
     */
    public boolean mouseClicked(double mouseX, double mouseY, Optional<ViewerStatus> status, IntConsumer send) {
        Optional<ViewerControl> control = layout.keyAt(mouseX, mouseY);
        if (control.isEmpty()) {
            return false;
        }
        press(control.get(), status, send);
        return true;
    }

    /**
     * A typed shortcut: 1 to 6 for the hull views, C chase, T track, + and − zoom, R reset.
     *
     * @param character the character typed
     * @param status the ship's viewer
     * @param send sends a menu button id
     * @return whether it was a shortcut
     */
    public boolean charTyped(char character, Optional<ViewerStatus> status, IntConsumer send) {
        Optional<ViewerControl> control = ViewerControl.ofShortcut(character);
        if (control.isEmpty()) {
            return false;
        }
        press(control.get(), status, send);
        return true;
    }

    private static void press(ViewerControl control, Optional<ViewerStatus> status, IntConsumer send) {
        if (control.enabled(status)) {
            send.accept(ViewerButtons.idOf(control.request(status)));
        }
    }

    private void drawKey(GuiGraphics graphics, Font font, ViewerControl control, Rect key,
            Optional<ViewerStatus> status, boolean hovered, AccessibilityConfig config) {
        boolean enabled = control.enabled(status);
        boolean active = control.active(status);
        int accent = ConsolePalette.stateArgb(ConsoleState.SELECTED, config);
        int back = !enabled ? KEY_DISABLED_BACK : active ? fade(accent, 0.35) : hovered ? KEY_HOVER : KEY_BACK;
        graphics.fill(key.x(), key.y(), key.right(), key.bottom(), back);
        HoloChrome.outline(graphics, key.x(), key.y(), key.width(), key.height(), 2,
                active ? accent : hovered ? HoloChrome.argb(0xFF, HoloChrome.CYAN) : KEY_BORDER);
        if (active) {
            // A lit key is marked by more than its colour: a bar along its foot.
            graphics.fill(key.x() + 1, key.bottom() - 3, key.right() - 1, key.bottom() - 1, accent);
        }
        Component label = Component.translatable(control.labelKey());
        int labelColour = enabled ? (active ? 0xFFFFFFFF : ConsolePalette.TEXT_PRIMARY) : DIM;
        Optional<ViewerSectorState> state = status.flatMap(viewer -> control.state(viewer));
        boolean twoLines = state.isPresent() && key.height() >= 19;
        int labelY = key.y() + (twoLines ? 2 : (key.height() - 8) / 2);
        Component fitted = fit(font, label, key.width() - 10);
        graphics.drawString(font, fitted, key.x() + (key.width() - font.width(fitted)) / 2, labelY, labelColour,
                false);
        graphics.drawString(font, control.shortcut(), key.x() + 2, key.y() + 2, DIM, false);
        if (twoLines) {
            ViewerSectorState sector = state.get();
            Component word = Component.translatable(ViewerKeys.stateKey(sector));
            int colour = ConsolePalette.stateArgb(stateColour(sector), config);
            graphics.pose().pushPose();
            graphics.pose().translate(key.x() + key.width() / 2.0f, key.y() + 11.0f, 0.0f);
            graphics.pose().scale(0.75f, 0.75f, 1.0f);
            Component small = fit(font, word, (int) ((key.width() - 4) / 0.75f));
            graphics.drawString(font, small, -font.width(small) / 2, 0, colour, false);
            graphics.pose().popPose();
        }
    }

    private static ConsoleState stateColour(ViewerSectorState state) {
        return switch (state) {
            case LIVE -> ConsoleState.NORMAL;
            case DEGRADED, UNPOWERED -> ConsoleState.WARNING;
            case NO_SIGNAL -> ConsoleState.CRITICAL;
            case ABSENT -> ConsoleState.DISABLED;
        };
    }

    /** Why a hovered key is as it is: its view's state, or the zoom it is at. */
    private static Optional<Component> reason(ViewerControl control, Optional<ViewerStatus> status) {
        if (status.isEmpty()) {
            return Optional.empty();
        }
        return control.state(status.get()).map(state -> Component.translatable("voidcraft.viewer.reason",
                Component.translatable(control.labelKey()), Component.translatable(ViewerKeys.stateKey(state))));
    }

    /** A small ship outline, bow up, in the middle of the rose: the keys around it are the ship's sides. */
    private static void drawShip(GuiGraphics graphics, Rect cell) {
        int cx = cell.x() + cell.width() / 2;
        int top = cell.y() + 2;
        int bottom = cell.bottom() - 2;
        int height = Math.max(4, bottom - top);
        for (int row = 0; row < height; row++) {
            int half = Math.max(1, Math.min(5, row * 5 / Math.max(1, height / 2)));
            graphics.fill(cx - half, top + row, cx + half + 1, top + row + 1, 0x906D8CA0);
        }
        graphics.fill(cx, top - 1, cx + 1, top + 2, 0xFFB6D2DF);
    }

    private void drawPreview(GuiGraphics graphics, Font font, Rect preview, Optional<ViewerStatus> status,
            Optional<Long> shipId, AccessibilityConfig config) {
        graphics.fill(preview.x() - 1, preview.y() - 1, preview.right() + 1, preview.bottom() + 1, PREVIEW_FRAME);
        shipId.ifPresent(id -> ViewscreenRenderer.requestShip(id, preview.width(), preview.height()));
        Optional<ViewscreenRenderTargets.Picture> texture = shipId.isPresent()
                && status.map(viewer -> viewer.signal().ordinal() >= 2).orElse(false)
                ? ViewscreenRenderer.pictureForShip(shipId.get())
                : Optional.empty();
        if (texture.isPresent()) {
            ViewscreenFullscreenScreen.drawTarget(graphics, preview.x(), preview.y(), preview.width(), preview.height(),
                    texture.get());
            return;
        }
        graphics.fill(preview.x(), preview.y(), preview.right(), preview.bottom(), 0xFF07131D);
        Component note = status.map(viewer -> viewer.signal().ordinal() >= 2
                        ? Component.translatable(ViewerKeys.NO_PREVIEW)
                        : Component.translatable(dev.voidcraft.client.viewscreen.ViewscreenPresentation.textKey(
                                viewer.signal())))
                .orElse(Component.translatable(ViewerKeys.NO_SHIP));
        java.util.List<net.minecraft.util.FormattedCharSequence> lines = font.split(note, preview.width() - 8);
        int y = preview.y() + (preview.height() - lines.size() * 10) / 2;
        for (net.minecraft.util.FormattedCharSequence line : lines) {
            graphics.drawString(font, line, preview.x() + 4, y, ConsolePalette.stateArgb(ConsoleState.DISABLED, config),
                    false);
            y += 10;
        }
    }

    private static Component fit(Font font, Component text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = String.valueOf('…');
        String cut = font.plainSubstrByWidth(text.getString(), Math.max(0, maxWidth - font.width(ellipsis)));
        return Component.literal(cut + ellipsis);
    }

    private static int fade(int argb, double alpha) {
        int a = (int) Math.round(((argb >>> 24) & 0xFF) * alpha);
        return (a << 24) | (argb & 0xFFFFFF);
    }

    /**
     * The text a key is labelled with, for a harness that audits the panel with the client's own font.
     *
     * @param control the key
     * @return its label
     */
    public static ConsoleText labelOf(ViewerControl control) {
        return ConsoleText.of(control.labelKey());
    }

    public void controls(java.util.List<Focus> targets) {
        layout.keys().values().forEach(r -> targets.add(new Focus(r.x(), r.y(), r.width(), r.height())));
    }
}
