package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.BarRow;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Layer;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.shield.ShieldColour;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The Captain's console: the whole-ship systems display. A turning 3D schematic of her own hull in
 * the middle — every compartment washed in the colour of its air, hit hull blocks glowing, every
 * installed system marked where it sits in the colour of its condition, the shield bubble lit face
 * by face in her own field colour, and her sensor contacts on a ring around her — with her shields,
 * power and reactors on the left and her weapons, hull, air and contacts on the right.
 *
 * <p><b>Everything on it is the server's.</b> The panels and the marks are drawn from the Captain
 * seat's own {@code ship_systems} projection (ADR-0061), which only a seat holding {@code COMMAND}
 * is sent; the contacts are the same seat's own Science report, which every seat receives. The
 * hull shape itself is the blocks the client already holds for the ship it stands in. When the feed
 * has not arrived, the panels say so rather than drawing a healthy ship.
 *
 * <p>Read-only: it issues no command. Drag the schematic to turn it (it resumes turning by itself a
 * few seconds later), scroll to zoom, and click a layer along the bottom to hide or show it.
 */
public final class CaptainConsoleScreen extends AbstractContainerScreen<CaptainConsoleMenu> {

    /** The layers a viewer has switched on, kept for as long as the client runs. */
    private static final EnumSet<Layer> LAYERS = EnumSet.allOf(Layer.class);

    private static final int PANEL_BORDER = 0xFFFFD060;
    private static final int HEADING_COLOR = 0xFFFFECB0;
    private static final int SECTION_COLOR = 0xFFFFC860;
    private static final int LINE = 10;
    private static final int BAR_ROW = 13;
    private static final int BUTTON_HEIGHT = 11;
    private static final double TURN_RADIANS_PER_SECOND = 0.16;
    private static final double IDLE_SECONDS_BEFORE_TURNING = 4.0;

    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();
    private final ShipSchematicView schematic = new ShipSchematicView();
    private final long openedNanos = System.nanoTime();
    private long lastFrameNanos = System.nanoTime();
    private long lastTouchedNanos = Long.MIN_VALUE;
    private double yaw = 0.75;
    private double pitch = 0.5;
    private double zoom = 1.0;
    private ScienceProjection plottedReport;
    private ContactPlot plot = ContactPlot.EMPTY;

    private int columnWidth;
    private int schematicX;
    private int schematicY;
    private int schematicWidth;
    private int schematicHeight;
    private final List<LayerButton> buttons = new ArrayList<>();

