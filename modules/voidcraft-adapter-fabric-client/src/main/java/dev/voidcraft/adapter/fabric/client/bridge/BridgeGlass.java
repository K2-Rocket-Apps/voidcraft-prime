package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import net.minecraft.network.chat.Component;

/** Tactical's cut glass and bitmap lettering. Geometry and hit regions share layout units. */
final class BridgeGlass {
    static final int CYAN = 0x4fe3ff, INK = 0xcff6ff, DIM = 0x6fa6ba, GOLD = 0xffb347,
            RED = 0xff4b57, GREEN = 0x62f59a, VIOLET = 0xb792ff, WHITE = 0xffffff, DARK = 0x061019;
    static final int[] SYSTEM = {0xff4b5c, 0x45c8ff, 0xffd24a, 0xff9a3c, 0xb487ff, 0xb6f06c, 0xff9fd0, 0x62e596};
    static final int[] BUS = {0x35e6cf, 0xff7fc2, 0x86aaff, 0xf5b93a, 0xb9ee5f, 0xd2a5ff, CYAN, RED};
    // Eight rows of five pixels, then advance minus one. Printable ASCII, starting with space.
    private static final String DOTS =
            "000000003GGGGG0G01KK0000003AAVAVAA054FGE1U405HI2489H05CICDIID05GG000000148GGG8403G84448G03"
            + "0K8K000030044V440500000GGG1000V0000500000GG01112448G05EHJLPHE054C4444V05EH168HV05EH161HE05"
            + "36AIV1105VGU11HE0568GUHHE05VH1244405EHHEHHE05EHHF12C050GG00GG010GG00GGG1248G8420400V00V005"
            + "G84248G04EH1240405EH1240405EHVHHHH05UHUHHHU05EHGGGHE05UHHHHHU05VGSGGGV05VGSGGGG05FGJHHHE05"
            + "HHVHHHH05S88888S0311111HE05HISIHHH05GGGGGGV05HRLHHHH05HPLJHHH05EHHHHHE05UHUGGGG05EHHHHID05"
            + "UHUHHHH05FGE11HE05V44444405HHHHHHE05HHHHAA405HHHHLRH05HA4AHHH05HA4444405V1248GV05SGGGGGS03"
            + "GG8442105S44444S034AH0000050000000V5G8000000200E1FHF05GGMPHHU0500EHGHE0511DJHHF0500EHVGF05"
            + "68S88880400FHHF1U5GGMPHHH05G0GGGGG0110111HHE5GGIKOKI04GGGGGG80200QLLHH0500UHHHH0500EHHHE05"
            + "00MPHUGG500DJHF11500MPGGG0500FGE1U058S888840300HHHHF0500HHHA40500HHLLF0500HA4AH0500HHHF1U5"
            + "00V248V0548G888403GGGGGGG01G88488G030009I0005";

    final TacticalHoloFrame f;
    final HoloPen p;
    final int w, h;
    final Box table, rail;
    final Rail side;
    final double tableWidth;
    final double k;
    final double time;
    double entering;
    private final KeyMotion keys;

    /** Retain only keys drawn last frame. Contact labels can move to a new box on every frame. */
    static final class KeyMotion {
        private final java.util.Map<Box, State> states = new java.util.HashMap<>();
        private long frame, now, animationMs;
        private Box held;

        private static final class State {
            long seen, at, clicked = Long.MIN_VALUE / 2;
            double on, hover, press, velocity;
        }

        // Deck.spring uses two half steps for each rendered frame.
        double slide(Box pair, boolean second, boolean reduced) {
            return slide(pair, second ? 1 : 0, reduced);
        }

        double slide(Box pair, int destination, boolean reduced) {
            if (destination < 0) {
                states.remove(pair);
                return -1;
            }
            var state = states.computeIfAbsent(pair, unused -> new State());
            if (state.seen == 0 || reduced) {
                state.on = destination;
                state.velocity = 0;
            } else {
                double h = Math.min(100, Math.max(0, now - state.at)) * .0005;
                for (int i = 0; i < 2; i++) {
                    state.velocity += ((destination - state.on) * 300 - state.velocity * 26) * h;
                    state.on += state.velocity * h;
                }
            }
            state.seen = frame;
            state.at = now;
            return state.on;
        }

        long begin(long millis) {
            states.values().removeIf(state -> state.seen != frame);
            // Limit one display step to the demo's 100 ms, even when compiling the first frame.
            if (frame != 0) {
                animationMs += Math.min(100, Math.max(0, millis - now));
            }
            frame++;
            now = millis;
            return animationMs;
        }

        void press(Box box, long when) {
            held = box;
            State state = states.get(box);
            if (state != null) {
                state.clicked = when;
                state.press = Math.max(.55, state.press);
            }
        }

