package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.schematic.CaptainHoloLayout;
import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.BarRow;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * How the second Captain's console is drawn: cut glass and block lettering round a ship standing on her light table.
 *
 * <p>It is given words, figures and states and draws them in {@link CaptainHoloLayout}'s boxes; it reads nothing of its
 * own and decides nothing, so what a seat is shown stays {@link CaptainConsoleScreen}'s business. The ship between its
 * pieces is {@link ShipSchematicView}'s.
 *
 * <p>Render thread only. {@link #begin} starts a frame; every other method draws one piece of it.
 */
final class CaptainHoloPage {

    /** The Captain's own colour: her table, her ring and the overview. */
    static final int GOLD = 0xFFD060;

    private static final int PALE_GOLD = 0xFFE0A0;
    private static final int BACK = 0x03070C;
    private static final int BAR = 0x030A12;
    private static final int LABEL = 0x8FA6BC;
    private static final int VALUE = 0xE8FCFF;
    private static final int TRACK = 0x26303C;
    /** A bar with nothing wrong, where the page has no colour of its own for it. */
    static final int BAR_RGB = 0x44C8FF;
    private static final int DRONES = 0xC7986D;
    private static final int AUTHORIZE = 0xFF4D5E;
    /** How long a chip whose figure just got worse is lit, milliseconds. */
    private static final double WORSE_MS = 1_400.0;
    /** The smallest a shared label shrinks to, dots to a dot. */
    private static final double SMALLEST = 0.6;

    /**
     * One page's key along the top.
     *
     * @param number the key that opens it
     * @param name its name
     * @param accent its colour
     */
    record Tab(String number, Component name, int accent) {
    }

    /**
     * One system's figure down the side.
     *
     * @param name the system
     * @param value its figure
     * @param detail the words under it
     * @param permille how full its ring is
     * @param state its state
     * @param accent its colour while the state is normal
     */
    record Chip(Component name, Component value, Component detail, int permille, ConsoleState state, int accent) {
    }

    /**
     * One station's line on the overview.
     *
     * @param name the station
     * @param value what it reports
     * @param state how that stands
     * @param crew who is at it, in words
     * @param seat how the seat stands
     */
    record Station(Component name, Component value, ConsoleState state, Component crew, Seat seat) {
    }

    /** A station's seat, as the mark before its name shows it. */
    enum Seat {
        /** Someone is at it: a solid mark. */
        TAKEN,
        /** Someone's seat there is suspended: a solid mark in the warning colour. */
        SUSPENDED,
        /** Nobody is: a hollow one. */
        EMPTY,
        /** Not known here: none. */
        UNKNOWN
    }

    /**
     * One shield face on the plan.
     *
     * @param permille its charge, as shown now
     * @param holding whether it is up at all
     * @param rgb its colour
     */
    record Face(int permille, boolean holding, int rgb) {
    }

    /**
     * A line of words in a colour.
     *
     * @param text the words
     * @param rgb the colour
     */
    record Line(Component text, int rgb) {
    }

    private final BridgeGlass.KeyMotion motion = new BridgeGlass.KeyMotion();
    private final Map<Integer, ConsoleState> chipStates = new java.util.HashMap<>();
    private final Map<Integer, Long> chipWorse = new java.util.HashMap<>();
    private GuiGraphics graphics;
    private CaptainHoloLayout at;
    private TacticalHoloFrame f;
    private BridgeGlass g;
    private double k;
    private int page = -1;
    private long pageSince;
    private double tab;
    private double tabSpeed;
    private long tabTime;

    /**
     * Starts a frame.
     *
     * @param graphics the surface
     * @param font the game's font
     * @param at where everything goes
     * @param mouseX the pointer, GUI pixels
     * @param mouseY the pointer, GUI pixels
     * @param config the viewer's settings
     * @param page which page is open, by its place along the top
     */
    void begin(GuiGraphics graphics, Font font, CaptainHoloLayout at, double mouseX, double mouseY,
            AccessibilityConfig config, int page) {
        this.graphics = graphics;
        this.at = at;
        f = new TacticalHoloFrame();
        f.layout = at.window();
        f.nowMs = Util.getMillis();
        f.config = config;
        f.mouseX = mouseX / at.gui();
        f.mouseY = mouseY / at.gui();
        f.pen = new HoloPen(graphics, font, at.window().unit(), Minecraft.getInstance().getWindow().getGuiScale());
        g = new BridgeGlass(f, motion);
        k = g.k;
        if (page != this.page) {
            this.page = page;
            pageSince = f.nowMs;
        }
        g.entering = config.motionReduced() ? 1.0e3 : (f.nowMs - pageSince) * 1.0e-3;
    }

    /** A key was pressed at a place: it flashes as it is drawn next. */
    void press(Box box) {
        motion.press(box, Util.getMillis());
    }

    /** The mouse was let go. */
    void release() {
        motion.release();
    }

    /** Draws in the layout's own units, and leaves the surface as it was whatever happens. */
    private void draw(Runnable body) {
        graphics.flush();
        graphics.pose().pushPose();
        graphics.pose().scale((float) at.gui(), (float) at.gui(), 1.0f);
        try {
            body.run();
            f.pen.flushText();
        } finally {
            f.pen.alpha = 1.0;
            f.pen.reset();
            graphics.pose().popPose();
        }
    }

    /** The dark behind everything: the console fills the window, so nothing of the world reads as a mark on it. */
    void back() {
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), 0xFF000000 | BACK);
    }

    /**
     * The bar along the top: the seat's name and a key for every page.
     *
     * @param title the seat
     * @param tabs the pages, in order
     */
    void top(Component title, List<Tab> tabs) {
        draw(() -> {
            int bar = at.title().bottom();
            int accent = tabs.get(page).accent();
            g.fill(0, 0, g.w + 1, bar, BAR, 1);
            g.fill(0, bar - .4 * k, g.w + 1, .9 * k, GOLD, .5);
            g.p.shade(0, bar, g.w + 1, bar + 4 * k, GOLD, .14, .14, 0, 0);
            String name = plain(title).toUpperCase(Locale.ROOT);
            int reveal = (int) Math.round(name.length() * Math.max(0, Math.min(1, (f.boot - .1) / .4)));
            g.print(name.substring(0, reveal), at.title().x(), bar * .5, at.title().w() - 2 * k, 1.5, PALE_GOLD, 0);

            List<String> names = new ArrayList<>();
            double longest = 1;
            double narrowest = Double.MAX_VALUE;
            for (int i = 0; i < tabs.size(); i++) {
                names.add(plain(tabs.get(i).name()).toUpperCase(Locale.ROOT));
                longest = Math.max(longest, capped(tabs.get(i).number(), names.get(i)));
                narrowest = Math.min(narrowest, at.pages().get(i).w());
            }
            double size = shared((narrowest - 5 * k) / longest);
            for (int i = 0; i < tabs.size(); i++) {
                key(at.pages().get(i), tabs.get(i).number(), names.get(i), size, tabs.get(i).accent(), i == page, true);
            }
            slide();
            int from = (int) Math.max(0, Math.min(tabs.size() - 2, Math.floor(tab)));
            Box a = at.pages().get(from);
            Box b = at.pages().get(from + 1);
            double t = Math.max(0, Math.min(1, tab - from));
            double left = a.x() + (b.x() - a.x()) * t + 6 * k;
            double right = a.right() + (b.right() - a.right()) * t - 6 * k;
            g.p.additive();
            g.fill(left, bar - 1.2 * k, right - left, 1.8 * k, BridgeGlass.blend(accent, BridgeGlass.WHITE, .2), 1);
            g.p.normal();
        });
    }

    /** The light under the open page's key runs to the next one on a spring. */
    private void slide() {
        double dt = Math.max(0, Math.min(.05, (f.nowMs - tabTime) * .001));
        if (tabTime == 0 || f.config.motionReduced()) {
            tab = page;
            tabSpeed = 0;
        }
        tabTime = f.nowMs;
        for (int i = 0; i < 2; i++) {
            tabSpeed += ((page - tab) * 220 - tabSpeed * 24) * dt * .5;
            tab += tabSpeed * dt * .5;
        }
    }

    /**
     * The strip over the ship: what this is, and how she is.
     *
     * @param title what the display is
     * @param condition the ship's condition, in words; empty when the seat is not told it
     * @param rgb the condition's colour
     */
    void header(Component title, Optional<Component> condition, int rgb) {
        draw(() -> {
            Box box = at.header();
            double middle = box.y() + box.h() * .5;
            String words = condition.map(CaptainHoloPage::plain).orElse("").toUpperCase(Locale.ROOT);
            double wide = words.isEmpty() ? 0 : Math.min(box.w() * .6, (BridgeGlass.length(words) + 7) * k);
            g.text(plain(title).toUpperCase(Locale.ROOT), box.x(), middle, box.w() - wide - 6 * k, PALE_GOLD);
            g.fill(box.x(), box.bottom(), box.w(), .5 * k, GOLD, .35);
            if (!words.isEmpty()) {
                plate(box.right() - wide, box.y() + k, wide, box.h() - 2.5 * k, words, rgb, false);
            }
        });
    }

    /**
     * The glass a page without the ship stands on: the Viewer's controls and the crew's roster.
     *
     * @param accent the page's colour
     */
    void desk(int accent) {
        draw(() -> g.panel(at.desk(), accent));
    }

    /**
     * The figures down the side.
     *
     * @param chips the systems
     * @param active the one whose page is open, or -1
     */
    void chips(List<Chip> chips, int active) {
        draw(() -> {
            for (int i = 0; i < chips.size() && i < at.chips().size(); i++) {
                chip(at.chips().get(i), chips.get(i), i, i == active);
            }
        });
    }

    private void chip(Box box, Chip chip, int index, boolean active) {
        boolean hot = f.over(box);
        boolean normal = chip.state() == ConsoleState.NORMAL;
        int colour = normal ? chip.accent() : stateRgb(chip.state());
        ConsoleState before = chipStates.put(index, chip.state());
        if (before != null && before != chip.state() && !normal && severity(chip.state()) > severity(before)) {
            chipWorse.put(index, f.nowMs);
        }
        int top = BridgeGlass.blend(active ? 0x103450 : 0x0A1E2C, colour, hot ? .16 : .04);
        g.paint(box.x(), box.y(), box.w(), box.h(), 4, BridgeGlass.blend(0x2F5F7C, chip.accent(), active ? .9 : .35),
                top, active ? 0x0A2336 : 0x050F18, .94, active ? 1 : hot ? .8 : .5, .8);
        g.fill(box.x(), box.y() + 3 * k, 2 * k, box.h() - 6 * k, colour, 1);
        Long worse = chipWorse.get(index);
        if (worse != null && f.nowMs - worse < WORSE_MS) {
            double t = (f.nowMs - worse) / WORSE_MS;
            g.p.additive();
            g.fill(box.x() + k, box.y() + k, box.w() - 2 * k, box.h() - 2 * k, colour,
                    f.config.flashReduced() ? .14 * (1 - t) : .34 * (1 - t) * (.6 + .4 * Math.cos(t * 12)));
            g.p.normal();
        }

        double tall = box.h() / k;
        boolean detail = tall >= 33;
        double size = tall >= 29 ? 1.5 : 1;
        double radius = Math.min(10, (tall - (detail ? 15 : 6)) * .5);
        double ringX = box.right() - (radius + 5) * k;
        double ringY = box.y() + (detail ? 3.5 + radius : tall * .5) * k;
        double x = box.x() + 6 * k;
        double room = ringX - (radius + 3) * k - x;
        double first = detail ? 5.5 : tall >= 24 ? 7 : tall * .3;
        g.text(plain(chip.name()).toUpperCase(Locale.ROOT), x, box.y() + first * k, room, LABEL);
        g.print(plain(chip.value()), x, box.y() + (detail ? (tall + .5) * .5 : tall - (size > 1 ? 9.5 : 7)) * k, room,
                detail && tall < 36 ? 1.25 : size,
                normal ? VALUE : colour, 0);
        if (detail) {
            g.text(plain(chip.detail()), x, box.bottom() - 5 * k, box.right() - 4 * k - x, LABEL);
        }
        g.p.ring(ringX, ringY, radius * k, TRACK, 1, 2.4 * k);
        if (chip.permille() > 0) {
            double start = -Math.PI / 2;
            g.p.additive();
            g.p.arc(ringX, ringY, radius * k, start, start + 2 * Math.PI * Math.min(1_000, chip.permille()) / 1_000.0,
                    colour, 1, 2.6 * k);
            g.p.normal();
        }
    }

    /**
     * The page's card, as far as its words; {@link Card} lays its rows out under them.
     *
     * @param title the page
     * @param hint what it is about
     * @param accent its colour
     * @param body the rows
     */
    void card(Component title, Component hint, int accent, java.util.function.Consumer<Card> body) {
        if (at.card().isEmpty()) {
            return;
        }
        Box box = at.card().get();
        draw(() -> {
            g.panel(box, GOLD);
            Card card = new Card(box);
            g.print(plain(title).toUpperCase(Locale.ROOT), card.x, card.y + 5 * k, card.width, 1.5, accent, 0);
            card.y += 14 * k;
            for (String line : wrap(plain(hint), card.width / k)) {
                g.text(line, card.x, card.y + 3.5 * k, card.width, BridgeGlass.INK);
                card.y += 9.5 * k;
            }
            card.y += 3 * k;
            body.accept(card);
            card.more();
            g.sweep(box);
        });
    }

    /** The rows of a card, from the top down. What does not fit is counted at the foot, never dropped in silence. */
    final class Card {

        private final double x;
        private final double width;
        private final double bottom;
        private double y;
        private int row;
        private int lost;

        private Card(Box box) {
            x = box.x() + 7 * k;
            width = box.w() - 14 * k;
            y = box.y() + 7 * k;
            bottom = box.bottom() - 7 * k;
        }

        private boolean room(double height) {
            if (lost > 0 || y + height > bottom) {
                lost++;
                return false;
            }
            return true;
        }

        private void row(Runnable body) {
            g.row(row++);
            body.run();
            g.endRow();
        }

        private void more() {
            if (lost > 0) {
                Component words = Component.translatable("voidcraft.captain.holo.more", lost);
                g.fill(x, bottom - 4 * k, width, 10 * k, 0x050D15, 1);
                g.right(plain(words).toUpperCase(Locale.ROOT), x + width, bottom + k, width, BridgeGlass.DIM);
            }
        }

        /**
         * A heading with a rule under it.
         *
         * @param words the heading
         */
        void heading(Component words) {
            if (!room(21 * k)) {
                return;
            }
            row(() -> {
                g.text(plain(words).toUpperCase(Locale.ROOT), x, y + 4 * k, width, GOLD);
                g.fill(x, y + 9.5 * k, width, .6 * k, GOLD, .4);
            });
            y += 13 * k;
        }

        /**
         * Sections as the display's presentation builds them: words with their state's square, figures with their bar.
         *
         * @param sections the sections
         * @param normal the colour of a bar with nothing wrong
         */
        void sections(List<Section> sections, int normal) {
            int bars = 0;
            double words = 0;
            for (Section section : sections) {
                words += 17;
                for (Row row : section.rows()) {
                    if (row instanceof BarRow) {
                        bars++;
                    } else {
                        words += 10;
                    }
                }
            }
            double left = bars == 0 ? 0 : ((bottom - y) / k - words) / bars;
            double tall = Math.max(11.5, Math.min(16, left));
            for (Section section : sections) {
                heading(TacticalConsolePanel.componentOf(section.title()));
                for (Row row : section.rows()) {
                    if (row instanceof TextRow text) {
                        line(TacticalConsolePanel.componentOf(text.text()), textRgb(text.state()));
                    } else if (row instanceof BarRow bar) {
                        bar(TacticalConsolePanel.componentOf(bar.label()), bar.permille(), bar.state(), normal, tall);
                    }
                }
                y += 4 * k;
            }
        }

        /**
         * A line of words behind a square of their colour, on a second line when one is too short for them.
         *
         * @param text the words
         * @param rgb their colour
         */
        void line(Component text, int rgb) {
            List<String> lines = wrap(plain(text), (width / k - 7) / .9);
            if (!room(lines.size() * 9.5 * k)) {
                return;
            }
            row(() -> {
                g.fill(x, y + 2.5 * k, 3 * k, 3 * k, rgb, 1);
                for (int i = 0; i < lines.size(); i++) {
                    g.text(lines.get(i), x + 7 * k, y + (4 + 9.5 * i) * k, width - 7 * k, rgb);
                }
            });
            y += (lines.size() * 9.5 + .5) * k;
        }

        private void bar(Component label, int permille, ConsoleState state, int normal, double tall) {
            if (!room((tall - 1) * k)) {
                return;
            }
            row(() -> {
                g.text(plain(label), x, y + 4 * k, width, textRgb(state));
                g.meter(x, y + 8.6 * k, width, (tall > 13 ? 2.4 : 1.8) * k, permille * .001,
                        state == ConsoleState.NORMAL ? normal : stateRgb(state));
            });
            y += tall * k;
        }

        /**
         * What every station reports, a plate each.
         *
         * @param stations the stations
         */
        void stations(List<Station> stations) {
            if (stations.isEmpty()) {
                return;
            }
            heading(Component.translatable("voidcraft.captain.holo.stations"));
            double tall = Math.max(13, Math.min(22, (bottom - y) / k / stations.size() - 2));
            for (Station station : stations) {
                if (!room(tall * k)) {
                    continue;
                }
                row(() -> {
                    int rgb = textRgb(station.state());
                    int edge = station.state() == ConsoleState.NORMAL ? 0x2F7F9C : rgb;
                    g.paint(x, y, width, tall * k, 4, edge, 0x123140, 0x081722, .96, .55, .8);
                    String name = plain(station.name()).toUpperCase(Locale.ROOT);
                    double used = (BridgeGlass.length(name) + 17) * k;
                    // The seat's own word goes under the name where the plate is tall enough for both.
                    boolean both = tall >= 20;
                    double middle = y + tall * (both ? .34 : .5) * k;
                    int mark = station.seat() == Seat.SUSPENDED ? stateRgb(ConsoleState.WARNING) : PALE_GOLD;
                    if (station.seat() == Seat.EMPTY) {
                        g.p.ring(x + 7 * k, middle, 2 * k, BridgeGlass.DIM, .9, .7 * k);
                    } else if (station.seat() != Seat.UNKNOWN) {
                        g.fill(x + 5 * k, middle - 2 * k, 4 * k, 4 * k, mark, 1);
                    }
                    g.text(name, x + 12 * k, middle, width * .6, PALE_GOLD);
                    if (both) {
                        g.print(plain(station.crew()), x + 12 * k, y + tall * .74 * k, width * .5, .8,
                                station.seat() == Seat.SUSPENDED ? mark : BridgeGlass.DIM, 0);
                    }
                    g.right(plain(station.value()), x + width - 5 * k, y + tall * .5 * k,
                            Math.max(20 * k, width - used - 5 * k), rgb);
                });
                y += (tall + 2) * k;
            }
            y += 3 * k;
        }

        /**
         * The shield seen from above, the bow up: an arc a side face, the top and the belly as the rings inside.
         *
         * @param faces the faces the ship has
         * @param rows how many rows of words must still fit under it
         */
        void plan(EnumMap<ShieldRegion, Face> faces, int rows) {
            double free = (bottom - y) / k - rows * 11.5 - 18;
            double radius = Math.min(30, (free - 33) * .5);
            if (faces.isEmpty() || radius < 13) {
                return;
            }
            double cx = x + width * .34;
            double cy = y + (radius + 15) * k;
            row(() -> {
                g.p.outline(new double[] {cx, cy - radius * .62 * k, cx - radius * .24 * k, cy + radius * .5 * k,
                        cx + radius * .24 * k, cy + radius * .5 * k}, 3, 0xA0C0E0, .6, .7 * k);
                faces.forEach((region, face) -> {
                    var axis = region.outwardAxis();
                    String words = face.holding() ? Integer.toString(face.permille() / 10)
                            : plain(Component.translatable("voidcraft.captain.holo.face_down"));
                    if (axis.y() != 0) {
                        boolean over = region == ShieldRegion.DORSAL;
                        g.p.ring(cx, cy, radius * (over ? .36 : .2) * k, face.rgb(),
                                face.holding() ? .3 + .7 * face.permille() / 1_000.0 : 1, 1.6 * k);
                        Component name = Component.translatable("voidcraft.captain.holo.plan."
                                + (over ? "dorsal" : "ventral"), words);
                        g.text(plain(name).toUpperCase(Locale.ROOT), cx + (radius + 27) * k,
                                cy + (over ? -6 : 6) * k, x + width - cx - (radius + 27) * k, face.rgb());
                        return;
                    }
                    double middle = Math.atan2(-axis.z(), -axis.x());
                    double spread = Math.toRadians(38);
                    g.p.arc(cx, cy, radius * k, middle - spread, middle + spread, face.rgb(), .28, 3.6 * k);
                    if (face.holding()) {
                        g.p.arc(cx, cy, radius * k, middle - spread,
                                middle - spread + 2 * spread * Math.min(1, face.permille() / 1_000.0), face.rgb(), 1,
                                3.6 * k);
                    }
                    g.print(words, cx + Math.cos(middle) * (radius + 14) * k, cy + Math.sin(middle) * (radius + 10) * k,
                            24 * k, 1, face.rgb(), 1);
                });
            });
            y += (2 * radius + 33) * k;
        }

        /** A gap before what follows. */
        void gap() {
            y += 3 * k;
        }
    }

    /**
     * The two things the Captain does from here whatever page is open.
     *
     * @param drones the drone bay's words
     * @param authorize the transport authority's words
     */
    void actions(Component drones, Component authorize) {
        draw(() -> {
            Box left = at.drones();
            plate(left.x(), left.y(), left.w(), left.h(), plain(drones).toUpperCase(Locale.ROOT), DRONES, f.over(left));
            Box right = at.authorize();
            plate(right.x(), right.y(), right.w(), right.h(), plain(authorize).toUpperCase(Locale.ROOT), AUTHORIZE,
                    f.over(right));
        });
    }

    private void plate(double x, double y, double w, double h, String words, int rgb, boolean hot) {
        g.paint(x, y, w, h, 3, rgb, BridgeGlass.blend(0x0A141C, rgb, hot ? .34 : .2),
                BridgeGlass.blend(0x060C12, rgb, hot ? .2 : .1), .96, hot ? 1 : .85, .8);
        g.print(words, x + w * .5, y + h * .5, w - 6 * k, 1, BridgeGlass.blend(rgb, BridgeGlass.WHITE, .25), 1);
    }

    /**
     * The keys along the foot.
     *
     * @param caps what presses each, by {@link Key}
     * @param live whether each does anything now
     * @param lit whether each is on
     */
    void foot(List<String> caps, java.util.function.Predicate<Key> live, java.util.function.Predicate<Key> lit) {
        draw(() -> {
            g.panel(at.foot(), GOLD);
            Key[] keys = Key.values();
            double longest = 1;
            double narrowest = Double.MAX_VALUE;
            List<String> names = new ArrayList<>();
            for (Key key : keys) {
                names.add(plain(Component.translatable("voidcraft.captain.holo.key."
                        + key.name().toLowerCase(Locale.ROOT))).toUpperCase(Locale.ROOT));
                longest = Math.max(longest, capped(caps.get(key.ordinal()), names.get(key.ordinal())));
                narrowest = Math.min(narrowest, at.key(key).w());
            }
            double size = shared((narrowest - 5 * k) / longest);
            for (Key key : keys) {
                int i = key.ordinal();
                key(at.key(key), caps.get(i), names.get(i), size,
                        key == Key.FULL_VIEW || key == Key.CLASSIC ? BridgeGlass.CYAN : GOLD, lit.test(key),
                        live.test(key));
            }
        });
    }

    /**
     * @param lines how many lines
     * @return how much of the stage's foot they take, dots
     */
    static double footDots(int lines) {
        return lines == 0 ? 0 : 2 + lines * 10;
    }

    /**
     * @param lines how many lines
     * @return how much of its head they take, dots
     */
    static double headDots(int lines) {
        return lines == 0 ? 0 : 2 + lines * 14;
    }

    /**
     * Words over the ship: the hull's own note and the open deck along the bottom of the stage.
     *
     * @param lines the lines, the lowest last
     */
    void stageFoot(List<Line> lines) {
        draw(() -> {
            double y = at.stage().bottom() - 5 * k - (lines.size() - 1) * 10 * k;
            for (Line line : lines) {
                String words = plain(line.text());
                double middle = at.stage().x() + at.stage().w() * .5;
                double wide = Math.min(at.stage().w(), (BridgeGlass.length(words) + 8) * k);
                g.fill(middle - wide * .5, y - 5 * k, wide, 10 * k, BACK, .72);
                g.print(words, middle, y, at.stage().w() - 8 * k, 1, line.rgb(), 1);
                y += 10 * k;
            }
        });
    }

    /**
     * What the ship is flying through and what her drive is doing, at the top of the stage.
     *
     * @param lines the lines, the first on top
     */
    void stageHead(List<Line> lines) {
        draw(() -> {
            double y = at.stage().y() + 2 * k;
            for (Line line : lines) {
                String words = plain(line.text());
                double wide = Math.min(at.stage().w() * .8, (BridgeGlass.length(words) + 7) * k);
                plate(at.stage().right() - wide, y, wide, 12 * k, words, line.rgb(), false);
                y += 14 * k;
            }
        });
    }

    /**
     * Words in the middle of the stage, where there is no ship to show.
     *
     * @param text the words
     * @param rgb their colour
     */
    void centred(Component text, int rgb) {
        draw(() -> g.print(plain(text).toUpperCase(Locale.ROOT), at.table().x() + at.table().w() * .5,
                at.table().y() + at.table().h() * .5, at.table().w() * .8, 1.5, rgb, 1));
    }

    /** A key with what presses it in a cap before its name. */
    private void key(Box box, String cap, String name, double size, int tint, boolean lit, boolean live) {
        g.button(box, tint, lit, live || lit);
        double unit = size * k;
        double capWidth = cap.isEmpty() ? 0 : (BridgeGlass.length(cap) + 3) * unit;
        double wide = capped(cap, name) * unit;
        double x = box.x() + (box.w() - wide) * .5;
        double y = box.y() + box.h() * .5;
        double before = f.pen.alpha;
        f.pen.alpha *= live || lit ? 1 : .45;
        if (!cap.isEmpty()) {
            g.fill(x, y - 5 * unit, capWidth, 10 * unit, 0x02070B, .75);
            g.p.outline(new double[] {x, y - 5 * unit, x + capWidth, y - 5 * unit, x + capWidth, y + 5 * unit, x,
                y + 5 * unit}, 4, tint, .6, .7 * k);
            g.print(cap, x + 2 * unit, y, capWidth, size, BridgeGlass.blend(tint, BridgeGlass.WHITE, .35), 0);
            x += capWidth + 3 * unit;
        }
        g.print(name, x, y, box.w(), size, lit ? BridgeGlass.WHITE : BridgeGlass.blend(BridgeGlass.INK, tint, .12), 0);
        f.pen.alpha = before;
    }

    private static double capped(String cap, String name) {
        return BridgeGlass.length(name) - 1 + (cap.isEmpty() ? 0 : BridgeGlass.length(cap) + 6);
    }

    /** One size for a whole row of keys, so no name is cut and none stands out: whole pixels when it must shrink. */
    private double shared(double unit) {
        if (unit >= k) {
            return 1;
        }
        double real = at.window().unit();
        double whole = Math.floor(unit * real) / real;
        return Math.max(SMALLEST, (whole >= .72 * unit ? whole : unit) / k);
    }

    private int stateRgb(ConsoleState state) {
        return ConsolePalette.stateArgb(state, f.config) & 0xFFFFFF;
    }

    private int textRgb(ConsoleState state) {
        return state == ConsoleState.NORMAL ? VALUE : stateRgb(state);
    }

    private static int severity(ConsoleState state) {
        return switch (state) {
            case CRITICAL -> 2;
            case WARNING -> 1;
            default -> 0;
        };
    }

    /** Words the block lettering has every letter of. */
    static String plain(Component text) {
        String words = text.getString();
        StringBuilder plain = new StringBuilder(words.length());
        for (int i = 0; i < words.length(); i++) {
            char c = words.charAt(i);
            switch (c) {
                case '\u00b7', '\u2022', '\u2013', '\u2014', '\u2212' -> plain.append('-');
                case '\u2018', '\u2019' -> plain.append('\'');
                case '\u2026' -> plain.append("...");
                case '\u00b0' -> plain.append(" deg");
                case '\u00d7' -> plain.append('x');
                case '\u00a0' -> plain.append(' ');
                case '\u00b2', '\u2082' -> plain.append('2');
                case '\u00b3' -> plain.append('3');
                default -> plain.append(c);
            }
        }
        return plain.toString();
    }

    /** Breaks words into lines no wider than some dots; a single word too long for a line keeps one to itself. */
    static List<String> wrap(String words, double dots) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : words.split(" ")) {
            if (line.length() > 0 && BridgeGlass.length(line + " " + word) > dots) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(word);
        }
        lines.add(line.toString());
        return lines;
    }
}
