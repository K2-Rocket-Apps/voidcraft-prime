package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.profile.OverlayUnits;
import dev.voidcraft.client.profile.SystemFamily;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.contract.profile.TickSummary;
import dev.voidcraft.model.profile.TickWork;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * The whole tick on one page: how fast the server runs, whose time each tick is, the last minute tick by tick, and under
 * that every system and every ship. Pick a family to see its systems, a system to see which ships it ran for, or a ship
 * to see what ran for her. The pin on a system keeps it on the overlay.
 */
final class ProfileDashboard extends Screen {

    enum Tab { SYSTEMS, SHIPS, PHASES }

    private static final int PAD = 10;
    private static final int ROW = 13;
    private static final int GRAPH_SECONDS = 60;
    private static final TickWork[] WORK = TickWork.values();

    private final ProfileHud owner;
    private final Pane first = new Pane();
    private final Pane second = new Pane();
    private Tab tab;
    private SystemFamily family;
    private int system = -1;
    private int ship;
    private int left;
    private int top;
    private int wide;
    private int tall;
    private int lists;
    private boolean roomForGraph;
    private Pane scrolling;
    private List<Component> tip = List.of();

    ProfileDashboard(ProfileHud owner, Tab tab) {
        super(TickInk.tr("title"));
        this.owner = owner;
        this.tab = tab;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        owner.board().freeze(false);
        owner.focus(FocusKind.NONE, 0);
        owner.hold(false);
    }

    /** One line of a list. A peak or a share that is not known is NaN. */
    private record Item(Component name, double ms, double peakMs, boolean chosen, TickWork pin, Component about,
            Runnable press) { }

    /** A scrolling list and where it is. */
    private static final class Pane {
        private int x;
        private int y;
        private int width;
        private int height;
        private double scroll;
        private List<Item> items = List.of();

        void place(int atX, int atY, int atWidth, int atHeight) {
            x = atX;
            y = atY;
            width = atWidth;
            height = atHeight;
        }

        boolean over(double mx, double my) {
            return width > 0 && mx >= x && mx < x + width && my >= y && my < y + height;
        }

        double most() {
            return Math.max(0.0, items.size() * ROW - height);
        }

        void scrollBy(double amount) {
            scroll = Math.max(0.0, Math.min(most(), scroll + amount));
        }

        Item at(double mx, double my) {
            int row = (int) Math.floor((my - y + scroll) / ROW);
            return over(mx, my) && mx < x + width - 5 && row >= 0 && row < items.size() ? items.get(row) : null;
        }
    }

    @Override
    protected void init() {
        // Here and not when built: a screen this one replaces lets go of the feed in between.
        owner.hold(true);
        wide = Math.min(width - 12, 620);
        tall = Math.min(height - 12, 440);
        left = (width - wide) / 2;
        top = (height - tall) / 2;
        int right = left + wide - PAD;
        int y = top + 7;
        addRenderableWidget(new TickWidgets.Key(right - 42, y, 42, 14, TickInk.tr("dash.close"), this::onClose));
        addRenderableWidget(new TickWidgets.Key(right - 94, y, 48, 14,
                () -> TickInk.tr(owner.board().frozen() ? "dash.resume" : "dash.freeze"),
                () -> owner.board().frozen(), () -> owner.board().freeze(!owner.board().frozen())));
        addRenderableWidget(new TickWidgets.Key(right - 172, y, 74, 14, TickInk.tr("dash.edit"),
                () -> minecraft.setScreen(new OverlayEditor(owner))));
        addRenderableWidget(new TickWidgets.Toggle(right - 244, y, 66, 14, TickInk.tr("dash.overlay"),
                () -> owner.settings().on(), () -> owner.save(owner.settings().on(!owner.settings().on()))));
        roomForGraph = tall >= 300;
        int tabs = top + 89 + (roomForGraph ? 60 : 0);
        for (Tab each : Tab.values()) {
            addRenderableWidget(new TickWidgets.Key(left + PAD + each.ordinal() * 64, tabs, 60, 14,
                    () -> TickInk.tr("dash." + each.name().toLowerCase(Locale.ROOT)), () -> tab == each,
                    () -> open(each)));
        }
        lists = tabs + 19;
    }