        void release() {
            held = null;
        }

        private State step(Box b, boolean on, boolean hot, boolean still) {
            var state = states.computeIfAbsent(b, unused -> new State());
            double dt = state.seen == 0 || still ? 10 : Math.max(0, (now - state.at) * .001);
            boolean down = b.equals(held);
            state.on += ((on ? 1 : 0) - state.on) * (1 - Math.exp(-16 * dt));
            state.hover += ((hot ? 1 : 0) - state.hover) * (1 - Math.exp(-14 * dt));
            state.press += ((down ? 1 : 0) - state.press) * (1 - Math.exp(-(down ? 60 : 12) * dt));
            state.at = now;
            state.seen = frame;
            return state;
        }
    }

    static double rowProgress(double seconds, int index) {
        return out((seconds - .03 - index * .045) / .30);
    }

    static double sweepProgress(double seconds, boolean still, boolean quiet) {
        return still || quiet || seconds < 0 || seconds >= .38 ? -1 : seconds / .38;
    }

    private double rowOffset;

    /** Deck.in moves an entire group, including icons, charge bars and labels, on the same frame. */
    void row(int index) {
        double amount = rowProgress(entering, index);
        moveRow(16 * k * (1 - amount), amount);
    }

    void endRow() {
        moveRow(0, 1);
    }

    private void moveRow(double offset, double opacity) {
        if (rowOffset != offset) {
            p.shift(0, offset - rowOffset);
            rowOffset = offset;
        }
        p.alpha = opacity;
    }

    void sweep(Box bounds) {
        double q = sweepProgress(entering, f.config.motionReduced(), f.config.flashReduced());
        if (q < 0) {
            return;
        }
        double y = bounds.y() + bounds.h() * out(q);
        double strength = .26 * (1 - q);
        p.additive();
        p.shade(bounds.x(), y - 26 * k, bounds.right(), y, CYAN, 0, 0, strength, strength);
        fill(bounds.x(), y, bounds.w(), k, WHITE, .8 * (1 - q));
        p.normal();
    }

    BridgeGlass(TacticalHoloFrame frame, KeyMotion motion) {
        keys = motion;
        frame.displayMs = keys.begin(frame.nowMs);
        f = frame;
        p = f.pen;
        w = f.layout.width();
        h = f.layout.height();
        double px = frame.layout.unit();
        double possible = Math.min(w * px / 600, h * px / 280);
        double whole = Math.floor(possible + .02);
        k = w <= h * 1.12 || possible < 1.34 ? Math.min(w / 600.0, h / 325.0)
                : (possible / whole > 1.32 ? possible : whole) / px;
        time = f.config.motionReduced() ? 0 : f.displayMs * .001;
        f.boot = f.config.motionReduced() ? 1 : Math.min(1, time / 1.15);
        double slide = 44 * k * (1 - out((f.boot - .35) / .55));
        side = Rail.place(w, h, k, slide);
        rail = side.panel().bounds();
        int top = u(22);
        tableWidth = side.panel().x() - slide - 4 * k;
        table = new Box(0, top, (int) Math.round(tableWidth), h - top - u(h >= u(330) ? 44 : 30));
    }

    /** Desk.place, Deck.say and Tac.keys share the same logical panel origin. */
    record Rail(KeyRect panel, double k) {
        static Rail place(double width, double height, double k, double slide) {
            double w = Math.max(224, Math.min(290, Math.floor(width / k * .365))) * k;
            double footer = height / k >= 330 ? 44 : 30;
            return new Rail(new KeyRect(width - w - 4 * k + slide, 26 * k, w, height - (30 + footer) * k), k);
        }

        double x() {
            return panel.x() + 4 * k;
        }

        double width() {
            return panel.w() - 8 * k;
        }

        double titleCentre(double size) {
            return panel.y() + (7 + (size > 1 ? -1 : 1) + size * 3.5) * k;
        }

        double hintCentre() {
            return panel.y() + 23 * k;
        }

        double controls() {
            return panel.y() + 30 * k;
        }

        KeyRect targetTab(int i) {
            double width = (width() - 8 * k) / 5;
            return new KeyRect(x() + i * (width + 2 * k), controls(), width, 21 * k);
        }

        KeyRect tile(int i, int columns, double height) {
            double pitch = (width() + 3 * k) / columns;
            return new KeyRect(x() + i % columns * pitch, controls() + i / columns * (height + 3) * k,
                    pitch - 3 * k, height * k);
        }

        KeyRect contact(int index, double height) {
            return actionRow(index * (height + 2), height);
        }

        KeyRect actionRow(double offset, double height) {
            return new KeyRect(x(), controls() + offset * k, width(), height * k);
        }
    }

