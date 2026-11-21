package dev.voidcraft.adapter.fabric.client.navigation;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.navigation.NavMapLayout;
import dev.voidcraft.client.navigation.NavText;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.station.CommandPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * The Helm's star map (Issue #42, ADR-0169 D7), opened over the Helm console from its NAV page.
 *
 * <p>Like the Helm's chat line, it replaces the console's screen on the client only: no close is sent, so the server
 * keeps the menu, the seat and the lease, and closing the map puts the console back. Every place, position, hazard
 * and route here is the server's {@link NavMapView}; the screen draws it ({@link NavMapLayout}) or lists it as words
 * ({@link NavText}), asks for another level or selection, and sends a route order the station pipeline decides.
 *
 * <p>Controls: click a place to select it and compare its routes; OPEN, Enter or a double click looks inside it; UP or
 * Backspace goes up a level; the breadcrumb jumps to any level above; the wheel zooms and a drag pans; Tab and the
 * arrow keys move the selection; LIST (L) shows the same view as text.
 */
public final class HelmNavigationMapScreen extends Screen {

    private static final int ACCENT = 0x38E1FF;
    private static final int SIDE = 196;
    private static final int TOP = 40;
    private static final int KEEPALIVE_TICKS = 30;

    private final Screen console;
    private Optional<CelestialKey> focus = Optional.empty();
    private Optional<CelestialKey> selection = Optional.empty();
    private int page;
    private double zoom = 1.0;
    /** The zoom drawn this frame, easing toward {@link #zoom}. */
    private double shownZoom = 1.0;
    private int panX;
    private int panY;
    private boolean list;
    private int listScroll;
    private long drawnView = -1;
    private int ticks;
    private long lastClickMillis;
    private int lastClickIndex = -1;
    private NavMapLayout.Frame frame;
    /** The view {@link #frame} was laid out from: a click is resolved against it, never against a newer one. */
    private NavMapView frameView;
    private int mapX;
    private int mapY;
    private int mapWidth;
    private int mapHeight;

    /**
     * @param console the Helm console screen to return to
     */
    public HelmNavigationMapScreen(Screen console) {
        super(Component.translatable("screen.voidcraft.nav_map.title"));
        this.console = Objects.requireNonNull(console, "console");
    }

    @Override
    protected void init() {
        mapX = 8;
        mapY = TOP;
        mapWidth = Math.max(80, width - SIDE - 24);
        mapHeight = Math.max(80, height - TOP - 8);
        int x = 8;
        addRenderableWidget(key("screen.voidcraft.nav_map.up", x, 22, 40, this::up));
        x += 44;
        addRenderableWidget(key(list ? "screen.voidcraft.nav_map.map" : "screen.voidcraft.nav_map.list", x, 22, 40,
                () -> {
                    list = !list;
                    rebuildWidgets();
                }));
        x += 44;
        addRenderableWidget(key("screen.voidcraft.nav_map.zoom_out", x, 22, 20, () -> zoom(0.5)));
        x += 24;
        addRenderableWidget(key("screen.voidcraft.nav_map.zoom_in", x, 22, 20, () -> zoom(2.0)));
        x += 24;
        addRenderableWidget(key("screen.voidcraft.nav_map.centre", x, 22, 44, () -> {
            zoom = 1.0;
            panX = 0;
            panY = 0;
        }));
        x += 48;
        addRenderableWidget(key("screen.voidcraft.nav_map.previous", x, 22, 20, () -> page(-1)));
        x += 24;
        addRenderableWidget(key("screen.voidcraft.nav_map.next", x, 22, 20, () -> page(1)));
        addRenderableWidget(key("screen.voidcraft.nav_map.close", width - 52, 4, 44, this::onClose));
        int side = width - SIDE - 8;
        Optional<NavMapView> view = NavMapClient.view();
        Optional<NavMapView.Selection> selected = view.flatMap(NavMapView::selection);
        int y = height - 8 - 16;
        addRenderableWidget(key("screen.voidcraft.nav_map.clear_route", side, y, SIDE, () ->
                NavMapClient.order(CommandPayload.RoutePayload.clear())));
        y -= 20;
        if (selected.isPresent()) {
            for (NavMapView.RouteOption option : selected.get().options()) {
                if (option.fault().isEmpty()) {
                    long revision = view.get().catalogRevision();
                    CelestialKey destination = selected.get().place().key();
                    addRenderableWidget(ConsoleButton.command(Component.translatable(
                            "screen.voidcraft.nav_map.confirm", option.preference().name()), b ->
                            NavMapClient.order(new CommandPayload.RoutePayload(Optional.of(destination),
                                    option.preference(), revision, option.digest())))
                            .bounds(side, y, SIDE, 16).build());
                    y -= 20;
                }
            }
            if (view.get().children().stream().anyMatch(node -> node.place().key().equals(selected.get().place()
                    .key()) && node.browsable())) {
                addRenderableWidget(key("screen.voidcraft.nav_map.open", side, y, SIDE, this::openSelection));
            }
        }
    }

