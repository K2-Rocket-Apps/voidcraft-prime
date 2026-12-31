package dev.voidcraft.adapter.fabric.client.navigation;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.client.navigation.MapGalaxies;
import dev.voidcraft.client.navigation.NavMapLayout;
import dev.voidcraft.client.navigation.NavText;
import dev.voidcraft.client.navigation.NavWarpLayer;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * The Helm's star map (Issue #42, ADR-0169 D7), opened over the Helm console from its NAV page.
 *
 * <p>Like the Helm's chat line, it replaces the console's screen on the client only: no close is sent, so the server
 * keeps the menu, the seat and the lease, and closing the map puts the console back. Every place, position, hazard
 * and route here is the server's {@link NavMapView}; the screen draws it ({@link NavMapLayout} for where,
 * {@link StarMapGfx} for how) or lists it as words ({@link NavText}), asks for another level or selection, and sends a
 * route order the station pipeline decides. Nothing drawn here knows more than the view.
 *
 * <p>Controls: click a place to select it and compare its routes; OPEN, Enter or a double click looks inside it; UP,
 * Backspace or a breadcrumb chip goes up; the wheel zooms and a drag pans; Tab and the arrow keys move the
 * selection; LIST (L) shows the same view as text.
 */
public final class HelmNavigationMapScreen extends Screen {

    private static final int CYAN = 0x38E1FF;
    private static final int AMBER = 0xFFB040;
    private static final int GREEN = 0x60FF90;
    private static final int RED = 0xFF5A48;
    private static final int GOLD = 0xFFE070;
    private static final int SIDE = 250;
    private static final int TOP = 48;
    private static final int BOTTOM = 18;
    private static final int KEEPALIVE_TICKS = 30;
    /** The light of each drive, in {@code Warp.Kind} order, as on the warp drive's own panel. */
    private static final int[] DRIVE_HUES = {0x8FC8FF, 0xFF47D9, 0x3FA9FF};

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
    private int sideX;
    private final List<Card> cards = new ArrayList<>();
    /** The view the side panel's cards were laid out for. */
    private NavMapView cardsView;
    /** Whether a system or body is drawn on a tilted plane (T), and how far it is tilted: 1 is flat. */
    private boolean threeD = true;
    private double tilt = 1.0;
    /** The focus last drawn, so a new level flies in. */
    private Optional<CelestialKey> drawnFocus = Optional.empty();
    /**
     * Issue #43: each body's look as the views have shown it (its surface and tint), so a body zoomed into is drawn
     * as it was among its system's children. Bounded by the catalog: one entry a body seen.
     */
    private final java.util.Map<CelestialKey, NavMapView.MapNode> looks = new java.util.HashMap<>();
    /** Issue #43: the full-screen 3D view of a system or a body, and the selection its camera last flew to. */
    private final SystemScene scene = new SystemScene();
    private Optional<CelestialKey> sceneSelection = Optional.empty();
    /** The model panel's turn added by a drag, radians. */
    private float modelDrag;
    /** Whether the list of drives over GO THERE is open, and what her drives were when the keys were laid out. */
    private boolean drivesOpen;
    private int drawnDrives = -1;
    private int modelX;
    private int modelY;
    private int modelSize;

    /** One card of the side panel, laid out once a view so its keys and its drawing agree. */
    private record Card(Kind kind, int y, int height, Optional<NavMapView.RouteOption> option) {
    }

    private enum Kind { SELECTION, ROUTES, CONFIRMED, HINT }

    /**
     * @param console the Helm console screen to return to
     */
    public HelmNavigationMapScreen(Screen console) {
        super(Component.translatable("screen.voidcraft.nav_map.title"));
        this.console = Objects.requireNonNull(console, "console");
    }

    // ------------------------------------------------------------------ layout and keys

    @Override
    protected void init() {
        drawnDrives = drivesNow();
        sideX = width - SIDE - 8;
        mapX = 8;
        mapY = TOP;
        mapWidth = Math.max(80, sideX - 14);
        mapHeight = Math.max(80, height - TOP - BOTTOM - 6);
        if (!list && NavMapClient.view().filter(this::scene3d).isPresent()) {
            // The 3D view is the whole screen; the keys, the title and the cards float over it.
            mapX = 0;
            mapY = 0;
            mapWidth = width;
            mapHeight = height;
        }
        int x = width - 8;
        for (String[] key : new String[][] {{"screen.voidcraft.nav_map.close", "44"}, {"screen.voidcraft.nav_map.next",
                "18"}, {"screen.voidcraft.nav_map.previous", "18"}, {"screen.voidcraft.nav_map.centre", "44"},
                {"screen.voidcraft.nav_map.zoom_in", "18"}, {"screen.voidcraft.nav_map.zoom_out", "18"},
                {list ? "screen.voidcraft.nav_map.map" : "screen.voidcraft.nav_map.list", "36"},
                {"screen.voidcraft.nav_map.up", "30"}}) {
            int w = Integer.parseInt(key[1]);
            x -= w + 3;
            addRenderableWidget(key(key[0], x, 6, w, () -> pressTool(key[0])));
        }
        Optional<NavMapView> view = NavMapClient.view();
        // Breadcrumb chips under the title: each jumps to that level.
        if (view.isPresent()) {
            int cx = 10;
            for (NavMapView.Place place : view.get().breadcrumb()) {
                String label = place.name();
                int w = font.width(label) + 10;
                if (cx + w > sideX - 20) {
                    break;
                }
                CelestialKey key = place.key();
                addRenderableWidget(ConsoleButton.command(Component.literal(label), b -> {
                    selection = Optional.empty();
                    focus = Optional.of(key);
                    page = 0;
                    resetView();
                    send();
                }).bounds(cx, 30, w, 13).build());
                cx += w + 2;
            }
        }
        layoutCards(view);
        for (Card card : cards) {
            int bottom = card.y() + card.height() - 18;
            switch (card.kind()) {
                case SELECTION -> {
                    if (view.get().children().stream().anyMatch(node -> selection.filter(node.place().key()::equals)
                            .isPresent() && node.browsable())) {
                        addRenderableWidget(key("screen.voidcraft.nav_map.open", sideX + SIDE - 64, bottom, 58,
                                this::openSelection));
                    }
                }
                case ROUTES -> {
                    List<NavMapView.RouteOption> options = view.get().selection().orElseThrow().options();
                    goThere(view.get(), options);
                    int half = (SIDE - 4) / 2;
                    for (int i = 0; i < options.size() && i < 2; i++) {
                        NavMapView.RouteOption option = options.get(i);
                        if (option.fault().isEmpty()) {
                            long revision = view.get().catalogRevision();
                            CelestialKey destination = view.get().selection().orElseThrow().place().key();
                            addRenderableWidget(ConsoleButton.command(Component.translatable(
                                    "screen.voidcraft.nav_map.confirm", option.preference().name()), b ->
                                    NavMapClient.order(new CommandPayload.RoutePayload(Optional.of(destination),
                                            option.preference(), revision, option.digest())))
                                    .accent(option.preference() == RoutePreference.FASTEST ? AMBER : GREEN)
                                    .bounds(sideX + i * (half + 4) + 4, bottom, half - 8, 14).build());
                        }
                    }
                }
                case CONFIRMED -> addRenderableWidget(key("screen.voidcraft.nav_map.clear_route", sideX + 6, bottom,
                        SIDE - 12, () -> NavMapClient.order(CommandPayload.RoutePayload.clear())));
                default -> {
                }
            }
        }
    }

    private void layoutCards(Optional<NavMapView> view) {
        cards.clear();
        cardsView = view.orElse(null);
        if (view.isEmpty()) {
            return;
        }
        int y = TOP;
        Optional<NavMapView.Selection> selected = view.get().selection();
        if (selected.isPresent()) {
            int rows = Math.max(1, selected.get().features().size());
            int height = 62 + rows * 11;
            cards.add(new Card(Kind.SELECTION, y, height, Optional.empty()));
            y += height + 4;
            if (!selected.get().options().isEmpty()) {
                // FASTEST and SAFEST side by side: compared at a glance, and short enough to leave the active route
                // its full card.
                cards.add(new Card(Kind.ROUTES, y, 92, Optional.empty()));
                y += 96;
            }
        } else {
            cards.add(new Card(Kind.HINT, y, 56, Optional.empty()));
            y += 60;
        }
        if (view.get().confirmed().isPresent()) {
            int height = 74;
            int at = Math.max(y, height() - BOTTOM - 4 - height);
            cards.add(new Card(Kind.CONFIRMED, at, height, Optional.empty()));
        }
    }

    private int height() {
        return height;
    }

    private void pressTool(String key) {
        switch (key) {
            case "screen.voidcraft.nav_map.close" -> onClose();
            case "screen.voidcraft.nav_map.next" -> page(1);
            case "screen.voidcraft.nav_map.previous" -> page(-1);
            case "screen.voidcraft.nav_map.centre" -> {
                zoom = 1.0;
                panX = 0;
                panY = 0;
            }
            case "screen.voidcraft.nav_map.zoom_in" -> zoom(2.0);
            case "screen.voidcraft.nav_map.zoom_out" -> zoom(0.5);
            case "screen.voidcraft.nav_map.up" -> up();
            default -> {
                list = !list;
                rebuildWidgets();
            }
        }
    }

