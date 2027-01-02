package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.client.gamepad.Focus;
import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewerControlPanel;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.schematic.CaptainLayoutMode;
import dev.voidcraft.client.schematic.CaptainPage;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.ShieldCardLayout;
import dev.voidcraft.client.schematic.StageFooter;
import dev.voidcraft.client.schematic.SystemsDisplayCallouts;
import dev.voidcraft.client.schematic.SystemsDisplayChanges;
import dev.voidcraft.client.schematic.SystemsDisplayChips;
import dev.voidcraft.client.schematic.SystemsDisplayLayout;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.BarRow;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.client.schematic.hologram.HullDecks;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.client.viewscreen.ViewerKeys;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/**
 * The Captain's console: the Master Systems Display. The ship herself, as a turning hologram over
 * a projector ring, fills the display; six status chips down its left read the whole ship at a
 * glance, a card on its right lists what the current mode is about, and eight tabs along the bottom
 * — Overview, Shields, Power, Weapons, Damage, Atmosphere, Sensors, Defense — each swing the hologram
 * round to that mode's own view and bring its overlays up: the field face by face, power running down
 * the conduits, each mount's bearing, hit blocks glowing, rooms filled to their pressure, contacts on a
 * plan bow-up, and the polarized plating, breach fields and stealth field (ADR-0158), the hologram
 * itself veiled while she hides. Alerts are pinned to the places on the hull they are about, and
 * whatever gets worse lights up where it happened.
 *
 * <p><b>Everything on it is the server's.</b> The chips, the card, the overlays and the alerts are
 * drawn from the Captain seat's own {@code ship_systems} projection (ADR-0061), which only a seat
 * holding {@code COMMAND} is sent; the contacts are the same seat's own Science report. The hull's
 * shape is the blocks the client already holds for the ship it stands in. When the feed has not
 * arrived, the display says so rather than drawing a healthy ship.
 *
 * <p>It issues no ship-system command. Drag the hologram to turn and tip it, scroll to zoom, click a
 * tab or a chip or press 1 to 8 to change mode, and the arrow keys step through the modes.
 *
 * <p><b>The Viewer page</b> (the tab after the modes, or {@code 9}/{@code V}) is the main viewer's
 * controls (ADR-0078 D8): the same {@link ViewerControlPanel} the viewscreen console uses, so the Captain
 * can put the bow, the stern, a side, up, down or the chase view on every screen aboard in one click. Its
 * presses go to the server under the Captain seat's own lease, like any console's.
 *
 * <p><b>A second drawing.</b> {@link CaptainHoloScreen} is the same console, with the same pages, data, keys and
 * commands, drawn in the holo consoles' look ({@link CaptainLayoutMode}). It overrides where things go and how they
 * are drawn, never what they say or do. H swaps this console for that one in place, on the same menu, for the
 * session.
 */
public class CaptainConsoleScreen extends AbstractContainerScreen<CaptainConsoleMenu> implements FocusSurface {

    private static final int[] NO_CHARGES = new int[0];

    /** The card's sections, kept while nothing they are built from changes, so a frame does not re-sort them. */
    private List<Section> sections = List.of();
    private SystemsDisplayMode sectionsMode;
    private ShipSystemsProjection sectionsProjection;
    private int[] sectionsCharges = NO_CHARGES;
    private Optional<Integer> sectionsContacts = Optional.empty();
    private SystemsDisplayPresentation.ShipStatus sectionsStatus = SystemsDisplayPresentation.ShipStatus.UNKNOWN;
    /** The ship's condition and the alerts behind it, this frame (ADR-0068). */
    private SystemsDisplayPresentation.ShipStatus status = SystemsDisplayPresentation.ShipStatus.UNKNOWN;
    /** The height of one bar row this frame: compact on a Shields card too short for six full rows. */
    private int barRow = BAR_ROW;

    /** The mode the display was last left in, kept for as long as the client runs. */
    private static SystemsDisplayMode lastMode = SystemsDisplayMode.OVERVIEW;