    private void open(Tab next) {
        tab = next;
        system = -1;
        first.scroll = 0.0;
        second.scroll = 0.0;
        focus(next == Tab.SHIPS && ship > 0 ? FocusKind.SHIP : FocusKind.NONE, next == Tab.SHIPS ? ship : 0);
    }

    private void focus(FocusKind kind, int id) {
        owner.focus(kind, kind == FocusKind.NONE ? 0 : id);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        tip = List.of();
        g.fill(0, 0, width, height, 0x90040A10);
        HoloChrome.batch(g, () -> {
            TickInk.glass(g, left, top, wide, tall, 0xF4, 0x60);
            header(g);
            board(g, mouseX, mouseY);
        });
        super.render(g, mouseX, mouseY, partial);
        if (!tip.isEmpty()) {
            g.renderComponentTooltip(font, tip, mouseX, mouseY);
        }
    }

    private void header(GuiGraphics g) {
        TickInk.text(g, getTitle(), left + PAD, top + 10, 100, TickInk.TEXT, false);
        TickBoard.State state = owner.state();
        int x = left + PAD + font.width(getTitle()) + 10;
        boolean live = state == TickBoard.State.LIVE;
        g.fill(x, top + 12, x + 4, top + 16, live ? TickInk.argb(0xFF, TickInk.VOIDCRAFT) : TickInk.WARNING);
        TickInk.text(g, TickInk.tr(state.name().toLowerCase(Locale.ROOT)), x + 8, top + 10,
                left + wide - PAD - 250 - x - 8, live ? TickInk.SOFT : TickInk.WARNING, false);
    }

    private void board(GuiGraphics g, int mouseX, int mouseY) {
        TickBoard board = owner.board();
        int x = left + PAD;
        int inner = wide - 2 * PAD;
        Optional<TickSummary> summary = board.summary();
        if (summary.isEmpty()) {
            first.width = 0;
            second.width = 0;
            g.drawCenteredString(font, TickInk.tr("waiting"), left + wide / 2, top + tall / 2, TickInk.SOFT);
            return;
        }
        tiles(g, summary.get(), x, top + 28, inner);
        board.budget().ifPresent(budget -> {
            int y = top + 62;
            BudgetBar.draw(g, budget, x, y, inner, 8);
            BudgetBar.legend(g, budget, x, y + 12, inner);
            if (mouseY >= y && mouseY < y + 21 && mouseX >= x && mouseX < x + inner) {
                about(budget);
            }
        });
        if (roomForGraph) {
            graph(g, board, x, top + 91, inner, mouseX, mouseY);
        }
        if (board.limited()) {
            first.width = 0;
            second.width = 0;
            g.drawCenteredString(font, TickInk.tr("limited"), left + wide / 2, lists + 20, TickInk.SOFT);
            return;
        }
        Optional<TickOverview> overview = board.overview();
        if (overview.isEmpty()) {
            return;
        }
        fill(board, overview.get());
        list(g, first, mouseX, mouseY);
        list(g, second, mouseX, mouseY);
    }

    private void tiles(GuiGraphics g, TickSummary summary, int x, int y, int inner) {
        double spent = owner.board().budget().map(TickBoard.Budget::totalMs).orElse(summary.latest() / 1000.0);
        int each = (inner - 18) / 4;
        tile(g, x, y, each, TickInk.tr("tps"), TickInk.rate(summary.one()), "", TickInk.rateInk(summary.one()),
                TickInk.tr("dash.rates", TickInk.rate(summary.five()), TickInk.rate(summary.minute())));
        tile(g, x + each + 6, y, each, TickInk.tr("dash.tick_time"), TickInk.whole(spent), "ms", TickInk.timeInk(spent),
                TickInk.tr("of_tick"));
        double worst = summary.max() / 1000.0;
        tile(g, x + 2 * (each + 6), y, each, TickInk.tr("dash.worst_minute"), TickInk.whole(worst), "ms",
                TickInk.timeInk(worst), TickInk.tr("dash.typical", TickInk.whole(summary.p50() / 1000.0)));
        tile(g, x + 3 * (each + 6), y, each, TickInk.tr("dash.late_minute"), Integer.toString(summary.late()), "",
                summary.late() == 0 ? TickInk.TEXT : TickInk.WARNING,
                TickInk.tr("dash.of_samples", summary.samples()));
    }