    private record LayerButton(Layer layer, int x, int y, int width) {
    }

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public CaptainConsoleScreen(CaptainConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.captain_console.title"));
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        this.imageWidth = Math.max(200, Math.min(width - 12, 640));
        this.imageHeight = Math.max(150, Math.min(height - 12, 360));
        super.init();
        columnWidth = Math.max(96, Math.min(150, imageWidth / 4));
        schematicX = leftPos + ConsoleSpacing.PANEL_PADDING + columnWidth + 6;
        schematicY = topPos + 22;
        schematicWidth = imageWidth - 2 * (ConsoleSpacing.PANEL_PADDING + columnWidth + 6);
        schematicHeight = imageHeight - 22 - BUTTON_HEIGHT - 10;
        buttons.clear();
        int x = schematicX;
        int y = topPos + imageHeight - BUTTON_HEIGHT - 5;
        for (Layer layer : Layer.values()) {
            int buttonWidth = font.width(Component.translatable(layer.key())) + 8;
            buttons.add(new LayerButton(layer, x, y, buttonWidth));
            x += buttonWidth + 3;
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Optional<Long> ship = currentShip();
        Optional<BridgeAlertProjection> alerts = ship.flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available)
                .map(BridgeReadoutProjection::alerts);
        int shipAlert = alerts.map(a -> a.shipLevel().ordinal()).orElse(0);
        // Opaque, unlike the smaller consoles: the display fills most of the screen, and chat or the
        // world showing through it would read as marks on the schematic.
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFF0B1016);
        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, PANEL_BORDER, shipAlert);

        int left = leftPos + ConsoleSpacing.PANEL_PADDING;
        int top = topPos + 7;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING,
                Component.translatable("voidcraft.systems.title"), left, top, HEADING_COLOR);
        alerts.ifPresent(level -> {
            Component condition = conditionLine(shipAlert);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, condition,
                    leftPos + imageWidth - ConsoleSpacing.PANEL_PADDING - font.width(condition), top,
                    AlertPalette.levelArgb(shipAlert, accessibility));
        });
        graphics.fill(left, topPos + 18, leftPos + imageWidth - ConsoleSpacing.PANEL_PADDING, topPos + 19,
                0x60FFD060);

        if (ship.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.systems.no_ship"), left, topPos + 26,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }
        long shipId = ship.get();
        double seconds = (System.nanoTime() - openedNanos) / 1.0e9;
        advanceTurn();

        Optional<ShipSystemsClientState.Received> received = ShipSystemsClientState.received(shipId);
        Optional<ShipSystemsProjection> systems = received.map(ShipSystemsClientState.Received::projection);
        int[] shown = shownCharges(received);
        ShieldColour colour = systems.map(ShipSystemsProjection::shieldColour).orElse(ShieldColour.DEFAULT);
        int bubbleRgb = ShieldImpactPalette.bubbleRgb(accessibility, colour);

        Optional<ScienceProjection> report = ScienceClientState.current();
        ScienceProjection current = report.orElse(null);
        if (current != plottedReport) {
            plottedReport = current;
            plot = current == null ? ContactPlot.EMPTY : ScienceHudPresentation.plotOf(current);
        }
        List<ShipSchematicView.ContactMark> contacts = contactMarks(shipId, accessibility);

        ShipSchematicView.Scene scene = new ShipSchematicView.Scene(
                systems, shown, bubbleRgb, contacts, seconds, EnumSet.copyOf(LAYERS), accessibility);
        boolean drawn = schematic.draw(graphics, minecraft, shipId, schematicX, schematicY, schematicWidth,
                schematicHeight, yaw, pitch, zoom, scene);
        if (!drawn) {
            centred(graphics, Component.translatable("voidcraft.systems.no_model"),
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
        }

        int columnTop = topPos + 24;
        int columnBottom = topPos + imageHeight - 6;
        int rightX = leftPos + imageWidth - ConsoleSpacing.PANEL_PADDING - columnWidth;
        if (systems.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    fit(Component.translatable("voidcraft.systems.no_feed"), columnWidth), left, columnTop,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
        } else {
            drawSections(graphics, SystemsDisplayPresentation.leftSections(systems.get(), shown), left, columnTop,
                    columnBottom, bubbleRgb, accessibility, true);
            Optional<Integer> contactCount = report.map(ignored -> plot.contacts().size());
            drawSections(graphics, SystemsDisplayPresentation.rightSections(systems.get(), contactCount), rightX,
                    columnTop, columnBottom, bubbleRgb, accessibility, false);
        }
        drawButtons(graphics, accessibility);
        Component hint = Component.translatable("voidcraft.systems.hint");
        int buttonsRight = buttons.isEmpty() ? schematicX : buttons.get(buttons.size() - 1).x()
                + buttons.get(buttons.size() - 1).width();
        int hintX = schematicX + schematicWidth - font.width(hint);
        if (hintX > buttonsRight + 6) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, hint, hintX,
                    topPos + imageHeight - BUTTON_HEIGHT - 3, ConsolePalette.TEXT_UNIT);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
        if (inSchematic(mouseX, mouseY)) {
            schematic.hoverAt(mouseX, mouseY)
                    .ifPresent(lines -> graphics.renderComponentTooltip(font, lines, mouseX, mouseY));
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (inSchematic(mouseX, mouseY)) {
            yaw += dragX * 0.012;
            pitch = Math.max(0.05, Math.min(1.45, pitch + dragY * 0.012));
            lastTouchedNanos = System.nanoTime();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (inSchematic(mouseX, mouseY)) {
            zoom = Math.max(0.7, Math.min(3.5, zoom * Math.pow(1.12, delta)));
            lastTouchedNanos = System.nanoTime();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (LayerButton layerButton : buttons) {
            if (mouseX >= layerButton.x() && mouseX < layerButton.x() + layerButton.width()
                    && mouseY >= layerButton.y() && mouseY < layerButton.y() + BUTTON_HEIGHT) {
                if (!LAYERS.remove(layerButton.layer())) {
                    LAYERS.add(layerButton.layer());
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** Turns the view by itself unless the viewer turned it recently, and never faster than real time. */
    private void advanceTurn() {
        long now = System.nanoTime();
        double elapsed = Math.min(0.25, (now - lastFrameNanos) / 1.0e9);
        lastFrameNanos = now;
        boolean idle = lastTouchedNanos == Long.MIN_VALUE
                || (now - lastTouchedNanos) / 1.0e9 > IDLE_SECONDS_BEFORE_TURNING;
        if (idle && !AccessibilityHolder.get().motionReduced()) {
            yaw += elapsed * TURN_RADIANS_PER_SECOND;
        }
    }

    /** Each face's charge as the display shows it: eased from the last projection to this one. */
    private static int[] shownCharges(Optional<ShipSystemsClientState.Received> received) {
        if (received.isEmpty()) {
            return new int[0];
        }
        ShipSystemsProjection now = received.get().projection();
        Optional<ShipSystemsProjection> before = received.get().previous();
        double since = (System.nanoTime() - received.get().arrivedNanos()) / 1.0e9;
        int[] shown = new int[now.shields().size()];
        Optional<ShipSystemsProjection> comparable =
                before.filter(previous -> previous.shields().size() == shown.length);
        for (int index = 0; index < shown.length; index++) {
            int to = now.shields().get(index).chargePermille();
            int from = comparable.isPresent() ? comparable.get().shields().get(index).chargePermille() : to;
            shown[index] = SystemsDisplayPresentation.tween(from, to, since);
        }
        return shown;
    }

    /** The seat's contacts, turned from world bearings into the ship's own frame for the ring. */
    private List<ShipSchematicView.ContactMark> contactMarks(long shipId, AccessibilityConfig accessibility) {
        if (plot.contacts().isEmpty() || minecraft == null || minecraft.level == null) {
            return List.of();
        }
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(minecraft.level, shipId);
        if (toWorld.isEmpty()) {
            return List.of();
        }
        Matrix4d toLocal = new Matrix4d(toWorld.get()).invert();
        List<ShipSchematicView.ContactMark> marks = new ArrayList<>();
        for (ContactPlot.Contact contact : plot.contacts()) {
            if (contact.placement() != ContactPlot.Placement.PLOTTED
                    && contact.placement() != ContactPlot.Placement.BEARING_ONLY) {
                continue;
            }
            double bearing = Math.toRadians((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0);
            // Clockwise from north: north is -Z in the world, east is +X.
            Vector3d local = toLocal.transformDirection(new Vector3d(Math.sin(bearing), 0.0, -Math.cos(bearing)));
            double span = Math.toRadians(contact.bearingToDegrees() - contact.bearingFromDegrees());
            double range = contact.placement() == ContactPlot.Placement.PLOTTED
                    ? (contact.rangeFrom() + contact.rangeTo()) / 2.0 : 1.0;
            int colour = ContactPlotLayout.colourOf(contact, accessibility);
            int alpha = (int) Math.round(((colour >>> 24) & 0xFF) * Math.max(0.3, contact.fade()));
            marks.add(new ShipSchematicView.ContactMark(local.x(), local.z(), span, range,
                    (alpha << 24) | (colour & 0xFFFFFF),
                    Component.translatable("voidcraft.systems.tooltip.contact",
                            Math.round((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0))));
        }
        return marks;
    }

    private void drawSections(GuiGraphics graphics, List<Section> sections, int x, int top, int bottom,
            int bubbleRgb, AccessibilityConfig accessibility, boolean shieldsFirst) {
        int y = top;
        for (int index = 0; index < sections.size(); index++) {
            Section section = sections.get(index);
            if (y + LINE > bottom) {
                return;
            }
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    fit(TacticalConsolePanel.componentOf(section.title()), columnWidth), x, y, SECTION_COLOR);
            graphics.fill(x, y + 9, x + columnWidth, y + 10, 0x40FFC860);
            y += LINE + 1;
            boolean shields = shieldsFirst && index == 0;
            for (Row row : section.rows()) {
                if (row instanceof TextRow text) {
                    if (y + LINE > bottom) {
                        return;
                    }
                    ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                            fit(TacticalConsolePanel.componentOf(text.text()), columnWidth), x, y,
                            textColour(text.state(), accessibility));
                    y += LINE;
                } else if (row instanceof BarRow bar) {
                    if (y + BAR_ROW > bottom) {
                        return;
                    }
                    ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                            fit(TacticalConsolePanel.componentOf(bar.label()), columnWidth), x, y,
                            textColour(bar.state(), accessibility));
                    int barY = y + 9;
                    graphics.fill(x, barY, x + columnWidth, barY + 2, ConsolePalette.BAR_TRACK);
                    int fill = shields && bar.state() == ConsoleState.NORMAL
                            ? 0xFF000000 | bubbleRgb
                            : bar.state() == ConsoleState.NORMAL
                                    ? ConsolePalette.INFO_FILL : ConsolePalette.stateArgb(bar.state(), accessibility);
                    graphics.fill(x, barY, x + columnWidth * bar.permille() / 1_000, barY + 2, fill);
                    y += BAR_ROW;
                }
            }
            y += 4;
        }
    }

    private void drawButtons(GuiGraphics graphics, AccessibilityConfig accessibility) {
        for (LayerButton button : buttons) {
            boolean on = LAYERS.contains(button.layer());
            int border = on ? 0xC0FFD060 : 0x50808890;
            graphics.fill(button.x(), button.y(), button.x() + button.width(), button.y() + BUTTON_HEIGHT,
                    on ? 0x50FFC040 : 0x30101418);
            graphics.fill(button.x(), button.y() + BUTTON_HEIGHT - 1, button.x() + button.width(),
                    button.y() + BUTTON_HEIGHT, border);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, Component.translatable(button.layer().key()),
                    button.x() + 4, button.y() + 2,
                    on ? ConsolePalette.TEXT_PRIMARY : ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
        }
    }

    private void centred(GuiGraphics graphics, Component text, int colour) {
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, text,
                schematicX + (schematicWidth - font.width(text)) / 2, schematicY + schematicHeight / 2, colour);
    }

    private static int textColour(ConsoleState state, AccessibilityConfig accessibility) {
        return state == ConsoleState.NORMAL ? ConsolePalette.TEXT_PRIMARY : ConsolePalette.stateArgb(state,
                accessibility);
    }

    /** The text cut to a width, with an ellipsis where it was cut. */
    private Component fit(Component text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        String ellipsis = "…";
        FormattedText head = font.substrByWidth(text, Math.max(0, width - font.width(ellipsis)));
        return Component.literal(head.getString() + ellipsis);
    }

    private boolean inSchematic(double mouseX, double mouseY) {
        return mouseX >= schematicX && mouseX < schematicX + schematicWidth
                && mouseY >= schematicY && mouseY < schematicY + schematicHeight;
    }

    private Optional<Long> currentShip() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(minecraft.player);
    }

    private static Component conditionLine(int shipAlert) {
        Component value = Component.translatable(ALERT_KEYS[Math.min(shipAlert, ALERT_KEYS.length - 1)]);
        return Component.translatable(
                "voidcraft.console.label_value", Component.translatable("voidcraft.captain.condition"), value);
    }
}