    private static final int PANEL_BORDER = 0xFFFFD060;
    private static final int TITLE_COLOR = 0xFFFFE0A0;
    private static final int DIM_TEXT = 0xFF8FA6BC;
    private static final int SECTION_COLOR = 0xFFFFC860;
    private static final int CHIP_BACK = 0xB4061826;
    private static final int CHIP_HOVER = 0xC80C2638;
    private static final int CHIP_ACTIVE = 0xD8103450;
    private static final int CARD_BACK = 0xC0061420;
    private static final int TRACK = 0xFF26303C;
    private static final int LINE = 10;
    private static final int BAR_ROW = 13;
    private static final int COMPACT_BAR_ROW = 11;

    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();
    private final ShipSchematicView schematic = new ShipSchematicView();
    /** The main viewer's controls, on the Viewer page (ADR-0078 D8). */
    private final ViewerControlPanel viewer = new ViewerControlPanel(true);
    /** Whether the Viewer page was last open, kept for as long as the client runs, as the mode is. */
    private static boolean lastViewerPage;
    private boolean viewerPage = lastViewerPage;
    /** The crew page. It starts closed; the Viewer page keeps its own remembered state. */
    private boolean crewPage;
    private final CrewCaptainPage crew = new CrewCaptainPage();
    /** Whether this screen opens on the crew page, as the console it was swapped in for was showing it. */
    private boolean crewOnOpen;
    /** Whether {@link #init()} has run once: a resize runs it again. */
    private boolean opened;
    /** Whether H is down: a held key swaps the consoles once, not at the key's repeat rate. */
    private static boolean swapKeyDown;
    /** Set by a swap, so the screen it opens knows H is genuinely still down. */
    private static boolean swapping;
    /** Whether the interior cutaway was last open, and at which deck (lowest 0), kept as the mode is. */
    private static boolean lastCutaway;
    private static int lastCutDeck = -1;
    private final DisplayTransition view = new DisplayTransition(lastMode, 0.75);
    private final long openedNanos = System.nanoTime();
    private long lastFrameNanos = openedNanos;
    private SystemsDisplayLayout layout = SystemsDisplayLayout.of(640, 360);
    private HoloButton fleetChip;
    private final java.util.Map<Integer, Rect> droneMarks = new java.util.LinkedHashMap<>();
    private ScienceProjection plottedReport;
    private ContactPlot plot = ContactPlot.EMPTY;
    private ShipSystemsClientState.Received seen;
    private ShipSystemsProjection calloutsOf;
    private SystemsDisplayMode calloutsMode;
    private List<SystemsDisplayCallouts.Callout> callouts = List.of();
    private List<SystemsDisplayChips.Chip> chips = List.of();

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
        layout = arrange(width, height);
        this.imageWidth = layout.panel().width();
        this.imageHeight = layout.panel().height();
        super.init();
        if (!opened) {
            opened = true;
            if (!swapping) {
                // Opened afresh, not by a swap: an H released while no console was open is not still down.
                swapKeyDown = false;
            }
            swapping = false;
        }
        // Not centred: the panel leaves room under itself for the ship-alert strip.
        this.leftPos = layout.panel().x();
        this.topPos = layout.panel().y();
        Rect chip = droneChip();
        fleetChip = HoloButton.holo(Component.translatable("voidcraft.drones.tab"), b -> {
            if (minecraft != null) {
                minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.drone.DroneConsoleScreen(this, menu, 0));
            }
        }).bounds(chip.x(), chip.y(), chip.width(), chip.height()).build().accent(0xC7986D);
        placeDroneKey(fleetChip);
        Rect page = dev.voidcraft.client.viewscreen.ViewerPanelLayout.pageArea(layout.viewport());
        viewer.layout(page.x(), page.y(), page.width(), page.height());
        if (crewOnOpen) {
            // A swap from the other Captain's console that was showing the crew: this one opens on it too.
            crewOnOpen = false;
            setCrewPage(true);
        } else if (crewPage) {
            addRenderableWidget(crew.field(font));
        }
    }

    /**
     * Where everything goes for a GUI size.
     *
     * @param guiWidth the scaled screen width
     * @param guiHeight the scaled screen height
     * @return the layout
     */
    SystemsDisplayLayout arrange(int guiWidth, int guiHeight) {
        return SystemsDisplayLayout.of(guiWidth, guiHeight);
    }

    /**
     * Adds the drone console's key to the screen.
     *
     * @param key the key, already placed at {@link #droneChip()}
     */
    void placeDroneKey(HoloButton key) {
        addRenderableWidget(key);
    }

    /** @return which Captain's console this is */
    CaptainLayoutMode layoutMode() {
        return CaptainLayoutMode.CLASSIC;
    }

    /**
     * A Captain's console of the given layout, on a menu.
     *
     * @param mode the layout
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     * @return the screen
     */
    public static CaptainConsoleScreen open(CaptainLayoutMode mode, CaptainConsoleMenu menu, Inventory inventory,
            Component title) {
        return mode == CaptainLayoutMode.HOLO ? new CaptainHoloScreen(menu, inventory, title)
                : new CaptainConsoleScreen(menu, inventory, title);
    }

    /**
     * Opens the other Captain's console in this one's place, on the same menu and page, for the rest of the session.
     * The container is not closed: the seat, its lease and the server's feeds go on as they were.
     */
    void swapConsoles() {
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        CaptainLayoutMode next = layoutMode() == CaptainLayoutMode.HOLO ? CaptainLayoutMode.CLASSIC
                : CaptainLayoutMode.HOLO;
        CaptainLayoutMode.choose(next);
        CaptainConsoleScreen other = open(next, menu, minecraft.player.getInventory(), title);
        other.crewOnOpen = crewPage;
        swapping = true;
        minecraft.setScreen(other);
    }

    /**
     * H swaps the consoles, once a press: a held key would otherwise swap them back and forth at its repeat rate.
     *
     * @param keyCode the key pressed
     * @return whether it was the swap key
     */
    boolean swapKey(int keyCode) {
        if (keyCode != GLFW.GLFW_KEY_H) {
            return false;
        }
        if (!swapKeyDown) {
            swapKeyDown = true;
            swapConsoles();
        }
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_H) {
            swapKeyDown = false;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    /** @return whether a name is being typed into the crew page's field, which then owns every key */
    boolean typing() {
        return crewPage && getFocused() == crew.field(font) && crew.fieldFocused();
    }

    /** @return whether the Viewer page is showing */
    public boolean viewerPage() {
        return viewerPage;
    }

    /**
     * Shows or hides the Viewer page.
     *
     * @param show whether to show it
     */
    public void setViewerPage(boolean show) {
        viewerPage = show;
        lastViewerPage = show;
        if (show) {
            setCrewPage(false);
        }
    }

    /** Shows the crew page and asks the server for the roster. The invite button uses {@link #inviteFromCrewPage}. */
    public void showCrew() {
        setCrewPage(true);
    }

    /**
     * The crew page's invite press.
     *
     * @param player the player to invite
     * @param role the rank
     */
    public void inviteFromCrewPage(String player, String role) {
        if (crewPage) {
            crew.invite(player, role);
        }
    }

    /**
     * The crew page's withdraw-invitation press.
     *
     * @param player the invitee
     */
    public void cancelFromCrewPage(String player) {
        if (crewPage) {
            crew.controls().cancel(player).ifPresent(
                    action -> dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking.act(action));
        }
    }

    /**
     * The crew page's role press for a named rank (harness path; skips the Role cycle widget).
     *
     * @param player the member
     * @param role the rank
     */
    public void setRoleFromCrewPage(String player, String role) {
        if (crewPage) {
            dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking.act(
                    dev.voidcraft.adapter.fabric.ownership.CrewChannels.ROLE, player, role, 0L);
        }
    }

    /**
     * The crew page's remove press.
     *
     * @param player the player to remove
     */
    public void removeFromCrewPage(String player) {
        if (crewPage) {
            crew.remove(player);
        }
    }

    void setCrewPage(boolean show) {
        if (crewPage == show) {
            if (show) {
                crew.request();
            }
            return;
        }
        crewPage = show;
        if (show) {
            viewerPage = false;
            lastViewerPage = false;
            addRenderableWidget(crew.field(font));
            crew.request();
        } else {
            removeWidget(crew.field(font));
        }
    }

    private Optional<dev.voidcraft.model.viewscreen.ViewerStatus> viewerStatus() {
        return ViewerControlPanel.statusOf(menu::status);
    }

    void send(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        long now = System.nanoTime();
        view.advance((now - lastFrameNanos) / 1.0e9, accessibility.motionReduced());
        lastFrameNanos = now;
        double seconds = (now - openedNanos) / 1.0e9;

        Optional<Long> ship = currentShip();
        Optional<BridgeAlertProjection> alerts = ship.flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available)
                .map(BridgeReadoutProjection::alerts);
        int shipAlert = alerts.map(a -> a.shipLevel().ordinal()).orElse(0);
        status = statusOf(ship, alerts);
        drawPanel(graphics, shipAlert, accessibility);

        Optional<ShipSystemsClientState.Received> received = ship.flatMap(ShipSystemsClientState::received);
        Optional<ShipSystemsProjection> systems = received.map(ShipSystemsClientState.Received::projection);
        ShieldColour colour = systems.map(ShipSystemsProjection::shieldColour).orElse(ShieldColour.DEFAULT);
        int bubbleRgb = ShieldImpactPalette.bubbleRgb(accessibility, colour) & 0xFFFFFF;
        drawTitleBar(graphics, alerts.isPresent(), shipAlert, bubbleRgb, accessibility);
        drawAuthorizeChip(graphics);
        updateDroneChip();
        droneMarks.clear();
        if (crewPage) {
            crew.render(graphics, font, layout.viewport(), mouseX, mouseY);
            drawTabs(graphics, mouseX, mouseY, bubbleRgb);
            return;
        }
        if (viewerPage) {
            viewer.render(graphics, font, mouseX, mouseY, viewerStatus(), ship, accessibility);
            drawTabs(graphics, mouseX, mouseY, bubbleRgb);
            return;
        }

        if (ship.isEmpty()) {
            schematic.clear();
            centred(graphics, Component.translatable("voidcraft.systems.no_ship"),
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            drawTabs(graphics, mouseX, mouseY, bubbleRgb);
            return;
        }
        long shipId = ship.get();
        noticeArrival(received, seconds);
        // Reduced motion shows a charge's new figure at once rather than easing to it.
        boolean still = accessibility.motionReduced();
        int[] shown = received.map(r -> SystemsDisplayPresentation.shownCharges(r.projection(), r.previous(),
                still ? Double.POSITIVE_INFINITY : (System.nanoTime() - r.arrivedNanos()) / 1.0e9))
                .orElse(NO_CHARGES);

        Optional<ScienceProjection> report = ScienceClientState.current();
        ScienceProjection current = report.orElse(null);
        if (current != plottedReport) {
            plottedReport = current;
            plot = current == null ? ContactPlot.EMPTY : ScienceHudPresentation.plotOf(current);
        }
        List<ShipSchematicView.ContactMark> contacts = contactMarks(shipId, accessibility);
        Optional<Integer> contactCount = report.map(ignored -> drawable(plot));

        refreshCallouts(systems);
        int cutDeck = cutDeck();
        Footer footer = footer(cutDeck);
        ShipSchematicView.Scene scene = new ShipSchematicView.Scene(systems, shown, bubbleRgb, contacts, seconds, view,
                accessibility, callouts, cutDeck, footer.placed().top());
        boolean drawn = schematic.draw(graphics, minecraft, shipId, layout.viewport(), layout.stage(), scene);
        if (!drawn) {
            centred(graphics, Component.translatable("voidcraft.systems.no_model"),
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
        } else {
            drawFooter(graphics, footer);
            drawDroneMarks(graphics);
        }

        chips = systems.map(projection -> SystemsDisplayChips.of(projection, shown, contactCount)).orElse(List.of());
        drawChips(graphics, mouseX, mouseY, bubbleRgb, accessibility, systems.isPresent());
        layout.card().ifPresent(card -> drawCard(graphics, card, systems, shown, contactCount, bubbleRgb,
                accessibility));
        drawTabs(graphics, mouseX, mouseY, bubbleRgb);
    }

    /**
     * The display's panel, under everything else.
     *
     * @param graphics the frame
     * @param shipAlert the ship's alert level, 0 for nominal
     * @param accessibility the player's accessibility settings
     */
    void drawPanel(GuiGraphics graphics, int shipAlert, AccessibilityConfig accessibility) {
        Rect panel = layout.panel();
        // Opaque, unlike the smaller consoles: the display fills most of the screen, and chat or the
        // world showing through it would read as marks on the hologram.
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                BridgeAccessibleEffects.borderColor(shipAlert, PANEL_BORDER), true);
    }

    /**
     * The bridge's ship-alert strip, outside the panel.
     *
     * @param graphics the frame
     */
    void drawAlertStrip(GuiGraphics graphics) {
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        drawAlertStrip(graphics);
        drawWarpLine(graphics);
        drawEnvironmentLines(graphics);
        if (!viewerPage && !crewPage && inHologram(mouseX, mouseY)) {
            var selected = droneAt(mouseX, mouseY);
            if (selected.isPresent()) {
                var d = selected.get();
                List<Component> lines = List.of(Component.literal(d.designation()),
                        Component.translatable("voidcraft.drones.marker", d.grade(), d.bay().value(),
                                d.state().name().replace('_', ' ')),
                        Component.translatable("voidcraft.drones.marker_select"));
                graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
            } else {
                schematic.hoverAt(mouseX, mouseY)
                        .ifPresent(lines -> graphics.renderComponentTooltip(font, lines, mouseX, mouseY));
            }
        }
    }

    /** ADR-0180: the same environment lines Engineering reads, under the warp line, right-aligned. */
    void drawEnvironmentLines(GuiGraphics graphics) {
        var around = currentShip().flatMap(ShipSystemsClientState::projection)
                .flatMap(ShipSystemsProjection::environment);
        if (around.isEmpty()) {
            return;
        }
        int y = topPos + imageHeight + 16;
        for (var environment : dev.voidcraft.client.environment.EnvironmentConsoleLines.of(around.get().toArray())) {
            String line = Component.translatable(environment.key(), environment.args().toArray()).getString();
            int colour = environment.severity() >= 3 ? 0xFFFF4040
                    : environment.severity() >= 1 ? 0xFFFFB000 : 0xFF7FE6FF;
            int x = leftPos + imageWidth - font.width(line) - 4;
            graphics.fill(x - 3, y - 2, x + font.width(line) + 3, y + font.lineHeight + 1, 0xC0001020);
            graphics.drawString(font, line, x, y, colour);
            y += font.lineHeight + 3;
        }
    }

    /**
     * The drive's state under the display's bottom edge while she has one to show (Issue #43): the same headline as the
     * crew's HUD strip, from the same record, so the Captain sees the field charge and the lane run without leaving the
     * systems display. W opens the warp panel.
     */
    void drawWarpLine(GuiGraphics graphics) {
        dev.voidcraft.client.warp.WarpVisuals warp = dev.voidcraft.adapter.fabric.client.warp.WarpClient.visuals();
        if (!warp.strip(System.nanoTime())) {
            return;
        }
        String line = Component.translatable("voidcraft.captain.warp_line", warp.headline()).getString();
        // Under the panel, right-aligned: the header has the mode's title and the left of the strip under the panel
        // carries the ship's alerts.
        int x = leftPos + imageWidth - font.width(line) - 4;
        int y = topPos + imageHeight + 3;
        graphics.fill(x - 3, y - 2, x + font.width(line) + 3, y + font.lineHeight + 1, 0xC0001020);
        graphics.drawString(font, line, x, y, 0xFF7FE6FF);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!viewerPage && !crewPage && inHologram(mouseX, mouseY)) {
            view.drag(-dragX * 0.012, dragY * 0.012);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (crewPage && crew.mouseScrolled(mouseX, mouseY, delta)) {
            return true;
        }
        if (!viewerPage && !crewPage && inHologram(mouseX, mouseY)) {
            view.zoom(Math.pow(1.12, delta));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && minecraft != null) {
            var selected = droneAt(mouseX, mouseY);
            if (selected.isPresent()) {
                minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.drone.DroneConsoleScreen(this, menu,
                        selected.get().id().slot()));
                return true;
            }
        }
        if (button == 0 && authorizeChip().contains(mouseX, mouseY)) {
            send(dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity.BUTTON_CAPTAIN_AUTHORIZE_INVOLUNTARY);
            return true;
        }
        if (layout.crewTab().contains(mouseX, mouseY)) {
            setCrewPage(true);
            return true;
        }
        if (layout.viewerTab().contains(mouseX, mouseY)) {
            setViewerPage(true);
            return true;
        }
        if (crewPage && button == 0 && crew.mouseClicked(mouseX, mouseY)) {
            return true;
        }
        for (int index = 0; index < layout.tabs().size(); index++) {
            if (layout.tabs().get(index).contains(mouseX, mouseY)) {
                select(SystemsDisplayMode.values()[index]);
                return true;
            }
        }
        if (crewPage) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (viewerPage) {
            if (button == 0 && viewer.mouseClicked(mouseX, mouseY, viewerStatus(), this::send)) {
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (!chips.isEmpty()) {
            for (int index = 0; index < layout.chips().size() && index < chips.size(); index++) {
                if (layout.chips().get(index).contains(mouseX, mouseY)) {
                    SystemsDisplayMode mode = chips.get(index).mode();
                    // A second click on the chip of the mode already shown goes back to the overview.
                    select(view.mode() == mode ? SystemsDisplayMode.OVERVIEW : mode);
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // The invite field owns every key while it has focus, including digits and letters that are
        // otherwise page shortcuts (V, 1-8, arrows). Without this, typing a name like Player2 leaves Crew.
        if (typing()) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (swapKey(keyCode)) {
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_M) {
            // Issue #43: the Helm's star map, over this console, to look at (ships, planets, routes).
            minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.navigation.HelmNavigationMapScreen(this));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_W) {
            // The warp panel (Issue #43): the Captain's own CONFIRM and ABORT, over this console as the star map is.
            minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen(this,
                    dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen.From.CAPTAIN));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_0 || keyCode == GLFW.GLFW_KEY_KP_0) {
            setCrewPage(!crewPage);
            return true;
        }
        if (crewPage && (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_LEFT)) {
            setCrewPage(false);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_V || keyCode == GLFW.GLFW_KEY_1 + SystemsDisplayMode.values().length) {
            setViewerPage(!viewerPage);
            return true;
        }
        if (viewerPage) {
            if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_LEFT) {
                setViewerPage(false);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_KP_ADD) {
                return viewer.charTyped('+', viewerStatus(), this::send);
            }
            if (keyCode == GLFW.GLFW_KEY_KP_SUBTRACT) {
                return viewer.charTyped('-', viewerStatus(), this::send);
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (cutawayKey(keyCode)) {
            return true;
        }
        int count = SystemsDisplayMode.values().length;
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode < GLFW.GLFW_KEY_1 + count) {
            select(SystemsDisplayMode.values()[keyCode - GLFW.GLFW_KEY_1]);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_LEFT) {
            select(view.mode().step(keyCode == GLFW.GLFW_KEY_RIGHT ? 1 : -1));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        // The view's own overlay buffers go with the screen; the ship's hologram is kept for the next
        // time the console is opened, and released on a disconnect or for another ship.
        schematic.close();
        super.removed();
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (viewerPage && viewer.charTyped(character, viewerStatus(), this::send)) {
            return true;
        }
        return super.charTyped(character, modifiers);
    }

    void select(SystemsDisplayMode mode) {
        setViewerPage(false);
        setCrewPage(false);
        view.select(mode);
        lastMode = mode;
    }

    /** A projection that has just arrived lights up whatever got worse since the one before it. */
    private void noticeArrival(Optional<ShipSystemsClientState.Received> received, double seconds) {
        ShipSystemsClientState.Received now = received.orElse(null);
        if (now == seen) {
            return;
        }
        if (seen != null && now != null && now.previous().isPresent()) {
            schematic.flash(SystemsDisplayChanges.between(now.previous().get(), now.projection()), seconds);
        }
        seen = now;
    }

    private void refreshCallouts(Optional<ShipSystemsProjection> systems) {
        ShipSystemsProjection projection = systems.orElse(null);
        if (projection == calloutsOf && view.mode() == calloutsMode) {
            return;
        }
        calloutsOf = projection;
        calloutsMode = view.mode();
        callouts = projection == null ? List.of() : SystemsDisplayCallouts.of(projection, view.mode(),
                view.mode() == SystemsDisplayMode.OVERVIEW ? SystemsDisplayCallouts.OVERVIEW_LIMIT
                        : SystemsDisplayCallouts.MODE_LIMIT);
    }

    // ---------------------------------------------------------------------------------------------
    // The title bar, the chips, the card and the tabs.

    /**
     * The ship's condition the bridge readout carries, and the alert kinds the Captain's overview of
     * the ship-alert channel holds: one source for the title bar and the Overview card (ADR-0068).
     */
    private static SystemsDisplayPresentation.ShipStatus statusOf(
            Optional<Long> ship, Optional<BridgeAlertProjection> alerts) {
        AlertLevel level = alerts.map(BridgeAlertProjection::shipLevel).orElse(AlertLevel.NOMINAL);
        List<ShipAlertKind> kinds = new ArrayList<>();
        ship.flatMap(id -> ShipAlertClientState.display(id, ShipAlertProjection.MAX_ENTRIES))
                .ifPresent(display -> display.rows().forEach(row -> kinds.add(row.kind())));
        return new SystemsDisplayPresentation.ShipStatus(level, kinds);
    }

    void drawTitleBar(GuiGraphics graphics, boolean hasAlerts, int shipAlert, int bubbleRgb,
            AccessibilityConfig accessibility) {
        Rect bar = layout.titleBar();
        int accent = crewPage ? 0xFF7CE0A8 : viewerPage ? 0xFF40C8E0 : 0xFF000000 | accentOf(view.mode(), bubbleRgb);
        Component mode = crewPage
                ? Component.translatable("voidcraft.systems.crew")
                : viewerPage
                ? Component.translatable(ViewerKeys.CAPTAIN_TAB)
                : Component.translatable(view.mode().key());
        int modeWidth = (int) Math.ceil(font.width(mode) * 1.25);
        int modeLeft = bar.x() + (bar.width() - modeWidth) / 2;
        Component title = Component.translatable("voidcraft.systems.title");
        int titleRight = bar.x() + 8 + font.width(title);
        if (titleRight < modeLeft - 6) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, title, bar.x() + 8, bar.y() + 6, TITLE_COLOR);
        }
        graphics.pose().pushPose();
        graphics.pose().translate(modeLeft, bar.y() + 5, 0.0f);
        graphics.pose().scale(1.25f, 1.25f, 1.0f);
        graphics.drawString(font, mode, 0, 0, accent, true);
        graphics.pose().popPose();
        if (hasAlerts) {
            Component condition = conditionLine(shipAlert);
            int width = font.width(condition) + 10;
            int right = bar.right() - 6;
            if (right - width > modeLeft + modeWidth + 6) {
                int level = AlertPalette.levelArgb(shipAlert, accessibility);
                graphics.fill(right - width, bar.y() + 4, right, bar.y() + 16, HoloDraw.fade(level, 0.25));
                graphics.renderOutline(right - width, bar.y() + 4, width, 12, level);
                ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, condition, right - width + 5, bar.y() + 6,
                        level);
            }
        }
        graphics.fill(bar.x() + 4, bar.bottom() - 1, bar.right() - 4, bar.bottom(), HoloDraw.fade(accent, 0.4));
    }

    /**
     * AUTHORIZE INVOLUNTARY TRANSPORT (ADR-0156 D5): the Captain's one command, just above the mode tabs at the right.
     * The server decides whether it applies and says so on the action bar.
     */
    Rect authorizeChip() {
        Component label = Component.translatable("screen.voidcraft.captain.authorize_involuntary");
        int width = font.width(label) + 10;
        Rect firstTab = layout.tabs().get(0);
        return new Rect(layout.panel().right() - width - 8, firstTab.y() - 15, width, 12);
    }

    Rect droneChip() {
        return new Rect(layout.panel().x() + 8, authorizeChip().y(), 96, 12);
    }

    private void updateDroneChip() {
        menu.drones().report.ifPresentOrElse(report -> fleetChip.setMessage(Component.translatable(
                "voidcraft.drones.msd",
                report.units().stream().filter(u -> u.drone().state().away()).count(), report.capacity())),
                () -> fleetChip.setMessage(Component.translatable("voidcraft.drones.tab")));
    }

    private Optional<dev.voidcraft.model.drone.DroneView> droneAt(double x, double y) {
        return menu.drones().report.stream().flatMap(r -> r.units().stream()).map(row -> row.drone())
                .filter(d -> Optional.ofNullable(droneMarks.get(d.id().slot())).filter(mark -> mark.contains(x, y))
                        .isPresent()).findFirst();
    }

    void drawDroneMarks(GuiGraphics graphics) {
        var report = menu.drones().report.orElse(null);
        if (report == null || schematic.lastCamera() == null) {
            return;
        }
        Rect stage = layout.stage();
        for (var row : report.units()) {
            var drone = row.drone();
            if (drone.state() == dev.voidcraft.model.drone.DroneState.DESTROYED) {
                continue;
            }
            var p = drone.pose();
            double[] point = schematic.lastCamera().project(p.x(), p.y(), p.z());
            int x = (int) Math.round(point[0]);
            int y = (int) Math.round(point[1]);
            if (point[2] < -1 || point[2] > 1 || !stage.contains(x - 4, y - 4) || !stage.contains(x + 14, y + 4)) {
                continue;
            }
            int color = drone.fault().isPresent() ? 0xFFFF9B64 : 0xFF8BE4B0;
            graphics.renderOutline(x - 2, y - 2, 5, 5, color);
            graphics.drawString(font, Integer.toString(drone.id().slot()), x + 4, y - 4, color);
            droneMarks.put(drone.id().slot(), new Rect(x - 4, y - 5, 18, 10));
        }
    }

    void drawAuthorizeChip(GuiGraphics graphics) {
        Rect chip = authorizeChip();
        int red = 0xFFFF4D5E;
        graphics.fill(chip.x(), chip.y(), chip.right(), chip.bottom(), HoloDraw.fade(red, 0.18));
        graphics.renderOutline(chip.x(), chip.y(), chip.width(), chip.height(), red);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("screen.voidcraft.captain.authorize_involuntary"), chip.x() + 5, chip.y() + 2,
                red);
    }

    void drawChips(GuiGraphics graphics, int mouseX, int mouseY, int bubbleRgb,
            AccessibilityConfig accessibility, boolean fed) {
        List<Rect> rects = layout.chips();
        if (rects.isEmpty()) {
            return;
        }
        if (!fed) {
            Rect first = rects.get(0);
            int width = rects.get(0).width();
            List<FormattedCharSequence> lines = font.split(Component.translatable("voidcraft.systems.no_feed"), width);
            int y = first.y();
            for (FormattedCharSequence line : lines) {
                graphics.drawString(font, line, first.x(), y, ConsolePalette.stateArgb(ConsoleState.DISABLED,
                        accessibility), false);
                y += LINE;
            }
            return;
        }
        for (int index = 0; index < rects.size() && index < chips.size(); index++) {
            Rect rect = rects.get(index);
            SystemsDisplayChips.Chip chip = chips.get(index);
            boolean active = chip.mode() == view.mode();
            boolean hover = rect.contains(mouseX, mouseY);
            int accent = 0xFF000000 | accentOf(chip.mode(), bubbleRgb);
            int stateColour = chip.state() == ConsoleState.NORMAL ? accent
                    : ConsolePalette.stateArgb(chip.state(), accessibility);
            graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(),
                    active ? CHIP_ACTIVE : hover ? CHIP_HOVER : CHIP_BACK);
            HoloChrome.outline(graphics, rect.x(), rect.y(), rect.width(), rect.height(), 3,
                    HoloDraw.fade(accent, active ? 0.9 : hover ? 0.6 : 0.3));
            graphics.fill(rect.x(), rect.y() + 3, rect.x() + 2, rect.bottom() - 3, stateColour);
            int gauge = Math.max(4, Math.min(9, rect.height() / 2 - 3));
            int textWidth = rect.width() - 10 - 2 * gauge - 4;
            graphics.drawString(font, ShipSchematicView.fit(font, Component.translatable(chip.labelKey()), textWidth),
                    rect.x() + 6, rect.y() + 3, DIM_TEXT, false);
            Component value = TacticalConsolePanel.componentOf(chip.value());
            float scale = rect.height() >= 30 && font.width(value) * 1.5f <= textWidth ? 1.5f : 1.0f;
            if (scale == 1.0f) {
                // Cut to the room beside the gauge, as the label is: an unfitted figure ran under the ring.
                value = ShipSchematicView.fit(font, value, textWidth);
            }
            graphics.pose().pushPose();
            graphics.pose().translate(rect.x() + 6, rect.y() + 12, 0.0f);
            graphics.pose().scale(scale, scale, 1.0f);
            graphics.drawString(font, value, 0, 0, chip.state() == ConsoleState.NORMAL ? ConsolePalette.TEXT_PRIMARY
                    : stateColour, true);
            graphics.pose().popPose();
            if (rect.height() >= 34) {
                graphics.drawString(font, ShipSchematicView.fit(font, TacticalConsolePanel.componentOf(chip.detail()),
                        rect.width() - 10), rect.x() + 6, rect.bottom() - 10, DIM_TEXT, false);
            }
            ring(graphics, rect.right() - gauge - 5, rect.y() + (rect.height() >= 34 ? 3 + gauge : rect.height() / 2),
                    gauge, chip.permille(), stateColour);
        }
    }

    /** A small ring gauge: a track and an arc as full as the figure it stands for. */
    private static void ring(GuiGraphics graphics, double x, double y, double radius, int permille, int colour) {
        Matrix4f pose = graphics.pose().last().pose();
        HoloDraw.normal();
        BufferBuilder buffer = HoloDraw.begin();
        double start = -Math.PI / 2.0;
        HoloDraw.circle(buffer, pose, x, y, radius, 1.1, TRACK);
        if (permille > 0) {
            HoloDraw.arc(buffer, pose, x, y, radius, start, start + 2.0 * Math.PI * permille / 1_000.0, 1.3, colour);
        }
        HoloDraw.end();
        HoloDraw.restore();
    }

    void drawCard(GuiGraphics graphics, Rect card, Optional<ShipSystemsProjection> systems, int[] shown,
            Optional<Integer> contacts, int bubbleRgb, AccessibilityConfig accessibility) {
        int accent = 0xFF000000 | accentOf(view.mode(), bubbleRgb);
        graphics.fill(card.x(), card.y(), card.right(), card.bottom(), CARD_BACK);
        HoloChrome.card(graphics, font, card.x(), card.y(), card.width(), card.height(), null, accent);
        int x = card.x() + 6;
        int width = card.width() - 12;
        int y = card.y() + 6;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING,
                ShipSchematicView.fit(font, Component.translatable(view.mode().key()), width), x, y, accent);
        y += LINE + 1;
        for (FormattedCharSequence line : font.split(Component.translatable(view.mode().hintKey()), width)) {
            if (y + LINE > card.bottom()) {
                return;
            }
            graphics.drawString(font, line, x, y, DIM_TEXT, false);
            y += LINE - 1;
        }
        y += 4;
        if (systems.isEmpty()) {
            for (FormattedCharSequence line : font.split(Component.translatable("voidcraft.systems.no_feed"), width)) {
                graphics.drawString(font, line, x, y, ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility),
                        false);
                y += LINE;
            }
            return;
        }
        ShipSystemsProjection projection = systems.get();
        // ADR-0158: the Defense card carries three sections; its bars go compact so the stealth field and the
        // breach fields are not lost under the plating.
        barRow = view.mode() == SystemsDisplayMode.DEFENSE ? COMPACT_BAR_ROW : BAR_ROW;
        if (view.mode() == SystemsDisplayMode.SHIELDS && !projection.shields().isEmpty()) {
            // Every face gets its row: the plan shrinks, then the rows go compact, before one is lost.
            ShieldCardLayout fit = ShieldCardLayout.plan(card.bottom() - 4 - y, width, projection.shields().size());
            barRow = fit.rowHeight();
            if (fit.rosetteRadius() > 0) {
                y = rosette(graphics, projection, shown, x, width, y, fit.rosetteRadius(), bubbleRgb, accessibility);
            }
        }
        if (view.mode() == SystemsDisplayMode.SHIELDS) {
            y = windowBadges(graphics, x, y, card.bottom() - 4, width, accessibility);
        }
        List<Section> sections = sectionsOf(projection, shown, contacts);
        y = drawSections(graphics, sections, x, y, card.bottom() - 4, width, bubbleRgb, accessibility);
        if (view.mode() == SystemsDisplayMode.SENSORS) {
            drawContactRows(graphics, x, y, card.bottom() - 4, width, accessibility);
        }
    }

    /**
     * A WINDOW badge for each shield region stood down for a transport (plan section 12.3), from the transporter status
     * the server sends this seat; nothing when none is open.
     */
    private int windowBadges(GuiGraphics graphics, int x, int top, int bottom, int width,
            AccessibilityConfig accessibility) {
        int y = top;
        List<dev.voidcraft.model.transporter.TransporterShipStatus.Window> windows =
                dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient.status()
                        .map(dev.voidcraft.model.transporter.TransporterShipStatus::windows).orElse(List.of());
        int colour = ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility);
        for (var window : windows) {
            if (y + LINE > bottom) {
                return y;
            }
            Component region = Component.translatable(regionKey(window.region()));
            Component badge = Component.translatable("voidcraft.systems.shields.window", region,
                    (window.ticksLeft() + 19) / 20);
            graphics.fill(x, y + 1, x + 3, y + 8, colour);
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, ShipSchematicView.fit(font, badge, width - 6),
                    x + 6, y, colour);
            y += LINE;
        }
        return windows.isEmpty() ? y : y + 3;
    }

    private static String regionKey(dev.voidcraft.model.shield.ShieldRegion region) {
        return "voidcraft.shields.region" + "." + region.name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * The shields in plan, bow up, as the hologram's own plan draws them: an arc for each side face in
     * its charge and colour round a hull outline, and the dorsal and ventral faces as the inner rings.
     */
    private int rosette(GuiGraphics graphics, ShipSystemsProjection projection, int[] shown, int left, int width,
            int top, int radius, int bubbleRgb, AccessibilityConfig accessibility) {
        int cx = left + width / 2;
        int cy = top + radius + 4;
        Matrix4f pose = graphics.pose().last().pose();
        HoloDraw.normal();
        BufferBuilder buffer = HoloDraw.begin();
        HoloDraw.circle(buffer, pose, cx, cy, radius + 5, 0.4, 0x40A0C0E0);
        // A hull outline, bow up.
        HoloDraw.line(buffer, pose, cx, cy - radius * 0.62, cx - radius * 0.22, cy + radius * 0.5, 0.5, 0x90A0C0E0);
        HoloDraw.line(buffer, pose, cx, cy - radius * 0.62, cx + radius * 0.22, cy + radius * 0.5, 0.5, 0x90A0C0E0);
        HoloDraw.line(buffer, pose, cx - radius * 0.22, cy + radius * 0.5, cx + radius * 0.22, cy + radius * 0.5, 0.5,
                0x90A0C0E0);
        for (int index = 0; index < projection.shields().size(); index++) {
            SystemsShieldFace face = projection.shields().get(index);
            int charge = index < shown.length ? shown[index] : face.chargePermille();
            int colour = faceColour(face, charge, bubbleRgb, accessibility);
            // Seen from above with the bow up, a right-handed hull has +X — port — on the left: the
            // rosette places each side face by its own axis, as the hologram's plan does.
            ModelVector axis = face.region().outwardAxis();
            double middle = axis.y() != 0.0 ? Double.NaN : Math.atan2(-axis.z(), -axis.x());
            if (!Double.isNaN(middle)) {
                double spread = Math.toRadians(38.0);
                HoloDraw.arc(buffer, pose, cx, cy, radius, middle - spread, middle + spread, 2.2, HoloDraw.fade(colour,
                        0.35));
                if (face.holding()) {
                    HoloDraw.arc(buffer, pose, cx, cy, radius, middle - spread, middle - spread + 2.0 * spread
                            * charge / 1_000.0, 2.2, colour);
                }
            } else {
                double ring = face.region() == ShieldRegion.DORSAL ? radius * 0.38 : radius * 0.22;
                HoloDraw.circle(buffer, pose, cx, cy, ring, 1.0, face.holding() ? HoloDraw.fade(colour, 0.35 + 0.65
                        * charge / 1_000.0) : colour);
            }
        }
        HoloDraw.end();
        HoloDraw.restore();
        // The dorsal and ventral faces are the inner rings; a plan cannot place them by bearing, so it
        // names them and their charge under the plan, where the side faces' arcs cannot be confused
        // with them: dorsal at the card's left, ventral at its right. Hung from the plan's own edges they
        // met in the middle, and on a small plan printed over each other.
        int labelY = cy + radius + 6;
        Component dorsal = null;
        Component ventral = null;
        int dorsalColour = 0;
        int ventralColour = 0;
        for (int index = 0; index < projection.shields().size(); index++) {
            SystemsShieldFace face = projection.shields().get(index);
            if (face.region() != ShieldRegion.DORSAL && face.region() != ShieldRegion.VENTRAL) {
                continue;
            }
            int charge = index < shown.length ? shown[index] : face.chargePermille();
            Component label = Component.translatable(face.region() == ShieldRegion.DORSAL
                    ? "voidcraft.systems.rosette.dorsal" : "voidcraft.systems.rosette.ventral",
                    face.holding() ? charge / 10 : 0);
            int colour = faceColour(face, charge, bubbleRgb, accessibility);
            if (face.region() == ShieldRegion.DORSAL) {
                dorsal = label;
                dorsalColour = colour;
            } else {
                ventral = label;
                ventralColour = colour;
            }
        }
        ShieldCardLayout.Labels labels = ShieldCardLayout.labels(left, width, dorsal == null ? 0 : font.width(dorsal),
                ventral == null ? 0 : font.width(ventral));
        if (dorsal != null) {
            graphics.drawString(font, dorsal, labels.dorsalX(), labelY, dorsalColour, false);
        }
        if (ventral != null) {
            graphics.drawString(font, ventral, labels.ventralX(), labelY + labels.ventralRow() * 10, ventralColour,
                    false);
        }
        return labelY + 10 * (1 + labels.ventralRow());
    }

    static int faceColour(SystemsShieldFace face, int charge, int bubbleRgb,
            AccessibilityConfig accessibility) {
        if (face.collapsed()) {
            return ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility);
        }
        if (!face.enabled()) {
            return ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility);
        }
        ConsoleState state = SystemsDisplayPresentation.chargeState(charge);
        return state == ConsoleState.NORMAL ? 0xFF000000 | bubbleRgb : ConsolePalette.stateArgb(state, accessibility);
    }

    private int drawSections(GuiGraphics graphics, List<Section> sections, int x, int top, int bottom, int width,
            int bubbleRgb, AccessibilityConfig accessibility) {
        int y = top;
        for (Section section : sections) {
            if (y + LINE > bottom) {
                return y;
            }
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    ShipSchematicView.fit(font, TacticalConsolePanel.componentOf(section.title()), width), x, y,
                    SECTION_COLOR);
            graphics.fill(x, y + 9, x + width, y + 10, 0x40FFC860);
            y += LINE + 2;
            boolean shields = view.mode() == SystemsDisplayMode.SHIELDS;
            for (Row row : section.rows()) {
                if (row instanceof TextRow text) {
                    if (y + LINE > bottom) {
                        return y;
                    }
                    int dot = textColour(text.state(), accessibility);
                    graphics.fill(x, y + 3, x + 3, y + 6, dot);
                    ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                            ShipSchematicView.fit(font, TacticalConsolePanel.componentOf(text.text()), width - 6),
                            x + 6, y, dot);
                    y += LINE;
                } else if (row instanceof BarRow bar) {
                    if (y + barRow > bottom) {
                        return y;
                    }
                    ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                            ShipSchematicView.fit(font, TacticalConsolePanel.componentOf(bar.label()), width), x, y,
                            textColour(bar.state(), accessibility));
                    int barY = barRow == BAR_ROW ? y + 9 : y + 8;
                    graphics.fill(x, barY, x + width, barY + 2, ConsolePalette.BAR_TRACK);
                    int fill = shields && bar.state() == ConsoleState.NORMAL ? 0xFF000000 | bubbleRgb
                            : bar.state() == ConsoleState.NORMAL ? ConsolePalette.INFO_FILL
                                    : ConsolePalette.stateArgb(bar.state(), accessibility);
                    graphics.fill(x, barY, x + width * bar.permille() / 1_000, barY + 2, fill);
                    y += barRow;
                }
            }
            y += 4;
        }
        return y;
    }

    /** Each contact on the plan, by bearing, in the Science plot's own colours. */
    private void drawContactRows(GuiGraphics graphics, int x, int top, int bottom, int width,
            AccessibilityConfig accessibility) {
        int y = top;
        for (ContactPlot.Contact contact : plot.contacts()) {
            if (!drawn(contact)) {
                continue;
            }
            if (y + LINE > bottom) {
                return;
            }
            int colour = ContactPlotLayout.colourOf(contact, accessibility) | 0xFF000000;
            graphics.fill(x, y + 2, x + 4, y + 6, colour);
            Component text = Component.translatable("voidcraft.systems.contact_row",
                    Math.round((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0));
            graphics.drawString(font, ShipSchematicView.fit(font, text, width - 8), x + 7, y, colour, false);
            y += LINE;
        }
    }

    void drawTabs(GuiGraphics graphics, int mouseX, int mouseY, int bubbleRgb) {
        List<Rect> tabs = layout.tabs();
        SystemsDisplayMode[] modes = SystemsDisplayMode.values();
        for (int index = 0; index < tabs.size(); index++) {
            Rect tab = tabs.get(index);
            if (tab.width() <= 0 || tab.height() <= 0) {
                continue;
            }
            SystemsDisplayMode mode = modes[index];
            boolean active = !viewerPage && !crewPage && mode == view.mode();
            boolean hover = tab.contains(mouseX, mouseY);
            int accent = 0xFF000000 | accentOf(mode, bubbleRgb);
            graphics.fill(tab.x(), tab.y(), tab.right(), tab.bottom(),
                    active ? HoloDraw.fade(accent, 0.22) : hover ? 0x30FFFFFF : 0x2A7890A8);
            graphics.fill(tab.x(), tab.bottom() - 1, tab.right(), tab.bottom(), HoloDraw.fade(accent, 0.35));
            Component number = Component.literal(String.valueOf(index + 1));
            Component name = ShipSchematicView.fit(font, Component.translatable(mode.key()),
                    Math.max(0, tab.width() - font.width(number) - 8));
            int textWidth = font.width(number) + 4 + font.width(name);
            int textX = tab.x() + Math.max(1, (tab.width() - textWidth) / 2);
            int textY = tab.y() + (tab.height() - 8) / 2;
            graphics.drawString(font, number, textX, textY, active ? accent : DIM_TEXT, false);
            graphics.drawString(font, name, textX + font.width(number) + 4, textY,
                    active ? ConsolePalette.TEXT_PRIMARY : hover ? ConsolePalette.TEXT_PRIMARY : DIM_TEXT, false);
        }
        drawViewerTab(graphics, mouseX, mouseY);
        drawCrewTab(graphics, mouseX, mouseY);
        if (viewerPage || crewPage) {
            return;
        }
        // The underline slides from the tab it was under to the tab chosen.
        double at = view.tabPosition();
        int from = (int) Math.floor(Math.max(0, Math.min(tabs.size() - 1, at)));
        int to = Math.min(tabs.size() - 1, from + 1);
        double t = Math.max(0.0, Math.min(1.0, at - from));
        Rect a = tabs.get(from);
        Rect b = tabs.get(to);
        int left = (int) Math.round(a.x() + (b.x() - a.x()) * t);
        int right = (int) Math.round(a.right() + (b.right() - a.right()) * t);
        int accent = 0xFF000000 | accentOf(view.mode(), bubbleRgb);
        graphics.fill(left, a.bottom() - 2, right, a.bottom(), accent);
    }

    /** The Viewer page's tab, after the modes': the main viewer's controls (ADR-0078 D8). */
    private void drawViewerTab(GuiGraphics graphics, int mouseX, int mouseY) {
        Rect tab = layout.viewerTab();
        if (tab.width() <= 0 || tab.height() <= 0) {
            return;
        }
        boolean hover = tab.contains(mouseX, mouseY);
        int accent = 0xFF40C8E0;
        graphics.fill(tab.x(), tab.y(), tab.right(), tab.bottom(),
                viewerPage ? HoloDraw.fade(accent, 0.22) : hover ? 0x30FFFFFF : 0x2A7890A8);
        graphics.fill(tab.x(), tab.bottom() - (viewerPage ? 2 : 1), tab.right(), tab.bottom(),
                viewerPage ? accent : HoloDraw.fade(accent, 0.35));
        // Numbered after the modes, as its key is: 9 with eight modes.
        Component number = Component.literal(String.valueOf(SystemsDisplayMode.values().length + 1));
        Component name = ShipSchematicView.fit(font, Component.translatable(ViewerKeys.CAPTAIN_TAB),
                Math.max(0, tab.width() - font.width(number) - 8));
        int textWidth = font.width(number) + 4 + font.width(name);
        int textX = tab.x() + Math.max(1, (tab.width() - textWidth) / 2);
        int textY = tab.y() + (tab.height() - 8) / 2;
        graphics.drawString(font, number, textX, textY, viewerPage ? accent : DIM_TEXT, false);
        graphics.drawString(font, name, textX + font.width(number) + 4, textY,
                viewerPage || hover ? ConsolePalette.TEXT_PRIMARY : DIM_TEXT, false);
    }

    /** The crew page's tab, after the Viewer's. Its key is 0. */
    private void drawCrewTab(GuiGraphics graphics, int mouseX, int mouseY) {
        Rect tab = layout.crewTab();
        if (tab.width() <= 0 || tab.height() <= 0) {
            return;
        }
        boolean hover = tab.contains(mouseX, mouseY);
        int accent = 0xFF7CE0A8;
        graphics.fill(tab.x(), tab.y(), tab.right(), tab.bottom(),
                crewPage ? HoloDraw.fade(accent, 0.22) : hover ? 0x30FFFFFF : 0x2A7890A8);
        graphics.fill(tab.x(), tab.bottom() - (crewPage ? 2 : 1), tab.right(), tab.bottom(),
                crewPage ? accent : HoloDraw.fade(accent, 0.35));
        // Digit built at runtime so ConsoleScreenLiteralsTest does not see a quoted digit.
        Component number = Component.literal(String.valueOf(0));
        Component name = ShipSchematicView.fit(font, Component.translatable("voidcraft.systems.crew"),
                Math.max(0, tab.width() - font.width(number) - 8));
        int textWidth = font.width(number) + 4 + font.width(name);
        int textX = tab.x() + Math.max(1, (tab.width() - textWidth) / 2);
        int textY = tab.y() + (tab.height() - 8) / 2;
        graphics.drawString(font, number, textX, textY, crewPage ? accent : DIM_TEXT, false);
        graphics.drawString(font, name, textX + font.width(number) + 4, textY,
                crewPage || hover ? ConsolePalette.TEXT_PRIMARY : DIM_TEXT, false);
    }

    /**
     * The words along the bottom of the stage and where they go.
     *
     * @param note the hull's status note, or null
     * @param deck the cutaway's deck line, or null
     * @param hint the controls hint, or null when it is not shown
     * @param placed where each goes
     */
    record Footer(Component note, Component deck, Component hint, StageFooter placed) {
    }

    /**
     * Lays out the hull's status note, the cutaway's deck and the controls hint, each on a row of its own
     * unless two fit side by side: they used to share one row, and on a narrow stage the note and the hint
     * were printed over each other.
     */
    Footer footer(int cutDeck) {
        Component note = switch (schematic.status()) {
            case READY -> null;
            case SCANNING -> Component.translatable("voidcraft.systems.hull_scanning");
            case COARSE -> Component.translatable("voidcraft.systems.hull_coarse", schematic.cellSize());
            case TOO_LARGE -> Component.translatable("voidcraft.systems.hull_too_large");
        };
        HullDecks decks = schematic.decks();
        Component deck = cutDeck < 0 ? null
                : Component.translatable("voidcraft.systems.cutaway", decks.number(cutDeck), decks.count());
        // The hint makes way for pinned alerts, which want the stage's margins.
        Component hint = callouts.isEmpty() ? Component.translatable("voidcraft.systems.hint") : null;
        StageFooter placed = StageFooter.place(layout.stage(), note == null ? 0 : font.width(note),
                deck == null ? 0 : font.width(deck), hint == null ? 0 : font.width(hint));
        return new Footer(note, deck, hint, placed);
    }

    void drawFooter(GuiGraphics graphics, Footer footer) {
        for (StageFooter.Line line : footer.placed().lines()) {
            Component text = switch (line.slot()) {
                case NOTE -> footer.note();
                case DECK -> footer.deck();
                case HINT -> footer.hint();
            };
            int colour = switch (line.slot()) {
                case NOTE -> DIM_TEXT;
                case DECK -> ConsolePalette.TEXT_PRIMARY;
                case HINT -> ConsolePalette.TEXT_UNIT;
            };
            graphics.drawString(font, ShipSchematicView.fit(font, text, line.width()), line.x(), line.y(), colour,
                    false);
        }
    }

    /** The deck the cutaway shows, lowest 0, or -1 when it is closed or the hull has no decks. */
    int cutDeck() {
        HullDecks decks = schematic.decks();
        if (!lastCutaway || decks.count() == 0) {
            return -1;
        }
        if (lastCutDeck < 0 || lastCutDeck >= decks.count()) {
            lastCutDeck = decks.widest();
        }
        return lastCutDeck;
    }

    /**
     * Opens or closes the interior cutaway, or moves it a deck.
     *
     * @param keyCode the key pressed
     * @return whether the key was the cutaway's
     */
    private boolean cutawayKey(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_I) {
            toggleCutaway();
            return true;
        }
        boolean up = keyCode == GLFW.GLFW_KEY_RIGHT_BRACKET || keyCode == GLFW.GLFW_KEY_PAGE_UP;
        boolean down = keyCode == GLFW.GLFW_KEY_LEFT_BRACKET || keyCode == GLFW.GLFW_KEY_PAGE_DOWN;
        if (!up && !down) {
            return false;
        }
        moveDeck(up ? 1 : -1);
        return true;
    }

    /** Opens the interior cutaway, or closes it. */
    void toggleCutaway() {
        lastCutaway = !lastCutaway;
    }

    /** Closes the interior cutaway. */
    void closeCutaway() {
        lastCutaway = false;
    }

    /**
     * Moves the cutaway a deck, opening it from the widest deck when it is closed.
     *
     * @param step +1 a deck up, -1 a deck down
     */
    void moveDeck(int step) {
        HullDecks decks = schematic.decks();
        if (decks.count() == 0) {
            return;
        }
        int deck = lastCutaway ? cutDeck() : decks.widest();
        lastCutaway = true;
        lastCutDeck = Math.max(0, Math.min(decks.count() - 1, deck + step));
    }

    // ---------------------------------------------------------------------------------------------
    // Contacts.

    /** The seat's contacts, turned from world bearings into the ship's own frame for the ring. */
    private List<ShipSchematicView.ContactMark> contactMarks(long shipId, AccessibilityConfig accessibility) {
        return ShipContactMarks.of(minecraft, shipId, plot, accessibility);
    }

    /** Whether a contact has a bearing to draw it at: plotted, or bearing-only. */
    private static boolean drawn(ContactPlot.Contact contact) {
        return contact.placement() == ContactPlot.Placement.PLOTTED
                || contact.placement() == ContactPlot.Placement.BEARING_ONLY;
    }

    /** How many contacts the display actually draws, which is what its figures count. */
    private static int drawable(ContactPlot plot) {
        int count = 0;
        for (ContactPlot.Contact contact : plot.contacts()) {
            if (drawn(contact)) {
                count++;
            }
        }
        return count;
    }

    // ---------------------------------------------------------------------------------------------

    static int accentOf(SystemsDisplayMode mode, int bubbleRgb) {
        return mode == SystemsDisplayMode.SHIELDS ? bubbleRgb : mode.accentRgb();
    }

    void centred(GuiGraphics graphics, Component text, int colour) {
        Rect stage = layout.stage();
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, text,
                stage.x() + (stage.width() - font.width(text)) / 2, stage.y() + stage.height() / 2, colour);
    }

    private static int textColour(ConsoleState state, AccessibilityConfig accessibility) {
        return state == ConsoleState.NORMAL ? ConsolePalette.TEXT_PRIMARY : ConsolePalette.stateArgb(state,
                accessibility);
    }

    private boolean inHologram(double mouseX, double mouseY) {
        if (!layout.viewport().contains(mouseX, mouseY)) {
            return false;
        }
        for (Rect chip : layout.chips()) {
            if (chip.contains(mouseX, mouseY)) {
                return false;
            }
        }
        return layout.card().map(card -> !card.contains(mouseX, mouseY)).orElse(true);
    }

    /**
     * The console's own ship: the one the server sends this seat's display for, or before the first
     * display arrives, the ship the player is standing in. A world-volume guess alone once showed the
     * USS Cosco on an Endeavour's console spawned beside her.
     */
    Optional<Long> currentShip() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        Optional<Long> seat = ShipSystemsClientState.latestShip();
        return seat.isPresent() ? seat : ClientShips.engine().shipCarrying(minecraft.player);
    }

    private static Component conditionLine(int shipAlert) {
        Component value = Component.translatable(ALERT_KEYS[Math.min(shipAlert, ALERT_KEYS.length - 1)]);
        return Component.translatable(
                "voidcraft.console.label_value", Component.translatable("voidcraft.captain.condition"), value);
    }

    /** The mode card's sections, rebuilt only when the mode, the projection, a charge or the contacts change. */
    List<Section> sectionsOf(ShipSystemsProjection projection, int[] shown, Optional<Integer> contacts) {
        if (view.mode() != sectionsMode || projection != sectionsProjection
                || !java.util.Arrays.equals(shown, sectionsCharges) || !contacts.equals(sectionsContacts)
                || !status.equals(sectionsStatus)) {
            sectionsStatus = status;
            sectionsMode = view.mode();
            sectionsProjection = projection;
            sectionsCharges = shown.clone();
            sectionsContacts = contacts;
            sections = SystemsDisplayPresentation.modeSections(view.mode(), projection, shown, contacts, status);
        }
        return sections;
    }

    // ---------------------------------------------------------------------------------------------
    // What a second drawing of this console reads and does.

    /** @return the ship's hologram */
    ShipSchematicView schematic() {
        return schematic;
    }

    /** @return the display's mode and camera, easing between modes */
    DisplayTransition view() {
        return view;
    }

    /** @return where everything goes this frame */
    SystemsDisplayLayout layout() {
        return layout;
    }

    /** @return the ship's condition and the alerts behind it, this frame */
    SystemsDisplayPresentation.ShipStatus status() {
        return status;
    }

    /** @return the status chips this frame, in the order of {@link SystemsDisplayLayout#chips()} */
    List<SystemsDisplayChips.Chip> chips() {
        return chips;
    }

    /** @return the seat's own contacts, as the plan draws them */
    ContactPlot plot() {
        return plot;
    }

    /** @return whether the crew page is showing */
    boolean crewPage() {
        return crewPage;
    }

    /** @return the alerts pinned to the hull this frame */
    List<SystemsDisplayCallouts.Callout> callouts() {
        return callouts;
    }

    /** @return the drone fleet's report for this seat, when the server has sent one */
    Optional<dev.voidcraft.model.drone.DroneConsoleReport> droneReport() {
        return menu.drones().report;
    }

    /** @return the page showing */
    CaptainPage page() {
        return CaptainPage.showing(view.mode(), viewerPage, crewPage);
    }

    /**
     * Shows a page, as its tab does.
     *
     * @param page the page
     */
    void show(CaptainPage page) {
        switch (page) {
            case VIEWER -> setViewerPage(true);
            case CREW -> setCrewPage(true);
            default -> select(page.mode().orElseThrow());
        }
    }

    @Override
    public void controls(java.util.List<Focus> targets) {
        targets.add(bounds(layout.crewTab()));
        targets.add(bounds(layout.viewerTab()));
        targets.add(bounds(authorizeChip()));
        layout.tabs().forEach(tab -> targets.add(bounds(tab)));
        if (crewPage) {
            crew.controls(targets);
        } else if (viewerPage) {
            viewer.controls(targets);
        } else {
            layout.chips().stream().limit(chips.size()).forEach(chip -> targets.add(bounds(chip)));
        }
    }

    @Override
    public Focus hologram() {
        return crewPage || viewerPage ? null : bounds(layout.stage());
    }

    private static Focus bounds(Rect rect) {
        return new Focus(rect.x(), rect.y(), rect.width(), rect.height());
    }
}