    /** One headline figure: its name above, the number large, and what to hold it against beside it. */
    private void tile(GuiGraphics g, int x, int y, int width, Component name, String figure, String unit, int ink,
            Component beside) {
        g.fill(x, y, x + width, y + 29, 0x14BFDDF2);
        TickInk.text(g, name, x + 6, y + 4, width - 10, TickInk.DIM, false);
        TickInk.sized(g, figure, x + 6, y + 14, 1.5f, ink, false);
        int after = x + 6 + font.width(figure) * 3 / 2 + 3;
        TickInk.text(g, unit, after, y + 18, TickInk.DIM, false);
        int room = x + width - 5 - after - font.width(unit) - 6;
        if (font.width(beside) <= room) {
            g.drawString(font, beside, x + width - 5 - font.width(beside), y + 18, TickInk.DIM, false);
        }
    }

    private void graph(GuiGraphics g, TickBoard board, int x, int y, int inner, int mouseX, int mouseY) {
        var ticks = board.ticks(GRAPH_SECONDS);
        TickInk.text(g, TickInk.tr("last", GRAPH_SECONDS), x, y, inner - 60, TickInk.DIM, false);
        TickInk.right(g, TickGraph.top(ticks) + " ms", x + inner, y, TickInk.DIM, false);
        int plot = y + 11;
        boolean over = mouseX >= x && mouseX < x + inner && mouseY >= plot && mouseY < plot + 40;
        TickOverview.Tick under = TickGraph.draw(g, ticks, TickGraph.slots(board, GRAPH_SECONDS), x, plot, inner,
                40, over ? mouseX + 0.25 : Double.NaN);
        if (under != null) {
            List<Component> lines = new ArrayList<>();
            lines.add(TickInk.tr("dash.one_tick", TickInk.whole(under.wallUs() / 1000.0)));
            if (under.minecraftUs() + under.voidcraftUs() > 0) {
                lines.add(figure("minecraft", under.minecraftUs() / 1000.0));
                lines.add(figure("voidcraft", (under.wallUs() - under.minecraftUs()) / 1000.0));
            }
            tip = lines;
        }
    }

    private static Component figure(String name, double milliseconds) {
        return Component.literal(TickInk.whole(milliseconds) + " ms  ").append(TickInk.tr(name));
    }

    private void about(TickBoard.Budget budget) {
        double voidcraft = budget.voidcraftMs() + budget.otherMs();
        if (budget.minecraftMs() + voidcraft <= 0.0) {
            return;
        }
        tip = List.of(figure("minecraft", budget.minecraftMs()), TickInk.tr("dash.minecraft_tip")
                .copy().withStyle(net.minecraft.ChatFormatting.GRAY), figure("voidcraft", voidcraft),
                figure("free", budget.freeMs()));
    }

    /** Puts this frame's rows in the two lists. */
    private void fill(TickBoard board, TickOverview overview) {
        int x = left + PAD;
        int inner = wide - 2 * PAD;
        int y = lists + 12;
        int height = top + tall - 8 - y;
        int narrow = inner * 2 / 5;
        first.place(x, y, tab == Tab.PHASES ? inner : narrow, height);
        second.place(x + narrow + 12, y, tab == Tab.PHASES ? 0 : inner - narrow - 12, height);
        switch (tab) {
            case SYSTEMS -> systems(board, overview);
            case SHIPS -> ships(board, overview);
            case PHASES -> {
                List<Item> rows = new ArrayList<>();
                overview.phases().stream().sorted(Comparator.comparingInt(TickOverview.Work::id)).forEach(phase ->
                        rows.add(new Item(TickInk.tr("phase." + phase.id()), phase.meanUs() / 1000.0,
                                phase.peakUs() / 1000.0, false, null, null, null)));
                first.items = rows;
                second.items = List.of();
            }
        }
        first.scrollBy(0.0);
        second.scrollBy(0.0);
    }