    static double out(double t) {
        double remaining = 1 - Math.max(0, Math.min(1, t));
        return 1 - remaining * remaining * remaining;
    }

    static double readoutRow(double age, int index, boolean still) {
        return still ? 1 : out((age - .18 - index * .035) / .25);
    }

    void readoutFrame(Box box, double hover, boolean expanded) {
        double x = box.x(), y = box.y(), w = box.w(), h = box.h();
        int ink = blend(CYAN, WHITE, .25);
        p.additive();
        p.outline(new double[] {x + 5 * k, y - 2 * k, x + w + 2 * k, y - 2 * k, x + w + 2 * k, y + h - 5 * k,
                x + w - 5 * k, y + h + 2 * k, x - 2 * k, y + h + 2 * k, x - 2 * k, y + 5 * k}, 6, CYAN, .16, 2 * k);
        p.normal();
        paint(x, y, w, h, 5, blend(0x2f7f9c, CYAN, .6), blend(0x071722, CYAN, .07), 0x03080c, .91, .75, .8);
        double b = Math.min(10 * k, h / 3);
        for (int i = 0; i < 4; i++) {
            double dx = i % 2 == 0 ? 1 : -1, dy = i < 2 ? 1 : -1;
            double cx = dx > 0 ? x - k : x + w + k, cy = dy > 0 ? y - k : y + h + k;
            p.line(cx, cy, cx + dx * b, cy, ink, 1, 1.4 * k);
            p.line(cx, cy, cx, cy + dy * b, ink, 1, 1.4 * k);
        }
        double bright = .4 + .15 * hover;
        p.shade(x + k, y + k, x + w - k, y + 16 * k, CYAN, bright, .05, .05, bright);
        fill(x + k, y + 16 * k, w - 2 * k, .7 * k, CYAN, .65);
        fill(x + w - 14 * k, y + 7 * k, 8 * k, 2 * k, ink, .9);
        if (!expanded) {
            fill(x + w - 11 * k, y + 4 * k, 2 * k, 8 * k, ink, .9);
        }
    }

    /** Plot.readout lays out its rows at full height while the glass opens in front of them. */
    final class Readout {
        private final Box box;
        private final double age, alpha, width;
        private double rowX, y;
        private int index;

        Readout(Box box, double age) {
            this.box = box;
            this.age = age;
            alpha = p.alpha;
            width = box.w() - 14 * k;
            y = box.y() + 21 * k;
        }

        private double left() {
            double amount = readoutRow(age, index++, f.config.motionReduced());
            p.alpha = alpha * amount;
            rowX = box.x() + (7 - (1 - amount) * 8) * k;
            return rowX;
        }

        void heading(String title) {
            double x = left();
            fill(x - 4 * k, y + 3 * k, 2 * k, 6 * k, CYAN, .9);
            text(title, x, y + 5.5 * k, width, blend(CYAN, WHITE, .35));
            double start = (length(title) + 5) * k;
            fill(x + start, y + 5.5 * k, Math.max(0, width - start), .6 * k, CYAN, .4);
            y += 15 * k;
        }

        void value(String name, String value, int tint) {
            double x = left();
            text(name, x, y + 3.5 * k, width, DIM);
            right(value, box.right() - 7 * k, y + 3.5 * k, Math.max(20 * k, width - (length(name) + 8) * k), tint);
            y += 11 * k;
        }

        void charge(long percent) {
            if (percent >= 0) {
                meter(rowX, y - k, width, 2.5 * k, percent * .01, percent == 0 ? RED : 0x45c8ff);
            }
            y += 5 * k;
        }
    }

    void meter(double x, double y, double w, double h, double value, int tint) {
        double span = w * Math.min(1, value);
        fill(x, y, w, h, 0x02070b, .75);
        fill(x, y, w, h, tint, .14);
        if (span > .2 * k) {
            fill(x, y, span, h, tint, .9);
            p.shade(x, y, x + span, y + h, WHITE, .35, .35, 0, 0);
            p.additive();
            fill(x + span - k, y - .5 * k, 1.4 * k, h + k, blend(tint, WHITE, .6), .8);
            p.normal();
        }
    }

    int u(double value) {
        return (int) Math.round(k * value);
    }

    void pass(BridgePrograms which) {
        p.program(f, which);
        if (which == BridgePrograms.GLASS || which == BridgePrograms.FIELD || which == BridgePrograms.SIGNAL
                || which == BridgePrograms.HULL || which == BridgePrograms.PARTS) {
            p.normal();
        } else {
            p.additive();
        }
    }

    void fill(double x, double y, double width, double height, int rgb, double alpha) {
        if (width > 0 && height > 0) {
            p.rect(x, y, x + width, y + height, rgb, alpha);
        }
    }

