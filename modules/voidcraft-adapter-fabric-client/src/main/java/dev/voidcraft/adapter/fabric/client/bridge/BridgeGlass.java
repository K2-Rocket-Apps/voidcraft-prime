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

    private double lift(double x, double y) {
        if (entering >= 1 || x < rail.x() || y < rail.y() || y >= rail.bottom()) {
            return 0;
        }
        double left = 1 - Math.min(1, Math.max(0, entering * 1.55 - .55 * (y - rail.y()) / rail.h()));
        return u(9) * left * left;
    }

    BridgeGlass(TacticalHoloFrame frame) {
        f = frame;
        p = f.pen;
        w = f.layout.width();
        h = f.layout.height();
        k = Math.min(w / 640.0, h / 325.0);
        int top = u(26);
        int split = (int) (w * .613);
        table = new Box(2, top, split - 4, h - top - u(33));
        rail = new Box(split + 6, top + 3, w - split - 11, table.h() - 6);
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
                    fill(x + unit * c, y + r * unit, unit * (end - c), unit, colour, 1);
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

    void plate(Box b, int edge, double light, boolean lit) {
        double dy = b.equals(rail) ? 0 : lift(b.x(), b.y());
        double x = b.x(), y = b.y() + dy, r = b.right(), v = b.bottom() + dy;
        double c = Math.min(u(4), b.h() * .28);
        double[] path = {x + c, y, r - c, y, r, y + c, r, v - c, r - c, v, x + c, v, x, v - c, x, y + c};
        p.normal();
        p.polygon(path, 8, DARK, .95);
        p.polygon(path, 8, edge, light * .77);
        for (int i = 0; i < 7; i++) {
            double height = (b.h() - 2) / 7.0;
            double pad = Math.max(1, c - Math.min(i, 6 - i) * height);
            fill(x + pad, y + 1 + height * i, b.w() - pad * 2, height, lit ? edge : INK,
                    lit ? .018 + .03 * i : .065 - .01 * i);
        }
        for (int i = 0; i < 6; i++) {
            double inset = c * (1 - i / 6.0);
            fill(x + inset, y + c * i / 6, b.w() - inset * 2, c / 6, WHITE, .08 - .011 * i);
        }
        p.outline(path, 8, edge, lit ? 1 : .35, lit ? 1.15 : .76);
        if (lit) {
            p.line(x + c, y + .5, r - c, y + .5, WHITE, .85, .8);
        }
    }

    void panel(Box b, int edge) {
        plate(b, edge, .022, false);
        int x = b.x(), y = b.y();
        fill(x + u(4), y, u(11), 1.3, edge, 1);
        fill(x, y + u(4), 1.3, u(12), edge, 1);
        p.line(x, y + u(4), x + u(4), y, edge, 1, 1.4);
        fill(b.right() - u(15), b.bottom() - 1, u(11), 1.2, edge, 1);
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
        plate(b, RED, action == null ? .12 : .56, action != null);
        p.clip(b.x(), b.y(), b.w(), b.h());
        double mid = b.y() + b.h() * .5;
        for (double x = b.x() - 16 + (time * 24 % 17); x < b.right(); x += 17) {
            p.line(x, b.y() + 2, x + 8, mid, 0xffacb3, action == null ? .06 : .28, 5);
            p.line(x + 8, mid, x, b.bottom() - 2, 0xffacb3, action == null ? .06 : .28, 5);
        }
        p.unclip();
        p.normal();
        print(name, b.x() + b.w() / 2.0, mid + 1, b.w() - 8, 1.8, 0x22090d, 1);
        print(name, b.x() + b.w() / 2.0, mid, b.w() - 8, 1.8, action == null ? 0x70545c : WHITE, 1);
        hit(b, action, null);
    }

    static Box cell(Box bounds, int index, int count, int y, int height) {
        int x = bounds.x() + index % count * (bounds.w() + 3) / count;
        return new Box(x, y + index / count * (height + 3), (bounds.w() + 3) / count - 3, height);
    }
}