    private void systems(TickBoard board, TickOverview overview) {
        List<Item> families = new ArrayList<>();
        double whole = 0.0;
        for (TickBoard.Line line : board.allFamilies()) {
            whole += line.ms();
            families.add(new Item(TickInk.name(line), line.ms(), Double.NaN, family == line.family(), null, null,
                    () -> pick(line.family())));
        }
        families.add(0, new Item(TickInk.tr("dash.all"), whole, Double.NaN, family == null, null, null,
                () -> pick(null)));
        first.items = families;
        List<Item> rows = new ArrayList<>();
        if (system >= 0) {
            TickOverview.Focus focus = focused(overview, FocusKind.SYSTEM, system);
            if (focus != null) {
                for (TickOverview.Ship used : focus.ships()) {
                    rows.add(new Item(TickInk.ship(used.id(), used.name()), used.meanUs() / 1000.0,
                            used.peakUs() / 1000.0, false, null, null, () -> visit(used.id())));
                }
                rows.add(new Item(TickInk.tr("dash.no_ship"), focus.sharedUs() / 1000.0, Double.NaN, false, null, null,
                        null));
            }
        } else {
            for (TickBoard.Line line : board.allSystems()) {
                if (family == null || line.family() == family) {
                    rows.add(new Item(TickInk.name(line), line.ms(), line.peakMs(), false, line.work(),
                            runs(overview, line.work()), () -> {
                                system = line.work().ordinal();
                                second.scroll = 0.0;
                                focus(FocusKind.SYSTEM, system);
                            }));
                }
            }
        }
        second.items = rows;
    }

    private void pick(SystemFamily next) {
        family = next;
        back();
    }

    private void back() {
        system = -1;
        second.scroll = 0.0;
        focus(FocusKind.NONE, 0);
    }

    private void visit(int id) {
        ship = id;
        open(Tab.SHIPS);
    }

    private static Component runs(TickOverview overview, TickWork work) {
        for (TickOverview.Work row : overview.systems()) {
            if (row.id() == work.ordinal()) {
                return TickInk.tr("dash.calls", String.format(Locale.ROOT, "%.1f",
                        (double) row.calls() / Math.max(1, overview.ticks()))).copy().append("\n")
                        .append(TickInk.tr("dash.active", row.active(), overview.ticks()));
            }
        }
        return TickInk.tr("idle");
    }

    private void ships(TickBoard board, TickOverview overview) {
        List<Item> rows = new ArrayList<>();
        List<TickBoard.ShipLine> lines = board.ships(32);
        if (ship == 0 && !lines.isEmpty()) {
            // Nobody has been picked yet: open on the costliest ship rather than on an empty list.
            ship = overview.focus().filter(f -> f.kind() == FocusKind.SHIP).map(TickOverview.Focus::id)
                    .orElse(lines.get(0).id());
            focus(FocusKind.SHIP, ship);
        }
        for (TickBoard.ShipLine line : lines) {
            rows.add(new Item(TickInk.ship(line.id(), line.name()), line.ms(), Double.NaN, line.id() == ship, null,
                    null, () -> {
                        ship = line.id();
                        second.scroll = 0.0;
                        focus(FocusKind.SHIP, ship);
                    }));
        }
        int more = board.shipCount() - lines.size();
        if (more > 0) {
            rows.add(new Item(TickInk.tr("more_ships", more), board.shipsRestMs(32), Double.NaN, false, null, null,
                    null));
        }
        first.items = rows;
        List<Item> systems = new ArrayList<>();
        TickOverview.Focus focus = focused(overview, FocusKind.SHIP, ship);
        if (focus != null) {
            for (TickOverview.Work row : focus.systems()) {
                systems.add(new Item(TickInk.name(WORK[row.id()]), row.meanUs() / 1000.0, row.peakUs() / 1000.0, false,
                        null, null, null));
            }
        }
        second.items = systems;
    }