    private static int glyph(char c) {
        // Minecraft localizes stacked alerts with a multiplication sign. Desk.notes uses a lowercase x.
        if (c == '\u00d7') {
            c = 'x';
        }
        return (c >= 32 && c <= 126 ? c - 32 : 31) * 9;
    }

    record Stroke(int x, int y, int width, int height) {}

    private static final Stroke[][] FONT = buildFont();

    // Merge common vertical stems once. The shadow and foreground then use the same non-overlapping rectangles.
    private static Stroke[][] buildFont() {
        var result = new Stroke[DOTS.length() / 9][];
        for (int i = 0; i < result.length; i++) {
            int[] rows = new int[8];
            for (int j = 0; j < rows.length; j++) {
                rows[j] = Character.digit(DOTS.charAt(9 * i + j), 32);
            }
            var strokes = new java.util.ArrayList<Stroke>();
            for (int y = 0; y < rows.length; y++) {
                for (int x = 0; x < 5; x++) {
                    if ((rows[y] & (16 >> x)) == 0) {
                        continue;
                    }
                    int end = x + 1;
                    while (end < 5 && (rows[y] & (16 >> end)) != 0) {
                        end++;
                    }
                    int mask = ((1 << (end - x)) - 1) << (5 - end);
                    int bottom = y;
                    int run = mask | (mask << 1) | (mask >> 1);
                    while (bottom < rows.length && (rows[bottom] & run) == mask) {
                        rows[bottom++] &= ~mask;
                    }
                    strokes.add(new Stroke(x, y, end - x, bottom - y));
                }
            }
            result[i] = strokes.toArray(Stroke[]::new);
        }
        return result;
    }

    static Stroke[] strokes(char letter) {
        return FONT[glyph(letter) / 9];
    }

    static int advance(char c) {
        return DOTS.charAt(glyph(c) + 8) - '0' + 1;
    }

