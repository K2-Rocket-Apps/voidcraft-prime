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
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

/**
 * The whole tick on one page, read from the top down. The dial is one tick and the columns beside it say whose time it
 * was. Light falls from Voidcraft's column onto a strip, where its time lies open in groups of systems, in ships or in
 * steps. Light falls again from the block that is picked there onto the list of what is in it, and what is picked in
 * the list is taken apart at its right.
 */
final class ProfileDashboard extends Screen {

    enum Tab { SYSTEMS, SHIPS, PHASES }

    private static final int PAD = 12;
    private static final int GRAPH_SECONDS = 60;
    private static final int SHIPS = TickOverview.SHIPS;
    /** The room a list keeps at its right for its scroll bar. */
    private static final int SCROLL = 5;
    /** How far into a row the pin reaches. */
    private static final int PIN = 15;
    private static final int SYSTEM_ROW = 15;
    private static final int SYSTEM_INDENT = 14;
    private static final int SHIP_ROW = 18;
    private static final int SHIP_INDENT = 30;
    /** From the end of a short list's times to the end of its percents. */
    private static final int SHARE = 34;
    private static final TickWork[] WORK = TickWork.values();

    private final ProfileHud owner;
    private final SliceStrip strip = new SliceStrip();
    final Pane first = new Pane();
    final Pane second = new Pane();
    private final List<TickWidgets.Key> tabs = new ArrayList<>();
    private Tab tab;
    private SystemFamily family;
    private int system = -1;
    private int ship;
    private boolean asked;
    private Plan at;
    private Pane scrolling;
    private List<Component> tip = List.of();

    ProfileDashboard(ProfileHud owner, Tab tab) {
        super(TickInk.tr("title"));
        this.owner = owner;
        this.tab = tab;
    }

    /**
     * Where everything goes at this window size.
     *
     * @param roomy whether there is the height for large figures; otherwise the same things are drawn smaller
     * @param single whether there is only the width for one list at a time
     * @param column the width of each of the four columns beside the dial
     * @param graph the graph's width, or 0 when there is no room for it
     */
    private record Plan(int left, int top, int wide, int tall, boolean roomy, boolean single, int band, int columns,
            int column, int graph, int strip, int stripTall, int lists) {

        static Plan of(int width, int height) {
            int wide = Math.min(width - 12, 720);
            int tall = Math.min(height - 12, 470);
            int left = (width - wide) / 2;
            int top = (height - tall) / 2;
            boolean roomy = tall >= 320;
            int inner = wide - 2 * PAD;
            int dial = roomy ? 108 : 72;
            int beside = inner - dial;
            int column = Math.min(beside / 4, Math.max(56, Math.min(roomy ? 84 : 72, (beside - 120) / 4)));
            int graph = beside - 4 * column;
            int band = top + (roomy ? 33 : 27);
            int strip = band + (roomy ? 92 : 62);
            int stripTall = roomy ? 34 : 20;
            return new Plan(left, top, wide, tall, roomy, inner < 400, band, left + PAD + dial, column,
                    graph >= 90 ? graph : 0, strip, stripTall, strip + stripTall + (roomy ? 15 : 9));
        }

        int x() {
            return left + PAD;
        }

        int inner() {
            return wide - 2 * PAD;
        }

        /** The left side of Voidcraft's column, which the strip opens out of. */
        int source() {
            return columns + 2 * column;
        }
    }

    /** One line of a list. A peak that is not known is NaN. */
    private record Item(Component name, double ms, double peakMs, boolean chosen, TickWork pin, SystemFamily icon,
            String ship, String step, Component about, Runnable press) {

        /** Time that no system and no ship owns. */
        static Item plain(Component name, double ms) {
            return new Item(name, ms, Double.NaN, false, null, null, null, null, null, null);
        }

        static Item system(TickWork work, double ms, double peakMs) {
            return new Item(TickInk.name(work), ms, peakMs, false, null, SystemFamily.of(work), null, null, null,
                    null);
        }

        static Item ship(Component name, String named, double ms, double peakMs, boolean chosen, Runnable press) {
            return new Item(name, ms, peakMs, chosen, null, null, named, null, null, press);
        }

        static Item step(String number, Component name, double ms, double peakMs) {
            return new Item(name, ms, peakMs, false, null, null, null, number, null, null);
        }
    }

    /** A scrolling list and where it is. */
    static final class Pane {
        int x;
        int y;
        int width;
        int height;
        int row;
        /** The room before each name for its picture. */
        private int indent;
        private double scroll;
        private List<Item> items = List.of();

        private void place(int atX, int atY, int atWidth, int atHeight) {
            x = atX;
            y = atY;
            width = atWidth;
            height = Math.max(0, atHeight);
        }

        private void rows(int tall, int before, List<Item> now) {
            row = tall;
            indent = before;
            items = now;
        }