    private static TickOverview.Focus focused(TickOverview overview, FocusKind kind, int id) {
        return overview.focus().filter(f -> f.kind() == kind && f.id() == id).orElse(null);
    }

    private Component heading(boolean narrow) {
        if (narrow) {
            return switch (tab) {
                case SYSTEMS -> TickInk.tr("dash.families");
                case SHIPS -> TickInk.tr("dash.ships_count", owner.board().shipCount());
                case PHASES -> TickInk.tr("dash.phases_hint");
            };
        }
        if (tab == Tab.SHIPS) {
            return owner.board().overview().map(o -> focused(o, FocusKind.SHIP, ship))
                    .map(f -> TickInk.tr("dash.ship_systems", TickInk.ship(f.id(), f.name())))
                    .orElse(TickInk.tr(ship == 0 ? "no_ships" : "waiting"));
        }
        if (system >= 0) {
            return Component.literal("\u2039 ").append(TickInk.tr("dash.ships_using", TickInk.name(WORK[system])));
        }
        return family == null ? TickInk.tr("dash.all") : TickInk.name(family);
    }

    private void list(GuiGraphics g, Pane pane, int mouseX, int mouseY) {
        if (pane.width <= 0) {
            return;
        }
        boolean narrow = pane == first && tab != Tab.PHASES;
        int right = pane.x + pane.width - 9;
        int shareEnd = right;
        // A narrow window gives the share's room to the names.
        boolean shares = pane.width >= 260;
        int worstEnd = shares ? right - 42 : right;
        int meanEnd = narrow ? right : worstEnd - 54;
        int y = pane.y - 12;
        boolean back = pane == second && system >= 0;
        boolean overBack = back && mouseX >= pane.x && mouseX < meanEnd - 50 && mouseY >= y - 1 && mouseY < pane.y - 2;
        TickInk.text(g, heading(pane == first), pane.x + 3, y, meanEnd - 46 - pane.x, overBack ? TickInk.TEXT
                : back ? TickInk.SOFT : TickInk.DIM, false);
        if (narrow) {
            TickInk.right(g, "ms", meanEnd, y, TickInk.DIM, false);
        } else {
            TickInk.right(g, TickInk.tr("dash.average").getString(), meanEnd, y, TickInk.DIM, false);
            TickInk.right(g, TickInk.tr("dash.worst").getString(), worstEnd, y, TickInk.DIM, false);
            if (shares) {
                TickInk.right(g, TickInk.tr("dash.share").getString(), shareEnd, y, TickInk.DIM, false);
            }
        }
        double most = 0.0;
        for (Item item : pane.items) {
            if (!(pane == first && tab == Tab.SYSTEMS && item == pane.items.get(0))) {
                most = Math.max(most, item.ms());
            }
        }
        double scale = most;
        Item hovered = pane.at(mouseX, mouseY);
        g.flush();
        g.enableScissor(pane.x, pane.y, pane.x + pane.width, pane.y + pane.height);
        for (int i = 0; i < pane.items.size(); i++) {
            int rowY = (int) Math.round(pane.y + i * ROW - pane.scroll);
            if (rowY + ROW > pane.y && rowY < pane.y + pane.height) {
                row(g, pane, pane.items.get(i), rowY, scale, hovered, mouseX, meanEnd,
                        narrow ? -1 : worstEnd, shares ? shareEnd : -1);
            }
        }
        if (pane.most() > 0.0) {
            int track = pane.x + pane.width - 3;
            double size = Math.max(12.0, (double) pane.height * pane.height / (pane.items.size() * ROW));
            double at = pane.y + (pane.height - size) * pane.scroll / pane.most();
            g.fill(track, pane.y, track + 2, pane.y + pane.height, 0x18FFFFFF);
            TickInk.fine(g, track, at, track + 2, at + size, 0x80CFE4F5);
        }
        g.flush();
        g.disableScissor();
    }

