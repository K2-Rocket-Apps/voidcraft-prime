package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.adapter.fabric.bridge.TransporterConsoleMenu;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache;
import dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramView;
import dev.voidcraft.adapter.fabric.client.menu.AuditedScreen;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.transporter.HoloPicking;
import dev.voidcraft.client.transporter.TransportConsoleCues;
import dev.voidcraft.client.transporter.TransporterHoloOverlays;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.transporter.LandingMarkerColour;
import dev.voidcraft.model.transporter.LandingMarkerReason;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Transporter Operations console's screen, version 1 (ADR-0152 Amendment 3): the installation's state, its pads
 * with who stands on each, the chosen source and destination, the lock, the capacitor, the heat and the sequence, and
 * the keys that work them. It decides nothing: what it draws is the server's view of the installation the console is
 * bound to, and each key is a menu button the station pipeline admits or refuses against this seat's TRANSPORTER
 * domain and lease. Since ADR-0152 Amendment 6 the middle card is the focused view of the hologram: the ship the
 * server says the console shows, drawn by the Master Systems Display's own renderer, turned with the mouse and keys,
 * its camera reported to the server so the projection over the console mirrors it for the crew around it.
 */
public final class TransporterConsoleScreen extends AbstractContainerScreen<TransporterConsoleMenu>
        implements AuditedScreen, FocusSurface {

    private static final int TEAL = 0x3FE0C5;
    private static final int GREEN = 0x60EB82;
    private static final int AMBER = 0xFFB347;
    private static final int RED = 0xFF4D5E;
    private static final int GREY = 0x8A96A0;
    private static final int TEXT = 0xFFD8F4FF;
    private static final int DIM = 0xFF8FB4C4;
    private static final int KEY_HEIGHT = 14;

    private Box panel;
    private Box padsCard;
    private Box holoCard;
    private Box sequenceCard;
    private final TransporterHologramView hologram = new TransporterHologramView();
    private TransporterHoloMode mode = TransporterHoloMode.TECHNICAL;
    private int deck;
    private final long opened = System.nanoTime();
    /** The markers as drawn this frame, by their index in the view, for picking. */
    private final List<HoloPicking.Projected> drawnMarkers = new ArrayList<>();
    private final List<Integer> drawnMarkerIndex = new ArrayList<>();
    private UiText text;
    private long drawnView = -1;
    private boolean announced;
    private Optional<TransporterConsoleView> heard = Optional.empty();
    /** The left card's tab (plan sections 9.4 and 10): the pads and markers, the paired crew, or the life signs. */
    private LeftTab leftTab = LeftTab.SHIPS;
    /** Where the left card's content starts, under however many rows its tabs took. */
    private int leftContentTop;
    /** The left card's clickable regions this frame: tabs and rows, each with what a click on it does. */
    private final List<Clickable> clickables = new ArrayList<>();
    /** Plan section 6.8: the room a click on the hull highlighted, by its index in the view's rooms, or -1. */
    private int highlightedRoom = -1;
    /** The no-hologram list view (plan section 6.8's accessibility): every target, deck, room and marker as rows. */
    private static boolean listView;
    private long lastClickNanos;
    private double lastClickX;
    private double lastClickY;
    private dev.voidcraft.client.sensor.ContactPlot contactPlot = dev.voidcraft.client.sensor.ContactPlot.EMPTY;
    private dev.voidcraft.contract.sensor.ScienceProjection plottedReport;

    private enum LeftTab {
        SHIPS("screen.voidcraft.transporter.tab.ships"),
        PADS("screen.voidcraft.transporter.tab.pads"),
        CREW("screen.voidcraft.transporter.tab.crew"),
        LIFE("screen.voidcraft.transporter.tab.life"),
        INHIBITORS("screen.voidcraft.transporter.tab.inhibitors"),
        STATIONS("screen.voidcraft.transporter.tab.stations"),
        BEACONS("screen.voidcraft.transporter.tab.beacons");

        private final String key;

        LeftTab(String key) {
            this.key = key;
        }
    }

    /** A region of the left card a click acts on. */
    private record Clickable(int x, int y, int w, int h, Runnable action) {

        private boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    /**
     * @param menu the console's menu
     * @param inventory the player's inventory
     * @param title the screen's title
     */
    public TransporterConsoleScreen(TransporterConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        TransporterClient.reset();
    }

    @Override
    protected void init() {
        int w = Math.min(width - 16, 760);
        int h = Math.min(height - 16, 320);
        panel = new Box((width - w) / 2, (height - h) / 2, w, h);
        this.imageWidth = w;
        this.imageHeight = h;
        super.init();
        this.leftPos = panel.x();
        this.topPos = panel.y();
        text = new UiText(font);
        int inner = panel.width() - 20;
        int top = panel.y() + 24;
        int cardHeight = panel.height() - 24 - 2 * KEY_HEIGHT - 20;
        int side = (inner - 12) * 27 / 100;
        padsCard = new Box(panel.x() + 10, top, side, cardHeight);
        holoCard = new Box(padsCard.x() + side + 6, top, inner - 2 * side - 12, cardHeight);
        sequenceCard = new Box(holoCard.x() + holoCard.width() + 6, top, side, cardHeight);
        Optional<TransporterConsoleView> view = TransporterClient.view().filter(TransporterConsoleView::bound);
        int keyY = panel.y() + panel.height() - 2 * KEY_HEIGHT - 12;
        int keyWidth = (inner - 4 * 4) / 5;
        boolean standby = view.map(TransporterConsoleView::standby).orElse(false);
        TransportStage stage = view.flatMap(TransporterConsoleView::stage).orElse(null);
        key(0, keyY, keyWidth, "screen.voidcraft.transporter.source_next", TransporterConsoles.BUTTON_SOURCE_NEXT,
                false, TEAL);
        key(1, keyY, keyWidth, "screen.voidcraft.transporter.ship_next", TransporterConsoles.BUTTON_SHIP_NEXT,
                view.map(v -> v.target() != 0).orElse(false), TEAL);
        key(2, keyY, keyWidth, "screen.voidcraft.transporter.destination_next",
                TransporterConsoles.BUTTON_DESTINATION_NEXT, false, TEAL);
        key(3, keyY, keyWidth, "screen.voidcraft.transporter.lock", TransporterConsoles.BUTTON_LOCK,
                stage == TransportStage.LOCKED, TEAL);
        key(4, keyY, keyWidth, "screen.voidcraft.transporter.scan", TransporterConsoles.BUTTON_SCAN_NEXT,
                view.map(v -> v.scan().ship() != 0).orElse(false), AMBER);
        int lower = keyY + KEY_HEIGHT + 4;
        key(0, lower, keyWidth, "screen.voidcraft.transporter.energize", TransporterConsoles.BUTTON_ENERGIZE,
                stage != null && stage.isInSequence(), GREEN);
        key(1, lower, keyWidth, "screen.voidcraft.transporter.energize_self",
                TransporterConsoles.BUTTON_ENERGIZE_SELF,
                view.map(v -> v.selfCountdownTicks() >= 0).orElse(false), GREEN);
        key(2, lower, keyWidth, "screen.voidcraft.transporter.abort", TransporterConsoles.BUTTON_ABORT, false, RED);
        key(3, lower, keyWidth, "screen.voidcraft.transporter.standby", TransporterConsoles.BUTTON_STANDBY, standby,
                GREY);
        key(4, lower, keyWidth, "screen.voidcraft.transporter.pattern", TransporterConsoles.BUTTON_PATTERN_NEXT,
                view.map(v -> v.tracks().stream().anyMatch(track -> track.patternPermille() >= 0)).orElse(false),
                AMBER);
        drawnView = TransporterClient.received();
        if (!announced) {
            announced = true;
            cue(CombatCue.TRANSPORTER_CONSOLE_ACTIVATE);
        }
    }

    /** Plays one of the console's own cues to its seat. */
    private void cue(CombatCue cue) {
        if (minecraft != null && minecraft.level != null && minecraft.player != null) {
            var level = minecraft.level;
            var player = minecraft.player;
            CombatAudio.personal(cue, 1.0, 1.0f, AccessibilityHolder.get()).ifPresent(play -> CombatAudioClient
                    .play(level, play, player.getX(), player.getEyeY(), player.getZ()));
        }
    }

    private void key(int column, int y, int w, String label, int button, boolean selected, int accent) {
        int x = panel.x() + 10 + column * (w + 4);
        addRenderableWidget(HoloButton.holo(Component.translatable(label), press(button)).bounds(x, y, w, KEY_HEIGHT)
                .build().accent(accent).selected(selected));
    }

    private net.minecraft.client.gui.components.Button.OnPress press(int button) {
        return pressed -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
            }
        };
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (TransporterClient.received() != drawnView) {
            Optional<TransporterConsoleView> now = TransporterClient.view();
            if (now.isPresent()) {
                for (CombatCue cue : TransportConsoleCues.between(heard, now.get())) {
                    cue(cue);
                }
                heard = now;
            }
            rebuildWidgets();
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Drawn in render, under the widgets.
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The header carries the console's identity.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        text.clear();
        Optional<TransporterConsoleView> view = TransporterClient.view();
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                HoloChrome.argb(0xFF, TEAL), true);
        text.glow(graphics, tr("screen.voidcraft.transporter.title"), panel.x() + 10, panel.y() + 7, 220,
                HoloChrome.argb(0xFF, HoloChrome.hot(TEAL, 0.45)));
        HoloChrome.pill(graphics, font, panel.x() + panel.width() - 190, panel.y() + 6, 180, headline(view),
                headlineColour(view));
        // Where the operator is in the transport (the owner's playtest), between the title and the pill.
        view.map(dev.voidcraft.client.transporter.TransporterWorkflow::of).flatMap(
                dev.voidcraft.client.transporter.TransporterWorkflow.Guide::step).ifPresent(step -> text.draw(
                        graphics, tr("screen.voidcraft.transporter.workflow.step", step.number(),
                                dev.voidcraft.client.transporter.TransporterWorkflow.Step.values().length,
                                tr("screen.voidcraft.transporter.workflow.step." + step.name().toLowerCase(
                                        Locale.ROOT))), panel.x() + 236, panel.y() + 8,
                        panel.width() - 236 - 200, HoloChrome.argb(0xFF, TEAL)));
        HoloChrome.card(graphics, font, padsCard.x(), padsCard.y(), padsCard.width(), padsCard.height(),
                Component.translatable(leftTab.key), TEAL);
        clickables.clear();
        renderLeftTabs(graphics);
        renderHologram(graphics, view);
        HoloChrome.card(graphics, font, sequenceCard.x(), sequenceCard.y(), sequenceCard.width(),
                sequenceCard.height(), Component.translatable("screen.voidcraft.transporter.sequence"), TEAL);
        if (view.isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.connecting"), padsCard.x() + 8, padsCard.y() + 20,
                    padsCard.width() - 16, DIM);
        } else if (!view.orElseThrow().bound()) {
            text.draw(graphics, tr("voidcraft.transporter.fault.core_offline"), padsCard.x() + 8, padsCard.y() + 20,
                    padsCard.width() - 16, HoloChrome.argb(0xFF, AMBER));
            text.draw(graphics, tr("screen.voidcraft.transporter.unbound"), padsCard.x() + 8, padsCard.y() + 32,
                    padsCard.width() - 16, DIM);
        } else {
            switch (leftTab) {
                case SHIPS -> renderShips(graphics, view.orElseThrow());
                case PADS -> renderPads(graphics, view.orElseThrow());
                case CREW -> renderCrew(graphics, view.orElseThrow());
                case LIFE -> renderLifeSigns(graphics, view.orElseThrow());
                case INHIBITORS -> renderInhibitors(graphics, view.orElseThrow());
                case STATIONS -> renderStations(graphics, view.orElseThrow());
                case BEACONS -> renderBeacons(graphics, view.orElseThrow());
            }
            renderSequence(graphics, view.orElseThrow());
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        // A line cut to fit (the hologram's keys, the PLANETS label at 1280x720) is shown whole under the pointer, as
        // the Voidcraft menu's are.
        text.cutUnder(mouseX, mouseY).ifPresent(full -> setTooltipForNextRenderPass(
                font.split(Component.literal(full), 260)));
    }

    /** The focused view: the hologram, its mode and deck, and the tabs this version has (plan section 7.1). */
    private void renderHologram(GuiGraphics graphics, Optional<TransporterConsoleView> view) {
        HoloChrome.card(graphics, font, holoCard.x(), holoCard.y(), holoCard.width(), holoCard.height(),
                Component.translatable("screen.voidcraft.transporter.hologram",
                        Component.translatable("screen.voidcraft.transporter.mode."
                                + mode.name().toLowerCase(Locale.ROOT))), TEAL);
        int tabY = holoCard.y() + 16;
        text.draw(graphics, tr("screen.voidcraft.transporter.tab.ships"), holoCard.x() + 8, tabY, 60,
                HoloChrome.argb(0xFF, TEAL));
        clickables.add(new Clickable(holoCard.x() + 8, tabY - 1, 60, 10, () -> leftTab = LeftTab.SHIPS));
        text.draw(graphics, tr("screen.voidcraft.transporter.tab.pads"), holoCard.x() + 70, tabY, 50, DIM);
        int listX = holoCard.x() + holoCard.width() - 40;
        // Ends short of the list key: it used to run under it and the two drew over each other.
        text.draw(graphics, tr("screen.voidcraft.transporter.tab.planets"), holoCard.x() + 122, tabY,
                listX - holoCard.x() - 128, HoloChrome.argb(0xFF, GREY));
        Rect area = hologramArea();
        long ship = view.map(TransporterConsoleView::hologramShip).orElse(0L);
        text.draw(graphics, "[" + tr(listView ? "screen.voidcraft.transporter.view_hologram"
                : "screen.voidcraft.transporter.view_list") + "]", listX, tabY, 36, HoloChrome.argb(0xFF, TEAL));
        clickables.add(new Clickable(listX, tabY - 1, 36, 10, () -> listView = !listView));
        if (listView) {
            view.ifPresent(present -> renderList(graphics, present, area));
            drawnMarkers.clear();
            drawnMarkerIndex.clear();
            return;
        }
        if (view.isPresent() && view.get().target() == 0 && ship != 0) {
            TransporterHologramCache.pin(ship);
        }
        // Plan section 7.1, step 1: the seat's disclosed contacts as a ring round its own ship.
        var report = dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState.current().orElse(null);
        if (report != plottedReport) {
            plottedReport = report;
            contactPlot = report == null ? dev.voidcraft.client.sensor.ContactPlot.EMPTY
                    : dev.voidcraft.client.sensor.ScienceHudPresentation.plotOf(report);
        }
        hologram.contacts(view.isPresent() && view.get().target() == 0 && minecraft != null
                ? dev.voidcraft.adapter.fabric.client.bridge.ShipContactMarks.of(minecraft, ship, contactPlot,
                        AccessibilityHolder.get())
                : List.of());
        // ADR-0154 D3: a hostile contact the server sent a shell of is drawn from it, never from client blocks.
        long contact = view.map(seen -> seen.target() != 0 ? seen.target() : seen.scan().ship()).orElse(0L);
        Optional<dev.voidcraft.model.transporter.HullAppearanceShell> shell = contact == 0 ? Optional.empty()
                : HullAppearanceClient.shellOf(contact);
        drawnMarkers.clear();
        drawnMarkerIndex.clear();
        if (shell.isPresent() && minecraft != null) {
            boolean shown = hologram.drawShell(graphics, minecraft, shell.get(), view.get().attitude(), area,
                    AccessibilityHolder.get());
            if (!shown) {
                text.draw(graphics, tr("screen.voidcraft.transporter.hologram_waiting"), area.x() + 4,
                        area.y() + area.height() / 2, area.width() - 8, DIM);
            } else if (view.get().scan().ship() == shell.get().target()) {
                renderLifeSigns(graphics, view.get(), area);
            }
            text.draw(graphics, tr(shell.get().deep() ? "screen.voidcraft.transporter.shell_deep"
                    : "screen.voidcraft.transporter.shell_better"), holoCard.x() + 8,
                    holoCard.y() + holoCard.height() - 12, holoCard.width() - 16, DIM);
            return;
        }
        boolean drawn = ship != 0 && minecraft != null && hologram.draw(graphics, minecraft, ship, area,
                (System.nanoTime() - opened) / 1.0e9, AccessibilityHolder.get(), mode, deck);
        if (!drawn) {
            text.draw(graphics, tr("screen.voidcraft.transporter.hologram_waiting"), area.x() + 4,
                    area.y() + area.height() / 2, area.width() - 8, DIM);
        }
        if (drawn && view.isPresent()) {
            if (mode != TransporterHoloMode.PHYSICAL) {
                renderOverlays(graphics, view.get(), area);
            }
            renderMarkers(graphics, view.get(), area);
        }
        int decks = hologram.decks();
        String footer = mode == TransporterHoloMode.CUTAWAY && decks > 0
                ? tr("screen.voidcraft.transporter.deck", Math.min(deck, decks - 1) + 1, decks)
                : tr("screen.voidcraft.transporter.hologram_keys");
        text.draw(graphics, footer, holoCard.x() + 8, holoCard.y() + holoCard.height() - 12, holoCard.width() - 16,
                DIM);
        TransporterClient.reportCamera(new TransporterCameraReport(mode, (float) hologram.yaw(),
                (float) hologram.pitch(), (float) Math.max(0.4, hologram.zoom()),
                mode == TransporterHoloMode.CUTAWAY ? Math.min(deck, TransporterCameraReport.MAX_DECK) : -1));
    }

    /**
     * The scan's life signs on the contact's shell (ADR-0155, plan section 10): each track where it was last measured,
     * a ring, dimmer the older it is and a cross once lost, a held pattern lock ringed twice. Only tracks the server
     * sent, in rooms it disclosed.
     */
    private void renderLifeSigns(GuiGraphics graphics, TransporterConsoleView view, Rect area) {
        for (TransporterConsoleView.Track track : view.tracks()) {
            Optional<double[]> at = hologram.projectOnShell(track.x(), track.y() + 1.0, track.z());
            if (at.isEmpty()) {
                continue;
            }
            double[] p = at.get();
            if (p[2] > 1.0 || p[0] < area.x() || p[0] >= area.right() || p[1] < area.y() || p[1] >= area.bottom()) {
                continue;
            }
            int alpha = track.lost() ? 0x80 : Math.max(0x60, 0xFF - Math.min(0x9F, track.ageTicks() / 4));
            int colour = HoloChrome.argb(alpha, track.lost() ? GREY : AMBER);
            int x = (int) Math.round(p[0]);
            int y = (int) Math.round(p[1]);
            graphics.drawCenteredString(font, track.lost() ? "\u2715" : "\u25CF", x, y - 4, colour);
            if (track.patternHeld()) {
                graphics.drawCenteredString(font, "\u25CE", x, y - 4, HoloChrome.argb(0xFF, TEAL));
            }
        }
    }

    /**
     * Technical and Cutaway mode's overlays (plan section 6.5, ADR-0152 Amendment 18): the shield-path line from the
     * source pad to the face it leaves through, or from the destination's entry face to the chosen marker, green and
     * whole where the server says it is open, red, dashed and pulsing where it blocks; the scan sweep while a scan or
     * lock runs; and the scale bar.
     */
    private void renderOverlays(GuiGraphics graphics, TransporterConsoleView view, Rect area) {
        Optional<dev.voidcraft.model.space.BlockRegion> extent = hologram.extent();
        if (extent.isEmpty()) {
            return;
        }
        dev.voidcraft.model.space.BlockRegion box = extent.get();
        double[] min = {box.min().x(), box.min().y(), box.min().z()};
        double[] max = {box.max().x() + 1.0, box.max().y() + 1.0, box.max().z() + 1.0};
        double seconds = (System.nanoTime() - opened) / 1.0e9;
        boolean reduced = AccessibilityHolder.get().motionReduced();
        TransporterConsoleView.ShieldPath path = view.path();
        if (!path.onTarget() && path.exit() >= 0 && view.source() >= 0) {
            TransporterConsoleView.Pad pad = view.pads().get(view.source());
            double[] from = {pad.x() + 0.5, pad.y() + 1.0, pad.z() + 0.5};
            pathLine(graphics, area, from, TransporterHoloOverlays.facePoint(min, max, path.exit(), from),
                    path.exitOpen(), seconds, reduced);
        } else if (path.onTarget() && path.entry() >= 0) {
            for (TransporterConsoleView.Marker marker : view.markers()) {
                if (marker.id() == view.selectedMarker()) {
                    double[] to = {marker.x(), marker.y() + 0.2, marker.z()};
                    pathLine(graphics, area, TransporterHoloOverlays.facePoint(min, max, path.entry(), to), to,
                            path.entryOpen(), seconds, reduced);
                }
            }
        }
        boolean scanning = view.stage().filter(stage -> stage == TransportStage.LOCKING).isPresent()
                || view.scan().ship() != 0 && !view.scan().tracking();
        TransporterHoloOverlays.sweep(seconds, scanning, reduced).ifPresent(share -> sweepPlane(graphics, area, min,
                max, share));
        scaleBar(graphics, area, min, max);
    }

    private void pathLine(GuiGraphics graphics, Rect area, double[] from, double[] to, boolean open, double seconds,
            boolean reduced) {
        int alpha = (int) Math.round(255 * TransporterHoloOverlays.pulse(open, seconds, reduced));
        line(graphics, area, from, to, HoloChrome.argb(alpha, open ? GREEN : RED), !open);
        Optional<double[]> face = hologram.project(to[0], to[1], to[2]);
        face.filter(p -> p[2] <= 1.0).ifPresent(p -> graphics.drawCenteredString(font, open ? "○" : "✕",
                (int) Math.round(p[0]), (int) Math.round(p[1]) - 4, HoloChrome.argb(alpha, open ? GREEN : RED)));
    }

    /** The scan sweep: the box's cross-section at that share along its longest axis, outlined. */
    private void sweepPlane(GuiGraphics graphics, Rect area, double[] min, double[] max, double share) {
        int axis = TransporterHoloOverlays.longestAxis(min, max);
        int a = (axis + 1) % 3;
        int b = (axis + 2) % 3;
        double at = min[axis] + share * (max[axis] - min[axis]);
        double[][] corners = new double[4][3];
        for (int i = 0; i < 4; i++) {
            corners[i][axis] = at;
            corners[i][a] = (i == 1 || i == 2) ? max[a] : min[a];
            corners[i][b] = i >= 2 ? max[b] : min[b];
        }
        int colour = HoloChrome.argb(0xB0, TEAL);
        for (int i = 0; i < 4; i++) {
            line(graphics, area, corners[i], corners[(i + 1) % 4], colour, false);
        }
    }

    /** A bar a round number of metres long, measured at the hull's centre, in the hologram's lower left. */
    private void scaleBar(GuiGraphics graphics, Rect area, double[] min, double[] max) {
        double cx = (min[0] + max[0]) / 2.0;
        double cy = (min[1] + max[1]) / 2.0;
        double cz = (min[2] + max[2]) / 2.0;
        Optional<double[]> centre = hologram.project(cx, cy, cz);
        Optional<double[]> across = hologram.project(cx + 1.0, cy, cz);
        Optional<double[]> along = hologram.project(cx, cy, cz + 1.0);
        if (centre.isEmpty() || across.isEmpty() || along.isEmpty()) {
            return;
        }
        double perMetre = Math.max(distance(centre.get(), across.get()), distance(centre.get(), along.get()));
        int metres = TransporterHoloOverlays.scaleMetres(perMetre, Math.min(80, area.width() / 3));
        if (metres == 0) {
            return;
        }
        int width = (int) Math.round(metres * perMetre);
        int x = area.x() + 6;
        int y = area.bottom() - 22;
        int colour = HoloChrome.argb(0xE0, TEAL);
        graphics.fill(x, y, x + width, y + 1, colour);
        graphics.fill(x, y - 3, x + 1, y + 1, colour);
        graphics.fill(x + width - 1, y - 3, x + width, y + 1, colour);
        graphics.drawString(font, tr("screen.voidcraft.transporter.scale", metres), x + width + 4, y - 4, colour,
                false);
    }

    private static double distance(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    /** A screen line between two model points, dashed if asked, clipped to the hologram's area. */
    private void line(GuiGraphics graphics, Rect area, double[] from, double[] to, int argb, boolean dashed) {
        Optional<double[]> a = hologram.project(from[0], from[1], from[2]);
        Optional<double[]> b = hologram.project(to[0], to[1], to[2]);
        if (a.isEmpty() || b.isEmpty() || a.get()[2] > 1.0 || b.get()[2] > 1.0) {
            return;
        }
        double x0 = a.get()[0];
        double y0 = a.get()[1];
        double dx = b.get()[0] - x0;
        double dy = b.get()[1] - y0;
        int steps = (int) Math.min(800, Math.ceil(Math.max(Math.abs(dx), Math.abs(dy))));
        for (int i = 0; i <= steps; i++) {
            if (dashed && (i / 4) % 2 == 1) {
                continue;
            }
            double t = steps == 0 ? 0.0 : (double) i / steps;
            int x = (int) Math.round(x0 + dx * t);
            int y = (int) Math.round(y0 + dy * t);
            if (x >= area.x() && x < area.right() && y >= area.y() && y < area.bottom()) {
                graphics.fill(x, y, x + 1, y + 1, argb);
            }
        }
    }

    /** The landing markers the server sent, on the hull, by colour and by shape (plan section 7.2). */
    private void renderMarkers(GuiGraphics graphics, TransporterConsoleView view, Rect area) {
        List<TransporterConsoleView.Marker> markers = view.markers();
        for (int i = 0; i < markers.size(); i++) {
            TransporterConsoleView.Marker marker = markers.get(i);
            if (mode == TransporterHoloMode.CUTAWAY && !hologram.onDeck(marker.y(), deck)) {
                continue;
            }
            Optional<double[]> at = hologram.project(marker.x(), marker.y() + 0.2, marker.z());
            if (at.isEmpty()) {
                continue;
            }
            double[] p = at.get();
            if (p[2] > 1.0 || p[0] < area.x() || p[0] >= area.right() || p[1] < area.y() || p[1] >= area.bottom()) {
                continue;
            }
            int colour = markerColour(marker.colour());
            if (highlightedRoom >= 0 && marker.room() != highlightedRoom) {
                // Plan section 6.8: a highlighted room's markers stand out; the rest dim.
                colour = (colour & 0x00FFFFFF) | 0x50000000;
            }
            String glyph = marker.colour().glyph();
            int x = (int) Math.round(p[0]);
            int y = (int) Math.round(p[1]);
            if (marker.id() == view.selectedMarker()) {
                graphics.drawCenteredString(font, "\u25CE", x, y - 4, HoloChrome.argb(0xFF, TEAL));
            }
            graphics.drawCenteredString(font, glyph, x, y - 4, colour);
            drawnMarkers.add(new HoloPicking.Projected(p[0], p[1], p[2]));
            drawnMarkerIndex.add(i);
        }
        if (highlightedRoom >= 0 && highlightedRoom < view.rooms().size()) {
            renderRoom(graphics, view, area);
        }
    }

    /** The highlighted room's name and its markers, as rows in the hologram's corner (plan section 6.8). */
    private void renderRoom(GuiGraphics graphics, TransporterConsoleView view, Rect area) {
        int x = area.x() + 4;
        int y = area.y() + 2;
        int w = Math.min(area.width() - 8, 180);
        text.draw(graphics, tr("screen.voidcraft.transporter.room", view.rooms().get(highlightedRoom)), x, y, w,
                HoloChrome.argb(0xFF, TEAL));
        int shown = 0;
        for (int i = 0; i < view.markers().size() && shown < 6; i++) {
            TransporterConsoleView.Marker marker = view.markers().get(i);
            if (marker.room() != highlightedRoom) {
                continue;
            }
            y += 10;
            shown++;
            int key = TransporterConsoles.BUTTON_MARKER_BASE + i;
            text.draw(graphics, markerRow(marker), x, y, w, markerColour(marker.colour()));
            clickables.add(new Clickable(x, y - 1, w, 10, () -> press(key).onPress(null)));
        }
    }

    /** One marker as text: its shape, colour and first reason, so its state never rests on colour alone. */
    private String markerRow(TransporterConsoleView.Marker marker) {
        String reason = LandingMarkerReason.of(marker.reasons()).stream().findFirst()
                .map(first -> " \u2014 " + tr(first.translationKey())).orElse("");
        return marker.colour().glyph() + " " + tr(colourKey(marker.colour())) + reason;
    }

    /**
     * The no-hologram list view (plan section 6.8): the target, the decks, and every room with its markers as rows,
     * each marker clickable as it is on the hologram.
     */
    private void renderList(GuiGraphics graphics, TransporterConsoleView view, Rect area) {
        int x = area.x() + 4;
        int w = area.width() - 8;
        int y = area.y() + 2;
        int bottom = area.bottom() - 10;
        text.draw(graphics, tr("screen.voidcraft.transporter.list_target", view.target() == 0
                ? tr("screen.voidcraft.transporter.own_ship") : String.valueOf(view.target()),
                Math.max(0, hologram.decks())), x, y, w, HoloChrome.argb(0xFF, TEAL));
        for (int room = -1; room < view.rooms().size() && y < bottom; room++) {
            boolean any = false;
            for (int i = 0; i < view.markers().size() && y < bottom; i++) {
                TransporterConsoleView.Marker marker = view.markers().get(i);
                if (marker.room() != room) {
                    continue;
                }
                if (!any) {
                    y += 11;
                    any = true;
                    text.draw(graphics, room < 0 ? tr("screen.voidcraft.transporter.room_unknown")
                            : view.rooms().get(room), x, y, w, DIM);
                }
                y += 10;
                int key = TransporterConsoles.BUTTON_MARKER_BASE + i;
                String row = (marker.id() == view.selectedMarker() ? "> " : "  ") + markerRow(marker);
                text.draw(graphics, row, x + 6, y, w - 6, markerColour(marker.colour()));
                clickables.add(new Clickable(x, y - 1, w, 10, () -> press(key).onPress(null)));
            }
        }
    }

    private static String colourKey(LandingMarkerColour colour) {
        return "screen.voidcraft.transporter.marker_colour" + "." + colour.name().toLowerCase(Locale.ROOT);
    }

    private static int markerColour(LandingMarkerColour colour) {
        return switch (colour) {
            case GREEN -> HoloChrome.argb(0xFF, GREEN);
            case AMBER -> HoloChrome.argb(0xFF, AMBER);
            case RED -> HoloChrome.argb(0xFF, RED);
            case GREY -> HoloChrome.argb(0xFF, GREY);
        };
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (Clickable clickable : List.copyOf(clickables)) {
                if (clickable.contains(mouseX, mouseY)) {
                    clickable.action().run();
                    return true;
                }
            }
        }
        if (button == 0 && overHologram(mouseX, mouseY) && !listView) {
            long now = System.nanoTime();
            boolean twice = now - lastClickNanos < DOUBLE_CLICK_NANOS && Math.abs(mouseX - lastClickX) < 5
                    && Math.abs(mouseY - lastClickY) < 5;
            lastClickNanos = twice ? 0L : now;
            lastClickX = mouseX;
            lastClickY = mouseY;
            if (twice) {
                // Plan section 6.8: on the hull, centre and come in on the point; on empty space, the whole ship.
                hologram.focusAt(mouseX, mouseY);
                return true;
            }
            Optional<double[]> ring = hologram.contactAt(mouseX, mouseY);
            if (ring.isPresent()) {
                // A contact on the ring is chosen as its SHIPS row is (plan section 7.1, step 1), and the server
                // decides as it does for the row. One that cannot be chosen shows the SHIPS tab, with its reason.
                double[] mark = ring.get();
                Optional<TransporterConsoleView> seen = TransporterClient.view();
                OptionalInt row = seen.map(present -> HoloPicking.shipRow(mark[0], mark[1], present.ships()))
                        .orElse(OptionalInt.empty());
                leftTab = LeftTab.SHIPS;
                if (row.isPresent() && seen.get().ships().get(row.getAsInt()).unavailable().isEmpty()) {
                    press(TransporterConsoles.BUTTON_SHIP_BASE + row.getAsInt()).onPress(null);
                }
                return true;
            }
            OptionalInt picked = HoloPicking.marker(mouseX, mouseY, drawnMarkers);
            if (picked.isPresent()) {
                int index = drawnMarkerIndex.get(picked.getAsInt());
                TransporterClient.view().filter(present -> index < present.markers().size())
                        .ifPresent(present -> highlightedRoom = present.markers().get(index).room());
                press(TransporterConsoles.BUTTON_MARKER_BASE + index).onPress(null);
                return true;
            }
            highlightedRoom = nearestRoom(mouseX, mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** A double click is two left clicks this close together, in nanoseconds. */
    private static final long DOUBLE_CLICK_NANOS = 300_000_000L;

    /** The room of the drawn marker nearest a click on the hull, within 24 GUI pixels; -1 for none (clears it). */
    private int nearestRoom(double x, double y) {
        Optional<TransporterConsoleView> view = TransporterClient.view();
        if (view.isEmpty()) {
            return -1;
        }
        int best = -1;
        double bestDistance = 24.0 * 24.0;
        for (int i = 0; i < drawnMarkers.size(); i++) {
            HoloPicking.Projected at = drawnMarkers.get(i);
            double d = (at.x() - x) * (at.x() - x) + (at.y() - y) * (at.y() - y);
            int index = drawnMarkerIndex.get(i);
            if (d < bestDistance && index < view.get().markers().size()) {
                bestDistance = d;
                best = view.get().markers().get(index).room();
            }
        }
        return best;
    }

    /** Tab: the next marker after the chosen one, in the view's order (plan section 6.8's keyboard focus). */
    private void nextMarker(boolean back) {
        Optional<TransporterConsoleView> view = TransporterClient.view();
        if (view.isEmpty() || view.get().markers().isEmpty()) {
            return;
        }
        List<TransporterConsoleView.Marker> markers = view.get().markers();
        int current = -1;
        for (int i = 0; i < markers.size(); i++) {
            if (markers.get(i).id() == view.get().selectedMarker()) {
                current = i;
            }
        }
        int next = Math.floorMod(current + (back ? -1 : 1), markers.size());
        press(TransporterConsoles.BUTTON_MARKER_BASE + next).onPress(null);
    }

    private Rect hologramArea() {
        return new Rect(holoCard.x() + 4, holoCard.y() + 28, holoCard.width() - 8, holoCard.height() - 44);
    }

    private boolean overHologram(double x, double y) {
        Rect area = hologramArea();
        return x >= area.x() && x < area.right() && y >= area.y() && y < area.bottom();
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && overHologram(mouseX, mouseY)) {
            hologram.orbit(dragX * 0.012, dragY * 0.012);
            return true;
        }
        if ((button == 1 || button == 2) && overHologram(mouseX, mouseY)) {
            // Plan section 6.8: right or middle drag pans in the view plane, in the ship's radii.
            Rect area = hologramArea();
            double scale = 2.0 / Math.max(0.4, hologram.zoom());
            hologram.pan(dragX * scale / Math.max(1, area.width()), -dragY * scale / Math.max(1, area.height()));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (overHologram(mouseX, mouseY)) {
            hologram.wheel(delta);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_TAB) {
            nextMarker(hasShiftDown());
            return true;
        }
        TransporterKeys.Action action = TransporterKeys.actionOf(keyCode, scanCode);
        // E closes a container screen by habit, so ENERGIZE asks for Shift with it; E alone closes as ever.
        if (action == TransporterKeys.Action.ENERGIZE && !hasShiftDown()) {
            action = null;
        }
        if (action != null) {
            switch (action) {
                case PHYSICAL -> mode = TransporterHoloMode.PHYSICAL;
                case TECHNICAL -> mode = TransporterHoloMode.TECHNICAL;
                case CUTAWAY -> mode = TransporterHoloMode.CUTAWAY;
                case RESET -> {
                    hologram.reset();
                    highlightedRoom = -1;
                }
                case ORBIT_LEFT -> hologram.orbit(-0.12, 0.0);
                case ORBIT_RIGHT -> hologram.orbit(0.12, 0.0);
                case ORBIT_UP -> hologram.orbit(0.0, 0.08);
                case ORBIT_DOWN -> hologram.orbit(0.0, -0.08);
                case ZOOM_IN -> hologram.wheel(1.0);
                case ZOOM_OUT -> hologram.wheel(-1.0);
                case LIST -> listView = !listView;
                case ACTIVATE -> TransporterClient.view().ifPresent(present -> {
                    for (int i = 0; i < present.markers().size(); i++) {
                        if (present.markers().get(i).id() == present.selectedMarker()) {
                            press(TransporterConsoles.BUTTON_MARKER_BASE + i).onPress(null);
                        }
                    }
                });
                case DECK_DOWN -> deck = Math.max(0, deck - 1);
                case DECK_UP -> deck = Math.min(Math.max(0, hologram.decks() - 1), deck + 1);
                case LOCK -> press(TransporterConsoles.BUTTON_LOCK).onPress(null);
                case ENERGIZE -> press(TransporterConsoles.BUTTON_ENERGIZE).onPress(null);
                case ABORT -> press(TransporterConsoles.BUTTON_ABORT).onPress(null);
                default -> {
                }
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        super.removed();
        hologram.close();
    }

    /**
     * INHIBITORS (plan section 5.8): each of the ship's transport inhibitors, its class, mode, whether it works now and
     * how many rooms it protects. A click steps its mode: OFF, HOSTILE ONLY, LOCKDOWN and round again.
     */
    private void renderInhibitors(GuiGraphics graphics, TransporterConsoleView view) {
        int x = padsCard.x() + 8;
        int w = padsCard.width() - 16;
        int y = leftContentTop;
        if (view.inhibitors().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.inhibitors_none"), x, y, w, DIM);
            return;
        }
        int bottom = padsCard.y() + padsCard.height() - 12;
        for (int i = 0; i < view.inhibitors().size() && y + 20 < bottom; i++) {
            TransporterConsoleView.InhibitorRow row = view.inhibitors().get(i);
            String mode = tr("screen.voidcraft.transporter.inhibitor_mode."
                    + row.mode().name().toLowerCase(java.util.Locale.ROOT));
            int colour = row.mode() == dev.voidcraft.model.transporter.InhibitorMode.OFF ? DIM
                    : !row.working() ? HoloChrome.argb(0xFF, RED)
                    : row.mode() == dev.voidcraft.model.transporter.InhibitorMode.LOCKDOWN
                            ? HoloChrome.argb(0xFF, AMBER) : HoloChrome.argb(0xFF, GREEN);
            text.draw(graphics, tr("screen.voidcraft.transporter.inhibitor_row", i + 1,
                    classGlyph(row.grade()), mode), x, y, w, colour);
            y += 10;
            String state = row.mode() == dev.voidcraft.model.transporter.InhibitorMode.OFF
                    ? tr("screen.voidcraft.transporter.inhibitor_off")
                    : row.working() ? tr("screen.voidcraft.transporter.inhibitor_rooms", row.rooms())
                    : tr("screen.voidcraft.transporter.inhibitor_unpowered");
            text.draw(graphics, state + "  [" + tr("screen.voidcraft.transporter.inhibitor_step") + "]", x, y, w,
                    DIM);
            int key = TransporterConsoles.BUTTON_INHIBITOR_BASE + i;
            clickables.add(new Clickable(x, y - 11, w, 21, () -> press(key).onPress(null)));
            y += 13;
        }
    }

    /** The left card's tabs, under its title; a click chooses one. */
    /**
     * The STATIONS tab (plan section 8, mode 5; ADR-0152 Amendment 22): the stations and derelicts within reach, and
     * the chosen one's landing sites once it is built. Choosing a station holds it realized; its sites follow.
     */
    private void renderStations(GuiGraphics graphics, TransporterConsoleView view) {
        int x = padsCard.x() + 8;
        int w = padsCard.width() - 16;
        int y = leftContentTop;
        int bottom = padsCard.y() + padsCard.height() - 12;
        TransporterConsoleView.Stations stations = view.stations();
        if (stations.rows().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.stations_none"), x, y, w, DIM);
            return;
        }
        boolean chosen = false;
        boolean chosenReady = false;
        for (int i = 0; i < stations.rows().size() && y < bottom; i++) {
            TransporterConsoleView.StationRow row = stations.rows().get(i);
            chosen |= row.chosen();
            chosenReady |= row.chosen() && row.ready();
            String state = tr(row.ready() ? "screen.voidcraft.transporter.station_ready"
                    : row.chosen() ? "screen.voidcraft.transporter.station_realizing"
                            : "screen.voidcraft.transporter.station_not_ready");
            String line = (row.chosen() ? "\u25b6 " : "") + row.name() + "  "
                    + tr("screen.voidcraft.transporter.metres", row.distanceMetres()) + "  " + state;
            text.draw(graphics, line, x, y, w, row.chosen() ? HoloChrome.argb(0xFF, TEAL)
                    : row.ready() ? TEXT : DIM);
            int key = TransporterConsoles.BUTTON_STATION_BASE + i;
            clickables.add(new Clickable(x, y - 1, w, 10, () -> press(key).onPress(null)));
            y += 11;
        }
        if (!chosen || y + 12 >= bottom) {
            return;
        }
        y += 4;
        if (stations.sites().isEmpty()) {
            text.draw(graphics, tr(chosenReady ? "screen.voidcraft.transporter.station_scanning"
                    : "screen.voidcraft.transporter.station_wait"), x, y, w, DIM);
            return;
        }
        text.draw(graphics, tr("screen.voidcraft.transporter.station_sites", stations.sites().size()), x, y, w, DIM);
        y += 11;
        for (int i = 0; i < stations.sites().size() && y < bottom; i++) {
            TransporterConsoleView.StationSite site = stations.sites().get(i);
            String why = LandingMarkerReason.of(site.reasons()).stream().findFirst()
                    .map(reason -> " \u2014 " + tr(reason.translationKey())).orElse("");
            String line = site.colour().glyph() + " " + tr("screen.voidcraft.transporter.station_site", site.id() + 1,
                    site.dx(), site.dy(), site.dz()) + why;
            text.draw(graphics, line, x, y, w, site.id() == stations.selectedSite() ? HoloChrome.argb(0xFF, TEAL)
                    : markerColour(site.colour()));
            int key = TransporterConsoles.BUTTON_STATION_SITE_BASE + i;
            clickables.add(new Clickable(x, y - 1, w, 10, () -> press(key).onPress(null)));
            y += 10;
        }
    }

    /**
     * The BEACONS tab (plan section 5.9; ADR-0152 Amendment 23): the beacons of this ship's side within reach, each
     * with BEAM TO (the chosen pad's passenger to the cell over it) and BEAM UP (whoever of the crew stands on it).
     */
    private void renderBeacons(GuiGraphics graphics, TransporterConsoleView view) {
        int x = padsCard.x() + 8;
        int w = padsCard.width() - 16;
        int y = leftContentTop;
        int bottom = padsCard.y() + padsCard.height() - 12;
        if (view.beacons().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.beacons_none"), x, y, w, DIM);
            return;
        }
        for (int i = 0; i < view.beacons().size() && y + 20 < bottom; i++) {
            TransporterConsoleView.BeaconRow row = view.beacons().get(i);
            int colour = switch (row.state()) {
                case TRANSMITTING -> row.chosen() ? HoloChrome.argb(0xFF, TEAL) : HoloChrome.argb(0xFF, GREEN);
                case LOW_CELL -> HoloChrome.argb(0xFF, AMBER);
                case DAMAGED -> HoloChrome.argb(0xFF, RED);
                case OFFLINE -> HoloChrome.argb(0xFF, GREY);
            };
            text.draw(graphics, (row.chosen() ? "\u25b6 " : "") + row.label() + "  "
                    + tr("screen.voidcraft.transporter.metres", row.distanceMetres()) + "  "
                    + tr(row.state().translationKey()) + "  " + (row.cellPermille() / 10) + "%", x, y, w, colour);
            y += 10;
            if (row.state().usable()) {
                int half = (w - 4) / 2;
                int to = TransporterConsoles.BUTTON_BEACON_BASE + i;
                int up = TransporterConsoles.BUTTON_BEACON_EXTRACT_BASE + i;
                text.draw(graphics, "[" + tr("screen.voidcraft.transporter.beacon_to") + "]", x, y, half,
                        HoloChrome.argb(0xFF, TEAL));
                clickables.add(new Clickable(x, y - 1, half, 10, () -> press(to).onPress(null)));
                text.draw(graphics, "[" + tr("screen.voidcraft.transporter.beacon_up") + "]", x + half + 4, y, half,
                        HoloChrome.argb(0xFF, GREEN));
                clickables.add(new Clickable(x + half + 4, y - 1, half, 10, () -> press(up).onPress(null)));
            } else {
                text.draw(graphics, tr("voidcraft.transporter.fault.beacon_offline"), x, y, w, DIM);
            }
            y += 13;
        }
    }

    /**
     * The SHIPS tab (plan section 7.1, step 1; ADR-0152 Amendment 24): her own ship, then every ship her sensors
     * hold, nearest first, by bearing and distance as Tactical shows them. A ship that cannot be chosen is listed
     * greyed with the reason; one that can is chosen with a click, which lands on her first pad or landing site.
     */
    private void renderShips(GuiGraphics graphics, TransporterConsoleView view) {
        int x = padsCard.x() + 8;
        int w = padsCard.width() - 16;
        int y = leftContentTop;
        int bottom = padsCard.y() + padsCard.height() - 12;
        for (String hint : UiText.wrap(font, tr("screen.voidcraft.transporter.ships_hint"), w)) {
            text.draw(graphics, hint, x, y, w, DIM);
            y += 10;
        }
        y += 2;
        for (int i = 0; i < view.ships().size() && y + 10 < bottom; i++) {
            TransporterConsoleView.ShipRow row = view.ships().get(i);
            StringBuilder line = new StringBuilder(row.chosen() ? "\u25b6 " : "  ");
            line.append(tr(switch (row.relation()) {
                case OWN -> "screen.voidcraft.transporter.ship_own";
                case FRIENDLY -> "screen.voidcraft.transporter.ship_friendly";
                case HOSTILE -> "screen.voidcraft.transporter.ship_hostile";
            }));
            if (row.bearingDegrees() >= 0) {
                // A disclosed position gives one bearing; a sector alone, its middle and half its width.
                String bearing = String.format(Locale.ROOT, "%03d", row.bearingDegrees())
                        + (row.bearingSpanDegrees() > 0 ? "\u00b1" + row.bearingSpanDegrees() / 2 : "");
                line.append("  ").append(tr("screen.voidcraft.transporter.ship_bearing", bearing));
            }
            if (row.distanceMetres() >= 0) {
                line.append("  ").append(tr("screen.voidcraft.transporter.metres", row.distanceMetres()));
            } else if (row.rangeBands() > 0) {
                line.append("  ").append(tr("screen.voidcraft.transporter.ship_range_band", row.rangeBand() + 1,
                        row.rangeBands()));
            }
            boolean available = row.unavailable().isEmpty();
            int colour = !available ? HoloChrome.argb(0xFF, GREY) : row.chosen() ? HoloChrome.argb(0xFF, TEAL)
                    : row.relation() == TransporterConsoleView.Relation.HOSTILE ? HoloChrome.argb(0xFF, RED)
                            : HoloChrome.argb(0xFF, GREEN);
            text.draw(graphics, line.toString(), x, y, w, colour);
            if (available) {
                int key = TransporterConsoles.BUTTON_SHIP_BASE + i;
                clickables.add(new Clickable(x, y - 1, w, 10, () -> press(key).onPress(null)));
            }
            y += 10;
            if (!available && y + 10 < bottom) {
                text.draw(graphics, "    " + tr(row.unavailable().orElseThrow().translationKey()), x, y, w,
                        HoloChrome.argb(0xFF, AMBER));
                y += 10;
            }
        }
        if (view.ships().size() <= 1 && y + 10 < bottom) {
            text.draw(graphics, tr("screen.voidcraft.transporter.ships_none"), x, y + 2, w, DIM);
        }
    }

    /**
     * The left card's tabs, each as wide as its label, wrapping to a second row rather than cutting a label short (the
     * real-client tour found seven fixed slots cut every label to its first letter at 1280x720).
     */
    private void renderLeftTabs(GuiGraphics graphics) {
        int left = padsCard.x() + 8;
        int right = padsCard.x() + padsCard.width() - 8;
        int x = left;
        int y = padsCard.y() + 16;
        for (LeftTab tab : LeftTab.values()) {
            String label = tr(tab.key);
            int width = Math.min(right - left, font.width(label));
            if (x > left && x + width > right) {
                x = left;
                y += 11;
            }
            text.draw(graphics, label, x, y, width, tab == leftTab ? HoloChrome.argb(0xFF, TEAL) : DIM);
            clickables.add(new Clickable(x, y - 2, width, 11, () -> leftTab = tab));
            x += width + 8;
        }
        leftContentTop = y + 14;
    }

    /**
     * CREW SIGNALS (plan section 9.4): each paired crew member, their range and consent, why a beam-up would be
     * refused, and BEAM UP and EMERGENCY EXTRACT, each the recall command the server decides with their consent.
     */
    private void renderCrew(GuiGraphics graphics, TransporterConsoleView view) {
        int x = padsCard.x() + 8;
        int w = padsCard.width() - 16;
        int y = leftContentTop;
        if (view.crew().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.crew_none"), x, y, w, DIM);
            return;
        }
        int bottom = padsCard.y() + padsCard.height() - 12;
        for (int i = 0; i < view.crew().size() && y + 20 < bottom; i++) {
            TransporterConsoleView.CrewSignal row = view.crew().get(i);
            String range = row.rangeMetres() < 0 ? "—" : tr("screen.voidcraft.transporter.metres",
                    row.rangeMetres());
            String flags = (row.standingConsent() ? "S" : "-") + (row.emergencyConsent() ? "E" : "-");
            int colour = !row.online() ? HoloChrome.argb(0xFF, GREY)
                    : row.emergency() ? HoloChrome.argb(0xFF, RED) : TEXT;
            text.draw(graphics, row.name() + "  " + range + "  " + flags
                    + (row.emergency() ? "  " + tr("screen.voidcraft.transporter.crew_emergency") : ""), x, y, w,
                    colour);
            y += 10;
            String verdict = row.verdict().map(fault -> tr(fault.translationKey()))
                    .orElse(tr("screen.voidcraft.transporter.crew_clear"));
            text.draw(graphics, verdict, x, y, w, row.verdict().isPresent() ? HoloChrome.argb(0xFF, AMBER) : DIM);
            y += 10;
            int beam = TransporterConsoles.BUTTON_CREW_BEAM_BASE + i;
            int extract = TransporterConsoles.BUTTON_CREW_EXTRACT_BASE + i;
            int revoke = TransporterConsoles.BUTTON_CREW_REVOKE_BASE + i;
            int third = (w - 8) / 3;
            text.draw(graphics, "[" + tr("screen.voidcraft.transporter.crew_beam") + "]", x, y, third,
                    HoloChrome.argb(0xFF, GREEN));
            clickables.add(new Clickable(x, y - 1, third, 10, () -> press(beam).onPress(null)));
            text.draw(graphics, "[" + tr("screen.voidcraft.transporter.crew_extract") + "]", x + third + 4, y, third,
                    HoloChrome.argb(0xFF, RED));
            clickables.add(new Clickable(x + third + 4, y - 1, third, 10, () -> press(extract).onPress(null)));
            text.draw(graphics, "[" + tr("screen.voidcraft.transporter.crew_revoke") + "]", x + 2 * (third + 4), y,
                    third, DIM);
            clickables.add(new Clickable(x + 2 * (third + 4), y - 1, third, 10, () -> press(revoke).onPress(null)));
            y += 13;
        }
    }

    /**
     * LIFE SIGNS (ADR-0155): the scan the installation holds and the life signs it tracks, each as the server measured
     * it on a 2-block grid of a disclosed room. A click on a row holds a pattern lock on it, or releases the lock.
     */
    private void renderLifeSigns(GuiGraphics graphics, TransporterConsoleView view) {
        int x = padsCard.x() + 8;
        int w = padsCard.width() - 16;
        int y = leftContentTop;
        int bottom = padsCard.y() + padsCard.height() - 12;
        if (view.involuntary().allowed() || view.involuntary().brigs() > 0) {
            bottom = renderInvoluntary(graphics, view.involuntary(), x, w, bottom);
        }
        TransporterConsoleView.Scan scan = view.scan();
        if (scan.ship() == 0) {
            text.draw(graphics, tr("screen.voidcraft.transporter.scan_none"), x, y, w, DIM);
            return;
        }
        String state = scan.jammed() ? tr("screen.voidcraft.transporter.scan_jammed")
                : scan.tracking() ? tr("screen.voidcraft.transporter.scan_tracking")
                : tr("screen.voidcraft.transporter.scan_holding", (scan.heldTicks() + 19) / 20);
        text.draw(graphics, tr("screen.voidcraft.transporter.scan_ship", scan.ship()) + "  " + state, x, y, w,
                scan.jammed() ? HoloChrome.argb(0xFF, RED) : HoloChrome.argb(0xFF, AMBER));
        y += 11;
        if (scan.shielded()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.scan_shielded"), x, y, w, DIM);
            y += 11;
        }
        if (view.tracks().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.tracks_none"), x, y, w, DIM);
            return;
        }
        for (int i = 0; i < view.tracks().size() && y + 10 < bottom; i++) {
            TransporterConsoleView.Track track = view.tracks().get(i);
            String label = track.name().isEmpty() ? tr("screen.voidcraft.transporter.life_sign", track.label())
                    : track.name();
            StringBuilder line = new StringBuilder(label).append("  ")
                    .append(tr("screen.voidcraft.transporter.track_age", (track.ageTicks() + 19) / 20));
            if (track.lost()) {
                line.append("  ").append(tr("screen.voidcraft.transporter.track_lost"));
            }
            if (track.scrambler()) {
                line.append("  ").append(tr("screen.voidcraft.transporter.track_scrambler"));
            }
            if (track.patternPermille() >= 0) {
                line.append("  ").append(tr(track.patternHeld() ? "screen.voidcraft.transporter.pattern_held"
                        : "screen.voidcraft.transporter.pattern_locking", track.patternPermille() / 10));
            }
            int colour = track.lost() ? HoloChrome.argb(0xFF, GREY)
                    : track.patternPermille() >= 0 ? HoloChrome.argb(0xFF, AMBER) : TEXT;
            text.draw(graphics, line.toString(), x, y, w, colour);
            int key = TransporterConsoles.BUTTON_TRACK_BASE + i;
            clickables.add(new Clickable(x, y - 1, w, 10, () -> press(key).onPress(null)));
            y += 11;
        }
    }

    /**
     * The involuntary panel at the foot of LIFE SIGNS (ADR-0156 D5): the Captain's authorization, the brig, the locked
     * person's immunity, and TO BRIG, TO SPACE and RELEASE. Shown only where the server's rules allow involuntary
     * transport, or the installation has a brig receiver to release.
     *
     * @return the top of the panel, the last line the track list may use
     */
    private int renderInvoluntary(GuiGraphics graphics, TransporterConsoleView.Involuntary panel, int x, int w,
            int bottom) {
        int y = bottom - 32;
        String authorization = panel.allowed()
                ? panel.authorizedTicks() > 0
                        ? tr("screen.voidcraft.transporter.involuntary_authorized", (panel.authorizedTicks() + 19) / 20)
                        : tr("screen.voidcraft.transporter.involuntary_unauthorized")
                : tr("screen.voidcraft.transporter.involuntary_off");
        text.draw(graphics, authorization, x, y, w, panel.allowed() && panel.authorizedTicks() > 0
                ? HoloChrome.argb(0xFF, RED) : DIM);
        String brig = panel.holdingTicks() > 0
                ? tr("screen.voidcraft.transporter.brig_holding", (panel.holdingTicks() + 19) / 20)
                : tr("screen.voidcraft.transporter.brig_free", panel.brigsFree(), panel.brigs());
        if (panel.immuneTicks() > 0) {
            brig += "  " + tr("screen.voidcraft.transporter.immune", (panel.immuneTicks() + 19) / 20);
        }
        text.draw(graphics, brig, x, y + 10, w, DIM);
        int third = (w - 8) / 3;
        int row = y + 21;
        if (panel.allowed()) {
            text.draw(graphics, "[" + tr("screen.voidcraft.transporter.involuntary_brig") + "]", x, row, third,
                    HoloChrome.argb(0xFF, RED));
            clickables.add(new Clickable(x, row - 1, third, 10,
                    () -> press(TransporterConsoles.BUTTON_INVOLUNTARY_BRIG).onPress(null)));
            text.draw(graphics, "[" + tr("screen.voidcraft.transporter.involuntary_space") + "]", x + third + 4, row,
                    third, HoloChrome.argb(0xFF, RED));
            clickables.add(new Clickable(x + third + 4, row - 1, third, 10,
                    () -> press(TransporterConsoles.BUTTON_INVOLUNTARY_EXTERIOR).onPress(null)));
        }
        text.draw(graphics, "[" + tr("screen.voidcraft.transporter.brig_release") + "]", x + 2 * (third + 4), row,
                third, HoloChrome.argb(0xFF, AMBER));
        clickables.add(new Clickable(x + 2 * (third + 4), row - 1, third, 10,
                () -> press(TransporterConsoles.BUTTON_RELEASE_BRIG).onPress(null)));
        return y - 4;
    }

    private void renderPads(GuiGraphics graphics, TransporterConsoleView view) {
        int y = leftContentTop;
        int w = padsCard.width() - 16;
        List<TransporterConsoleView.Pad> pads = view.pads();
        if (pads.isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.no_pads"), padsCard.x() + 8, y, w, DIM);
            return;
        }
        for (int index = 0; index < pads.size() && y < padsCard.y() + padsCard.height() - 12; index++) {
            TransporterConsoleView.Pad pad = pads.get(index);
            String role = index == view.source() ? tr("screen.voidcraft.transporter.from")
                    : index == view.destination() ? tr("screen.voidcraft.transporter.to") : "";
            String line = tr("screen.voidcraft.transporter.pad", index + 1, pad.occupants(),
                    tr(pad.inService() ? (pad.emitter() ? "screen.voidcraft.transporter.pad_ready_emitter"
                            : "screen.voidcraft.transporter.pad_ready") : "screen.voidcraft.transporter.pad_down"));
            int colour = !pad.inService() ? HoloChrome.argb(0xFF, RED)
                    : index == view.source() || index == view.destination() ? HoloChrome.argb(0xFF, TEAL) : TEXT;
            text.draw(graphics, role, padsCard.x() + 8, y, 28, HoloChrome.argb(0xFF, GREEN));
            text.draw(graphics, line, padsCard.x() + 38, y, w - 30, colour);
            y += 12;
        }
        y = renderDeployment(graphics, view, y, w);
        // The no-hologram list (plan section 6.8): every marker as a row, its shape, room and first reason.
        int bottom = padsCard.y() + padsCard.height() - 12;
        if (!view.markers().isEmpty() && y + 14 < bottom) {
            y += 4;
            text.draw(graphics, tr("screen.voidcraft.transporter.markers", view.markers().size()), padsCard.x() + 8, y,
                    w, DIM);
            y += 11;
            for (TransporterConsoleView.Marker marker : view.markers()) {
                if (y >= bottom) {
                    break;
                }
                String room = marker.room() >= 0 ? view.rooms().get(marker.room())
                        : tr("screen.voidcraft.transporter.site_unnamed");
                String why = LandingMarkerReason.of(marker.reasons()).stream().findFirst()
                        .map(reason -> " \u2014 " + tr(reason.translationKey())).orElse("");
                text.draw(graphics, marker.colour().glyph() + " " + room + why, padsCard.x() + 8, y, w,
                        marker.id() == view.selectedMarker() ? HoloChrome.argb(0xFF, TEAL)
                                : markerColour(marker.colour()));
                y += 10;
            }
        }
    }

    /**
     * The SPACE row (plan section 8, mode 6; ADR-0152 Amendment 21): shown only in space; lit when every passenger on
     * the pads is suited, amber SUIT REQUIRED when one is not. The server decides; this only draws what it said.
     *
     * @return the next row's y
     */
    private int renderDeployment(GuiGraphics graphics, TransporterConsoleView view, int y, int w) {
        TransporterConsoleView.Deployment deployment = view.deployment();
        if (deployment.offer() == TransporterConsoleView.DeploymentOffer.NOT_IN_SPACE && !deployment.chosen()
                || y + 12 > padsCard.y() + padsCard.height() - 12) {
            return y;
        }
        String label;
        int colour;
        if (deployment.chosen()) {
            label = tr("screen.voidcraft.transporter.deploy_chosen");
            colour = HoloChrome.argb(0xFF, TEAL);
        } else {
            label = switch (deployment.offer()) {
                case OFFERED -> tr("screen.voidcraft.transporter.deploy");
                case SUIT_REQUIRED -> tr("screen.voidcraft.transporter.deploy_suit_required");
                case NO_SLOT -> tr("screen.voidcraft.transporter.deploy_no_slot");
                default -> tr("screen.voidcraft.transporter.deploy_no_passenger");
            };
            colour = switch (deployment.offer()) {
                case OFFERED -> HoloChrome.argb(0xFF, GREEN);
                case SUIT_REQUIRED -> HoloChrome.argb(0xFF, AMBER);
                default -> DIM;
            };
        }
        int row = y + 2;
        text.draw(graphics, label, padsCard.x() + 8, row, w, colour);
        if (!deployment.chosen() && deployment.offer() == TransporterConsoleView.DeploymentOffer.OFFERED) {
            clickables.add(new Clickable(padsCard.x() + 8, row - 1, w, 10,
                    () -> press(TransporterConsoles.BUTTON_DEPLOY).onPress(null)));
        }
        return row + 12;
    }

    private void renderSequence(GuiGraphics graphics, TransporterConsoleView view) {
        int x = sequenceCard.x() + 8;
        int w = sequenceCard.width() - 16;
        int y = sequenceCard.y() + 20;
        text.draw(graphics, tr("screen.voidcraft.transporter.core", view.grade().name(),
                tr(view.online() ? "screen.voidcraft.transporter.online" : "screen.voidcraft.transporter.offline")),
                x, y, w, view.online() ? HoloChrome.argb(0xFF, GREEN) : HoloChrome.argb(0xFF, AMBER));
        y += 12;
        Optional<TransporterConsoleView.Marker> site = view.destination() < 0 ? view.markers().stream()
                .filter(marker -> marker.id() == view.selectedMarker()).findFirst() : Optional.empty();
        Optional<TransporterConsoleView.StationRow> station = view.stations().rows().stream()
                .filter(TransporterConsoleView.StationRow::chosen).findFirst();
        Optional<TransporterConsoleView.BeaconRow> beaconRow = view.beacons().stream()
                .filter(TransporterConsoleView.BeaconRow::chosen).findFirst();
        String target = beaconRow.isPresent()
                ? tr("screen.voidcraft.transporter.target_beacon", beaconRow.get().label())
                : view.deployment().chosen() ? tr("screen.voidcraft.transporter.target_space")
                : station.isPresent() ? (view.stations().selectedSite() >= 0
                        ? tr("screen.voidcraft.transporter.target_station_site", station.get().name(),
                                view.stations().selectedSite() + 1)
                        : tr("screen.voidcraft.transporter.target_station", station.get().name()))
                : site.isPresent()
                ? tr("screen.voidcraft.transporter.target_site", site.get().room() >= 0
                        ? view.rooms().get(site.get().room()) : tr("screen.voidcraft.transporter.site_unnamed"))
                : view.target() == 0 && view.destination() < 0
                ? tr("screen.voidcraft.transporter.target_none")
                : view.target() == 0
                ? tr("screen.voidcraft.transporter.target_here", view.destination() + 1)
                : tr("screen.voidcraft.transporter.target_ship", view.target(), view.targetPad() + 1,
                        view.targetPads());
        boolean nothingChosen = view.target() == 0 && view.destination() < 0 && site.isEmpty() && station.isEmpty()
                && beaconRow.isEmpty() && !view.deployment().chosen();
        text.draw(graphics, nothingChosen ? target
                : target + "  " + tr("screen.voidcraft.transporter.distance", view.distanceMetres()), x, y, w,
                nothingChosen ? DIM : TEXT);
        y += 12;
        y = meter(graphics, x, y, w, "screen.voidcraft.transporter.lock_quality", view.lockPermille(),
                view.lockPermille() >= 750 ? GREEN : view.lockPermille() >= 600 ? AMBER : RED);
        y = meter(graphics, x, y, w, "screen.voidcraft.transporter.capacitor", view.capacitorPermille(), TEAL);
        y = meter(graphics, x, y, w, "screen.voidcraft.transporter.heat", view.heatPermille(),
                view.alarm() == ThermalAlarmLevel.NOMINAL ? GREEN : view.alarm() == ThermalAlarmLevel.CRITICAL ? RED
                        : AMBER);
        if (view.sequenceTick() >= 0) {
            HoloChrome.bar(graphics, x, y, w, 4, (w - 2) * Math.min(60, view.sequenceTick()) / 60,
                    HoloChrome.argb(0xE0, TEAL));
            y += 8;
        }
        if (view.cooldownTicks() > 0) {
            text.draw(graphics, tr("screen.voidcraft.transporter.cooldown", (view.cooldownTicks() + 19) / 20), x, y, w,
                    DIM);
            y += 11;
        }
        if (view.selfCountdownTicks() >= 0) {
            text.draw(graphics, tr("screen.voidcraft.transporter.self_countdown",
                    (view.selfCountdownTicks() + 19) / 20), x, y, w, HoloChrome.argb(0xFF, GREEN));
            y += 11;
        }
        text.draw(graphics, tr("screen.voidcraft.transporter.transports", view.transports()), x, y, w, DIM);
        y += 14;
        // The next key, from the view alone (TransporterWorkflow): the server decides every step.
        dev.voidcraft.client.transporter.TransporterWorkflow.Guide guide =
                dev.voidcraft.client.transporter.TransporterWorkflow.of(view);
        String next = tr("screen.voidcraft.transporter.workflow.next",
                Component.translatable(guide.hint(), guide.args().toArray()).getString());
        int lastRow = sequenceCard.y() + sequenceCard.height() - 40;
        for (String line : UiText.wrap(font, next, w)) {
            if (y > lastRow) {
                break;
            }
            text.draw(graphics, line, x, y, w, HoloChrome.argb(0xFF, TEAL));
            y += 10;
        }
        view.lastFault().ifPresent(fault -> text.draw(graphics, tr(fault.translationKey()), x,
                sequenceCard.y() + sequenceCard.height() - 14, w, HoloChrome.argb(0xFF, AMBER)));
        boolean vacuumNear = view.lastFault().filter(fault -> fault == TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED
                || fault == TransportFaultCode.VACUUM_UNSUITED).isPresent() || view.markers().stream()
                        .anyMatch(marker -> LandingMarkerReason.of(marker.reasons())
                                .contains(LandingMarkerReason.VACUUM))
                || view.stations().sites().stream().anyMatch(stationSite -> LandingMarkerReason.of(
                        stationSite.reasons()).contains(LandingMarkerReason.VACUUM));
        if (vacuumNear || view.vacuumAcknowledged()) {
            // Plan section 7.2: a vacuum site is offered only with the operator's explicit hazard acknowledgement.
            int row = sequenceCard.y() + sequenceCard.height() - 38;
            String label = view.vacuumAcknowledged() ? tr("screen.voidcraft.transporter.vacuum_acknowledged")
                    : "[" + tr("screen.voidcraft.transporter.acknowledge_vacuum") + "]";
            text.draw(graphics, label, x, row, w, HoloChrome.argb(0xFF, view.vacuumAcknowledged() ? RED : AMBER));
            clickables.add(new Clickable(x, row - 1, w, 10,
                    () -> press(TransporterConsoles.BUTTON_ACKNOWLEDGE_VACUUM).onPress(null)));
        }
        boolean beforeEnergize = view.stage().filter(stage -> stage == TransportStage.TARGETING
                || stage == TransportStage.LOCKING || stage == TransportStage.LOCKED).isPresent();
        if (view.lastFault().filter(TransporterConsoleScreen::shieldBlocked).isPresent()
                || beforeEnergize && dev.voidcraft.client.transporter.TransporterWorkflow.pathShut(view)) {
            // Offered as soon as the shield path shows a shut face, not only after ENERGIZE was refused by it.
            // A shield in the beam's way: ask the ship whose region it is for a window (plan section 12.3).
            int row = sequenceCard.y() + sequenceCard.height() - 26;
            text.draw(graphics, "[" + tr("screen.voidcraft.transporter.request_window") + "]", x, row, w,
                    HoloChrome.argb(0xFF, TEAL));
            clickables.add(new Clickable(x, row - 1, w, 10,
                    () -> press(TransporterConsoles.BUTTON_REQUEST_WINDOW).onPress(null)));
        }
    }

    private static boolean shieldBlocked(TransportFaultCode fault) {
        return fault == TransportFaultCode.SHIELD_BLOCKED_SOURCE
                || fault == TransportFaultCode.SHIELD_BLOCKED_DESTINATION
                || fault == TransportFaultCode.SHIELD_BLOCKED_PATH;
    }

    private int meter(GuiGraphics graphics, int x, int y, int w, String key, int permille, int colour) {
        text.draw(graphics, tr(key, permille / 10), x, y, w, DIM);
        HoloChrome.bar(graphics, x, y + 10, w, 3, (w - 2) * Math.max(0, Math.min(1000, permille)) / 1000,
                HoloChrome.argb(0xD0, colour));
        return y + 17;
    }

    private Component headline(Optional<TransporterConsoleView> view) {
        if (view.isEmpty()) {
            return Component.translatable("screen.voidcraft.transporter.connecting");
        }
        TransporterConsoleView value = view.orElseThrow();
        if (!value.bound()) {
            return Component.translatable("voidcraft.transporter.fault.core_offline");
        }
        if (value.standby()) {
            return Component.translatable("screen.voidcraft.transporter.headline.standby");
        }
        return value.stage().map(stage -> Component.translatable("screen.voidcraft.transporter.stage."
                + stage.name().toLowerCase(Locale.ROOT)))
                .orElse(Component.translatable("screen.voidcraft.transporter.headline.ready"));
    }

    private static int headlineColour(Optional<TransporterConsoleView> view) {
        if (view.isEmpty() || !view.orElseThrow().bound() || view.orElseThrow().standby()) {
            return GREY;
        }
        return view.orElseThrow().stage().filter(TransportStage::isInSequence).isPresent() ? GREEN : TEAL;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    @Override
    public List<UiText.Run> drawnText() {
        return text.runs();
    }

    @Override
    public Box auditBounds() {
        return panel;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** One short glyph per class (ADR-0174): S, SC and ST are three classes, not one first letter. */
    static String classGlyph(dev.voidcraft.model.component.ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> "L";
            case STANDARD -> "S";
            case CAPITAL -> "C";
            case SUPERCAPITAL -> "SC";
            case STRATEGIC -> "ST";
        };
    }

    @Override
    public void controls(java.util.List<Focus> targets) {
        clickables.forEach(key -> targets.add(new Focus(key.x(), key.y(), key.w(), key.h())));
    }

    @Override
    public Focus hologram() {
        Rect r = hologramArea();
        return listView ? null : new Focus(r.x(), r.y(), r.width(), r.height());
    }
}