    static int length(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            n += advance(s.charAt(i));
        }
        return n;
    }

    void print(String s, double x, double y, double max, double size, int colour, int align) {
        if (s.isEmpty() || max < 2) {
            return;
        }
        int n = length(s);
        double unit = Math.min(size * k, max / n);
        x -= align * n * unit * .5;
        y -= unit * 3.5;
        lettering(s, x + unit * .8, y + unit * .8, unit, 0, .6);
        lettering(s, x, y, unit, colour, 1);
    }

    private void lettering(String s, double x, double y, double unit, int colour, double alpha) {
        for (int i = 0; i < s.length(); i++) {
            for (Stroke stroke : strokes(s.charAt(i))) {
                fill(x + unit * stroke.x, y + unit * stroke.y,
                        unit * stroke.width, unit * stroke.height, colour, alpha);
            }
            x += unit * advance(s.charAt(i));
        }
    }

    void text(String s, double x, double y, double max, int rgb) {
        print(s, x, y, max, 1, rgb, 0);
    }

    void right(String s, double x, double y, double max, int rgb) {
        print(s, x, y, max, 1, rgb, 2);
    }

    static int blend(int base, int tint, double amount) {
        int rgb = 0;
        for (int i = 0; i < 24; i += 8) {
            double from = base >> i & 255;
            rgb |= (int) Math.round(from + ((tint >> i & 255) - from) * amount) << i;
        }
        return rgb;
    }

    // The demo cuts the upper left and lower right. A single slope crosses the entire plate.
    void surface(Box b, int edge, int top, int bottom, double opacity, double strength, boolean panel) {
        double x = b.x(), y = b.y(), w = b.w(), h = b.h();
        paint(x, y, w, h, panel ? 5 : 4, edge, top, bottom, opacity, strength, panel ? .7 : .85);
    }

    void paint(double x, double y, double w, double h, double corner, int edge, int top, int bottom,
            double opacity, double strength, double width) {
        double c = Math.min(k * corner, Math.min(w, h) / 2);
        plate(x, y, w, h, c, top, opacity, bottom, opacity);
        rim(x, y, w, h, c, edge, strength, k * width);
    }

    private void plate(double x, double y, double w, double h, double cut, int top, double start,
            int bottom, double end) {
        p.normal();
        if (w <= 0 || h <= 0) {
            return;
        }
        double t = cut / h;
        int upper = p.colour(blend(top, bottom, t), start + (end - start) * t);
        int lower = p.colour(blend(top, bottom, 1 - t), end + (start - end) * t);
        p.band(x + cut, x + w, y, p.colour(top, start), x, x + w, y + cut, upper);
        p.band(x, x + w, y + cut, upper, x, x + w, y + h - cut, lower);
        p.band(x, x + w, y + h - cut, lower, x, x + w - cut, y + h, p.colour(bottom, end));
    }

    void rim(double x, double y, double w, double h, double c, int colour, double opacity, double width) {
        if (opacity <= 0) {
            return;
        }
        double i = width / 2;
        double right = x + w - i, bottom = y + h - i;
        x += i;
        y += i;
        fill(x + c, y - i, w - c - i, width, colour, opacity);
        fill(right - i, y, width, h - c - width, colour, opacity);
        stroke(right, bottom - c, right - c, bottom, width, colour, opacity);
        fill(x - i, bottom - i, w - c - i, width, colour, opacity);
        fill(x - i, y + c, width, h - c - width, colour, opacity);
        stroke(x, y + c, x + c, y, width, colour, opacity);
    }

    /** Ink.beam measures both the core and its two fading wings in desk units. */
    void beam(double x, double y, double u, double v, double width, int tint, double alpha) {
        double length = Math.hypot(u - x, v - y);
        if (length < .000001 * k || alpha <= 0) {
            return;
        }
        double nx = (y - v) / length, ny = (u - x) / length;
        double radius = (width * 3.2 + 1) * k;
        int centre = p.colour(tint, alpha * .34), edge = p.colour(tint, 0);
        p.feather(x, y, u, v, nx * radius, ny * radius, centre, edge);
        p.feather(x, y, u, v, -nx * radius, -ny * radius, centre, edge);
        double a = nx * width * k / 2, b = ny * width * k / 2;
        p.quad(x + a, y + b, u + a, v + b, u - a, v - b, x - a, y - b, tint, alpha);
    }

    void stroke(double x, double y, double u, double v, double width, int tint, double alpha) {
        double length = Math.hypot(u - x, v - y);
        if (length > .000001) {
            double a = (y - v) * width / (2 * length), b = (u - x) * width / (2 * length);
            p.quad(x + a, y + b, u + a, v + b, u - a, v - b, x - a, y - b, tint, alpha);
        }
    }

    private void glow(double x, double y, double w, double h, double size, double inset, int tint, double alpha) {
        p.additive();
        double d = size * k;
        p.shade(x - d, y - d, x + w + d, y + inset * k, tint, 0, 0, alpha, alpha);
        p.shade(x - d, y + h - inset * k, x + w + d, y + h + d, tint, alpha, alpha, 0, 0);
        p.normal();
    }

    void button(Box b, int tint, boolean selected, boolean live) {
        button(b, b.x(), b.y(), b.w(), b.h(), tint, selected, live);
    }

    void button(KeyRect key, int tint, boolean selected, boolean live) {
        button(key.bounds(), key.x(), key.y(), key.w(), key.h(), tint, selected, live);
    }

    private void button(Box b, double leftEdge, double topEdge, double width, double height,
            int tint, boolean selected, boolean live) {
        var s = keys.step(b, selected, f.over(b) && live, f.config.motionReduced());
        double pad = s.press * 1.1 * k;
        double x = leftEdge + pad, y = topEdge + pad;
        double w = width - 2 * pad, h = height - 2 * pad;
        int top = blend(0x123140, tint, .10 + .42 * s.on + .10 * s.hover);
        int bottom = blend(0x081722, tint, .03 + .26 * s.on + .06 * s.hover);
        if (s.on > .02) {
            glow(x, y, w, h, 3.5, 1, tint, .20 * s.on);
        }
        double lit = Math.max(s.on, s.press);
        int edge = blend(live ? 0x2f7f9c : 0x24424f, tint, .25 + .75 * Math.max(lit, s.hover * .6));
        paint(x, y, w, h, 4, edge, top, bottom, live ? .96 : .5, live ? .55 + .45 * lit : .5, .8);
        if (s.on > .02) {
            p.line(x + 4 * k, y + .6 * k, x + w, y + .6 * k, blend(tint, WHITE, .45), .9 * s.on, 1.2 * k);
        }
        double q = Math.max(0, (f.nowMs - s.clicked) / 420.);
        if (q < 1 && !f.config.motionReduced() && !f.config.flashReduced()) {
            p.additive();
            double right = x + w * (1 - Math.pow(1 - q, 3)), left = Math.max(x, right - w * .45);
            double step = (right - left) / 16;
            for (int i = 0; i < 16; i++) {
                double u = (i + .5) / 16;
                fill(left + step * i, y + k, step, h - 2 * k, blend(tint, WHITE, u), .42 * u * (1 - q));
            }
            double a = x - 3 * k * q, l = y - 3 * k * q, r = x + w + 3 * k * q, d = y + h + 3 * k * q;
            double c = 4 * k;
            p.outline(new double[] {a + c, l, r, l, r, d - c, r - c, d, a, d, a, l + c}, 6, tint, .7 * (1 - q), k);
            p.normal();
        }
    }

    void plate(Box b, int edge, double light, boolean lit) {
        double amount = Math.min(1, light / .36);
        int top = blend(0x123140, edge, lit ? Math.min(.82, .10 + light * 1.2) : light);
        int bot = blend(0x081722, edge, lit ? Math.min(.6, .03 + .26 * amount) : .33 * light);
        if (lit) {
            for (int i = 0; i < 4; i++) {
                fill(b.x(), b.y() - i, b.w(), 1, edge, .2 - .05 * i);
                fill(b.x(), b.bottom() + i, b.w(), 1, edge, .2 - .05 * i);
            }
        }
        surface(b, lit ? edge : blend(0x2f7f9c, edge, .25), top, bot, .96, lit ? 1 : .55, false);
        if (lit) {
            p.line(b.x() + u(4), b.y() + .6, b.right(), b.y() + .6,
                    blend(edge, WHITE, .45), .9, 1.2);
        }
    }

    void segment(Box pair, String first, String second, boolean right, int tint, Runnable a, Runnable b) {
        boolean live = a != null && b != null;
        selector(pair, new String[] {first, second}, right ? 1 : 0, tint, true, live ? a : null, live ? b : null);
    }

    // Guns.three uses the same spring as the targeting switches, without the lower glow.
    void selector(Box box, String[] names, int selected, int tint, boolean glow, Runnable... actions) {
        selector(new KeyRect(box.x(), box.y(), box.w(), box.h()), names, selected, tint, glow, actions);
    }

    void selector(KeyRect box, String[] names, int selected, int tint, boolean glow, Runnable... actions) {
        double x = box.x(), y = box.y(), w = box.w() / (double) names.length, h = box.h();
        double offset = keys.slide(box.bounds(), selected, f.config.motionReduced());
        paint(x, y, box.w(), h, 4, 0x2f7f9c, 0x0b1b26, 0x050e15, .96, .7, .8);
        if (selected >= 0) {
            double start = x + offset * w + k;
            paint(start, y + k, w - 2 * k, h - 2 * k, 3, tint, blend(0x123140, tint, .62),
                    blend(0x081722, tint, .34), 1, 1, .9);
            if (glow) {
                p.additive();
                p.shade(start, y + h - 4 * k, start + w - 2 * k, y + h, tint, 0, 0, .4, .4);
                p.normal();
            }
        }
        for (int i = 0; i < names.length; i++) {
            if (actions[i] != null) {
                hit(new KeyRect(x + i * w, y, w, h).bounds(), actions[i], null);
            }
            print(names[i], x + (i + .5) * w + k, y + h * .5, w - 2 * k, 1, i == selected ? WHITE : DIM, 1);
        }
    }

    void shieldCell(double x, double y, double width, String text, long percent, int tint, boolean facing) {
        paint(x, y, width, 13 * k, 3, facing ? WHITE : tint, blend(0x0a1a24, tint, .12), 0x060f16,
                1, .9, facing ? 1.4 : .7);
        double fill = Math.max(0, Math.min(1, percent * .01));
        fill(x + k, y + k, (width - 2 * k) * fill, 11 * k, tint, .30);
        print(text, x + width * .5 + .5 * k, y + 6.5 * k, width - 3 * k, 1, WHITE, 1);
    }

    void panel(Box b, int edge) {
        panel(new KeyRect(b.x(), b.y(), b.w(), b.h()), edge);
    }

    void panel(KeyRect b, int edge) {
        double cut = Math.min(5 * k, Math.min(b.w(), b.h()) * .5), span = Math.min(9 * k, b.h() / 3);
        plate(b.x(), b.y(), b.w(), b.h(), cut, 0x0b2230, .90, 0x050d15, .94);
        rim(b.x(), b.y(), b.w(), b.h(), cut, edge, .42, .7 * k);
        for (int i = 0; i < 2; i++) {
            double x = i == 0 ? b.x() : b.x() + b.w();
            double y = i == 0 ? b.y() : b.y() + b.h();
            double sign = i == 0 ? 1 : -1, inset = .5 * k * sign;
            stroke(x + cut * sign, y + inset, x + (cut + span) * sign, y + inset, 1.2 * k, edge, 1);
            stroke(x + inset, y + cut * sign, x + inset, y + (cut + span) * sign, 1.2 * k, edge, 1);
            stroke(x + cut * sign, y + .8 * inset, x + .8 * inset, y + cut * sign, 1.2 * k, edge, 1);
        }
    }

    boolean held(Box b) {
        return b.equals(keys.held);
    }

    void hit(Box b, Runnable action, Component hint) {
        f.keys.add(new TacticalHoloFrame.Key(b, action, hint));
    }

    /** Tac.over places the knob and drag limits from the same unrounded desk coordinates. */
    record CutTrack(double x, double y, double h, double k) {
        static CutTrack place(double right, double height, double k) {
            double footer = height / k >= 330 ? 44 : 30;
            return new CutTrack(right - 19 * k, 78 * k, height - (92 + footer) * k, k);
        }

        boolean visible() {
            return h > 40 * k;
        }

        boolean holds(double mx, double my) {
            return visible() && mx >= x - 5 * k && mx < x + 15 * k && my >= y - 12 * k && my < y + h + 6 * k;
        }

        double knob(double cut) {
            return y + h * (1 - cut);
        }

        double read(double my) {
            double q = 1 - (my - y) / h;
            return q > .96 ? 1 : Math.max(.08, q);
        }
    }

    /** Tac.head measures the arrow keys and title from the desk, before rounding for hit testing. */
    record ContactStrip(KeyRect previous, KeyRect name, KeyRect next, double capabilitiesY) {
        static ContactStrip place(double x, double width, double k) {
            double top = 25 * k, height = 21 * k;
            return new ContactStrip(new KeyRect(x + 3 * k, top, height, height),
                    new KeyRect(x + 27 * k, top, width - 54 * k, height),
                    new KeyRect(x + width - 24 * k, top, height, height), top + 30.5 * k);
        }
    }

    record KeyRect(double x, double y, double w, double h) {
        Box bounds() {
            int left = (int) Math.round(x), top = (int) Math.round(y);
            return new Box(left, top, (int) Math.round(x + w) - left, (int) Math.round(y + h) - top);
        }
    }

    /** Desk.capped keeps the shortcut and its label together, dropping the icon first. */
    void capped(KeyRect box, String key, String name, BridgeIcon icon, int tint, boolean selected, Runnable action) {
        Box bounds = box.bounds();
        button(bounds, box.x(), box.y(), box.w(), box.h(), tint, selected, action != null);
        double cap = length(key) + 3, width = box.w() / k;
        double image = icon != null && length(name) - 1 + cap + 16 < width - 5 ? 13 : 0;
        double room = width - cap - image - 8;
        if (length(name) - 1 > room) {
            while (name.length() > 1 && length(name + ".") - 1 > room) {
                name = name.substring(0, name.length() - 1).trim();
            }
            name += ".";
        }
        double total = length(name) - 1 + cap + 3 + image;
        double x = box.x() + (box.w() - total * k) * .5;
        double y = box.y() + box.h() * .5;
        double active = action == null ? .45 : 1;
        double a = .9 * active;
        double top = y - 5 * k, bottom = top + 10 * k, right = x + cap * k;
        fill(x, top, cap * k, 10 * k, 0x02070b, .75 * a);
        p.outline(new double[] {x, top, right, top, right, bottom, x, bottom}, 4, tint, .6 * a, .7 * k);
        double before = p.alpha;
        p.alpha *= active * .9;
        print(key, x + 2.5 * k, y, cap * k, 1, blend(tint, WHITE, .35), 0);
        p.alpha = before;
        x = right + 3 * k;
        if (image > 0) {
            icon.draw(this, x + 5.5 * k, y, u(11), selected ? WHITE : tint, active);
        }
        print(name, x + image * k, y, Math.max(2, (room + 1) * k), 1,
                action == null ? DIM : selected ? WHITE : blend(INK, tint, .12), 0);
        hit(bounds, action, null);
    }

    void pair(KeyRect at, BridgeIcon icon, String name, int tint, boolean selected, Runnable action) {
        button(at, tint, selected, action != null);
        double width = (length(name) - 1 + 14) * k;
        double left = at.x() + (at.w() - width) * .5, centre = at.y() + at.h() * .5;
        int ink = action == null ? DIM : selected ? WHITE : blend(INK, tint, .12);
        if (width > at.w() - 4 * k) {
            print(name, at.x() + at.w() * .5 + k, centre, at.w() - 3 * k, 1, ink, 1);
        } else {
            icon.draw(this, left + 5.5 * k, centre, 11 * k, selected ? WHITE : tint, action == null ? .4 : 1);
            text(name, left + 14 * k, centre, at.w(), ink);
        }
        hit(at.bounds(), action, null);
    }

    void stack(KeyRect at, BridgeIcon icon, String name, int tint, boolean selected, Runnable action) {
        button(at, tint, selected, action != null);
        double x = at.x() + at.w() * .5, y = at.y() + (at.h() - 21 * k) * .5;
        icon.draw(this, x, y + 5.5 * k, 11 * k, selected ? WHITE : tint, action == null ? .4 : 1);
        print(name, x + k, y + 16.5 * k, at.w() - k, 1,
                action == null ? DIM : selected ? WHITE : blend(INK, tint, .12), 1);
        hit(at.bounds(), action, null);
    }

    void pictured(Box at, BridgeIcon icon, String name, int tint, boolean selected, Runnable action,
            boolean stacked) {
        button(at, tint, selected, action != null);
        double x = at.x() + at.w() * .5, y = at.y() + at.h() * .5;
        double offset = Math.min(at.w() * .5 - u(7), (length(name) + 3) * k * .5);
        icon.draw(this, stacked ? x : x - offset, stacked ? y - u(5) : y, u(11),
                selected ? WHITE : tint, action == null ? .4 : 1);
        print(name, stacked ? x : x + u(7), stacked ? y + u(7) : y, at.w() - u(stacked ? 2 : 17), 1,
                action == null ? DIM : selected ? WHITE : blend(INK, tint, .12), 1);
        hit(at, action, null);
    }

    void targetTab(int index, String name, boolean selected, Runnable action) {
        KeyRect tab = side.targetTab(index);
        Box box = tab.bounds();
        button(box, tab.x(), tab.y(), tab.w(), tab.h(), CYAN, selected, action != null);
        print(name, tab.x() + tab.w() * .5 + k, tab.y() + tab.h() * .5, tab.w(), 1,
                action == null ? DIM : selected ? WHITE : blend(INK, CYAN, .12), 1);
        hit(box, action, null);
    }

    void key(Box b, String name, int rgb, boolean selected, Runnable action) {
        button(b, rgb, selected, action != null);
        print(name, b.x() + b.w() / 2.0, b.y() + b.h() / 2.0, b.w() - 5, 1,
                action == null ? DIM : selected ? WHITE : blend(INK, rgb, .12), 1);
        hit(b, action, null);
    }

    void fire(Box b, String name, Runnable action) {
        fire(b, name, action, false);
    }

    void fire(Box b, String name, Runnable action, boolean hold) {
        fire(new KeyRect(b.x(), b.y(), b.w(), b.h()), name, action, hold);
    }

    static double stripeOffset(double time, boolean hold) {
        return (time * (hold ? -34 : 20) % 15 + 15) % 15;
    }

    void fire(KeyRect at, String name, Runnable action, boolean hold) {
        Box b = at.bounds();
        int tint = hold ? 0xffb347 : 0xff3b48;
        double beat = .5 + .5 * Math.sin(time * (hold ? 9 : 3.2));
        var state = keys.step(b, hold, f.over(b), f.config.motionReduced());
        double d = state.press * k;
        double x = at.x() + d * 1.5, y = at.y() + d * 1.2;
        double w = at.w() - d * 3, h = at.h() - d * 2.4, mid = y + h * .5;
        // Tac.big keeps both outer bands visible through the idle key's inset veil.
        glow(x, y, w, h, 6, 2, tint, .16 + .16 * beat);
        double corner = Math.min(7 * k, Math.min(w, h) * .5);
        plate(x, y, w, h, corner, blend(tint, WHITE, hold ? .02 : .12), 1, blend(tint, 0x1a0206, .62), 1);
        p.shade(x + 7 * k, y + k, x + w - k, y + k + h * .42, WHITE, .2, .2, .03, .03);
        p.additive();
        double span = 15 * k;
        double offset = stripeOffset(time, hold) * k;
        for (double left = x + offset; left + 13 * k <= x + w - 4 * k; left += span) {
            if (left < x + 4 * k) {
                continue;
            }
            double tip = left + h * .22, right = left + 5 * k, top = y + 3 * k, bot = y + h - 3 * k;
            double al = .16 * (hold ? 1.3 : 1);
            p.quad(left, top, right, top, tip + 5 * k, mid, tip, mid, WHITE, al);
            p.quad(tip, mid, tip + 5 * k, mid, right, bot, left, bot, WHITE, al);
        }
        double elapsed = (f.nowMs - state.clicked) / 450.;
        if (elapsed >= 0 && elapsed < 1 && !f.config.flashReduced() && !f.config.motionReduced()) {
            fill(x, y, w, h, WHITE, .5 * (1 - elapsed));
        }
        p.normal();
        rim(x, y, w, h, corner, blend(tint, WHITE, .55), 1, 1.2 * k);
        print(name, x + w * .5 + 2 * k, mid, w - 8 * k, 2, WHITE, 1);
        if (action == null) {
            plate(x, y, w, h, corner, 0x0a1218, .78, 0x0a1218, .78);
        }
        hit(b, action, null);
    }

    static Box cell(Box bounds, int index, int count, int y, int height) {
        int x = bounds.x() + index % count * (bounds.w() + 3) / count;
        return new Box(x, y + index / count * (height + 3), (bounds.w() + 3) / count - 3, height);
    }
}