    private void row(GuiGraphics g, Pane pane, Item item, int y, double most, Item hovered, int mouseX, int meanEnd,
            int worstEnd, int shareEnd) {
        boolean lit = item == hovered;
        boolean idle = item.ms() < 0.005;
        int end = pane.x + pane.width - 5;
        if (most > 0.0) {
            TickInk.measure(g, pane.x, y + 0.5, end - pane.x, ROW - 1, item.ms() / most);
        }
        if (item.chosen()) {
            g.fill(pane.x, y, end, y + ROW, 0x24FFFFFF);
            HoloChrome.outline(g, pane.x, y, end - pane.x, ROW, 0, 0xA0CFE4F5);
        } else if (lit && item.press() != null) {
            g.fill(pane.x, y, end, y + ROW, 0x24FFFFFF);
        }
        int x = pane.x + 4;
        if (item.pin() != null) {
            boolean pinned = owner.settings().pinned().contains(item.pin());
            boolean over = lit && mouseX < pane.x + 11;
            if (pinned || lit) {
                TickInk.pin(g, x, y + 2.5, over ? TickInk.TEXT : pinned ? TickInk.SOFT : 0x80BCC8D3);
            }
            x += 9;
            if (over) {
                tip = List.of(TickInk.tr(pinned ? "dash.unpin" : "dash.pin"));
            }
        }
        if (lit && tip.isEmpty() && item.about() != null) {
            List<Component> lines = new ArrayList<>();
            for (String line : item.about().getString().split("\n")) {
                lines.add(Component.literal(line));
            }
            tip = lines;
        }
        int ink = idle ? TickInk.DIM : TickInk.TEXT;
        TickInk.text(g, item.name(), x, y + 3, meanEnd - 36 - x, ink, false);
        TickInk.value(g, item.ms(), OverlayUnits.MS, meanEnd, y + 3, ink, false);
        if (worstEnd > 0) {
            if (!Double.isNaN(item.peakMs())) {
                TickInk.value(g, item.peakMs(), OverlayUnits.MS, worstEnd, y + 3,
                        idle ? TickInk.DIM : TickInk.SOFT, false);
            }
        }
        if (worstEnd > 0 && shareEnd > 0) {
            TickInk.right(g, TickInk.share(item.ms()), shareEnd, y + 3, idle ? TickInk.DIM : TickInk.SOFT, false);
        }
    }

    private Pane pane(double x, double y) {
        return first.over(x, y) ? first : second.over(x, y) ? second : null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) {
            return true;
        }
        setFocused(null);
        if (button != 0) {
            return false;
        }
        if (system >= 0 && second.width > 0 && x >= second.x && x < second.x + second.width - 150
                && y >= second.y - 13 && y < second.y - 2) {
            back();
            return true;
        }
        Pane pane = pane(x, y);
        if (pane == null) {
            return false;
        }
        if (x >= pane.x + pane.width - 5) {
            scrolling = pane;
            return true;
        }
        Item item = pane.at(x, y);
        if (item != null && item.pin() != null && x < pane.x + 11) {
            owner.save(owner.settings().togglePin(item.pin()));
        } else if (item != null && item.press() != null) {
            item.press().run();
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (scrolling != null) {
            scrolling.scrollBy(dy * scrolling.items.size() * ROW / Math.max(1, scrolling.height));
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        scrolling = null;
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        Pane pane = pane(x, y);
        if (pane != null) {
            pane.scrollBy(-amount * ROW * 3);
            return true;
        }
        return super.mouseScrolled(x, y, amount);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        int step = key == GLFW.GLFW_KEY_DOWN ? 1 : key == GLFW.GLFW_KEY_UP ? -1 : 0;
        if (step != 0 && getFocused() == null && tab != Tab.PHASES) {
            int chosen = -1;
            for (int i = 0; i < first.items.size(); i++) {
                if (first.items.get(i).chosen()) {
                    chosen = i;
                }
            }
            int next = Math.max(0, Math.min(first.items.size() - 1, chosen + step));
            if (next < first.items.size() && first.items.get(next).press() != null) {
                first.items.get(next).press().run();
                first.scroll = Math.max(Math.min(first.scroll, next * ROW), (next + 1) * ROW - first.height);
                first.scrollBy(0.0);
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE && system >= 0) {
            back();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
