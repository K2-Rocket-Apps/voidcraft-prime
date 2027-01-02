package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.environment.EnvironmentConsoleLines;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.schematic.CaptainFootKeys;
import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import dev.voidcraft.client.schematic.CaptainHoloLayout;
import dev.voidcraft.client.schematic.CaptainLayoutMode;
import dev.voidcraft.client.schematic.CaptainPage;
import dev.voidcraft.client.schematic.CaptainStationReport;
import dev.voidcraft.client.schematic.SensorFitReport;
import dev.voidcraft.client.schematic.SystemsDisplayChips;
import dev.voidcraft.client.schematic.StageFooter;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayLayout;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The Captain's second console: the Master Systems Display's pages, server data, keys and commands, laid out by
 * {@link CaptainHoloLayout} over the whole window in the holo consoles' look, with a row of the display's own keys
 * along its foot.
 *
 * <p>It is the first console with other places and another drawing, and nothing else: every page, chip, card, tab,
 * click and key the first console answers, this one answers through the same code, because the layout it hands that
 * code is the same type in the same GUI pixels. What it adds is the foot row (Q and E step through all ten pages, O
 * goes back to the whole ship, I, ] and [ work the cutaway, F gives the ship the whole body, H goes back to the first
 * console) and two readouts that follow the ship's real equipment: {@link #sensorReport()}, what she can really see
 * with, and {@link #stationReport()}, what each station is doing as far as this seat is told.
 *
 * <p>While a name is being typed into the crew page's field, every key but Escape and Tab is the field's: the foot
 * row's letters are typed, and E, which is also the game's inventory key, does not close the console under them.
 */
class CaptainHoloScreen extends CaptainConsoleScreen {

    /** Whether the full view is on, kept for as long as the client runs, as the page is. */
    private static boolean full;

    /** What presses each key of the foot row, in {@link Key}'s order. */
    private static final int[] FOOT_KEYS = {GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_O, GLFW.GLFW_KEY_I,
        GLFW.GLFW_KEY_RIGHT_BRACKET, GLFW.GLFW_KEY_LEFT_BRACKET, GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_H};
    private static final int VIEWER_RGB = 0x40C8E0;
    private static final int CREW_RGB = 0x7CE0A8;
    private static final int WARP_RGB = 0x7FE6FF;

    private final CaptainHoloPage look = new CaptainHoloPage();
    /** The light the ship stands on; its buffers are made again when the console is come back to. */
    private final LightTable table = new LightTable(CaptainHoloPage.GOLD);
    private int pointerX;
    private int pointerY;

    private CaptainHoloLayout holo = CaptainHoloLayout.of(640, 360, 1.0, false);
    /** Whether the layout in use is a page's with the ship: the others keep inside their desk. */
    private boolean shipLaid = true;
    /** How many transporter statuses had arrived when this console opened: older ones may be another console's. */
    private final long transporterBaseline = TransporterStatusClient.received();

    private ShipSystemsProjection sensorsOf;
    private BridgeReadoutProjection sensorsReadout;
    private ScienceProjection sensorsReport;
    private SensorFitReport sensors = SensorFitReport.of(Optional.empty(), Optional.empty(), Optional.empty());
    private boolean sensorsMade;
    private List<SystemsDisplayChips.Chip> chipsOf;
    private SensorFitReport chipsSensors;
    private List<SystemsDisplayChips.Chip> honestChips = List.of();

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    CaptainHoloScreen(CaptainConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        schematic().standOn(table);
    }

    @Override
    public void removed() {
        super.removed();
        table.close();
    }

    @Override
    CaptainLayoutMode layoutMode() {
        return CaptainLayoutMode.HOLO;
    }

    /**
     * The layout for the window, not the GUI size: the holo consoles lay out in whole framebuffer pixels. The full
     * view applies to the pages that show the ship; the Viewer and crew pages keep the card's room.
     */
    @Override
    SystemsDisplayLayout arrange(int guiWidth, int guiHeight) {
        boolean wide = full && page().hologram();
        if (minecraft == null) {
            holo = CaptainHoloLayout.of(Math.max(1, guiWidth), Math.max(1, guiHeight), 1.0, wide);
        } else {
            Window window = minecraft.getWindow();
            holo = CaptainHoloLayout.of(window.getWidth(), window.getHeight(), window.getGuiScale(), wide);
        }
        shipLaid = page().hologram();
        // The labels on the ship keep the console's own size, as the chips and the card around her do.
        schematic().writeLabelsAt(holo.labels());
        return holo.display(shipLaid);
    }

    @Override
    Rect authorizeChip() {
        return holo.gui(holo.authorize());
    }

    @Override
    Rect droneChip() {
        return holo.gui(holo.drones());
    }

    /** The key answers the mouse and the gamepad, but this console's look draws it. */
    @Override
    void placeDroneKey(HoloButton key) {
        addWidget(key);
    }

    // ------------------------------------------------------------------------------------------ the foot row

    /**
     * @param key a foot key
     * @return where it is, in GUI pixels
     */
    Rect footKey(Key key) {
        return holo.gui(holo.key(key));
    }

    /**
     * @param key a foot key
     * @return whether pressing it would change anything now
     */
    boolean live(Key key) {
        return CaptainFootKeys.live(key, footState());
    }

    /**
     * @param key a foot key
     * @return whether what it switches on is on
     */
    boolean lit(Key key) {
        return CaptainFootKeys.lit(key, footState());
    }

    private CaptainFootKeys.State footState() {
        return new CaptainFootKeys.State(page(), schematic().decks().count(), cutDeck(), full);
    }

    /**
     * Presses a foot key, as a click or its keyboard key does. A key that is not live does nothing.
     *
     * @param key the key
     */
    void press(Key key) {
        if (!live(key)) {
            return;
        }
        look.press(holo.key(key));
        switch (key) {
            case PREVIOUS -> show(page().step(-1));
            case NEXT -> show(page().step(1));
            case OVERVIEW -> {
                closeCutaway();
                show(CaptainPage.OVERVIEW);
            }
            case CUTAWAY -> toggleCutaway();
            case DECK_UP -> moveDeck(1);
            case DECK_DOWN -> moveDeck(-1);
            case FULL_VIEW -> full = !full;
            case CLASSIC -> swapConsoles();
        }
        settle();
    }

    /** Lays the console out again when the full view has been turned on or off, or a page came or went with it. */
    private void settle() {
        boolean ship = page().hologram();
        if (minecraft != null && minecraft.screen == this && (holo.full() != (full && ship) || shipLaid != ship)) {
            rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        settle();
        pointerX = mouseX;
        pointerY = mouseY;
        table.point(page().hologram() && inHologram(mouseX, mouseY)
                ? schematic().systemAt(mouseX, mouseY).orElse(null) : null);
        super.render(graphics, mouseX, mouseY, partialTick);
        for (Key key : Key.values()) {
            if (footKey(key).contains(mouseX, mouseY)) {
                graphics.renderTooltip(font, Component.translatable(CaptainFootKeys.tooltipKey(key)), mouseX, mouseY);
            }
        }
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        look.release();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (Key key : Key.values()) {
                if (footKey(key).contains(mouseX, mouseY)) {
                    press(key);
                    return true;
                }
            }
        }
        boolean used = super.mouseClicked(mouseX, mouseY, button);
        settle();
        return used;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean typing = typing();
        if (fieldTakes(typing, keyCode)) {
            // The field first, as the screen would ask it. A letter it leaves is still being typed (it arrives as a
            // character), so nothing else may have the key: not a foot key, and not the inventory key's close.
            GuiEventListener field = getFocused();
            if (field != null) {
                field.keyPressed(keyCode, scanCode, modifiers);
            }
            return true;
        }
        if (typing) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        Optional<Key> foot = footKeyOf(keyCode);
        if (foot.isPresent()) {
            press(foot.get());
            return true;
        }
        // I, ] and [ are the first console's own cutaway keys, and H its swap; they answer as they do there.
        boolean used = super.keyPressed(keyCode, scanCode, modifiers);
        settle();
        return used;
    }

    /**
     * Whether the crew page's name field takes a key and nothing else may have it: while a name is typed, every key
     * but Escape, which still closes the console, and Tab, which still moves the focus.
     *
     * @param typing whether a name is being typed
     * @param keyCode the key pressed
     * @return whether only the field may answer it
     */
    static boolean fieldTakes(boolean typing, int keyCode) {
        return typing && keyCode != GLFW.GLFW_KEY_ESCAPE && keyCode != GLFW.GLFW_KEY_TAB;
    }

    /**
     * @param keyCode a key pressed while no name is typed
     * @return the foot key it presses here; I, ], [ and H are the first console's own and answer as they do there
     */
    static Optional<Key> footKeyOf(int keyCode) {
        return switch (keyCode) {
            case GLFW.GLFW_KEY_Q -> Optional.of(Key.PREVIOUS);
            case GLFW.GLFW_KEY_E -> Optional.of(Key.NEXT);
            case GLFW.GLFW_KEY_O -> Optional.of(Key.OVERVIEW);
            case GLFW.GLFW_KEY_F -> Optional.of(Key.FULL_VIEW);
            default -> Optional.empty();
        };
    }

    @Override
    public void controls(List<Focus> targets) {
        super.controls(targets);
        for (Key key : Key.values()) {
            if (live(key)) {
                Rect rect = footKey(key);
                targets.add(new Focus(rect.x(), rect.y(), rect.width(), rect.height()));
            }
        }
    }

    // ------------------------------------------------------------------------------------------ the readouts

    /** @return what the ship can really see with, from this seat's own feeds */
    SensorFitReport sensorReport() {
        Optional<Long> ship = currentShip();
        ShipSystemsProjection systems = ship.flatMap(ShipSystemsClientState::projection).orElse(null);
        BridgeReadoutProjection readout = ship.flatMap(BridgeReadoutClientState::readout).orElse(null);
        ScienceProjection report = ScienceClientState.current().orElse(null);
        if (!sensorsMade || systems != sensorsOf || readout != sensorsReadout || report != sensorsReport) {
            sensorsMade = true;
            sensorsOf = systems;
            sensorsReadout = readout;
            sensorsReport = report;
            Optional<ScienceStationProjection> science = Optional.ofNullable(readout)
                    .filter(BridgeReadoutProjection::available).map(BridgeReadoutProjection::science);
            sensors = SensorFitReport.of(Optional.ofNullable(systems), science, Optional.ofNullable(report));
        }
        return sensors;
    }

    /** @return one line for each station, from this seat's own feeds */
    CaptainStationReport stationReport() {
        Optional<Long> ship = currentShip();
        return CaptainStationReport.of(ship.flatMap(BridgeReadoutClientState::readout),
                ship.flatMap(ShipSystemsClientState::projection), sensorReport(), transporter());
    }

    /** The transporters' status, only when the server sent it to this seat while this console was open. */
    private Optional<TransporterShipStatus> transporter() {
        return TransporterStatusClient.received() > transporterBaseline ? TransporterStatusClient.status()
                : Optional.empty();
    }

    /**
     * The chips, with the Sensors chip read from {@link #sensorReport()}: a ship with no working array shows what is
     * wrong with them, never a contact count that reads as an empty sky.
     */
    @Override
    List<SystemsDisplayChips.Chip> chips() {
        List<SystemsDisplayChips.Chip> chips = super.chips();
        SensorFitReport report = sensorReport();
        if (chips != chipsOf || report != chipsSensors) {
            chipsOf = chips;
            chipsSensors = report;
            honestChips = report.onChips(chips);
        }
        return honestChips;
    }

    // ------------------------------------------------------------------------------------------ the drawing

    @Override
    void drawPanel(GuiGraphics graphics, int shipAlert, AccessibilityConfig accessibility) {
        look.begin(graphics, font, holo, pointerX, pointerY, accessibility, page().ordinal());
        look.back();
    }

    @Override
    void drawTitleBar(GuiGraphics graphics, boolean hasAlerts, int shipAlert, int bubbleRgb,
            AccessibilityConfig accessibility) {
        look.header(Component.translatable("voidcraft.systems.title"),
                hasAlerts ? Optional.of(conditionLine(shipAlert)) : Optional.empty(),
                AlertPalette.levelArgb(shipAlert, accessibility) & 0xFFFFFF);
        table.alarm(AlertPalette.levelArgb(shipAlert, accessibility) & 0xFFFFFF,
                shipAlert >= AlertLevel.CRITICAL.ordinal() ? 0.8
                        : shipAlert >= AlertLevel.WARNING.ordinal() ? 0.5 : 0.0);
        if (!page().hologram()) {
            look.desk(accentOf(page(), bubbleRgb));
        }
    }

    /** Drawn with the drone key, by {@link #drawTabs}, over whatever the page put under them. */
    @Override
    void drawAuthorizeChip(GuiGraphics graphics) {
    }

    @Override
    void drawChips(GuiGraphics graphics, int mouseX, int mouseY, int bubbleRgb, AccessibilityConfig accessibility,
            boolean fed) {
        if (!fed || holo.chips().isEmpty()) {
            return;
        }
        List<CaptainHoloPage.Chip> drawn = new ArrayList<>();
        for (SystemsDisplayChips.Chip chip : chips()) {
            drawn.add(new CaptainHoloPage.Chip(Component.translatable(chip.labelKey()),
                    TacticalConsolePanel.componentOf(chip.value()), TacticalConsolePanel.componentOf(chip.detail()),
                    chip.permille(), chip.state(), accentOf(chip.mode(), bubbleRgb) & 0xFFFFFF));
        }
        look.chips(drawn, page().ordinal() - 1);
    }

    @Override
    void drawCard(GuiGraphics graphics, Rect card, Optional<ShipSystemsProjection> systems, int[] shown,
            Optional<Integer> contacts, int bubbleRgb, AccessibilityConfig accessibility) {
        SystemsDisplayMode mode = view().mode();
        int accent = accentOf(mode, bubbleRgb) & 0xFFFFFF;
        look.card(Component.translatable(mode.key()), Component.translatable(mode.hintKey()), accent, rows -> {
            if (systems.isEmpty()) {
                rows.line(Component.translatable("voidcraft.systems.no_feed"),
                        ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility) & 0xFFFFFF);
                return;
            }
            int bars = mode == SystemsDisplayMode.SHIELDS ? bubbleRgb : CaptainHoloPage.BAR_RGB;
            List<Section> sections = mode == SystemsDisplayMode.SENSORS ? sensorReport().sections()
                    : sectionsOf(systems.get(), shown, contacts);
            if (mode == SystemsDisplayMode.SHIELDS) {
                shieldPlan(rows, systems.get(), shown, sections, bubbleRgb, accessibility);
            }
            rows.sections(sections, bars);
            if (mode == SystemsDisplayMode.SENSORS) {
                contactLines(rows, accessibility);
            }
            if (mode == SystemsDisplayMode.OVERVIEW) {
                rows.stations(stations());
            }
        });
    }

    /** The faces from above, then a line for each face stood down for a transport. */
    private void shieldPlan(CaptainHoloPage.Card rows, ShipSystemsProjection systems, int[] shown,
            List<Section> sections, int bubbleRgb, AccessibilityConfig accessibility) {
        EnumMap<ShieldRegion, CaptainHoloPage.Face> faces = new EnumMap<>(ShieldRegion.class);
        for (int i = 0; i < systems.shields().size(); i++) {
            SystemsShieldFace face = systems.shields().get(i);
            int charge = i < shown.length ? shown[i] : face.chargePermille();
            faces.put(face.region(), new CaptainHoloPage.Face(charge, face.holding(),
                    faceColour(face, charge, bubbleRgb, accessibility) & 0xFFFFFF));
        }
        List<TransporterShipStatus.Window> windows = transporter().map(TransporterShipStatus::windows)
                .orElse(List.of());
        int under = windows.size();
        for (Section section : sections) {
            under += section.rows().size() + 2;
        }
        rows.plan(faces, under);
        for (TransporterShipStatus.Window window : windows) {
            rows.line(Component.translatable("voidcraft.systems.shields.window",
                    Component.translatable(regionKey(window.region())), (window.ticksLeft() + 19) / 20),
                    ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility) & 0xFFFFFF);
        }
    }

    /** Each contact the seat holds, by bearing, in the Science plot's own colours. */
    private void contactLines(CaptainHoloPage.Card rows, AccessibilityConfig accessibility) {
        for (ContactPlot.Contact contact : plot().contacts()) {
            if (drawn(contact)) {
                rows.line(Component.translatable("voidcraft.systems.contact_row",
                        Math.round((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0)),
                        ContactPlotLayout.colourOf(contact, accessibility) & 0xFFFFFF);
            }
        }
    }

    private List<CaptainHoloPage.Station> stations() {
        List<CaptainHoloPage.Station> stations = new ArrayList<>();
        for (CaptainStationReport.Row row : stationReport().rows()) {
            stations.add(new CaptainHoloPage.Station(Component.translatable(row.nameKey()),
                    TacticalConsolePanel.componentOf(row.value()), row.state(),
                    Component.translatable(row.crew().key()), switch (row.crew()) {
                        case AT_CONTROLS, MANNED -> CaptainHoloPage.Seat.TAKEN;
                        case SUSPENDED -> CaptainHoloPage.Seat.SUSPENDED;
                        case UNMANNED -> CaptainHoloPage.Seat.EMPTY;
                        case NOT_LISTED, NO_REPORT -> CaptainHoloPage.Seat.UNKNOWN;
                    }));
        }
        return stations;
    }

    /** The ship's labels and pinned alerts keep clear of what this console itself writes on the stage. */
    @Override
    Footer footer(int cutDeck) {
        Footer footer = super.footer(cutDeck);
        double dot = holo.dot() * holo.gui();
        Rect stage = holo.display(shipLaid).stage();
        schematic().keepTop((int) Math.ceil(CaptainHoloPage.headDots(environmentLines().size()) * dot));
        int top = stage.bottom() - (int) Math.ceil(CaptainHoloPage.footDots(footLines(footer).size()) * dot);
        return new Footer(footer.note(), footer.deck(), footer.hint(), new StageFooter(footer.placed().lines(), top));
    }

    @Override
    void drawFooter(GuiGraphics graphics, Footer footer) {
        look.stageFoot(footLines(footer));
    }

    private static List<CaptainHoloPage.Line> footLines(Footer footer) {
        List<CaptainHoloPage.Line> lines = new ArrayList<>();
        if (footer.hint() != null && footer.note() == null && footer.deck() == null) {
            lines.add(new CaptainHoloPage.Line(Component.translatable("voidcraft.captain.holo.hint"), BridgeGlass.DIM));
        }
        if (footer.note() != null) {
            lines.add(new CaptainHoloPage.Line(footer.note(), BridgeGlass.INK));
        }
        if (footer.deck() != null) {
            lines.add(new CaptainHoloPage.Line(footer.deck(), CaptainHoloPage.GOLD));
        }
        return lines;
    }

    @Override
    void centred(GuiGraphics graphics, Component text, int colour) {
        look.centred(text, colour & 0xFFFFFF);
    }

    @Override
    void drawTabs(GuiGraphics graphics, int mouseX, int mouseY, int bubbleRgb) {
        if (!page().hologram()) {
            look.card(Component.translatable(SystemsDisplayMode.OVERVIEW.key()),
                    Component.translatable(SystemsDisplayMode.OVERVIEW.hintKey()), CaptainHoloPage.GOLD,
                    rows -> rows.stations(stations()));
        }
        List<CaptainHoloPage.Tab> tabs = new ArrayList<>();
        CaptainPage[] pages = CaptainPage.values();
        for (CaptainPage page : pages) {
            tabs.add(new CaptainHoloPage.Tab(Integer.toString((page.ordinal() + 1) % pages.length),
                    Component.translatable("voidcraft.captain.holo.tab." + page.name().toLowerCase(Locale.ROOT)),
                    accentOf(page, bubbleRgb)));
        }
        look.top(Component.translatable("voidcraft.captain.holo.title"), tabs);
        look.actions(droneReport().map(report -> Component.translatable("voidcraft.drones.msd",
                report.units().stream().filter(unit -> unit.drone().state().away()).count(), report.capacity()))
                .orElseGet(() -> Component.translatable("voidcraft.drones.tab")),
                Component.translatable("screen.voidcraft.captain.authorize_involuntary"));
        List<String> caps = new ArrayList<>();
        for (int key : FOOT_KEYS) {
            caps.add(InputConstants.Type.KEYSYM.getOrCreate(key).getDisplayName().getString()
                    .toUpperCase(Locale.ROOT));
        }
        look.foot(caps, this::live, this::lit);
    }

    private static int accentOf(CaptainPage page, int bubbleRgb) {
        return switch (page) {
            case VIEWER -> VIEWER_RGB;
            case CREW -> CREW_RGB;
            default -> accentOf(page.mode().orElseThrow(), bubbleRgb) & 0xFFFFFF;
        };
    }

    /** The console fills the window, so the strip has no room outside it: the alerts are on the overview's card. */
    @Override
    void drawAlertStrip(GuiGraphics graphics) {
    }

    /** Drawn by {@link #drawEnvironmentLines}, above what she is flying through. */
    @Override
    void drawWarpLine(GuiGraphics graphics) {
    }

    @Override
    void drawEnvironmentLines(GuiGraphics graphics) {
        List<CaptainHoloPage.Line> lines = environmentLines();
        if (!lines.isEmpty()) {
            look.stageHead(lines);
        }
    }

    private List<CaptainHoloPage.Line> environmentLines() {
        List<CaptainHoloPage.Line> lines = new ArrayList<>();
        if (!page().hologram()) {
            return lines;
        }
        WarpVisuals warp = WarpClient.visuals();
        if (warp.strip(System.nanoTime())) {
            lines.add(new CaptainHoloPage.Line(
                    Component.translatable("voidcraft.captain.warp_line", warp.headline()), WARP_RGB));
        }
        // A calm line keeps to the pages it is about, clear of the other pages' marks; a warning is on every page.
        boolean calm = page() == CaptainPage.OVERVIEW || page() == CaptainPage.ATMOSPHERE;
        currentShip().flatMap(ShipSystemsClientState::projection).flatMap(ShipSystemsProjection::environment)
                .ifPresent(around -> EnvironmentConsoleLines.of(around.toArray()).forEach(line -> {
                    if (calm || line.severity() >= 1) {
                        lines.add(new CaptainHoloPage.Line(Component.translatable(line.key(), line.args().toArray()),
                                line.severity() >= 3 ? 0xFF4040 : line.severity() >= 1 ? 0xFFB000 : WARP_RGB));
                    }
                }));
        return lines;
    }
}