        private void hide() {
            width = 0;
            items = List.of();
        }

        private boolean over(double mx, double my) {
            return width > 0 && mx >= x && mx < x + width && my >= y && my < y + height;
        }

        private double most() {
            return Math.max(0.0, items.size() * row - height);
        }

        private void scrollBy(double amount) {
            scroll = Math.max(0.0, Math.min(most(), scroll + amount));
        }

        private Item at(double mx, double my) {
            int index = (int) Math.floor((my - y + scroll) / row);
            return over(mx, my) && mx < x + width - SCROLL && index >= 0 && index < items.size() ? items.get(index)
                    : null;
        }

        private int chosen() {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).chosen()) {
                    return i;
                }
            }
            return -1;
        }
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

    @Override
    protected void init() {
        // Here and not when built: a screen this one replaces lets go of the feed in between.
        owner.hold(true);
        if (!asked) {
            // A command can open the page on one ship or one system.
            asked = true;
            if (owner.focusKind() == FocusKind.SHIP) {
                ship = owner.focusId();
            } else if (owner.focusKind() == FocusKind.SYSTEM) {
                system = owner.focusId();
                family = SystemFamily.of(WORK[system]);
            }
        }
        at = Plan.of(width, height);
        int right = at.left() + at.wide() - PAD;
        int y = at.top() + 8;
        addRenderableWidget(new TickWidgets.Key(right - 42, y, 42, 14, TickInk.tr("dash.close"), this::onClose));
        addRenderableWidget(new TickWidgets.Key(right - 94, y, 48, 14,
                () -> TickInk.tr(owner.board().frozen() ? "dash.resume" : "dash.freeze"),
                () -> owner.board().frozen(), () -> owner.board().freeze(!owner.board().frozen())));
        addRenderableWidget(new TickWidgets.Key(right - 172, y, 74, 14, TickInk.tr("dash.edit"),
                () -> minecraft.setScreen(new OverlayEditor(owner))));
        addRenderableWidget(new TickWidgets.Toggle(right - 246, y, 66, 14, TickInk.tr("dash.overlay"),
                () -> owner.settings().on(), () -> owner.save(owner.settings().on(!owner.settings().on()))));
        tabs.clear();
        // In the light that falls from Voidcraft's column: they choose how its time is cut up.
        int middle = at.source() + (at.column() - 10) / 2;
        int start = Math.max(at.x(), Math.min(right - 160, middle - 80));
        for (Tab each : Tab.values()) {
            tabs.add(addRenderableWidget(new TickWidgets.Key(start + each.ordinal() * 54,
                    at.band() + (at.roomy() ? 69 : 44), 52, 14,
                    () -> TickInk.tr("dash." + each.name().toLowerCase(Locale.ROOT)), () -> tab == each,
                    () -> open(each))));
        }
    }

    private void open(Tab next) {
        if (tab != next) {
            strip.shut();
        }
        tab = next;
        system = -1;
        first.scroll = 0.0;
        second.scroll = 0.0;
        focus(next == Tab.SHIPS && ship > 0 ? FocusKind.SHIP : FocusKind.NONE, ship);
    }

    private void focus(FocusKind kind, int id) {
        owner.focus(kind, kind == FocusKind.NONE ? 0 : id);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        tip = List.of();
        g.fill(0, 0, width, height, 0x9C03080D);
        HoloChrome.batch(g, () -> {
            TickShapes.glass(g, at.left(), at.top(), at.wide(), at.tall(), 10.0, 0xF2, 0x70);
            header(g);
            page(g, mouseX, mouseY);
        });
        super.render(g, mouseX, mouseY, partial);
        if (!tip.isEmpty()) {
            g.renderComponentTooltip(font, tip, mouseX, mouseY);
        }
    }

    private void header(GuiGraphics g) {
        TickBoard.State state = owner.state();
        boolean live = state == TickBoard.State.LIVE;
        Component says = TickInk.tr(state.name().toLowerCase(Locale.ROOT));
        int x = at.x();
        int y = at.top() + 11;
        int end = at.left() + at.wide() - PAD - 254;
        // A narrow window has room for one of the two, and how fresh the figures are matters more than the title.
        if (x + font.width(getTitle()) + 18 + font.width(says) <= end) {
            TickInk.text(g, getTitle(), x, y, 120, TickInk.TEXT, false);
            x += font.width(getTitle()) + 10;
        }
        g.fill(x, y + 2, x + 4, y + 6, live ? TickInk.argb(0xFF, TickInk.VOIDCRAFT) : TickInk.WARNING);
        TickInk.text(g, says, x + 8, y, end - x - 8, live ? TickInk.SOFT : TickInk.WARNING, false);
    }

    private void page(GuiGraphics g, int mouseX, int mouseY) {
        TickBoard board = owner.board();
        Optional<TickSummary> summary = board.summary();
        boolean open = summary.isPresent() && !board.limited() && board.overview().isPresent();
        tabs.forEach(key -> key.visible = open);
        if (!open) {
            first.hide();
            second.hide();
            strip.shut();
        }
        if (summary.isEmpty()) {
            g.drawCenteredString(font, TickInk.tr("waiting"), at.left() + at.wide() / 2, at.top() + at.tall() / 2,
                    TickInk.SOFT);
            return;
        }
        if (open) {
            fill(board, board.overview().get());
            light(g);
        }
        TickBoard.Budget spent = TickDial.spent(board, summary.get());
        dial(g, summary.get(), spent, mouseX, mouseY);
        columns(g, spent, mouseX, mouseY);
        if (at.graph() > 0) {
            graph(g, board, summary.get(), mouseX, mouseY);
        }
        if (!open) {
            g.drawCenteredString(font, TickInk.tr(board.limited() ? "limited" : "waiting"),
                    at.left() + at.wide() / 2, at.lists(), TickInk.SOFT);
            return;
        }
        strip.draw(g, mouseX, mouseY);
        SliceStrip.Slice slice = strip.at(mouseX, mouseY);
        if (slice != null) {
            about(slice.name(), null, slice.ms());
        }
        list(g, first, mouseX, mouseY);
        if (second.width > 0) {
            detail(g, board, mouseX, mouseY);
        }
    }

    /** The light from Voidcraft's column onto the strip, and from the picked block onto its list. */
    private void light(GuiGraphics g) {
        int from = at.band() + (at.roomy() ? 63 : 39);
        TickShapes.lens(g, at.source(), at.source() + at.column() - 10, from, at.x(), at.x() + at.inner(),
                at.strip(), TickInk.argb(0x10, TickInk.VOIDCRAFT), TickInk.argb(0x66, TickInk.VOIDCRAFT));
        double[] picked = strip.chosen();
        if (picked != null) {
            TickShapes.lens(g, picked[0], picked[1], at.strip() + at.stripTall(), at.x(), at.x() + at.inner(),
                    at.lists() + 10, TickInk.argb(0x70, TickInk.VOIDCRAFT), TickInk.argb(0x06, TickInk.VOIDCRAFT));
        }
    }

    private void dial(GuiGraphics g, TickSummary summary, TickBoard.Budget spent, int mouseX, int mouseY) {
        double outer = at.roomy() ? 42.0 : 26.0;
        double x = at.x() + outer + 5.0;
        double y = at.band() + (at.roomy() ? 41.0 : 27.0);
        TickDial.draw(g, spent, x, y, outer, at.roomy() ? 33.0 : 20.0, false);
        TickDial.speed(g, summary.one(), x, y, at.roomy() ? 4.0f : 2.0f, TickInk.DIM, false);
        if (Math.hypot(mouseX - x, mouseY - y) <= outer) {
            tip = List.of(TickInk.tr("dash.one_tick", TickInk.whole(spent.totalMs())),
                    TickInk.tr("dash.rates", TickInk.rate(summary.five()), TickInk.rate(summary.minute())).copy()
                            .withStyle(ChatFormatting.GRAY));
        }
    }

    /** Whose time the tick was: a column each, in the colours and the order of the dial. */
    private void columns(GuiGraphics g, TickBoard.Budget spent, int mouseX, int mouseY) {
        List<TickDial.Part> parts = TickDial.parts(spent);
        int y = at.band();
        boolean roomy = at.roomy();
        if (parts.isEmpty()) {
            String time = TickInk.whole(spent.totalMs());
            TickInk.sized(g, time, at.columns(), y + 20, 2.0f, TickInk.timeInk(spent.totalMs()), false);
            TickInk.text(g, "ms", at.columns() + font.width(time) * 2 + 1, y + 27, TickInk.DIM, false);
            TickInk.text(g, TickInk.tr("of_tick"), at.columns(), y + 41, 120, TickInk.DIM, false);
            return;
        }
        boolean spelled = font.width(TickInk.tr("dash.of_tick", "100%")) <= at.column() - 2;
        for (int i = 0; i < parts.size(); i++) {
            TickDial.Part part = parts.get(i);
            int x = at.columns() + i * at.column();
            int wide = at.column() - 10;
            boolean lit = mouseX >= x && mouseX < x + wide && mouseY >= y && mouseY < y + (roomy ? 60 : 38);
            int hue = part.hue() >= 0 ? TickInk.argb(0xFF, part.hue())
                    : spent.totalMs() > TickInk.TICK_MS ? TickInk.CRITICAL : 0x40FFFFFF;
            TickShapes.box(g, x, y, x + wide, y + 2.0, hue);
            TickShapes.down(g, x, y + 2.0, x + wide, y + (roomy ? 20.0 : 13.0), TickInk.argb(lit ? 0x58 : 0x28, hue),
                    TickInk.argb(0x00, hue));
            TickInk.text(g, part.name(), x, y + (roomy ? 7 : 4), at.column() - 2, TickInk.SOFT, false);
            float size = roomy ? 2.0f : 1.5f;
            String time = TickInk.whole(part.ms());
            TickInk.sized(g, time, x, y + (roomy ? 19 : 14), size, part.ink(), false);
            TickInk.text(g, "ms", x + (int) (font.width(time) * size) + 1, y + (roomy ? 26 : 17), TickInk.DIM, false);
            String share = Math.round(part.ms() * 100.0 / TickInk.TICK_MS) + "%";
            TickInk.text(g, spelled ? TickInk.tr("dash.of_tick", share) : TickInk.literal(share), x,
                    y + (roomy ? 38 : 28), at.column(), TickInk.SOFT, false);
            if (roomy) {
                String rate = String.format(Locale.ROOT, "%.1f", TickBoard.tpsPart(part.ms()));
                Component of = TickInk.tr("dash.of_twenty", rate);
                TickInk.text(g, font.width(of) <= at.column() - 2 ? of : TickInk.literal(rate + " TPS"), x, y + 49,
                        at.column(), TickInk.DIM, false);
            }
            if (lit) {
                about(part.name(), part.about(), part.hue() >= 0 ? part.ms() : Double.NaN);
            }
        }
    }

    private void graph(GuiGraphics g, TickBoard board, TickSummary summary, int mouseX, int mouseY) {
        var ticks = board.ticks(GRAPH_SECONDS);
        int x = at.columns() + 4 * at.column();
        int width = at.graph();
        int y = at.band();
        TickInk.text(g, TickInk.tr("last", GRAPH_SECONDS), x, y, width - 40, TickInk.DIM, false);
        TickInk.right(g, TickGraph.top(ticks) + " ms", x + width, y, TickInk.DIM, false);
        int plot = y + 11;
        int tall = at.roomy() ? 30 : 25;
        g.fill(x, plot, x + width, plot + tall, 0x38000000);
        boolean over = mouseX >= x && mouseX < x + width && mouseY >= plot && mouseY < plot + tall;
        TickOverview.Tick under = TickGraph.draw(g, ticks, TickGraph.slots(board, GRAPH_SECONDS), x, plot, width,
                tall, over ? mouseX + 0.25 : Double.NaN);
        if (under != null) {
            List<Component> lines = new ArrayList<>();
            lines.add(TickInk.tr("dash.one_tick", TickInk.whole(under.wallUs() / 1000.0)));
            if (under.minecraftUs() + under.skiesUs() + under.voidcraftUs() > 0) {
                lines.add(figure("minecraft", under.minecraftUs() / 1000.0));
                lines.add(figure("skies", under.skiesUs() / 1000.0));
                lines.add(figure("voidcraft", (under.wallUs() - under.minecraftUs() - under.skiesUs()) / 1000.0));
            }
            tip = lines;
        }
        if (at.roomy()) {
            double worst = summary.max() / 1000.0;
            Component most = TickInk.tr("dash.worst_tick", TickInk.whole(worst));
            g.drawString(font, most, x + width - font.width(most), y + 46, worst > TickInk.TICK_MS ? TickInk.WARNING
                    : TickInk.SOFT, false);
            TickInk.text(g, TickInk.tr("dash.typical", TickInk.whole(summary.p50() / 1000.0)), x, y + 46,
                    width - font.width(most) - 6, TickInk.SOFT, false);
            TickInk.text(g, TickInk.tr("dash.late", summary.late(), summary.samples()), x, y + 57, width,
                    summary.late() == 0 ? TickInk.DIM : TickInk.WARNING, false);
        }
    }

    private static Component figure(String name, double milliseconds) {
        return Component.literal(TickInk.whole(milliseconds) + " ms  ").append(TickInk.tr(name));
    }

    /** The tip over anything with a time: its name, what it is, and what it takes of the tick and of the 20 TPS. */
    private void about(Component name, Component what, double milliseconds) {
        List<Component> lines = new ArrayList<>();
        lines.add(name);
        if (what != null) {
            for (String line : what.getString().split("\n")) {
                lines.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
            }
        }
        if (!Double.isNaN(milliseconds)) {
            lines.add(TickInk.tr("dash.sums", TickInk.ms(milliseconds), TickInk.share(milliseconds)));
            lines.add(takes(milliseconds));
        }
        tip = lines;
    }

    /** What a time takes of the 20 TPS or, once the server is behind, how fast it would run without it. */
    private Component takes(double milliseconds) {
        boolean behind = owner.board().budget().filter(spent -> spent.totalMs() > TickInk.TICK_MS).isPresent();
        return behind ? TickInk.tr("dash.without", TickInk.rate(owner.board().tpsWithout(milliseconds)))
                : TickInk.tr("dash.takes", TickInk.part(milliseconds));
    }

    /** Puts this frame's figures in the strip and the two lists. */
    private void fill(TickBoard board, TickOverview overview) {
        int y = at.lists() + 12;
        int height = at.top() + at.tall() - 9 - y;
        int part = tab == Tab.PHASES || at.single() ? at.inner() : at.inner() * 11 / 20;
        first.place(at.x(), y, part, height);
        int from = at.single() ? at.x() : at.x() + part + 20;
        int header = at.roomy() ? 66 : 36;
        second.place(from, at.lists() + header, at.x() + at.inner() - from, height + 12 - header);
        List<SliceStrip.Slice> slices = new ArrayList<>();
        switch (tab) {
            case SYSTEMS -> systems(board, overview, slices);
            case SHIPS -> ships(board, overview, slices);
            case PHASES -> steps(board, overview, slices);
        }
        strip.lay(slices, at.x(), at.strip(), at.inner(), at.stripTall(), at.source(),
                at.source() + at.column() - 10.0);
        if (tab == Tab.PHASES) {
            second.hide();
        } else if (at.single()) {
            boolean picked = tab == Tab.SYSTEMS ? system >= 0 : ship > 0;
            (picked ? first : second).hide();
        }
        first.scrollBy(0.0);
        second.scrollBy(0.0);
    }

    /** What is left of Voidcraft's time after {@code listed}: a last block, so that the strip is all of it. */
    private static void rest(TickBoard board, double listed, String name, List<SliceStrip.Slice> slices) {
        double whole = board.budget().map(spent -> spent.voidcraftMs() + spent.otherMs()).orElse(0.0);
        if (whole - listed >= 0.005) {
            slices.add(SliceStrip.Slice.rest(TickInk.tr(name), TickInk.tr("brief.rest"), whole - listed));
        }
    }

    private void systems(TickBoard board, TickOverview overview, List<SliceStrip.Slice> slices) {
        double listed = 0.0;
        for (TickBoard.Line line : board.allFamilies()) {
            SystemFamily each = line.family();
            listed += line.ms();
            slices.add(SliceStrip.Slice.family(each, line.ms(), family == each,
                    () -> pick(family == each ? null : each)));
        }
        rest(board, listed, "rest", slices);
        List<Item> rows = new ArrayList<>();
        for (TickBoard.Line line : board.allSystems()) {
            if (family == null || line.family() == family) {
                int id = line.work().ordinal();
                if (system < 0 && !at.single()) {
                    // Nothing has been picked yet: show what the costliest one is made of.
                    look(id);
                }
                rows.add(new Item(TickInk.name(line), line.ms(), line.peakMs(), id == system, line.work(),
                        line.family(), null, null, runs(overview, line.work()), () -> look(id)));
            }
        }
        first.rows(SYSTEM_ROW, SYSTEM_INDENT, rows);
        List<Item> used = new ArrayList<>();
        TickOverview.Focus focus = focused(overview, FocusKind.SYSTEM, system);
        if (focus != null) {
            for (TickOverview.Ship each : focus.ships()) {
                used.add(Item.ship(TickInk.ship(each.id(), each.name()), each.name(), each.meanUs() / 1000.0,
                        each.peakUs() / 1000.0, false, () -> visit(each.id())));
            }
            if (focus.sharedUs() > 0 || used.isEmpty()) {
                used.add(Item.plain(TickInk.tr("dash.no_ship"), focus.sharedUs() / 1000.0));
            }
        }
        second.rows(SHIP_ROW, SHIP_INDENT, used);
    }

    private void look(int id) {
        system = id;
        second.scroll = 0.0;
        focus(FocusKind.SYSTEM, id);
    }

    private void pick(SystemFamily next) {
        family = next;
        first.scroll = 0.0;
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

    private void look(TickBoard.ShipLine line) {
        ship = line.id();
        second.scroll = 0.0;
        focus(FocusKind.SHIP, ship);
    }

    private static Component runs(TickOverview overview, TickWork work) {
        for (TickOverview.Work row : overview.systems()) {
            if (row.id() == work.ordinal()) {
                return TickInk.tr("dash.calls", calls(row, overview)).copy().append("\n")
                        .append(TickInk.tr("dash.active", row.active(), overview.ticks()));
            }
        }
        return TickInk.tr("idle");
    }

    private static String calls(TickOverview.Work row, TickOverview overview) {
        return String.format(Locale.ROOT, "%.1f", (double) row.calls() / Math.max(1, overview.ticks()));
    }

    private void ships(TickBoard board, TickOverview overview, List<SliceStrip.Slice> slices) {
        List<TickBoard.ShipLine> lines = board.ships(SHIPS);
        if (ship == 0 && !lines.isEmpty() && !at.single()) {
            look(lines.get(0));
        }
        List<Item> rows = new ArrayList<>();
        double listed = 0.0;
        for (TickBoard.ShipLine line : lines) {
            boolean chosen = line.id() == ship;
            Component name = TickInk.ship(line.id(), line.name());
            listed += line.ms();
            slices.add(SliceStrip.Slice.ship(line.id(), name, line.name(), line.ms(), chosen, () -> look(line)));
            rows.add(Item.ship(name, line.name(), line.ms(), line.peakMs(), chosen, () -> look(line)));
        }
        int more = board.shipCount() - lines.size();
        if (more > 0) {
            double others = board.shipsRestMs(SHIPS);
            listed += others;
            Component name = TickInk.tr("more_ships", more);
            slices.add(SliceStrip.Slice.rest(name, name, others));
            rows.add(Item.plain(name, others));
        }
        rest(board, listed, "dash.no_ship", slices);
        first.rows(SHIP_ROW, SHIP_INDENT, rows);
        List<Item> systems = new ArrayList<>();
        TickOverview.Focus focus = focused(overview, FocusKind.SHIP, ship);
        if (focus != null) {
            for (TickOverview.Work row : focus.systems()) {
                systems.add(Item.system(WORK[row.id()], row.meanUs() / 1000.0, row.peakUs() / 1000.0));
            }
        }
        second.rows(SYSTEM_ROW, SYSTEM_INDENT, systems);
    }

    private void steps(TickBoard board, TickOverview overview, List<SliceStrip.Slice> slices) {
        List<Item> rows = new ArrayList<>();
        double listed = 0.0;
        for (TickOverview.Work phase : overview.phases().stream()
                .sorted(Comparator.comparingInt(TickOverview.Work::id)).toList()) {
            Component name = TickInk.tr("phase." + phase.id());
            listed += phase.meanUs() / 1000.0;
            // They run one after another, so they are numbered, and the numbers find a block's row.
            SliceStrip.Slice slice = SliceStrip.Slice.step(phase.id() + 1, name, phase.meanUs() / 1000.0);
            slices.add(slice);
            rows.add(Item.step(slice.step(), name, slice.ms(), phase.peakUs() / 1000.0));
        }
        rest(board, listed, "rest", slices);
        first.rows(SYSTEM_ROW, SYSTEM_INDENT + 3, rows);
        second.items = List.of();
    }

    private static TickOverview.Focus focused(TickOverview overview, FocusKind kind, int id) {
        return overview.focus().filter(f -> f.kind() == kind && f.id() == id).orElse(null);
    }

    /** What was picked in the list, large, over the list of what it is made of. */
    private void detail(GuiGraphics g, TickBoard board, int mouseX, int mouseY) {
        int x = second.x;
        int y = at.lists();
        int end = x + second.width - SCROLL;
        if (!at.single()) {
            TickShapes.down(g, x - 11.0, y + 4.0, x - 10.5, at.top() + at.tall() - 12.0,
                    TickInk.argb(0x70, TickInk.LIGHT), TickInk.argb(0x08, TickInk.LIGHT));
        }
        boolean back = at.single() && overBack(mouseX, mouseY);
        int text = x;
        if (at.single()) {
            TickInk.text(g, "\u2039", x, y + 2, back ? TickInk.TEXT : TickInk.SOFT, false);
            text += 9;
        }
        Component name = TickInk.tr("no_ships");
        double milliseconds = 0.0;
        double worst = Double.NaN;
        Component runs = null;
        if (tab == Tab.SYSTEMS && system >= 0) {
            TickWork work = WORK[system];
            name = TickInk.name(work);
            for (TickBoard.Line line : board.allSystems()) {
                if (line.work() == work) {
                    milliseconds = line.ms();
                    worst = line.peakMs();
                }
            }
            SystemIcon.draw(g, SystemFamily.of(work), text, y + 1.0, 2.0, TickInk.argb(0xFF, TickInk.LIGHT));
            text += 25;
            TickOverview overview = board.overview().orElseThrow();
            runs = TickInk.literal(overview.systems().stream().filter(row -> row.id() == system).findFirst()
                    .map(row -> calls(row, overview)).orElse("0"));
        } else if (tab == Tab.SHIPS && ship > 0) {
            name = TickInk.ship(ship, "");
            for (TickBoard.ShipLine line : board.ships(SHIPS)) {
                if (line.id() == ship) {
                    name = TickInk.ship(line.id(), line.name());
                    milliseconds = line.ms();
                    worst = line.peakMs();
                    if (ShipPicture.draw(g, line.name(), text - 1, y - 1, 40)) {
                        text += 45;
                    }
                }
            }
        }
        TickInk.text(g, name, text, y, end - text, TickInk.TEXT, false);
        TickInk.text(g, takes(milliseconds), text, y + 11, end - text, TickInk.DIM, false);
        if (at.roomy()) {
            int each = (end - x) / (runs == null ? 3 : 4);
            fact(g, x, y + 27, each, TickInk.ms(milliseconds), TickInk.tr("dash.average"));
            fact(g, x + each, y + 27, each, Double.isNaN(worst) ? "-" : TickInk.ms(worst), TickInk.tr("dash.worst"));
            fact(g, x + 2 * each, y + 27, each, TickInk.share(milliseconds), TickInk.tr("dash.share_of"));
            if (runs != null) {
                fact(g, x + 3 * each, y + 27, each, runs.getString(), TickInk.tr("dash.runs"));
            }
        }
        int heading = second.y - 12;
        TickInk.text(g, TickInk.tr(tab == Tab.SYSTEMS ? "dash.ran_for" : "dash.ran"), x, heading, end - x - 66,
                TickInk.SOFT, false);
        TickInk.right(g, "ms", end - 2 - SHARE, heading, TickInk.DIM, false);
        TickInk.right(g, "%", end - 2, heading, TickInk.DIM, false);
        if (second.items.isEmpty()) {
            TickInk.text(g, TickInk.tr("waiting"), x, second.y + 4, second.width, TickInk.DIM, false);
        }
        list(g, second, mouseX, mouseY);
    }

    private void fact(GuiGraphics g, int x, int y, int width, String value, Component name) {
        TickInk.text(g, value, x, y, TickInk.TEXT, false);
        TickInk.text(g, name, x, y + 10, width - 2, TickInk.DIM, false);
    }

    private boolean overBack(double x, double y) {
        return at.single() && second.width > 0 && x >= second.x && x < second.x + second.width
                && y >= at.lists() - 2 && y < second.y;
    }

    private void list(GuiGraphics g, Pane pane, int mouseX, int mouseY) {
        if (pane.width <= 0) {
            return;
        }
        int right = pane.x + pane.width - SCROLL - 2;
        // A narrow list keeps the time and its percent, and gives the rest of the room to the names.
        boolean full = pane == first && pane.width >= 290;
        int partEnd = full ? right : -1;
        int shareEnd = full ? right - 60 : right;
        int worstEnd = full ? shareEnd - 56 : -1;
        int meanEnd = full ? worstEnd - 58 : shareEnd - SHARE;
        if (pane == first) {
            int y = at.lists();
            TickInk.text(g, heading(), pane.x, y, meanEnd - 46 - pane.x, TickInk.TEXT, false);
            TickInk.right(g, full ? TickInk.tr("dash.average").getString() : "ms", meanEnd, y, TickInk.DIM, false);
            TickInk.right(g, full ? TickInk.tr("dash.share").getString() : "%", shareEnd, y, TickInk.DIM, false);
            if (full) {
                TickInk.right(g, TickInk.tr("dash.worst").getString(), worstEnd, y, TickInk.DIM, false);
                TickInk.right(g, TickInk.tr("dash.part").getString(), partEnd, y, TickInk.DIM, false);
            }
        }
        double most = 0.0;
        for (Item item : pane.items) {
            most = Math.max(most, item.ms());
        }
        Item hovered = pane.at(mouseX, mouseY);
        g.flush();
        g.enableScissor(pane.x - 1, pane.y, pane.x + pane.width, pane.y + pane.height);
        for (int i = 0; i < pane.items.size(); i++) {
            int y = (int) Math.round(pane.y + i * pane.row - pane.scroll);
            if (y + pane.row > pane.y && y < pane.y + pane.height) {
                row(g, pane, pane.items.get(i), y, most, hovered, mouseX, meanEnd, worstEnd, shareEnd, partEnd);
            }
        }
        if (pane.most() > 0.0) {
            int track = pane.x + pane.width - 2;
            double size = Math.max(12.0, (double) pane.height * pane.height / (pane.items.size() * pane.row));
            double from = pane.y + (pane.height - size) * pane.scroll / pane.most();
            g.fill(track, pane.y, track + 2, pane.y + pane.height, 0x18FFFFFF);
            TickShapes.box(g, track, from, track + 2, from + size, TickInk.argb(0x90, TickInk.LIGHT));
        }
        g.flush();
        g.disableScissor();
    }

    private Component heading() {
        return switch (tab) {
            case SYSTEMS -> family == null ? TickInk.tr("dash.all") : TickInk.name(family);
            case SHIPS -> TickInk.tr(owner.board().shipCount() == 0 ? "no_ships" : "dash.ships_count",
                    owner.board().shipCount());
            case PHASES -> TickInk.tr("dash.phases_hint");
        };
    }

    private void row(GuiGraphics g, Pane pane, Item item, int y, double most, Item hovered, int mouseX, int meanEnd,
            int worstEnd, int shareEnd, int partEnd) {
        boolean lit = item == hovered;
        boolean idle = item.ms() < 0.005;
        int end = pane.x + pane.width - SCROLL;
        int bottom = y + pane.row;
        if (item.chosen()) {
            TickShapes.across(g, pane.x, y, end, bottom - 2.0, TickInk.argb(0x70, TickInk.VOIDCRAFT),
                    TickInk.argb(0x28, TickInk.VOIDCRAFT));
        } else if (lit && item.press() != null) {
            g.fill(pane.x, y, end, bottom - 2, 0x1CFFFFFF);
        }
        TickShapes.meter(g, pane.x, bottom - 2.0, end - pane.x, most > 0.0 ? item.ms() / most : 0.0,
                TickInk.VOIDCRAFT);
        int line = y + (pane.row - 10) / 2;
        int x = pane.x + 3;
        boolean pin = lit && item.pin() != null && mouseX < pane.x + PIN;
        if (item.pin() != null && (lit || owner.settings().pinned().contains(item.pin()))) {
            // The picture turns into the pin under the pointer, and stays one while the system is pinned.
            boolean pinned = owner.settings().pinned().contains(item.pin());
            TickInk.pin(g, x + 2.0, line + 0.5, pin || pinned ? TickInk.TEXT : TickInk.DIM);
            if (pin) {
                tip = List.of(TickInk.tr(pinned ? "dash.unpin" : "dash.pin"));
            }
        } else if (item.icon() != null) {
            SystemIcon.draw(g, item.icon(), x, line - 1.0, 1.0, TickInk.argb(idle ? 0x60 : 0xFF, TickInk.LIGHT));
        } else if (item.ship() != null) {
            ShipPicture.draw(g, item.ship(), x - 1, y, 27);
        } else if (item.step() != null) {
            TickInk.right(g, item.step(), x + 12, line, TickInk.DIM, false);
        }
        x += pane.indent;
        if (lit && !pin) {
            about(item.name(), item.about(), item.ms());
        }
        int ink = idle ? TickInk.DIM : TickInk.TEXT;
        int quiet = idle ? TickInk.DIM : TickInk.SOFT;
        TickInk.text(g, item.name(), x, line, meanEnd - 28 - x, ink, false);
        TickInk.value(g, item.ms(), OverlayUnits.MS, meanEnd, line, ink, false);
        if (worstEnd > 0 && !Double.isNaN(item.peakMs())) {
            TickInk.value(g, item.peakMs(), OverlayUnits.MS, worstEnd, line, quiet, false);
        }
        TickInk.value(g, item.ms(), OverlayUnits.SHARE, shareEnd, line, quiet, false);
        if (partEnd > 0) {
            TickInk.right(g, TickInk.part(item.ms()), partEnd, line, quiet, false);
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
        SliceStrip.Slice slice = strip.at(x, y);
        if (slice != null) {
            press(slice.press());
            return true;
        }
        if (overBack(x, y)) {
            leave();
            return true;
        }
        Pane pane = pane(x, y);
        if (pane == null) {
            return false;
        }
        if (x >= pane.x + pane.width - SCROLL) {
            scrolling = pane;
            return true;
        }
        Item item = pane.at(x, y);
        if (item != null && item.pin() != null && x < pane.x + PIN) {
            press(() -> owner.save(owner.settings().togglePin(item.pin())));
        } else if (item != null) {
            press(item.press());
        }
        return true;
    }

    private void press(Runnable action) {
        if (action != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            action.run();
        }
    }

    /** From one thing back to the list it was picked in. */
    private void leave() {
        ship = 0;
        back();
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (scrolling != null) {
            scrolling.scrollBy(dy * scrolling.items.size() * scrolling.row / Math.max(1, scrolling.height));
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
            pane.scrollBy(-amount * pane.row * 3);
            return true;
        }
        return super.mouseScrolled(x, y, amount);
    }

    /** Left and right go along the strip, up and down through the list, and Backspace goes back out. */
    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (getFocused() == null) {
            int across = key == GLFW.GLFW_KEY_RIGHT ? 1 : key == GLFW.GLFW_KEY_LEFT ? -1 : 0;
            if (across != 0) {
                SliceStrip.Slice next = strip.beside(across);
                if (next != null) {
                    next.press().run();
                }
                return true;
            }
            int down = key == GLFW.GLFW_KEY_DOWN ? 1 : key == GLFW.GLFW_KEY_UP ? -1 : 0;
            if (down != 0 && first.width > 0) {
                int next = Math.max(0, Math.min(first.items.size() - 1, first.chosen() + down));
                if (next < first.items.size() && first.items.get(next).press() != null) {
                    first.items.get(next).press().run();
                    first.scroll = Math.max(Math.min(first.scroll, next * first.row),
                            (next + 1) * first.row - first.height);
                    first.scrollBy(0.0);
                }
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (at.single() && second.width > 0) {
                leave();
            } else if (family != null) {
                pick(null);
            }
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