    private ConsoleButton key(String translation, int x, int y, int keyWidth, Runnable action) {
        return ConsoleButton.command(Component.translatable(translation), b -> action.run())
                .bounds(x, y, keyWidth, 14).build();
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
        shownZoom = 1.0;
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
                if (looks.size() < 4_096) {
                    view.children().forEach(node -> looks.put(node.place().key(), node));
                }
            });
            rebuildWidgets();
        }
        if (drivesNow() != drawnDrives) {
            rebuildWidgets();
        }
    }

    /** What the drive list shows, in one number: the drive she goes by, those she can choose, and whether she may. */
    private static int drivesNow() {
        Warp.Progress p = WarpClient.visuals().current();
        return p.kind().ordinal() | p.drives() << 4 | (p.state().busy() ? 1 << 12 : 0);
    }

    @Override
    public void added() {
        super.added();
        NavMapClient.reset();
        // Issue #43's look-to-pick: a body sighted in the sky opens selected, its routes compared.
        CelestialSighting.take().ifPresent(key -> selection = Optional.of(key));
        send();
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        StarMapGfx.fill(graphics, 0, 0, width, height, 0xFF020810, 0xFF040F1C);
        double t = (System.currentTimeMillis() % 600_000L) / 1000.0;
        Optional<NavMapView> maybe = NavMapClient.view();
        if (maybe.isEmpty()) {
            title(graphics, Component.translatable("screen.voidcraft.nav_map.waiting").getString(), "", t);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        NavMapView view = maybe.get();
        boolean full = !list && scene3d(view);
        if (full) {
            drawMap(graphics, view, mouseX, mouseY, t);
            // The title and the keys over the scene, on a band that fades into it.
            StarMapGfx.fill(graphics, 0, 0, width, TOP + 8, 0xC0020810, 0x00020810);
        }
        title(graphics, view.focus().name(), MapGalaxies.titleWords(view.focus(), tierWord(view.focus().tier()),
                NavText.level(view.focus().level())), t);
        if (!full) {
            card(graphics, mapX - 2, mapY - 2, mapWidth + 4, mapHeight + 4, CYAN);
            if (list) {
                drawLines(graphics, NavText.lines(view), mapX + 8, mapY + 8, mapWidth - 16, mapHeight - 16,
                        listScroll, 0xFFD8F6FF);
            } else {
                drawMap(graphics, view, mouseX, mouseY, t);
            }
        }
        drawSide(graphics, view, t);
        statusBar(graphics, view);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void title(GuiGraphics graphics, String name, String subtitle, double t) {
        graphics.pose().pushPose();
        graphics.pose().translate(10, 7, 0);
        graphics.pose().scale(1.6f, 1.6f, 1f);
        graphics.drawString(font, name.toUpperCase(Locale.ROOT), 0, 0, 0xFFFFFFFF);
        graphics.pose().popPose();
        int after = 14 + (int) (font.width(name.toUpperCase(Locale.ROOT)) * 1.6);
        graphics.drawString(font, subtitle, after, 12, 0xFF7FD8F0);
        StarMapGfx.softLine(graphics, 10, 26, Math.min(sideX - 10, 10 + 260 + 40 * Math.sin(t)), 26, 1.2, CYAN,
                0.9, 0.0);
    }

    private void statusBar(GuiGraphics graphics, NavMapView view) {
        int y = height - BOTTOM + 3;
        if (frame != null && !list) {
            int bar = frame.scaleBarPixels();
            StarMapGfx.softLine(graphics, mapX + 6, y + 5, mapX + 6 + bar, y + 5, 1.5, 0xFFFFFF, 0.9, 0.9);
            graphics.fill(mapX + 6, y + 2, mapX + 7, y + 9, 0xFFFFFFFF);
            graphics.fill(mapX + 5 + bar, y + 2, mapX + 6 + bar, y + 9, 0xFFFFFFFF);
            graphics.drawString(font, frame.scaleBarLabel(), mapX + 12 + bar, y + 1, 0xFFFFFFFF);
        }
        String frameWords = switch (view.frame()) {
            case CELESTIAL -> MapGalaxies.scaleWords(view.focus());
            case SPACE -> String.format(Locale.ROOT, "world metres, 1 : %,d", view.worldScale());
            case SURFACE_CHART -> "surface charts, metres from each face's centre";
        };
        String right = frameWords
                + (view.pages() > 1 ? "  •  page " + (view.page() + 1) + "/" + view.pages() : "")
                + "  •  T: " + (threeD ? "3D" : "2D");
        // In the 3D view the scene fills the screen under the side panel; the line ends where the panel begins, or
        // it was drawn over the panel's CLEAR ROUTE key.
        int edge = scene3d(view) ? Math.min(mapX + mapWidth, sideX - 8) : mapX + mapWidth;
        int room = Math.max(40, edge - mapX - 120);
        graphics.drawString(font, font.plainSubstrByWidth(right, room), edge - Math.min(font.width(right), room), y + 1,
                0xFF7FB8D0);
    }

    private void drawMap(GuiGraphics graphics, NavMapView view, int mouseX, int mouseY, double t) {
        // The zoom eases toward where the keys and the wheel set it, so the map glides rather than jumps.
        shownZoom += (zoom - shownZoom) * 0.22;
        if (Math.abs(zoom - shownZoom) < 1e-3 * zoom) {
            shownZoom = zoom;
        }
        boolean newLevel = !drawnFocus.equals(Optional.of(view.focus().key()));
        if (newLevel) {
            // A new level flies in from far out, as a viewscreen zooming to it.
            drawnFocus = Optional.of(view.focus().key());
            shownZoom = zoom * 0.3;
        }
        if (scene3d(view)) {
            frame = NavMapLayout.layout(view, mapX, mapY, mapWidth, mapHeight, shownZoom, panX, panY);
            frameView = view;
            if (newLevel) {
                scene.reset(t);
                sceneSelection = Optional.empty();
            }
            // The camera follows the selection: a body chosen (pressed, sighted or listed) is glided down to, and
            // clearing it glides back out.
            if (!selection.equals(sceneSelection)) {
                sceneSelection = selection;
                if (selection.isPresent() && view.children().stream().anyMatch(node -> node.place().key()
                        .equals(selection.get()) && node.place().tier() == DestinationTier.BODY)) {
                    scene.flyTo(view, selection.get(), t);
                } else {
                    scene.back(t);
                }
            }
            graphics.enableScissor(mapX, mapY, mapX + mapWidth, mapY + mapHeight);
            // The starfield turns with the camera, so the space behind the system reads as deep.
            int keptX = panX;
            int keptY = panY;
            panX = (int) Math.round(-scene.yaw() * mapWidth * 0.6);
            panY = (int) Math.round(scene.pitch() * mapHeight * 0.4);
            backdrop(graphics, t);
            panX = keptX;
            panY = keptY;
            scene.draw(graphics, font, view, looks, selection, mapX, mapY, mapWidth, mapHeight, t, mouseX, mouseY);
            graphics.disableScissor();
            scene.flownTo().flatMap(key -> view.children().stream().filter(node -> node.place().key().equals(key))
                    .findFirst()).ifPresent(node -> closeUpTitle(graphics, node, t));
            if (!view.warp().isEmpty()) {
                label(graphics, NavWarpMarks.count(view).getString(), mapX + 6, mapY + mapHeight - 24, 0x5FE0BE);
            }
            if (scene.trace() >= 0 && inMap(mouseX, mouseY)) {
                words(graphics, NavWarpMarks.words(NavWarpLayer.of(view.warp()).get(scene.trace())), mouseX, mouseY);
            }
            return;
        }
        tilt = threeD && view.frame() == NavMapView.Frame.SPACE ? 0.55 : 1.0;
        int cx = mapX + mapWidth / 2 + panX;
        int cy = mapY + mapHeight / 2 + panY;
        frame = tilted(NavMapLayout.layout(view, mapX, mapY, mapWidth, mapHeight, shownZoom, panX, panY), cy);
        frameView = view;
        graphics.enableScissor(mapX, mapY, mapX + mapWidth, mapY + mapHeight);
        backdrop(graphics, t);
        if (view.frame() == NavMapView.Frame.SURFACE_CHART) {
            atlas(graphics, view, t);
        } else {
            grid(graphics, cx, cy);
            StarMapGfx.wedge(graphics, cx, cy, Math.hypot(mapWidth, mapHeight), (t * 0.5) % (2 * Math.PI), 0.9,
                    CYAN, 0.35);
            focusBody(graphics, view, cx, cy, t);
            orbits(graphics, view, cx, cy);
            lanes(graphics, view, t);
        }
        Optional<Integer> hover = inMap(mouseX, mouseY) ? frame.hit(mouseX, mouseY, 10) : Optional.empty();
        courseLine(graphics, view, t);
        for (NavMapLayout.Placed placed : frame.placed()) {
            NavMapView.MapNode node = view.children().get(placed.index());
            boolean selected = selection.filter(node.place().key()::equals).isPresent();
            boolean hovered = hover.filter(index -> index == placed.index()).isPresent();
            body(graphics, view, node, placed, cx, cy, selected, hovered, t);
        }
        contacts(graphics, view, cx, cy, t);
        int trace = warp(graphics, view, cx, cy, mouseX, mouseY, t);
        markers(graphics, view, cx, cy, t);
        ship(graphics, view, t);
        reticle(graphics, view, t);
        overlay(graphics, view, t);
        modelPanel(graphics, view, t);
        graphics.disableScissor();
        if (trace >= 0) {
            words(graphics, NavWarpMarks.words(NavWarpLayer.of(view.warp()).get(trace)), mouseX, mouseY);
        } else {
            hover.ifPresent(index -> tooltip(graphics, view.children().get(index), mouseX, mouseY));
        }
    }

    /** The flat layout seen on a plane tilted away from the viewer: depth by height on the screen. */
    private NavMapLayout.Frame tilted(NavMapLayout.Frame flat, int cy) {
        if (tilt >= 1.0) {
            return flat;
        }
        List<NavMapLayout.Placed> placed = new ArrayList<>(flat.placed().size());
        for (NavMapLayout.Placed each : flat.placed()) {
            placed.add(new NavMapLayout.Placed(each.index(), each.x(), (int) Math.round(cy + (each.y() - cy) * tilt),
                    each.ringPixels()));
        }
        return new NavMapLayout.Frame(placed, flat.ship().map(ship -> new int[] {ship[0],
                (int) Math.round(cy + (ship[1] - cy) * tilt)}), flat.metresPerPixel(), flat.scaleBarPixels(),
                flat.scaleBarLabel(), flat.faceCells());
    }

    /** Nearer the viewer is lower on a tilted plane, and drawn a little larger. */
    private double depth(double y) {
        if (tilt >= 1.0) {
            return 1.0;
        }
        return 0.8 + 0.45 * Math.max(0, Math.min(1, (y - mapY) / (double) mapHeight));
    }

    /** A targeting reticle on the selection: closing corner brackets and its range from the ship. */
    private void reticle(GuiGraphics graphics, NavMapView view, double t) {
        if (view.selection().isEmpty()) {
            return;
        }
        NavMapView.Selection selected = view.selection().get();
        for (NavMapLayout.Placed placed : frame.placed()) {
            if (!view.children().get(placed.index()).place().key().equals(selected.place().key())) {
                continue;
            }
            double x = placed.x();
            double y = view.children().get(placed.index()).place().tier() == DestinationTier.ORBIT
                    ? placed.y() - placed.ringPixels() * tilt : placed.y();
            double close = 22 - 6 * Math.min(1, (t * 2) % 3);
            for (int corner = 0; corner < 4; corner++) {
                double sx = corner % 2 == 0 ? -1 : 1;
                double sy = corner < 2 ? -1 : 1;
                double bx = x + sx * close;
                double by = y + sy * close;
                StarMapGfx.softLine(graphics, bx, by, bx - sx * 6, by, 1.4, GOLD, 1, 1);
                StarMapGfx.softLine(graphics, bx, by, bx, by - sy * 6, 1.4, GOLD, 1, 1);
            }
            Optional<NavMapView.RouteOption> first = selected.options().stream()
                    .filter(option -> option.fault().isEmpty()).findFirst();
            String readout = first.map(option -> {
                NavMapView.Leg last = option.legs().get(option.legs().size() - 1);
                return "LOCK  " + NavText.distance(last.distanceMetres(), last.frame());
            }).orElse("LOCK");
            int lx = (int) Math.max(mapX + 4, Math.min(mapX + mapWidth - font.width(readout) - 4, x - font.width(
                    readout) / 2.0));
            graphics.drawString(font, readout, lx, (int) Math.max(mapY + 16, y - close - 12), 0xFF000000 | GOLD);
        }
    }

    /** The glass over the map: a vignette, faint scanlines, the corner readouts and a compass rose. */
    private void overlay(GuiGraphics graphics, NavMapView view, double t) {
        int edge = 40;
        StarMapGfx.fill(graphics, mapX, mapY, mapX + mapWidth, mapY + edge, 0x90000000, 0x00000000);
        StarMapGfx.fill(graphics, mapX, mapY + mapHeight - edge, mapX + mapWidth, mapY + mapHeight, 0x00000000,
                0x90000000);
        for (int y = mapY + (int) (t * 8) % 3; y < mapY + mapHeight; y += 3) {
            graphics.fill(mapX, y, mapX + mapWidth, y + 1, 0x0A8FE8FF);
        }
        String left = "CHARTS REV " + view.chartsRevision() + "   CATALOG " + view.catalogRevision();
        graphics.drawString(font, left, mapX + 6, mapY + 5, 0xFF5FB8D0);
        String right = String.format(Locale.ROOT, "x%.2f  %s", shownZoom, tilt < 1 ? "3D" : "2D");
        graphics.drawString(font, right, mapX + mapWidth - font.width(right) - 6, mapY + 5, 0xFF5FB8D0);
        double rx = mapX + mapWidth - 18;
        // Under the readout: the corner below is GO THERE's.
        double ry = mapY + 36;
        double squash = Math.max(tilt, 0.55);
        StarMapGfx.ellipse(graphics, rx, ry, 9, squash, 1.0, 0, 2 * Math.PI, CYAN, 0.6);
        StarMapGfx.triangle(graphics, rx, ry - 9 * squash - 4, rx - 3, ry - 9 * squash + 2, rx + 3,
                ry - 9 * squash + 2, 0xFFFF6050);
        graphics.drawString(font, "N", (int) rx + 5, (int) (ry - 9 * squash - 6), 0xFFFF9080);
    }

    /** Deep space: two soft nebulae drifting with the pan, and stars of several sizes that twinkle. */
    private void backdrop(GuiGraphics graphics, double t) {
        long[] seeds = {0x51ED2701L, 0x3C6EF372L, 0x7A3B9D15L};
        int[] colours = {0x6A3CFF, 0x1FA6C8, 0xC0408A};
        for (int i = 0; i < seeds.length; i++) {
            long h = mix(seeds[i]);
            double nx = mapX + Math.floorMod(h, (long) mapWidth) + panX * 0.15;
            double ny = mapY + Math.floorMod(h >>> 20, (long) mapHeight) + panY * 0.15;
            double r = Math.min(mapWidth, mapHeight) * (0.35 + (h >>> 44 & 7) * 0.05);
            StarMapGfx.glow(graphics, nx, ny, r, colours[i], 0.10);
            StarMapGfx.glow(graphics, nx + r * 0.3, ny - r * 0.2, r * 0.6, colours[i], 0.07);
        }
        for (int i = 0; i < 220; i++) {
            long h = mix(i * 0x9E3779B97F4A7C15L + 17);
            double depth = 0.05 + (h >>> 56 & 3) * 0.05;
            int sx = mapX + (int) Math.floorMod((h & 0xFFFF) + (long) (panX * depth), (long) mapWidth);
            int sy = mapY + (int) Math.floorMod((h >>> 16 & 0xFFFF) + (long) (panY * depth), (long) mapHeight);
            double twinkle = 0.6 + 0.4 * Math.sin(t * (0.5 + (h >>> 40 & 7) * 0.25) + (h & 63));
            int colour = (h >>> 44 & 3) == 0 ? 0xFFE6C0 : (h >>> 44 & 3) == 1 ? 0xBFD8FF : 0xFFFFFF;
            if ((h >>> 50 & 15) == 0) {
                StarMapGfx.glow(graphics, sx, sy, 4, colour, 0.6 * twinkle);
            }
            graphics.fill(sx, sy, sx + 1, sy + 1, StarMapGfx.argb(colour, 0.25 + 0.6 * twinkle * depth * 5));
        }
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Range rings at whole scale-bar steps and faint bearing spokes. */
    private void grid(GuiGraphics graphics, int cx, int cy) {
        int step = Math.max(14, frame.scaleBarPixels());
        int reach = (int) Math.hypot(mapWidth, mapHeight);
        int count = 0;
        if (tilt < 1) {
            // The plane itself: a faint disc the system lies on.
            StarMapGfx.glow(graphics, cx, cy, Math.min(mapWidth, mapHeight) * 0.9, 0x1F6FA8, 0.18);
        }
        for (int r = step; r < reach && count < 30; r += step, count++) {
            StarMapGfx.ellipse(graphics, cx, cy, r, tilt, 0.8, 0, 2 * Math.PI, CYAN, count % 2 == 0 ? 0.16 : 0.07);
        }
        for (int spoke = 0; spoke < 12; spoke++) {
            double a = spoke * Math.PI / 6;
            StarMapGfx.softLine(graphics, cx, cy, cx + Math.cos(a) * reach, cy + Math.sin(a) * reach * tilt, 0.6,
                    CYAN, 0.10, 0.0);
        }
    }

    /** What the level is of: a system's star or a body's globe, at the centre. */
    private void focusBody(GuiGraphics graphics, NavMapView view, int cx, int cy, double t) {
        DestinationTier tier = view.focus().tier();
        if (tier == DestinationTier.SYSTEM) {
            star(graphics, cx, cy, 11 * Math.min(1.6, Math.sqrt(shownZoom)), 0xFFD27A, t);
            label(graphics, view.focus().name(), cx + 14, cy + 10, GOLD);
        } else if (tier == DestinationTier.BODY) {
            double orbit = frame.placed().stream().mapToInt(NavMapLayout.Placed::ringPixels).filter(r -> r > 0)
                    .min().orElse(30);
            double radius = Math.max(8, orbit * 0.82);
            // Issue #43: the body as it really looks, its painted cube turning, where it once was a flat disc.
            NavMapView.MapNode look = looks.get(view.focus().key());
            int tint = look == null ? 0x4FA0C8 : look.tintRgb();
            StarMapGfx.glow(graphics, cx, cy, radius * 1.6, tint, 0.3);
            PlanetModel.draw(graphics, view.focus().key(), look == null ? Optional.empty() : look.category(), tint,
                    cx, cy, (float) (radius * 0.62), (float) (t * 0.25) + modelDrag, -0.42f);
            label(graphics, view.focus().name(), (int) (cx - font.width(view.focus().name()) / 2.0),
                    (int) (cy + radius + 4), 0x9FE0FF);
        }
    }

    private void orbits(GuiGraphics graphics, NavMapView view, int cx, int cy) {
        if (view.frame() != NavMapView.Frame.SPACE) {
            return;
        }
        for (NavMapLayout.Placed placed : frame.placed()) {
            NavMapView.MapNode node = view.children().get(placed.index());
            boolean selected = selection.filter(node.place().key()::equals).isPresent();
            if (node.ringMetres() > 0) {
                StarMapGfx.ellipse(graphics, placed.x(), placed.y(), placed.ringPixels(), tilt, selected ? 1.6 : 1.0,
                        0, 2 * Math.PI, selected ? GOLD : CYAN, selected ? 0.8 : 0.45);
                continue;
            }
            double radius = Math.hypot(placed.x() - cx, (placed.y() - cy) / tilt);
            if (radius > 6 && radius < 6_000) {
                StarMapGfx.ellipse(graphics, cx, cy, radius, tilt, selected ? 1.4 : 0.9, 0, 2 * Math.PI,
                        selected ? GOLD : CYAN, selected ? 0.45 : 0.22);
            }
        }
    }

    private void lanes(GuiGraphics graphics, NavMapView view, double t) {
        for (NavMapView.MapLane lane : view.lanes()) {
            NavMapLayout.Placed a = frame.placed().get(lane.from());
            NavMapLayout.Placed b = frame.placed().get(lane.to());
            int colour = lane.blocked() ? RED : MapGalaxies.laneRgb(lane, CYAN);
            double strength = lane.level() == ChartLevel.SURVEYED ? 1.0 : 0.6;
            StarMapGfx.softLine(graphics, a.x(), a.y(), b.x(), b.y(), 5, colour, 0.12 * strength, 0.12 * strength);
            StarMapGfx.softLine(graphics, a.x(), a.y(), b.x(), b.y(), 1.2, colour, 0.75 * strength,
                    0.75 * strength);
            if (lane.blocked()) {
                double mx = (a.x() + b.x()) / 2.0;
                double my = (a.y() + b.y()) / 2.0;
                StarMapGfx.softLine(graphics, mx - 5, my - 5, mx + 5, my + 5, 2, RED, 1, 1);
                StarMapGfx.softLine(graphics, mx - 5, my + 5, mx + 5, my - 5, 2, RED, 1, 1);
                continue;
            }
            // Light travels the lane both ways, as traffic on a chart would.
            for (int k = 0; k < 2; k++) {
                double f = ((t * 0.25 + k * 0.5) % 1.0);
                double px = a.x() + (b.x() - a.x()) * (k == 0 ? f : 1 - f);
                double py = a.y() + (b.y() - a.y()) * (k == 0 ? f : 1 - f);
                StarMapGfx.glow(graphics, px, py, 5, StarMapGfx.mix(colour, 0xFFFFFF, 0.7),
                        0.7 * strength);
            }
            String drive = NavText.laneDrive(lane).toUpperCase(Locale.ROOT);
            if (!drive.isEmpty() && Math.hypot(b.x() - a.x(), b.y() - a.y()) > font.width(drive) + 60) {
                // Above the lane: a place's own name hangs below it.
                label(graphics, drive, (a.x() + b.x() - font.width(drive)) / 2, (a.y() + b.y()) / 2 - 15, colour);
            }
        }
    }

    /** One place: a star, a lit planet coloured by what it is, an orbit marker, or a surface pin. */
    private void body(GuiGraphics graphics, NavMapView view, NavMapView.MapNode node, NavMapLayout.Placed placed,
            int cx, int cy, boolean selected, boolean hovered, double t) {
        double x = placed.x();
        double y = placed.y();
        boolean surveyed = node.place().level() == ChartLevel.SURVEYED;
        double radius;
        switch (node.place().tier()) {
            case SYSTEM -> {
                radius = 6;
                star(graphics, x, y, radius, node.tintRgb() != 0 ? node.tintRgb() : 0xFFD27A, t);
            }
            case GALAXY -> {
                radius = 20;
                galaxy(graphics, node.place().key(), x, y, 26 * Math.min(1.5, Math.sqrt(shownZoom)));
            }
            case REGION -> {
                radius = 7;
                StarMapGfx.glow(graphics, x, y, 28, 0xA070FF, 0.35);
                StarMapGfx.glow(graphics, x, y, 10, 0xD8C0FF, 0.7);
                StarMapGfx.disc(graphics, x, y, 3, 0xFFFFFF, 0xC0A0FF, 0, 0, 0);
            }
            case ORBIT -> {
                radius = 4;
                double my = y - placed.ringPixels() * tilt;
                StarMapGfx.glow(graphics, x, my, 9, CYAN, 0.6);
                StarMapGfx.disc(graphics, x, my, 3, 0xE0FFFF, 0x38A8D0, 0, 0, 0);
                y = my;
            }
            case SURFACE_TARGET -> {
                radius = 5;
                StarMapGfx.glow(graphics, x, y, 16, GREEN, 0.45);
                StarMapGfx.triangle(graphics, x, y + 6, x - 4, y - 4, x + 4, y - 4, 0xFF60FF90);
                StarMapGfx.disc(graphics, x, y - 4, 3, 0xEFFFF4, 0x40C070, 0, 0, 0);
            }
            default -> {
                radius = (view.focus().tier() == DestinationTier.BODY ? 5 : 7) * depth(y);
                int[] palette = palette(node);
                if (tilt < 1) {
                    // Its shadow on the plane, and a stem down to it: where it is, read in depth.
                    StarMapGfx.ellipse(graphics, x, y + 9, radius * 0.9, 0.35, 1.0, 0, 2 * Math.PI, palette[2], 0.35);
                    StarMapGfx.softLine(graphics, x, y + radius, x, y + 9, 1.0, palette[2], 0.5, 0.1);
                }
                StarMapGfx.glow(graphics, x, y, radius * 2.6, palette[2], surveyed ? 0.35 : 0.18);
                StarMapGfx.disc(graphics, x, y, radius, palette[0], palette[1], cx - x, cy - y, palette[2]);
            }
        }
        if (!surveyed) {
            // Charted, not surveyed: a broken amber collar says how little is known.
            for (int k = 0; k < 6; k++) {
                double a = k * Math.PI / 3 + t * 0.2;
                StarMapGfx.arc(graphics, x, y, radius + 5, 1.0, a, a + Math.PI / 6, AMBER, 0.7);
            }
        }
        if (hovered) {
            StarMapGfx.glow(graphics, x, y, radius * 4, 0xFFFFFF, 0.25);
        }
        if (selected) {
            double r = radius + 8 + Math.sin(t * 4) * 1.5;
            double spin = t * 1.4;
            for (int k = 0; k < 4; k++) {
                double a = spin + k * Math.PI / 2;
                StarMapGfx.arc(graphics, x, y, r, 2.0, a, a + Math.PI / 4, GOLD, 1.0);
            }
            double wave = (t * 0.8) % 1.0;
            StarMapGfx.arc(graphics, x, y, r + 4 + wave * 18, 1.2, 0, 2 * Math.PI, GOLD, 0.7 * (1 - wave));
        }
        if (node.knownFeatures() > 0) {
            warning(graphics, x + radius + 4, y - radius - 9, RED, "!", t);
        } else if (node.suspectedFeatures() > 0) {
            warning(graphics, x + radius + 4, y - radius - 9, AMBER, "?", t);
        }
        int colour = selected ? GOLD : hovered ? 0xFFFFFF : surveyed ? 0xD8F6FF : 0x8FB0C0;
        label(graphics, node.place().name(), (int) (x + radius + 5), (int) (y + radius - 2), colour);
    }

    /** A whole galaxy: a small leaning spiral of stars round its heart. */
    private static void galaxy(GuiGraphics graphics, CelestialKey key, double x, double y, double size) {
        MapGalaxies.Look look = MapGalaxies.look(key);
        StarMapGfx.glow(graphics, x, y, size * 1.5, look.arm(), 0.22);
        List<MapGalaxies.Dot> dots = MapGalaxies.dots(key);
        for (int i = 0; i < dots.size(); i++) {
            MapGalaxies.Dot dot = dots.get(i);
            int rgb = StarMapGfx.mix(look.arm(), look.core(), dot.heart());
            double px = x + dot.x() * size;
            double py = y + dot.y() * size;
            if (MapGalaxies.cloud(i)) {
                // The arms' clouds, under their stars.
                StarMapGfx.glow(graphics, px, py, size * 0.20, rgb, 0.42 * dot.light());
            }
            graphics.fill((int) Math.round(px), (int) Math.round(py), (int) Math.round(px) + 1,
                    (int) Math.round(py) + 1, StarMapGfx.argb(rgb, dot.light()));
        }
        StarMapGfx.glow(graphics, x, y, size * 0.28, look.core(), 0.7);
        StarMapGfx.glow(graphics, x, y, size * 0.11, 0xFFFFFF, 0.9);
    }

    /** Colours for a planet by its surface category: lit side, dark side, atmosphere. */
    private static int[] palette(NavMapView.MapNode node) {
        int tint = node.tintRgb();
        int[] colours = switch (node.category().orElse(SurfaceCategory.BARREN)) {
            case TERRAN -> new int[] {0x4FB08A, 0x07141C, 0x6FB4FF};
            case OCEANIC -> new int[] {0x3A7FE8, 0x061024, 0x7FC0FF};
            case DESERT -> new int[] {0xE8A866, 0x1E0F06, 0xF2D9A0};
            case FROZEN -> new int[] {0xE8F6FF, 0x18222C, 0xCFF0FF};
            case VOLCANIC -> new int[] {0xF06A2A, 0x1A0604, 0xFF9050};
            case IRRADIATED -> new int[] {0xB8E84A, 0x0E1806, 0xD8FF80};
            case GAS_GIANT -> new int[] {0xDDB88A, 0x1C130A, 0xF0D8B0};
            case STELLAR -> new int[] {0xFFE6A0, 0x804010, 0xFFD27A};
            default -> new int[] {0xB0B4B8, 0x141618, 0xC8D0D8};
        };
        if (tint != 0) {
            colours[2] = tint;
        }
        if (node.place().level() != ChartLevel.SURVEYED) {
            colours[0] = StarMapGfx.mix(colours[0], 0x5A7080, 0.5);
        }
        return colours;
    }

    private void star(GuiGraphics graphics, double x, double y, double radius, int tint, double t) {
        StarMapGfx.glow(graphics, x, y, radius * 6, tint, 0.28);
        StarMapGfx.glow(graphics, x, y, radius * 2.6, tint, 0.65);
        double spin = t * 0.15;
        for (int k = 0; k < 4; k++) {
            double a = spin + k * Math.PI / 4;
            double length = radius * (k % 2 == 0 ? 4.5 : 2.6);
            StarMapGfx.softLine(graphics, x, y, x + Math.cos(a) * length, y + Math.sin(a) * length, 1.2, 0xFFFFFF,
                    0.7, 0.0);
            StarMapGfx.softLine(graphics, x, y, x - Math.cos(a) * length, y - Math.sin(a) * length, 1.2, 0xFFFFFF,
                    0.7, 0.0);
        }
        StarMapGfx.disc(graphics, x, y, radius, 0xFFFFFF, StarMapGfx.mix(tint, 0xFFFFFF, 0.3), 0, 0, 0);
    }

    private void warning(GuiGraphics graphics, double x, double y, int colour, String glyph, double t) {
        double pulse = 0.6 + 0.4 * Math.sin(t * 5);
        StarMapGfx.glow(graphics, x + 3, y + 4, 9, colour, 0.5 * pulse);
        StarMapGfx.triangle(graphics, x + 3, y - 1, x - 2, y + 8, x + 8, y + 8, 0xFF000000 | colour);
        graphics.drawString(font, glyph, (int) x + 2, (int) y + 1, 0xFF100808, false);
    }

    private void label(GuiGraphics graphics, String text, int x, int y, int rgb) {
        // Kept inside the map, so a place at its edge still says what it is.
        x = Math.max(mapX + 3, Math.min(mapX + mapWidth - font.width(text) - 3, x));
        y = Math.max(mapY + 16, Math.min(mapY + mapHeight - 11, y));
        graphics.fill(x - 2, y - 1, x + font.width(text) + 2, y + 9, 0x90000610);
        graphics.drawString(font, text, x, y, 0xFF000000 | rgb);
    }

    /** The ship: a glowing chevron, or, while she is on a planet's surface, a badge on that planet. */
    /**
     * The selected body's own look, big and turning (Issue #43): its painted cube in a panel in the map's corner, with
     * its name, what it is and what its surface is. Drag in the panel to turn it.
     */
    private void modelPanel(GuiGraphics graphics, NavMapView view, double t) {
        modelSize = 0;
        if (scene3d(view)) {
            return;
        }
        // The selected body, or, at a body's own level with nothing chosen, that body.
        Optional<NavMapView.Place> subject = view.selection().map(NavMapView.Selection::place)
                .filter(place -> place.tier() == DestinationTier.BODY)
                .or(() -> view.focus().tier() == DestinationTier.BODY && view.selection().isEmpty()
                        ? Optional.of(view.focus()) : Optional.empty());
        if (subject.isEmpty()) {
            return;
        }
        NavMapView.Place place = subject.get();
        NavMapView.MapNode look = looks.get(place.key());
        int size = Math.max(90, Math.min(150, Math.min(mapWidth, mapHeight) / 3));
        modelSize = size;
        modelX = mapX + mapWidth - size - 8;
        modelY = mapY + 22;
        card(graphics, modelX, modelY, size, size + 26, CYAN);
        int tint = look == null ? 0x7FB8E0 : look.tintRgb();
        float cx = modelX + size / 2f;
        float cy = modelY + size / 2f + 2;
        StarMapGfx.glow(graphics, cx, cy, size * 0.48, tint, 0.35);
        PlanetModel.draw(graphics, place.key(), look == null ? Optional.empty() : look.category(), tint, cx, cy,
                size * 0.24f, (float) (t * 0.35) + modelDrag, -0.45f);
        String name = font.plainSubstrByWidth(place.name().toUpperCase(Locale.ROOT), size - 10);
        graphics.drawString(font, name, modelX + 6, modelY + size - 6, 0xFFFFFFFF);
        String kind = look == null || look.category().isEmpty() ? tierWord(place.tier())
                : capital(look.category().get().name().toLowerCase(Locale.ROOT).replace('_', ' '));
        graphics.drawString(font, font.plainSubstrByWidth(kind, size - 10), modelX + 6, modelY + size + 5,
                0xFF7FD8F0);
    }

    /** The body the camera glided to, named large under it, with what it is: the close-up's caption. */
    private void closeUpTitle(GuiGraphics graphics, NavMapView.MapNode node, double t) {
        int centre = (sideX - 4) / 2;
        String name = node.place().name().toUpperCase(Locale.ROOT);
        String kind = node.category().map(c -> capital(c.name().toLowerCase(Locale.ROOT).replace('_', ' ')))
                .orElse(tierWord(node.place().tier())) + "  \u2022  " + NavText.level(node.place().level())
                .toUpperCase(Locale.ROOT);
        graphics.pose().pushPose();
        graphics.pose().translate(centre, height - 78, 0);
        graphics.pose().scale(2.4f, 2.4f, 1f);
        graphics.drawString(font, name, -font.width(name) / 2, 0, 0xFFFFFFFF);
        graphics.pose().popPose();
        double pulse = 0.75 + 0.25 * Math.sin(t * 2.0);
        int alpha = (int) Math.round(255 * pulse);
        graphics.drawString(font, kind, centre - font.width(kind) / 2, height - 52, (alpha << 24) | 0x7FD8F0);
    }

    /** Whether a view is drawn as the full-screen 3D scene: a system's or a body's own level, with 3D on (T). */
    private boolean scene3d(NavMapView view) {
        return threeD && view.frame() == NavMapView.Frame.SPACE;
    }

    private boolean inModel(double mouseX, double mouseY) {
        return modelSize > 0 && mouseX >= modelX && mouseX < modelX + modelSize && mouseY >= modelY
                && mouseY < modelY + modelSize;
    }

    /**
     * GO THERE (Issue #43): confirms the fastest route the server offered and, when it crosses a warp lane, arms the
     * drive. Both are the console's own orders: the route through {@code nav.set_route}, the arm through {@code /warp
     * arm}, which the station pipeline decides like any press; they reach the server in that order.
     */
    private void goThere(NavMapView view, List<NavMapView.RouteOption> options) {
        if (NavMapLayout.offersOrbitHere(view)) {
            goKey(view, Component.translatable("screen.voidcraft.nav_map.go_orbit"), List.of(), () -> {
                if (minecraft != null && minecraft.player != null) {
                    minecraft.player.connection.sendCommand("helm orbit enter");
                }
            });
            return;
        }
        Optional<NavMapView.RouteOption> best = options.stream().filter(option -> option.fault().isEmpty())
                .filter(option -> option.preference() == RoutePreference.FASTEST).findFirst()
                .or(() -> options.stream().filter(option -> option.fault().isEmpty()).findFirst());
        if (best.isEmpty()) {
            return;
        }
        NavMapView.RouteOption option = best.get();
        CelestialKey destination = view.selection().orElseThrow().place().key();
        long revision = view.catalogRevision();
        boolean warp = option.legs().stream().anyMatch(leg -> leg.mode().warp());
        // The owner's 2026-11-23 request: from beside a planet the route's first leg is its orbit entry, and from its
        // surface world the climb out; GO THERE asks for those too, through the Helm's own /helm orbit command.
        LegMode first = option.legs().isEmpty() ? LegMode.SUBLIGHT : option.legs().get(0).mode();
        Optional<String> planet = first == LegMode.ORBIT_INSERTION ? Optional.of("helm orbit enter")
                : first == LegMode.ASCENT ? Optional.of("helm orbit leave") : Optional.empty();
        String label = first == LegMode.ORBIT_INSERTION
                ? "screen.voidcraft.nav_map.go_orbit" : first == LegMode.ASCENT ? "screen.voidcraft.nav_map.go_leave"
                : "screen.voidcraft.nav_map.go";
        Component words = warp ? Component.translatable("screen.voidcraft.nav_map.go_drive",
                driveName(WarpClient.visuals().current().kind())) : Component.translatable(label);
        goKey(view, words, warp ? drives() : List.of(), () -> {
                    NavMapClient.order(new CommandPayload.RoutePayload(Optional.of(destination), option.preference(),
                            revision, option.digest()));
                    if (minecraft != null && minecraft.player != null) {
                        if (warp) {
                            minecraft.player.connection.sendCommand("warp arm");
                        } else {
                            planet.ifPresent(command -> minecraft.player.connection.sendCommand(command));
                        }
                    }
                });
    }

    private static Component driveName(Warp.Kind drive) {
        return Component.translatable("voidcraft.warp.panel.way." + drive.word());
    }

    /** The drives she can choose now: those with a working core, and none while her field is being made for one. */
    private static List<Warp.Kind> drives() {
        Warp.Progress p = WarpClient.visuals().current();
        return p.state().busy() ? List.of()
                : java.util.Arrays.stream(Warp.Kind.values()).filter(p::offers).toList();
    }

    /**
     * The one big key of the map and, when she has more than one drive or has lost the one she chose, a small key
     * beside it that opens the list of them above it. Picking one sends {@code /warp <drive>}, as the warp drive's own
     * panel does.
     */
    private void goKey(NavMapView view, Component label, List<Warp.Kind> drives, Runnable press) {
        boolean full = scene3d(view);
        int high = full ? 20 : 16;
        Warp.Kind chosen = WarpClient.visuals().current().kind();
        // One drive needs no list, unless the one she has chosen is not it: its core is gone.
        int more = drives.size() > 1 || !drives.isEmpty() && !drives.contains(chosen) ? high + 2 : 0;
        // Never wider than the map it is on: a small window, or a big GUI scale.
        int room = (full ? sideX - 12 : mapWidth - 16) - more;
        int wide = Math.max(60, Math.min(room, Math.max(full ? 150 : 90, font.width(label) + 16)));
        int keyX = full ? Math.max(4, (sideX - 4) / 2 - (wide + more) / 2)
                : Math.max(mapX + 4, mapX + mapWidth - wide - more - 8);
        int keyY = full ? height - 34 : mapY + mapHeight - 22;
        addRenderableWidget(ConsoleButton.command(label, b -> press.run()).accent(GREEN)
                .bounds(keyX, keyY, wide, high).build());
        if (more == 0) {
            drivesOpen = false;
            return;
        }
        addRenderableWidget(ConsoleButton.command(Component.literal(drivesOpen ? "▼" : "▲"), b -> {
            drivesOpen = !drivesOpen;
            rebuildWidgets();
        }).accent(DRIVE_HUES[chosen.ordinal()]).bounds(keyX + wide + 2, keyY, high, high)
                .tooltip(Tooltip.create(Component.translatable("screen.voidcraft.nav_map.drives"))).build());
        for (int i = 0; drivesOpen && i < drives.size(); i++) {
            Warp.Kind drive = drives.get(i);
            Component name = drive == chosen ? Component.literal("✔ ").append(driveName(drive)) : driveName(drive);
            addRenderableWidget(ConsoleButton.command(name, b -> {
                if (minecraft != null && minecraft.player != null) {
                    minecraft.player.connection.sendCommand("warp " + drive.word());
                }
                drivesOpen = false;
                rebuildWidgets();
            }).accent(DRIVE_HUES[drive.ordinal()])
                    .bounds(keyX, keyY - (drives.size() - i) * (high + 2), wide + more, high)
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.way." + drive.word()
                            + ".tooltip"))).build());
        }
    }

    /**
     * The ships her own sensors hold (Issue #43), where their positions are disclosed: a diamond each, red hostile,
     * green friendly, amber neutral, grey unknown, at the same scale and tilt as the bodies.
     */
    private void contacts(GuiGraphics graphics, NavMapView view, int cx, int cy, double t) {
        if (view.contacts().isEmpty() || frame.metresPerPixel() <= 0) {
            return;
        }
        double pixelsPerMetre = 1.0 / frame.metresPerPixel();
        for (NavMapView.MapContact contact : view.contacts()) {
            double x = cx + contact.at().x() * pixelsPerMetre;
            double y = cy + contact.at().z() * pixelsPerMetre * tilt;
            int rgb = switch (contact.relation()) {
                case HOSTILE -> RED;
                case FRIENDLY -> GREEN;
                case NEUTRAL -> AMBER;
                case UNKNOWN -> 0xA0A8B0;
            };
            double pulse = 0.5 + 0.5 * Math.sin(t * 3.0 + x * 0.05);
            StarMapGfx.glow(graphics, x, y, 9, rgb, 0.25 + 0.2 * pulse);
            StarMapGfx.triangle(graphics, x, y - 4, x - 4, y, x + 4, y, 0xFF000000 | rgb);
            StarMapGfx.triangle(graphics, x, y + 4, x - 4, y, x + 4, y, 0xFF000000 | rgb);
        }
        label(graphics, Component.translatable("screen.voidcraft.nav_map.contacts", view.contacts().size())
                .getString(), mapX + 6, mapY + mapHeight - 12, 0xA0C8D8);
    }

    /**
     * The warp layer: every field and wake her own warp scanner reads or remembers.
     *
     * @return the one pointed at, or -1
     */
    private int warp(GuiGraphics graphics, NavMapView view, int cx, int cy, int mouseX, int mouseY, double t) {
        if (view.warp().isEmpty() || frame.metresPerPixel() <= 0) {
            return -1;
        }
        double pixelsPerMetre = 1.0 / frame.metresPerPixel();
        List<NavWarpMarks.Spot> spots = new ArrayList<>();
        for (NavMapView.MapWarpTrace trace : view.warp()) {
            double x = cx + trace.at().x() * pixelsPerMetre;
            double y = cy + trace.at().z() * pixelsPerMetre * tilt;
            if (trace.lane() >= 0) {
                // Along her lane, in from the end it is at.
                NavMapLayout.Placed a = frame.placed().get(view.lanes().get(trace.lane()).from());
                NavMapLayout.Placed b = frame.placed().get(view.lanes().get(trace.lane()).to());
                boolean first = Math.hypot(a.x() - x, a.y() - y) <= Math.hypot(b.x() - x, b.y() - y);
                double run = Math.max(1e-6, Math.hypot(b.x() - a.x(), b.y() - a.y())) * (first ? 1 : -1);
                spots.add(new NavWarpMarks.Spot(x, y, (b.x() - a.x()) / run, (b.y() - a.y()) / run, true));
            } else {
                spots.add(NavWarpMarks.fromHer(x, y, trace.at(), view.shipAt()));
            }
        }
        double[] ship = frame.ship().map(at -> new double[] {at[0], at[1]}).orElse(null);
        int pointed = NavWarpMarks.drawAll(graphics, view, spots, ship, inMap(mouseX, mouseY) ? mouseX : -99, mouseY,
                t);
        label(graphics, NavWarpMarks.count(view).getString(), mapX + 6, mapY + mapHeight - 24, 0x5FE0BE);
        return pointed;
    }

    /** Issue #43: where someone fell out of her bubble: a red ring that pulses, and their name. */
    private void markers(GuiGraphics graphics, NavMapView view, int cx, int cy, double t) {
        if (view.markers().isEmpty() || frame.metresPerPixel() <= 0) {
            return;
        }
        double pixelsPerMetre = 1.0 / frame.metresPerPixel();
        for (NavMapView.MapMarker marker : view.markers()) {
            double x = cx + marker.at().x() * pixelsPerMetre;
            double y = cy + marker.at().z() * pixelsPerMetre * tilt;
            double wave = (t * 0.8) % 1.0;
            StarMapGfx.arc(graphics, x, y, 4 + wave * 14, 1.4, 0, 2 * Math.PI, RED, 0.9 * (1 - wave));
            StarMapGfx.glow(graphics, x, y, 10, RED, 0.55);
            StarMapGfx.triangle(graphics, x, y - 4, x - 4, y + 3, x + 4, y + 3, 0xFF000000 | RED);
            label(graphics, Component.translatable("screen.voidcraft.nav_map.overboard", marker.label()).getString(),
                    (int) x + 8, (int) y - 4, RED);
        }
    }

    private void ship(GuiGraphics graphics, NavMapView view, double t) {
        Optional<double[]> at = frame.ship().map(ship -> new double[] {ship[0], ship[1]});
        if (at.isEmpty() && view.shipPlace().isPresent()) {
            for (NavMapLayout.Placed placed : frame.placed()) {
                if (view.children().get(placed.index()).place().key().equals(view.shipPlace().get().key())) {
                    at = Optional.of(new double[] {placed.x() - 12, placed.y() - 12});
                }
            }
        }
        at.ifPresent(point -> {
            double x = point[0];
            double y = point[1];
            double wave = (t * 0.9) % 1.0;
            StarMapGfx.arc(graphics, x, y, 6 + wave * 16, 1.2, 0, 2 * Math.PI, GREEN, 0.8 * (1 - wave));
            StarMapGfx.glow(graphics, x, y, 14, GREEN, 0.5);
            StarMapGfx.triangle(graphics, x, y - 7, x - 5, y + 5, x + 5, y + 5, 0xFF60FF90);
            StarMapGfx.triangle(graphics, x, y + 1, x - 5, y + 5, x + 5, y + 5, 0xFF0A2A12);
            label(graphics, Component.translatable("screen.voidcraft.nav_map.ship").getString(), (int) x - 30,
                    (int) y - 4, GREEN);
        });
    }

    /**
     * The course to the selection, when it is on this level: FASTEST amber and SAFEST green, each a glowing line with
     * chevrons flowing along it, an arrowhead at the selection and the time the server estimated.
     */
    private void courseLine(GuiGraphics graphics, NavMapView view, double t) {
        if (view.selection().isEmpty()) {
            return;
        }
        NavMapView.Selection selected = view.selection().get();
        Optional<NavMapLayout.Placed> target = frame.placed().stream().filter(placed -> view.children()
                .get(placed.index()).place().key().equals(selected.place().key())).findFirst();
        Optional<double[]> from = frame.ship().map(ship -> new double[] {ship[0], ship[1]});
        if (from.isEmpty() && view.shipPlace().isPresent()) {
            for (NavMapLayout.Placed placed : frame.placed()) {
                if (view.children().get(placed.index()).place().key().equals(view.shipPlace().get().key())) {
                    from = Optional.of(new double[] {placed.x(), placed.y()});
                }
            }
        }
        if (target.isEmpty() || from.isEmpty()) {
            return;
        }
        double x0 = from.get()[0];
        double y0 = from.get()[1];
        double x1 = target.get().x();
        double y1 = target.get().y();
        double length = Math.hypot(x1 - x0, y1 - y0);
        if (length < 12) {
            return;
        }
        double ux = (x1 - x0) / length;
        double uy = (y1 - y0) / length;
        int lane = 0;
        for (NavMapView.RouteOption option : selected.options()) {
            if (option.fault().isPresent()) {
                continue;
            }
            int colour = option.preference() == RoutePreference.FASTEST ? AMBER : GREEN;
            double off = (lane == 0 ? -1 : 1) * 3.5;
            double ax = x0 - uy * off;
            double ay = y0 + ux * off;
            double bx = x1 - uy * off - ux * 14;
            double by = y1 + ux * off - uy * 14;
            StarMapGfx.softLine(graphics, ax, ay, bx, by, 6, colour, 0.12, 0.25);
            StarMapGfx.softLine(graphics, ax, ay, bx, by, 1.6, colour, 0.5, 1.0);
            for (int k = 0; k < 6; k++) {
                double f = ((t * 0.35 + k / 6.0) % 1.0);
                double px = ax + (bx - ax) * f;
                double py = ay + (by - ay) * f;
                StarMapGfx.triangle(graphics, px + ux * 4, py + uy * 4, px - uy * 3, py + ux * 3, px + uy * 3,
                        py - ux * 3, StarMapGfx.argb(colour, 0.9 * Math.sin(f * Math.PI)));
            }
            StarMapGfx.triangle(graphics, bx + ux * 8, by + uy * 8, bx - uy * 5, by + ux * 5, bx + uy * 5,
                    by - ux * 5, 0xFF000000 | colour);
            String eta = option.preference().name() + "  " + NavText.duration(option.seconds());
            int mx = (int) ((ax + bx) / 2 - uy * (lane == 0 ? -14 : 14)) - font.width(eta) / 2;
            int my = (int) ((ay + by) / 2 + ux * (lane == 0 ? -14 : 14)) - 4;
            card(graphics, mx - 4, my - 3, font.width(eta) + 8, 14, colour);
            graphics.drawString(font, eta, mx, my, 0xFF000000 | colour);
            lane++;
        }
    }

    /** A surface chart: ADR-0163's six faces as tiles, each with its own grid, and the targets as pins. */
    private void atlas(GuiGraphics graphics, NavMapView view, double t) {
        String[] names = {"+X", "-X", "+Y  HOME", "-Y", "+Z", "-Z"};
        for (int face = 0; face < frame.faceCells().size(); face++) {
            int[] cell = frame.faceCells().get(face);
            StarMapGfx.fill(graphics, cell[0] + 2, cell[1] + 2, cell[0] + cell[2] - 2, cell[1] + cell[2] - 2,
                    0xA0123A2E, 0xA0061A18);
            for (int g = 1; g < 6; g++) {
                double gx = cell[0] + cell[2] * g / 6.0;
                double gy = cell[1] + cell[2] * g / 6.0;
                StarMapGfx.softLine(graphics, gx, cell[1] + 2, gx, cell[1] + cell[2] - 2, 0.6, GREEN, 0.10, 0.10);
                StarMapGfx.softLine(graphics, cell[0] + 2, gy, cell[0] + cell[2] - 2, gy, 0.6, GREEN, 0.10, 0.10);
            }
            HoloChrome.outline(graphics, cell[0] + 1, cell[1] + 1, cell[2] - 2, cell[2] - 2, 3, 0xC060FF90);
            graphics.drawString(font, names[face], cell[0] + 6, cell[1] + 6, 0xFF9FFFC0);
        }
        double sweepY = mapY + (t * 40) % mapHeight;
        StarMapGfx.softLine(graphics, mapX, sweepY, mapX + mapWidth, sweepY, 10, GREEN, 0.08, 0.08);
    }

    private void tooltip(GuiGraphics graphics, NavMapView.MapNode node, int mouseX, int mouseY) {
        List<String> lines = new ArrayList<>();
        lines.add(node.place().name());
        lines.add(tierWord(node.place().tier()) + "  •  " + NavText.level(node.place().level()));
        if (node.place().level() == ChartLevel.SURVEYED) {
            lines.add(node.knownFeatures() + " known, " + node.suspectedFeatures() + " suspected"
                    + node.security().map(level -> "  •  " + level.name().toLowerCase(Locale.ROOT)).orElse(""));
        } else {
            lines.add("hazards unknown until surveyed");
        }
        if (node.browsable()) {
            lines.add("double-click to look inside");
        }
        words(graphics, lines, mouseX, mouseY);
    }

    /** A card beside the mouse, its first line the brightest. */
    private void words(GuiGraphics graphics, List<String> lines, int mouseX, int mouseY) {
        int w = lines.stream().mapToInt(font::width).max().orElse(0) + 10;
        int h = lines.size() * 10 + 8;
        int x = Math.min(mouseX + 14, width - w - 4);
        int y = Math.min(mouseY + 10, height - h - 4);
        card(graphics, x, y, w, h, CYAN);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(font, lines.get(i), x + 5, y + 5 + i * 10, i == 0 ? 0xFFFFFFFF : 0xFFB0E0F0);
        }
    }

    // ------------------------------------------------------------------ the side panel

    private void drawSide(GuiGraphics graphics, NavMapView view, double t) {
        // A view can arrive between two ticks, and the screen draws every frame but rebuilds its keys on the next
        // tick: the cards are laid out again for the view drawn now, so a view with no selection (one glided back
        // out of, say) never meets cards laid out for the selection before it. A crash in owner testing, build 282.
        if (cards.isEmpty() || cardsView != view) {
            layoutCards(Optional.of(view));
        }
        for (Card card : cards) {
            switch (card.kind()) {
                case SELECTION -> view.selection().ifPresent(selected -> selectionCard(graphics, selected, card));
                case ROUTES -> {
                    List<NavMapView.RouteOption> options = view.selection().map(NavMapView.Selection::options)
                            .orElse(List.of());
                    int half = (SIDE - 4) / 2;
                    for (int i = 0; i < options.size() && i < 2; i++) {
                        routeCard(graphics, options.get(i), sideX + i * (half + 4), card.y(), half, card.height(), t);
                    }
                }
                case CONFIRMED -> view.confirmed().ifPresent(confirmed -> confirmedCard(graphics, confirmed, card));
                case HINT -> {
                    card(graphics, sideX, card.y(), SIDE, card.height(), CYAN);
                    drawLines(graphics, List.of(Component.translatable("screen.voidcraft.nav_map.hint").getString()),
                            sideX + 8, card.y() + 8, SIDE - 16, card.height() - 12, 0, 0xFFB0E0F0);
                }
            }
        }
    }

    private void selectionCard(GuiGraphics graphics, NavMapView.Selection selected, Card card) {
        int x = sideX;
        int y = card.y();
        card(graphics, x, y, SIDE, card.height(), GOLD);
        graphics.pose().pushPose();
        graphics.pose().translate(x + 8, y + 7, 0);
        graphics.pose().scale(1.3f, 1.3f, 1f);
        graphics.drawString(font, font.plainSubstrByWidth(selected.place().name(), (int) ((SIDE - 20) / 1.3)), 0, 0,
                0xFFFFFFFF);
        graphics.pose().popPose();
        graphics.drawString(font, tierWord(selected.place().tier()), x + 8, y + 21, 0xFF7FD8F0);
        boolean surveyed = selected.place().level() == ChartLevel.SURVEYED;
        chip(graphics, x + SIDE - 8 - chipWidth(surveyed ? "SURVEYED" : "CHARTED"), y + 19,
                surveyed ? "SURVEYED" : "CHARTED", surveyed ? GREEN : AMBER);
        int row = y + 34;
        chip(graphics, x + 8, row, "SECURITY " + (selected.securityState() == KnowledgeState.KNOWN
                ? selected.security().orElseThrow().name() : "?"), securityColour(selected));
        String faction = selected.faction().map(name -> name.toUpperCase(Locale.ROOT)).orElse("FACTION ?");
        chip(graphics, x + 16 + chipWidth("SECURITY " + (selected.securityState() == KnowledgeState.KNOWN
                ? selected.security().orElseThrow().name() : "?")), row,
                font.plainSubstrByWidth(faction, 100), 0x9FB8FF);
        row += 16;
        if (selected.features().isEmpty()) {
            graphics.drawString(font, surveyed ? "No hazards detected" : "Hazards unknown — not surveyed",
                    x + 8, row, surveyed ? 0xFF9FFFC0 : 0xFFFFC870);
        }
        for (DisclosedFeature feature : selected.features()) {
            int colour = feature.state() == KnowledgeState.UNCERTAIN ? AMBER : feature.blocking() ? RED
                    : feature.category() == dev.voidcraft.model.navigation.FeatureCategory.ANOMALY ? 0xC090FF : RED;
            String text = feature.state() == KnowledgeState.UNCERTAIN
                    ? "Suspected " + feature.category().name().toLowerCase(Locale.ROOT)
                    : capital(feature.label()) + (feature.blocking() ? " — BLOCKS" : "");
            StarMapGfx.disc(graphics, x + 11, row + 3.5, 2.5, 0xFFFFFF, colour, 0, 0, 0);
            graphics.drawString(font, font.plainSubstrByWidth(text, SIDE - 80), x + 18, row, 0xFF000000 | colour);
            for (int pip = 0; pip < 5; pip++) {
                int px = x + SIDE - 48 + pip * 8;
                boolean lit = feature.state() == KnowledgeState.KNOWN && pip < feature.severity();
                graphics.fill(px, row + 1, px + 6, row + 7, lit ? 0xFF000000 | colour : 0x40FFFFFF);
            }
            row += 11;
        }
    }

    private void routeCard(GuiGraphics graphics, NavMapView.RouteOption option, int x, int y, int w, int h,
            double t) {
        int colour = option.preference() == RoutePreference.FASTEST ? AMBER : GREEN;
        card(graphics, x, y, w, h, colour);
        StarMapGfx.fill(graphics, x + 2, y + 2, x + w - 2, y + 14, StarMapGfx.argb(colour, 0.40),
                StarMapGfx.argb(colour, 0.04));
        graphics.drawString(font, option.preference().name(), x + 6, y + 4, 0xFFFFFFFF);
        if (option.fault().isPresent()) {
            drawLines(graphics, List.of(NavText.fault(option.fault().get())), x + 6, y + 18, w - 12, h - 22, 0,
                    0xFFFF9080);
            return;
        }
        String eta = NavText.duration(option.seconds());
        graphics.pose().pushPose();
        graphics.pose().translate(x + 6, y + 18, 0);
        graphics.pose().scale(1.35f, 1.35f, 1f);
        graphics.drawString(font, font.plainSubstrByWidth(eta, (int) ((w - 12) / 1.35)), 0, 0,
                0xFF000000 | colour);
        graphics.pose().popPose();
        int chipX = x + 6;
        if (option.warpRequired()) {
            chip(graphics, chipX, y + 33, "WARP", 0xFF7AD0);
            chipX += chipWidth("WARP") + 3;
        }
        if (option.energyJoules().isPresent()) {
            String energy = String.format(Locale.ROOT, "%.1fGJ", option.energyJoules().getAsDouble() / 1e9);
            if (chipX + chipWidth(energy) < x + w - 4) {
                chip(graphics, chipX, y + 33, energy, 0x9FB8FF);
                chipX += chipWidth(energy) + 3;
            }
        }
        int known = option.legs().stream().mapToInt(NavMapView.Leg::knownFeatures).sum();
        int suspected = option.legs().stream().mapToInt(NavMapView.Leg::suspectedFeatures).sum();
        String risk = known + "!" + (suspected > 0 ? " " + suspected + "?" : "");
        if (known + suspected > 0 && chipX + chipWidth(risk) < x + w - 4) {
            chip(graphics, chipX, y + 33, risk, known > 0 ? RED : AMBER);
        }
        legGlyphs(graphics, option.legs(), x + 6, y + 50, w - 12, colour, t);
    }

    /** A route's legs as linked glyphs, with no names: the compact strip a half-width card has room for. */
    private void legGlyphs(GuiGraphics graphics, List<NavMapView.Leg> legs, int x, int y, int w, int colour,
            double t) {
        int shown = Math.min(legs.size(), 8);
        if (shown == 0) {
            return;
        }
        double step = shown <= 1 ? 0 : (w - 12) / (double) (shown - 1);
        double cy = y + 7;
        StarMapGfx.softLine(graphics, x + 6, cy, x + 6 + step * (shown - 1), cy, 1.4, colour, 0.6, 0.6);
        double pulse = (t * 0.5) % 1.0;
        StarMapGfx.glow(graphics, x + 6 + step * (shown - 1) * pulse, cy, 6, colour, 0.8);
        for (int i = 0; i < shown; i++) {
            NavMapView.Leg leg = legs.get(i);
            double cx = x + 6 + step * i;
            int legColour = legColour(leg.mode());
            StarMapGfx.disc(graphics, cx, cy, 5, legColour, StarMapGfx.mix(legColour, 0x000000, 0.6), 0, 0, 0);
            graphics.drawString(font, glyph(leg.mode()), (int) cx - font.width(glyph(leg.mode())) / 2, (int) cy - 4,
                    0xFF081018, false);
            if (leg.knownFeatures() > 0) {
                StarMapGfx.glow(graphics, cx + 4, cy - 5, 4, RED, 1.0);
            }
        }
        String end = font.plainSubstrByWidth("\u2192 " + legs.get(legs.size() - 1).to().name(), w);
        graphics.drawString(font, end, x, y + 16, 0xFFB0D8E8);
    }

    private static int legColour(LegMode mode) {
        return switch (mode) {
            case WARP, SYSTEM_WARP -> 0xFF7AD0;
            case ASCENT, DESCENT -> GREEN;
            case SUBLIGHT -> CYAN;
            default -> 0x9FB8FF;
        };
    }

    private void confirmedCard(GuiGraphics graphics, NavMapView.Confirmed confirmed, Card card) {
        boolean current = confirmed.status() == PlanStatus.CURRENT;
        int colour = current ? GREEN : RED;
        int x = sideX;
        int y = card.y();
        card(graphics, x, y, SIDE, card.height(), colour);
        graphics.drawString(font, "ACTIVE ROUTE", x + 8, y + 5, 0xFF7FD8F0);
        chip(graphics, x + SIDE - 8 - chipWidth(confirmed.status().name()), y + 3, confirmed.status().name(), colour);
        graphics.drawString(font, font.plainSubstrByWidth("→ " + confirmed.destination().name() + "  •  "
                + confirmed.preference().name() + "  •  " + NavText.duration(confirmed.seconds()), SIDE - 16),
                x + 8, y + 17, 0xFFFFFFFF);
        if (!current) {
            graphics.drawString(font, confirmed.reason().name().toLowerCase(Locale.ROOT).replace('_', ' ')
                    + " — plan again", x + 8, y + 29, 0xFFFF9080);
        } else if (card.height() >= 74) {
            legStrip(graphics, confirmed.legs(), x + 8, y + 30, SIDE - 16, colour, 0);
        }
    }

    /** A route's legs as linked nodes: one coloured glyph a leg, by how it is flown. */
    private void legStrip(GuiGraphics graphics, List<NavMapView.Leg> legs, int x, int y, int w, int colour,
            double t) {
        if (legs.isEmpty()) {
            return;
        }
        int shown = Math.min(legs.size(), 7);
        double step = shown <= 1 ? 0 : (w - 20) / (double) (shown - 1);
        double cy = y + 6;
        StarMapGfx.softLine(graphics, x + 6, cy, x + 6 + step * (shown - 1), cy, 1.4, colour, 0.6, 0.6);
        for (int i = 0; i < shown; i++) {
            NavMapView.Leg leg = legs.get(i);
            double cx = x + 6 + step * i;
            int legColour = legColour(leg.mode());
            StarMapGfx.glow(graphics, cx, cy, 9, legColour, 0.45);
            StarMapGfx.disc(graphics, cx, cy, 5, legColour, StarMapGfx.mix(legColour, 0x000000, 0.6), 0, 0, 0);
            graphics.drawString(font, glyph(leg.mode()), (int) cx - font.width(glyph(leg.mode())) / 2, (int) cy - 4,
                    0xFF081018, false);
            String name = font.plainSubstrByWidth(leg.to().name(), Math.max(20, (int) step - 4));
            if (i == shown - 1 || step > 34) {
                // Centred under its node, but kept inside the card at both ends.
                int left = Math.max(x, Math.min(x + w - font.width(name), (int) cx - font.width(name) / 2));
                graphics.drawString(font, name, left, (int) cy + 9, leg.knownFeatures() > 0 ? 0xFFFF9080
                        : 0xFFB0D8E8);
            }
        }
        if (legs.size() > shown) {
            graphics.drawString(font, "+" + (legs.size() - shown), x + w - 14, y + 2, 0xFFB0D8E8);
        }
    }

    private static String glyph(LegMode mode) {
        return switch (mode) {
            case SUBLIGHT -> ">";
            case WARP -> "W";
            case SYSTEM_WARP -> "w";
            case ORBIT_INSERTION -> "o";
            case ORBIT_CHANGE -> "=";
            case ORBIT_DEPARTURE -> "^";
            case DESCENT -> "v";
            case ASCENT -> "A";
        };
    }

    /**
     * The star map's own glass: a dark gradient, a chamfered outline and a lit top edge, with no rule through its
     * body, so a large figure can sit anywhere in it.
     */
    private void card(GuiGraphics graphics, int x, int y, int w, int h, int colour) {
        StarMapGfx.fill(graphics, x, y, x + w, y + h, 0xEA071722, 0xEA030A12);
        StarMapGfx.fill(graphics, x + 2, y + 1, x + w - 2, y + 3, StarMapGfx.argb(colour, 0.9),
                StarMapGfx.argb(colour, 0.0));
        HoloChrome.outline(graphics, x, y, w, h, 3, StarMapGfx.argb(colour, 0.85));
        StarMapGfx.glow(graphics, x + w / 2.0, y, Math.min(w, 160) * 0.6, colour, 0.12);
    }

    private int chipWidth(String text) {
        return font.width(text) + 8;
    }

    private void chip(GuiGraphics graphics, int x, int y, String text, int colour) {
        int w = chipWidth(text);
        graphics.fill(x, y, x + w, y + 11, StarMapGfx.argb(colour, 0.22));
        HoloChrome.outline(graphics, x, y, w, 11, 2, 0xFF000000 | colour);
        graphics.drawString(font, text, x + 4, y + 2, 0xFF000000 | colour, false);
    }

    private static int securityColour(NavMapView.Selection selected) {
        if (selected.securityState() != KnowledgeState.KNOWN) {
            return 0x8FA0B0;
        }
        return switch (selected.security().orElseThrow()) {
            case SECURE -> GREEN;
            case PATROLLED -> CYAN;
            case CONTESTED -> AMBER;
            case LAWLESS -> 0xFF7A40;
            case HOSTILE -> RED;
        };
    }

    private static String tierWord(DestinationTier tier) {
        return switch (tier) {
            case GALAXY -> "GALAXY";
            case REGION -> "REGION";
            case SYSTEM -> "STAR SYSTEM";
            case BODY -> "PLANET / MOON";
            case ORBIT -> "ORBIT";
            case SURFACE_TARGET -> "SURFACE TARGET";
        };
    }

    private static String capital(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private void drawLines(GuiGraphics graphics, List<String> lines, int x, int y, int w, int h, int scroll,
            int argb) {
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
                graphics.drawString(font, wrapped, x, row, argb);
                row += 10;
            }
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // The model panel turns its body under a drag; a click in it selects nothing behind it.
        if (!list && inModel(mouseX, mouseY) && button == 0) {
            return true;
        }
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (drivesOpen) {
            // A click anywhere else only puts the list away.
            drivesOpen = false;
            rebuildWidgets();
            return true;
        }
        if (button == 0 && !list && frameView != null && scene3d(frameView)) {
            Optional<Integer> hit = scene.hit(mouseX, mouseY);
            if (hit.isPresent() && hit.get() < frameView.children().size()) {
                select(frameView, hit.get());
                return true;
            }
            // Empty space, clear of the cards and the keys: glide back out.
            if (mouseX < sideX - 4 && mouseY > TOP && selection.isPresent()) {
                selection = Optional.empty();
                send();
                return true;
            }
        }
        if (button == 0 && !list && frame != null && frameView != null && inMap(mouseX, mouseY)) {
            Optional<Integer> hit = frame.hit(mouseX, mouseY, 10);
            if (hit.isPresent() && hit.get() < frameView.children().size()) {
                select(frameView, hit.get());
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!list && inModel(mouseX, mouseY)) {
            modelDrag += (float) (dragX * 0.03);
            return true;
        }
        if (!list && frameView != null && scene3d(frameView) && mouseX < sideX - 4) {
            if (scene.flownTo().isPresent()) {
                scene.spin(dragX);
            } else {
                scene.turn(dragX, dragY);
            }
            return true;
        }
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
        if (frameView != null && scene3d(frameView) && mouseX < sideX - 4) {
            scene.zoom(delta);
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
            case GLFW.GLFW_KEY_T -> {
                threeD = !threeD;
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
