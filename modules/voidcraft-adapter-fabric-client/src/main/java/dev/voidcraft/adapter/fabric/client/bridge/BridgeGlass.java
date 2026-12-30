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
    final double k;
    final double time;
    double entering;

    private double entrance(double x, double y) {
        if (entering >= 1 || x < rail.x() || y < rail.y() || y >= rail.bottom()) {
            return 1;
        }
        int row = (int) ((y - rail.y()) / (k * 26));
        double left = 1 - Math.min(1, Math.max(0, (entering - .03 - .045 * row) / .30));
        return 1 - left * left * left;
    }

    double lift(double x, double y) {
        return 16 * k * (1 - entrance(x, y));
    }

    BridgeGlass(TacticalHoloFrame frame) {
        f = frame;
        p = f.pen;
        w = f.layout.width();
        h = f.layout.height();
        double px = frame.layout.unit();
        double possible = Math.min(w * px / 600, h * px / 280);
        double whole = Math.floor(possible + .02);
        k = w <= h * 1.12 || possible < 1.34 ? Math.min(w / 600.0, h / 325.0)
                : (possible / whole > 1.32 ? possible : whole) / px;
        int top = u(22), gap = u(4);
        int panel = Math.max(u(224), Math.min(u(290), (int) (w * .365)));
        int split = w - panel - gap;
        table = new Box(0, top, split - gap, h - top - u(h >= u(330) ? 44 : 30));
        rail = new Box(split, top + gap, panel, table.h() - 2 * gap);
        time = f.config.motionReduced() ? 0 : (f.nowMs % 60000) * .001;
    }

    int u(double value) {
        return (int) Math.round(k * value);
    }

    void pass(BridgePrograms which) {
        p.program(f, which);
        if (which == BridgePrograms.GLASS || which == BridgePrograms.SIGNAL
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
        return (c >= 32 && c <= 126 ? c - 32 : 31) * 9;
    }

    static int length(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            n += DOTS.charAt(glyph(s.charAt(i)) + 8) - '0' + 1;
        }
        return n;
    }

    void print(String s, double x, double y, double max, double size, int colour, int align) {
        if (s.isEmpty() || max < 2) {
            return;
        }
        double fade = entrance(x, y);
        y += lift(x, y);
        int n = length(s);
        double unit = Math.min(size * k, max / n);
        x -= align * n * unit * .5;
        y -= unit * 3.5;
        for (int i = 0; i < s.length(); i++) {
            int offset = glyph(s.charAt(i));
            for (int r = 0; r < 8; r++) {
                int pixels = Character.digit(DOTS.charAt(offset + r), 32);
                for (int c = 0; c < 5 && pixels > 0; c++) {
                    if ((pixels & (16 >> c)) == 0) {
                        continue;
                    }
                    int end = c + 1;
                    while (end < 5 && (pixels & (16 >> end)) != 0) {
                        end++;
                    }
                    fill(x + unit * c, y + r * unit, unit * (end - c), unit, colour, fade);
                    c = end - 1;
                }
            }
            x += unit * (DOTS.charAt(offset + 8) - '0' + 1);
        }
    }

    void text(String s, double x, double y, double max, int rgb) {
        print(s, x, y, max, 1, rgb, 0);
    }

    void right(String s, double x, double y, double max, int rgb) {
        print(s, x, y, max, 1, rgb, 2);
    }

    private static int blend(int base, int tint, double amount) {
        int rgb = 0;
        for (int i = 0; i < 24; i += 8) {
            double from = base >> i & 255;
            rgb |= (int) Math.round(from + ((tint >> i & 255) - from) * amount) << i;
        }
        return rgb;
    }

    // The demo cuts the upper left and lower right. A single slope crosses the entire plate.
    private void surface(Box b, int edge, int top, int bottom, double opacity, double strength, boolean panel) {
        double fade = panel ? 1 : entrance(b.x(), b.y());
        double dy = panel ? 0 : 16 * k * (1 - fade);
        double x = b.x(), y = b.y() + dy, w = b.w(), h = b.h(), r = x + w, v = y + h;
        double c = Math.min(u(panel ? 5 : 4), Math.min(w, h) / 2);
        double[] path = {x + c, y, r, y, r, v - c, r - c, v, x, v, x, y + c};
        p.normal();
        int steps = panel ? 24 : 9;
        for (int i = 0; i < steps; i++) {
            double ay = i * h / steps, by = (i + 1) * h / steps;
            p.quad(x + Math.max(0, c - ay), y + ay, r - Math.max(0, ay + c - h), y + ay,
                    r - Math.max(0, by + c - h), y + by, x + Math.max(0, c - by), y + by,
                    blend(top, bottom, (i + .5) / steps), opacity * fade);
        }
        p.outline(path, 6, edge, strength * fade, k * (panel ? .7 : .85));
    }

    void plate(Box b, int edge, double light, boolean lit) {
        double amount = Math.min(1, light / .36);
        int top = blend(0x123140, edge, lit ? Math.min(.82, .10 + light * 1.2) : light);
        int bot = blend(0x081722, edge, lit ? Math.min(.6, .03 + .26 * amount) : .33 * light);
        double dy = lift(b.x(), b.y());
        if (lit) {
            for (int i = 0; i < 4; i++) {
                fill(b.x(), b.y() + dy - i, b.w(), 1, edge, .2 - .05 * i);
                fill(b.x(), b.bottom() + dy + i, b.w(), 1, edge, .2 - .05 * i);
            }
        }
        surface(b, lit ? edge : blend(0x2f7f9c, edge, .25), top, bot, .96, lit ? 1 : .55, false);
        if (lit) {
            p.line(b.x() + u(4), b.y() + dy + .6, b.right(), b.y() + dy + .6,
                    blend(edge, WHITE, .45), .9, 1.2);
        }
    }

    void panel(Box b, int edge) {
        surface(b, edge, 0x0b2230, 0x050d15, .93, .42, true);
        double cut = u(5), span = Math.min(u(9), b.h() / 3.0);
        for (int i = 0; i < 2; i++) {
            double x = i == 0 ? b.x() + .5 : b.right() - .5;
            double y = i == 0 ? b.y() + .5 : b.bottom() - .5;
            double k = i == 0 ? 1 : -1;
            p.line(x + cut * k, y, x + (cut + span) * k, y, edge, 1, 1.2);
            p.line(x, y + cut * k, x, y + (cut + span) * k, edge, 1, 1.2);
            p.line(x, y + cut * k, x + cut * k, y, edge, 1, 1.2);
        }
    }

    void hit(Box b, Runnable action, Component hint) {
        f.keys.add(new TacticalHoloFrame.Key(b, action, hint));
    }

    void key(Box b, String name, int rgb, boolean selected, Runnable action) {
        boolean hot = f.over(b) && action != null;
        plate(b, action == null ? DIM : rgb, selected ? .36 : hot ? .24 : .095, selected || hot);
        print(name, b.x() + b.w() / 2.0, b.y() + b.h() / 2.0, b.w() - 5, 1,
                action == null ? DIM : selected || hot ? WHITE : INK, 1);
        hit(b, action, null);
    }

    void fire(Box b, String name, Runnable action) {
        fire(b, name, action, false);
    }

    void fire(Box b, String name, Runnable action, boolean hold) {
        int tint = hold ? GOLD : 0xff3b48;
        double beat = .5 + .5 * Math.sin(time * (hold ? 9 : 3.2));
        double dy = lift(b.x(), b.y());
        double x = b.x(), y = b.y() + dy, w = b.w(), h = b.h(), mid = y + h * .5;
        double fade = entrance(b.x(), b.y());
        if (action != null) {
            for (int i = 0; i < 7; i++) {
                double a = (.16 + .16 * beat) * (1 - i / 7.0) * fade;
                fill(x - 6 * k, y - i * k, w + 12 * k, k, tint, a);
                fill(x - 6 * k, y + h + i * k, w + 12 * k, k, tint, a);
            }
        }
        surface(b, blend(tint, WHITE, .55), blend(tint, WHITE, hold ? .02 : .12),
                blend(tint, 0x1a0206, .62), 1, 1, false);
        for (int i = 0; i < 10; i++) {
            fill(x + 7 * k, y + k + h * .042 * i, w - 8 * k, h * .042, WHITE, (.2 - .017 * i) * fade);
        }
        double span = 15 * k;
        double offset = (time * (hold ? -34 : 20) % 15 + 15) % 15 * k;
        for (double left = x + offset; left + 13 * k <= x + w - 4 * k; left += span) {
            if (left < x + 4 * k) {
                continue;
            }
            double tip = left + h * .22, right = left + 5 * k, top = y + 3 * k, bot = y + h - 3 * k;
            double al = .16 * (hold ? 1.3 : 1) * fade;
            p.quad(left, top, right, top, tip + 5 * k, mid, tip, mid, WHITE, al);
            p.quad(tip, mid, tip + 5 * k, mid, right, bot, left, bot, WHITE, al);
        }
        print(name, x + w * .5 + k, b.y() + h * .5, w - 8 * k, 2, WHITE, 1);
        if (action == null) {
            surface(b, 0x0a1218, 0x0a1218, 0x0a1218, .78, .78, false);
        }
        hit(b, action, null);
    }

    static Box cell(Box bounds, int index, int count, int y, int height) {
        int x = bounds.x() + index % count * (bounds.w() + 3) / count;
        return new Box(x, y + index / count * (height + 3), (bounds.w() + 3) / count - 3, height);
    }
}
