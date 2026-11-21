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
        frame = NavMapLayout.layout(view, mapX, mapY, mapWidth, mapHeight, zoom, panX, panY);
        frameView = view;
        graphics.enableScissor(mapX + 1, mapY + 1, mapX + mapWidth - 1, mapY + mapHeight - 1);
        for (int[] cell : frame.faceCells()) {
            HoloChrome.outline(graphics, cell[0], cell[1], cell[2], cell[2], 2, 0x6038E1FF);
        }
        for (NavMapView.MapLane lane : view.lanes()) {
            NavMapLayout.Placed a = frame.placed().get(lane.from());
            NavMapLayout.Placed b = frame.placed().get(lane.to());
            line(graphics, a.x(), a.y(), b.x(), b.y(), lane.blocked() ? 0xFFFF5040
                    : lane.level() == ChartLevel.SURVEYED ? 0xA038E1FF : 0x6038E1FF);
        }
        for (NavMapLayout.Placed placed : frame.placed()) {
            NavMapView.MapNode node = view.children().get(placed.index());
            if (placed.ringPixels() > 0) {
                ring(graphics, placed.x(), placed.y(), placed.ringPixels(), 0x7038E1FF);
            }
        }
        for (NavMapLayout.Placed placed : frame.placed()) {
            NavMapView.MapNode node = view.children().get(placed.index());
            boolean selected = selection.filter(node.place().key()::equals).isPresent();
            int colour = node.place().level() == ChartLevel.SURVEYED ? 0xFF9FF0FF : 0xFF5A8FA0;
            int size = node.place().tier() == DestinationTier.SYSTEM || node.place().tier() == DestinationTier.REGION
                    ? 3 : 2;
            if (node.place().tier() != DestinationTier.ORBIT || placed.ringPixels() == 0) {
                graphics.fill(placed.x() - size, placed.y() - size, placed.x() + size + 1, placed.y() + size + 1,
                        colour);
            }
            if (selected) {
                HoloChrome.outline(graphics, placed.x() - 6, placed.y() - 6, 13, 13, 2, 0xFFFFE070);
            }
            if (node.knownFeatures() > 0) {
                graphics.drawString(font, "!", placed.x() + 5, placed.y() - 9, 0xFFFF7050);
            } else if (node.suspectedFeatures() > 0) {
                graphics.drawString(font, "?", placed.x() + 5, placed.y() - 9, 0xFFFFC040);
            }
            int labelY = node.place().tier() == DestinationTier.ORBIT && placed.ringPixels() > 0
                    ? placed.y() - placed.ringPixels() - 10 : placed.y() + 5;
            graphics.drawString(font, node.place().name(), placed.x() + 5, labelY, selected ? 0xFFFFE070
                    : 0xFFD8F6FF);
        }
        frame.ship().ifPresent(ship -> {
            graphics.fill(ship[0] - 2, ship[1] - 2, ship[0] + 3, ship[1] + 3, 0xFF60FF80);
            graphics.drawString(font, Component.translatable("screen.voidcraft.nav_map.ship"), ship[0] + 5,
                    ship[1] - 4, 0xFF60FF80);
        });
        graphics.disableScissor();
        int barY = mapY + mapHeight - 12;
        graphics.fill(mapX + 8, barY, mapX + 8 + frame.scaleBarPixels(), barY + 1, 0xFFFFFFFF);
        graphics.drawString(font, frame.scaleBarLabel() + "   " + NavText.frame(view.frame(), view.worldScale())
                + (view.pages() > 1 ? "   page " + (view.page() + 1) + "/" + view.pages() : ""), mapX + 8,
                barY - 10, 0xFFB0E0F0);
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