    private ConsoleButton key(String translation, int x, int y, int keyWidth, Runnable action) {
        return ConsoleButton.command(Component.translatable(translation), b -> action.run())
                .bounds(x, y, keyWidth, 16).build();
    }

    private void send() {
        NavMapClient.request(new NavMapRequest(focus, selection, page));
        ticks = 0;
    }

    private void up() {
        NavMapClient.view().ifPresent(view -> {
            if (!view.breadcrumb().isEmpty()) {
                selection = Optional.of(view.focus().key());
                focus = Optional.of(view.breadcrumb().get(view.breadcrumb().size() - 1).key());
                page = 0;
                resetView();
                send();
            }
        });
    }

    private void openSelection() {
        selection.ifPresent(key -> {
            focus = Optional.of(key);
            selection = Optional.empty();
            page = 0;
            resetView();
            send();
        });
    }

    private void page(int step) {
        NavMapClient.view().ifPresent(view -> {
            page = Math.max(0, Math.min(view.pages() - 1, view.page() + step));
            send();
        });
    }

    private void zoom(double factor) {
        zoom = NavMapLayout.clampZoom(zoom * factor);
    }

    private void resetView() {
        zoom = 1.0;
        panX = 0;
        panY = 0;
        listScroll = 0;
    }

    private void select(NavMapView view, int index) {
        CelestialKey key = view.children().get(index).place().key();
        long now = System.currentTimeMillis();
        if (index == lastClickIndex && now - lastClickMillis < 350 && view.children().get(index).browsable()) {
            selection = Optional.of(key);
            openSelection();
            lastClickIndex = -1;
            return;
        }
        lastClickIndex = index;
        lastClickMillis = now;
        selection = Optional.of(key);
        send();
    }

    @Override
    public void tick() {
        // The server forgets an open map it has not heard from; the screen keeps it open while it is up.
        if (++ticks >= KEEPALIVE_TICKS) {
            send();
        }
        long arrived = NavMapClient.received();
        if (arrived != drawnView) {
            drawnView = arrived;
            NavMapClient.view().ifPresent(view -> {
                focus = Optional.of(view.focus().key());
                selection = view.selection().map(s -> s.place().key());
                page = view.page();
            });
            rebuildWidgets();
        }
    }

    @Override
    public void added() {
        super.added();
        NavMapClient.reset();
        send();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        HoloChrome.panel(graphics, 4, 4, width - 8, height - 8, 0xFF000000 | ACCENT, true);
        Optional<NavMapView> maybe = NavMapClient.view();
        if (maybe.isEmpty()) {
            graphics.drawString(font, Component.translatable("screen.voidcraft.nav_map.waiting"), 12, 10, 0xFFFFFFFF);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        NavMapView view = maybe.get();
        StringBuilder crumbs = new StringBuilder();
        for (NavMapView.Place place : view.breadcrumb()) {
            crumbs.append(place.name()).append(" > ");
        }
        graphics.drawString(font, font.plainSubstrByWidth(crumbs + view.focus().name(), width - 72), 12, 10,
                0xFFFFFFFF);
        int side = width - SIDE - 8;
        HoloChrome.panel(graphics, mapX, mapY, mapWidth, mapHeight, 0xFF000000 | ACCENT, true);
        if (list) {
            drawLines(graphics, NavText.lines(view), mapX + 6, mapY + 6, mapWidth - 12, mapHeight - 12, listScroll);
        } else {
            drawMap(graphics, view, mouseX, mouseY);
        }
        drawSide(graphics, view, side, TOP, SIDE, height - TOP - 8 - 20 * buttonsBelow(view));
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private int buttonsBelow(NavMapView view) {
        int buttons = 1;
        Optional<NavMapView.Selection> selected = view.selection();
        if (selected.isPresent()) {
            buttons += (int) selected.get().options().stream().filter(option -> option.fault().isEmpty()).count();
            buttons += 1;
        }
        return buttons;
    }

    private void drawMap(GuiGraphics graphics, NavMapView view, int mouseX, int mouseY) {
        // The zoom eases toward where the keys and the wheel set it, so the map glides rather than jumps.
        shownZoom += (zoom - shownZoom) * 0.25;
        if (Math.abs(zoom - shownZoom) < 1e-3 * zoom) {
            shownZoom = zoom;
        }
        frame = NavMapLayout.layout(view, mapX, mapY, mapWidth, mapHeight, shownZoom, panX, panY);
        frameView = view;
        long now = System.currentTimeMillis();
        double t = (now % 600_000L) / 1000.0;
        int cx = mapX + mapWidth / 2 + panX;
        int cy = mapY + mapHeight / 2 + panY;
        graphics.enableScissor(mapX + 1, mapY + 1, mapX + mapWidth - 1, mapY + mapHeight - 1);
        graphics.fillGradient(mapX + 1, mapY + 1, mapX + mapWidth - 1, mapY + mapHeight - 1, 0xF0020A14, 0xF0061A2A);
        starfield(graphics, t);
        if (view.frame() != NavMapView.Frame.SURFACE_CHART) {
            rangeRings(graphics, cx, cy);
        }
        sweep(graphics, cx, cy, t);
        for (int[] cell : frame.faceCells()) {
            graphics.fill(cell[0] + 1, cell[1] + 1, cell[0] + cell[2] - 1, cell[1] + cell[2] - 1, 0x2038E1FF);
            HoloChrome.outline(graphics, cell[0], cell[1], cell[2], cell[2], 2, 0x9038E1FF);
        }
        // Orbit tracks: each body's distance from the focus, at this scale, drawn faint, so a system reads as one.
        if (view.frame() == NavMapView.Frame.SPACE) {
            for (NavMapLayout.Placed placed : frame.placed()) {
                NavMapView.MapNode node = view.children().get(placed.index());
                int radius = (int) Math.round(Math.hypot(placed.x() - cx, placed.y() - cy));
                if (node.ringMetres() == 0 && radius > 6 && radius < 4_000) {
                    ring(graphics, cx, cy, radius, 0x2838E1FF);
                }
            }
        }
        for (NavMapView.MapLane lane : view.lanes()) {
            NavMapLayout.Placed a = frame.placed().get(lane.from());
            NavMapLayout.Placed b = frame.placed().get(lane.to());
            int colour = lane.blocked() ? 0xFFFF5040 : lane.level() == ChartLevel.SURVEYED ? 0xD038E1FF : 0x8038E1FF;
            flow(graphics, a.x(), a.y(), b.x(), b.y(), colour, lane.blocked() ? 0.0 : t);
            if (lane.blocked()) {
                int mx = (a.x() + b.x()) / 2;
                int my = (a.y() + b.y()) / 2;
                graphics.drawString(font, "X", mx - 2, my - 4, 0xFFFF5040);
            }
        }
        for (NavMapLayout.Placed placed : frame.placed()) {
            if (placed.ringPixels() > 0) {
                ring(graphics, placed.x(), placed.y(), placed.ringPixels(), 0x9038E1FF);
            }
        }
        courseLine(graphics, view, t);
        Optional<Integer> hover = inMap(mouseX, mouseY) ? frame.hit(mouseX, mouseY, 8) : Optional.empty();
        for (NavMapLayout.Placed placed : frame.placed()) {
            NavMapView.MapNode node = view.children().get(placed.index());
            boolean selected = selection.filter(node.place().key()::equals).isPresent();
            boolean hovered = hover.filter(index -> index == placed.index()).isPresent();
            body(graphics, node, placed, selected, hovered, t);
            int labelY = node.place().tier() == DestinationTier.ORBIT && placed.ringPixels() > 0
                    ? placed.y() - placed.ringPixels() - 10 : placed.y() + 7;
            int labelColour = selected ? 0xFFFFE070 : hovered ? 0xFFFFFFFF
                    : node.place().level() == ChartLevel.SURVEYED ? 0xFFD8F6FF : 0xFF7FA8B8;
            graphics.drawString(font, node.place().name(), placed.x() + 7, labelY, labelColour);
            if (node.knownFeatures() > 0) {
                graphics.drawString(font, "!", placed.x() + 6, placed.y() - 11, pulse(0xFF7050, t, 2.0));
            } else if (node.suspectedFeatures() > 0) {
                graphics.drawString(font, "?", placed.x() + 6, placed.y() - 11, 0xFFFFC040);
            }
        }
        frame.ship().ifPresent(ship -> chevron(graphics, ship[0], ship[1], t));
        graphics.disableScissor();
        hover.ifPresent(index -> tooltip(graphics, view.children().get(index), mouseX, mouseY));
        // Corner brackets and the readout strip: the glass the map sits under.
        int bracket = 10;
        for (int[] corner : new int[][] {{mapX + 3, mapY + 3, 1, 1}, {mapX + mapWidth - 4, mapY + 3, -1, 1},
                {mapX + 3, mapY + mapHeight - 4, 1, -1}, {mapX + mapWidth - 4, mapY + mapHeight - 4, -1, -1}}) {
            graphics.fill(Math.min(corner[0], corner[0] + corner[2] * bracket), corner[1],
                    Math.max(corner[0], corner[0] + corner[2] * bracket) + 1, corner[1] + 1, 0xFF38E1FF);
            graphics.fill(corner[0], Math.min(corner[1], corner[1] + corner[3] * bracket), corner[0] + 1,
                    Math.max(corner[1], corner[1] + corner[3] * bracket) + 1, 0xFF38E1FF);
        }
        int barY = mapY + mapHeight - 12;
        graphics.fill(mapX + 8, barY, mapX + 8 + frame.scaleBarPixels(), barY + 1, 0xFFFFFFFF);
        graphics.fill(mapX + 8, barY - 2, mapX + 9, barY + 3, 0xFFFFFFFF);
        graphics.fill(mapX + 7 + frame.scaleBarPixels(), barY - 2, mapX + 8 + frame.scaleBarPixels(), barY + 3,
                0xFFFFFFFF);
        graphics.drawString(font, frame.scaleBarLabel() + "   " + NavText.frame(view.frame(), view.worldScale())
                + (view.pages() > 1 ? "   page " + (view.page() + 1) + "/" + view.pages() : ""), mapX + 8,
                barY - 11, 0xFFB0E0F0);
        String zoomText = String.format(java.util.Locale.ROOT, "x%.2f", shownZoom);
        graphics.drawString(font, zoomText, mapX + mapWidth - 8 - font.width(zoomText), mapY + 6, 0xFF80C8E0);
    }

    /** A fixed field of faint stars that twinkle, seeded by position so it does not crawl as the map redraws. */
    private void starfield(GuiGraphics graphics, double t) {
        for (int i = 0; i < 160; i++) {
            long h = mix(i * 0x9E3779B97F4A7C15L + 17);
            int sx = mapX + 2 + (int) Math.floorMod(h, (long) Math.max(1, mapWidth - 4));
            int sy = mapY + 2 + (int) Math.floorMod(h >>> 21, (long) Math.max(1, mapHeight - 4));
            double twinkle = 0.55 + 0.45 * Math.sin(t * (0.6 + (h >>> 40 & 7) * 0.2) + (h & 63));
            int alpha = (int) (40 + 110 * twinkle * ((h >>> 50 & 3) + 1) / 4.0);
            int colour = (h >>> 44 & 1) == 0 ? 0xCFE8FF : 0xFFF0D0;
            graphics.fill(sx, sy, sx + 1, sy + 1, (alpha << 24) | colour);
        }
        // The panel's own parallax: a few brighter stars that drift with the pan.
        for (int i = 0; i < 24; i++) {
            long h = mix(i * 0xC2B2AE3D27D4EB4FL + 5);
            int sx = mapX + 2 + (int) Math.floorMod((h & 0xFFFF) + panX / 3, (long) Math.max(1, mapWidth - 4));
            int sy = mapY + 2 + (int) Math.floorMod((h >>> 16 & 0xFFFF) + panY / 3, (long) Math.max(1, mapHeight - 4));
            graphics.fill(sx, sy, sx + 2, sy + 1, 0x70FFFFFF);
        }
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Range rings at whole scale-bar steps, labelled, and eight faint bearing spokes. */
    private void rangeRings(GuiGraphics graphics, int cx, int cy) {
        int step = Math.max(12, frame.scaleBarPixels());
        int reach = (int) Math.hypot(mapWidth, mapHeight);
        int count = 0;
        for (int r = step; r < reach && count < 24; r += step, count++) {
            ring(graphics, cx, cy, r, count % 2 == 0 ? 0x3038E1FF : 0x1C38E1FF);
            if (count % 2 == 0) {
                graphics.drawString(font, (count + 1) + "x", cx + r + 2, cy + 2, 0x6038E1FF);
            }
        }
        for (int spoke = 0; spoke < 8; spoke++) {
            double angle = spoke * Math.PI / 4;
            line(graphics, cx, cy, cx + (int) (Math.cos(angle) * reach), cy + (int) (Math.sin(angle) * reach),
                    0x1438E1FF);
        }
        graphics.fill(cx - 3, cy, cx + 4, cy + 1, 0x8038E1FF);
        graphics.fill(cx, cy - 3, cx + 1, cy + 4, 0x8038E1FF);
    }

    /** A slow scanner sweep from the centre: a bright edge and a fading wake. */
    private void sweep(GuiGraphics graphics, int cx, int cy, double t) {
        double angle = (t * 0.6) % (2 * Math.PI);
        int reach = (int) Math.hypot(mapWidth, mapHeight) / 2 + 40;
        for (int wake = 0; wake < 10; wake++) {
            double a = angle - wake * 0.035;
            int alpha = 0x40 - wake * 6;
            line(graphics, cx, cy, cx + (int) (Math.cos(a) * reach), cy + (int) (Math.sin(a) * reach),
                    (Math.max(0, alpha) << 24) | 0x38E1FF);
        }
    }

    /** One body: a glow, a core coloured by what it is, a turning bracket when selected, a halo when hovered. */
    private void body(GuiGraphics graphics, NavMapView.MapNode node, NavMapLayout.Placed placed, boolean selected,
            boolean hovered, double t) {
        int x = placed.x();
        int y = placed.y();
        boolean surveyed = node.place().level() == ChartLevel.SURVEYED;
        int core = switch (node.place().tier()) {
            case SYSTEM -> 0xFFE070;
            case REGION, GALAXY -> 0xB890FF;
            case BODY -> surveyed ? 0x7FE8FF : 0x4F8FA8;
            case ORBIT -> 0x38E1FF;
            case SURFACE_TARGET -> 0x60FF90;
        };
        int size = node.place().tier() == DestinationTier.SYSTEM || node.place().tier() == DestinationTier.REGION
                ? 4 : 3;
        if (node.place().tier() == DestinationTier.ORBIT && placed.ringPixels() > 0) {
            // An orbit is its ring; a small marker sits on it where the map labels it.
            graphics.fill(x - 2, y - placed.ringPixels() - 2, x + 3, y - placed.ringPixels() + 3, 0xFF000000 | core);
            return;
        }
        for (int glow = 3; glow >= 1; glow--) {
            int g = size + glow * 2;
            graphics.fill(x - g, y - g, x + g + 1, y + g + 1, ((0x18 * (4 - glow)) << 24) | core);
        }
        graphics.fill(x - size, y - size, x + size + 1, y + size + 1, 0xFF000000 | core);
        graphics.fill(x - 1, y - 1, x + 2, y + 2, 0xFFFFFFFF);
        if (!surveyed) {
            // Charted, not surveyed: a dashed collar says what is not known yet.
            for (int i = 0; i < 8; i += 2) {
                double a = i * Math.PI / 4;
                graphics.fill(x + (int) (Math.cos(a) * (size + 4)), y + (int) (Math.sin(a) * (size + 4)),
                        x + (int) (Math.cos(a) * (size + 4)) + 1, y + (int) (Math.sin(a) * (size + 4)) + 1,
                        0xA0FFC040);
            }
        }
        if (hovered) {
            ring(graphics, x, y, size + 6, 0xC0FFFFFF);
        }
        if (selected) {
            int r = size + 7 + (int) Math.round(2 * Math.sin(t * 4));
            ring(graphics, x, y, r, 0xFFFFE070);
            ring(graphics, x, y, r + 5 + (int) ((t * 12) % 10), (Math.max(0, 0xA0 - (int) ((t * 12) % 10) * 16) << 24)
                    | 0xFFE070);
            double spin = t * 1.5;
            for (int k = 0; k < 4; k++) {
                double a = spin + k * Math.PI / 2;
                int bx = x + (int) Math.round(Math.cos(a) * (r + 3));
                int by = y + (int) Math.round(Math.sin(a) * (r + 3));
                graphics.fill(bx - 1, by - 1, bx + 2, by + 2, 0xFFFFE070);
            }
        }
    }

    /** The ship: a chevron with a pulsing ring, so the eye finds her first. */
    private void chevron(GuiGraphics graphics, int x, int y, double t) {
        int pulse = (int) ((t * 20) % 14);
        ring(graphics, x, y, 4 + pulse, (Math.max(0, 0xC0 - pulse * 13) << 24) | 0x60FF80);
        for (int row = 0; row < 6; row++) {
            graphics.fill(x - row, y - 4 + row, x + row + 1, y - 3 + row, 0xFF60FF80);
        }
        graphics.fill(x - 1, y + 2, x + 2, y + 3, 0xFF0A2A10);
        graphics.drawString(font, Component.translatable("screen.voidcraft.nav_map.ship"), x + 8, y - 4,
                0xFF60FF80);
    }

    /**
     * The course to the selection, when both the ship and it are on this level: FASTEST as a moving amber dash and
     * SAFEST green beside it, with the time each the server estimated. Drawn from the server's options only.
     */
    private void courseLine(GuiGraphics graphics, NavMapView view, double t) {
        if (frame.ship().isEmpty() || view.selection().isEmpty()) {
            return;
        }
        NavMapView.Selection selected = view.selection().get();
        Optional<NavMapLayout.Placed> target = frame.placed().stream().filter(placed -> view.children()
                .get(placed.index()).place().key().equals(selected.place().key())).findFirst();
        if (target.isEmpty()) {
            return;
        }
        int[] ship = frame.ship().get();
        int offset = 0;
        for (NavMapView.RouteOption option : selected.options()) {
            if (option.fault().isPresent()) {
                continue;
            }
            int colour = option.preference() == dev.voidcraft.model.navigation.RoutePreference.FASTEST
                    ? 0xFFFFB040 : 0xFF60FF90;
            flow(graphics, ship[0] + offset, ship[1] + offset, target.get().x() + offset, target.get().y() + offset,
                    colour, t * 2);
            String eta = option.preference().name().charAt(0) + " " + NavText.duration(option.seconds());
            int mx = (ship[0] + target.get().x()) / 2 + offset * 3;
            int my = (ship[1] + target.get().y()) / 2 + offset * 4 - 10;
            graphics.fill(mx - 2, my - 1, mx + font.width(eta) + 2, my + 9, 0xB0000810);
            graphics.drawString(font, eta, mx, my, colour);
            offset += 3;
        }
    }

    private void tooltip(GuiGraphics graphics, NavMapView.MapNode node, int mouseX, int mouseY) {
        List<String> lines = new ArrayList<>();
        lines.add(node.place().name());
        lines.add(node.place().tier().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ", "
                + NavText.level(node.place().level()));
        if (node.place().level() == ChartLevel.SURVEYED) {
            lines.add(node.knownFeatures() + " known, " + node.suspectedFeatures() + " suspected"
                    + node.security().map(level -> ", " + level.name().toLowerCase(java.util.Locale.ROOT))
                            .orElse(""));
        } else {
            lines.add("hazards unknown until surveyed");
        }
        if (node.browsable()) {
            lines.add("double-click to look inside");
        }
        int w = lines.stream().mapToInt(font::width).max().orElse(0) + 8;
        int h = lines.size() * 10 + 6;
        int x = Math.min(mouseX + 12, width - w - 4);
        int y = Math.min(mouseY + 8, height - h - 4);
        HoloChrome.panel(graphics, x, y, w, h, 0xFF38E1FF, true);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(font, lines.get(i), x + 4, y + 4 + i * 10, i == 0 ? 0xFFFFFFFF : 0xFFB0E0F0);
        }
    }

    /** A dashed line whose dashes flow from {@code (x0, y0)} toward {@code (x1, y1)} with time. */
    private static void flow(GuiGraphics graphics, int x0, int y0, int x1, int y1, int argb, double t) {
        int steps = Math.min(4_000, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        int phase = (int) (t * 12) % 8;
        for (int i = 0; i <= steps; i++) {
            if ((i + 8 - phase) % 8 >= 5) {
                continue;
            }
            int px = x0 + (x1 - x0) * i / Math.max(1, steps);
            int py = y0 + (y1 - y0) * i / Math.max(1, steps);
            graphics.fill(px, py, px + 1, py + 1, argb);
        }
    }

    private static int pulse(int rgb, double t, double rate) {
        int alpha = 0x90 + (int) (0x6F * (0.5 + 0.5 * Math.sin(t * rate * Math.PI)));
        return (alpha << 24) | rgb;
    }

    private void drawSide(GuiGraphics graphics, NavMapView view, int x, int y, int sideWidth, int sideHeight) {
        HoloChrome.panel(graphics, x, y, sideWidth, Math.max(20, sideHeight), 0xFF000000 | ACCENT, true);
        List<String> lines = new ArrayList<>();
        view.selection().ifPresent(selected -> {
            List<String> all = NavText.lines(new NavMapView(view.catalogRevision(), view.chartsRevision(),
                    view.focus(), view.frame(), view.worldScale(), List.of(), List.of(), 0, 1, Optional.empty(),
                    Optional.empty(), List.of(), Optional.of(selected), Optional.empty()));
            // NavText.lines' header for this synthetic view: the breadcrumb, the frame and the charted count.
            lines.addAll(all.subList(Math.min(3, all.size()), all.size()));
        });
        view.confirmed().ifPresent(confirmed -> {
            lines.add("");
            lines.add((confirmed.status() == PlanStatus.STALE ? "STALE " : "ROUTE ") + "to "
                    + confirmed.destination().name() + ", " + NavText.duration(confirmed.seconds()));
            if (confirmed.status() == PlanStatus.STALE) {
                lines.add("  " + confirmed.reason().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')
                        + ": plan again");
            }
            confirmed.legs().forEach(leg -> lines.add("  " + NavText.leg(leg)));
        });
        if (lines.isEmpty()) {
            lines.add(Component.translatable("screen.voidcraft.nav_map.hint").getString());
        }
        drawLines(graphics, lines, x + 6, y + 6, sideWidth - 12, sideHeight - 12, 0);
    }

    private void drawLines(GuiGraphics graphics, List<String> lines, int x, int y, int w, int h, int scroll) {
        int row = y;
        int skipped = 0;
        for (String line : lines) {
            for (var wrapped : font.split(Component.literal(line), w)) {
                if (skipped++ < scroll) {
                    continue;
                }
                if (row + 9 > y + h) {
                    return;
                }
                graphics.drawString(font, wrapped, x, row, 0xFFD8F6FF);
                row += 10;
            }
        }
    }

    private static void line(GuiGraphics graphics, int x0, int y0, int x1, int y1, int argb) {
        int steps = Math.min(2_000, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        for (int i = 0; i <= steps; i += 2) {
            int px = x0 + (x1 - x0) * i / Math.max(1, steps);
            int py = y0 + (y1 - y0) * i / Math.max(1, steps);
            graphics.fill(px, py, px + 1, py + 1, argb);
        }
    }

    private static void ring(GuiGraphics graphics, int cx, int cy, int radius, int argb) {
        int steps = Math.min(720, Math.max(24, radius * 4));
        for (int i = 0; i < steps; i++) {
            double angle = 2 * Math.PI * i / steps;
            int px = cx + (int) Math.round(Math.cos(angle) * radius);
            int py = cy + (int) Math.round(Math.sin(angle) * radius);
            graphics.fill(px, py, px + 1, py + 1, argb);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button == 0 && !list && frame != null && frameView != null && inMap(mouseX, mouseY)) {
            Optional<Integer> hit = frame.hit(mouseX, mouseY, 8);
            if (hit.isPresent() && hit.get() < frameView.children().size()) {
                select(frameView, hit.get());
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!list && inMap(mouseX, mouseY)) {
            panX += (int) Math.round(dragX);
            panY += (int) Math.round(dragY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (list) {
            listScroll = Math.max(0, listScroll - (int) Math.signum(delta) * 3);
            return true;
        }
        if (inMap(mouseX, mouseY)) {
            zoom(delta > 0 ? 1.25 : 0.8);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private boolean inMap(double mouseX, double mouseY) {
        return mouseX >= mapX && mouseX < mapX + mapWidth && mouseY >= mapY && mouseY < mapY + mapHeight;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        Optional<NavMapView> view = NavMapClient.view();
        switch (keyCode) {
            case GLFW.GLFW_KEY_BACKSPACE -> {
                up();
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                openSelection();
                return true;
            }
            case GLFW.GLFW_KEY_L -> {
                list = !list;
                rebuildWidgets();
                return true;
            }
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> {
                zoom(2.0);
                return true;
            }
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> {
                zoom(0.5);
                return true;
            }
            case GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_TAB -> {
                if (view.isPresent() && !view.get().children().isEmpty()) {
                    List<NavMapView.MapNode> children = view.get().children();
                    int at = -1;
                    for (int i = 0; i < children.size(); i++) {
                        if (selection.filter(children.get(i).place().key()::equals).isPresent()) {
                            at = i;
                        }
                    }
                    boolean back = keyCode == GLFW.GLFW_KEY_UP || (modifiers & GLFW.GLFW_MOD_SHIFT) != 0;
                    int next = Math.floorMod(at + (back ? -1 : 1), children.size());
                    selection = Optional.of(children.get(next).place().key());
                    lastClickIndex = -1;
                    send();
                    return true;
                }
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
            default -> {
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
        }
    }

    @Override
    public Component getNarrationMessage() {
        Optional<NavMapView> view = NavMapClient.view();
        if (view.isEmpty()) {
            return super.getNarrationMessage();
        }
        List<String> lines = NavText.lines(view.get());
        return Component.literal(String.join(". ", lines.subList(0, Math.min(24, lines.size()))));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(console);
        }
    }
}
