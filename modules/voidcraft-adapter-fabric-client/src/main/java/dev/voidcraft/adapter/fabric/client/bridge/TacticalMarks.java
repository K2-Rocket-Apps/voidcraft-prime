package dev.voidcraft.adapter.fabric.client.bridge;

import static dev.voidcraft.adapter.fabric.client.bridge.BridgeGlass.*;

import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Tactical glass-space marks. Only disclosed parts projected by the same camera as the hull enter this list. */
final class TacticalMarks {
    private static final int PICK = 0xa878ff;
    private record Pin(TargetDesk.Part part, double x, double y, double pixels, double stern) {
        String name() {
            return TargetDesk.displayName(part.type()).getString().toUpperCase(Locale.ROOT);
        }
    }

    private static final class Spring {
        double position, speed;
        double follow(double target, double k, double drag, double dt, boolean reset) {
            if (reset) {
                position = target;
                speed = 0;
            }
            for (int i = 0; i < 2; i++) {
                speed += (k * (target - position) - speed * drag) * dt * .5;
                position += speed * dt * .5;
            }
            return position;
        }
    }

    private final Spring sx = new Spring(), sy = new Spring(), sw = new Spring(), sh = new Spring();
    private final List<Pin> pins = new ArrayList<>();
    private final double[] tagYs = new double[6];
    private BridgeGlass glass;
    private Box area;
    private double unit, age, dt, previousX, previousY, war;
    private long set = -1, last, jumped = -10000;
    private int lead = -1;
    private boolean reduced, fresh;

    void begin(BridgeGlass g, Box area, long at) {
        pins.clear();
        glass = g;
        this.area = area;
        unit = g.k;
        reduced = g.f.config.motionReduced();
        fresh = at != set;
        if (fresh) {
            set = at;
            jumped = -10000;
            lead = -1;
            java.util.Arrays.fill(tagYs, Double.NaN);
        }
        age = reduced ? 10 : (g.f.nowMs - set) * .001;
        dt = Math.min(.05, Math.max(0, (g.f.nowMs - last) * .001));
        last = g.f.nowMs;
    }

    void add(TargetDesk.Part part, double x, double y, double pixels, double stern) {
        pins.add(new Pin(part, x, y, pixels, stern));
    }

    private static double clamp(double v) {
        return Math.min(1, Math.max(0, v));
    }

    private static double slam(double t) {
        double u = clamp(t / .28) - 1;
        return 1 - 1.8 * u * u * (2.70158 * u + 1.70158);
    }

    private void corners(double x, double y, double radius, int colour, double alpha, double width, double portion) {
        double gap = radius * portion, cut = Math.min(1.2 * unit, radius * .3);
        for (int i = -1; i <= 1; i += 2) {
            for (int j = -1; j <= 1; j += 2) {
                double a = x + i * radius, b = y + j * radius;
                glass.p.line(a, b - j * gap, a, b - j * cut, colour, alpha, width * unit);
                glass.p.line(a, b - j * cut, a - i * cut, b, colour, alpha, width * unit);
                glass.p.line(a - i * cut, b, a - i * gap, b, colour, alpha, width * unit);
            }
        }
    }

    private void arc(double x, double y, double r, double start, double length, int rgb, double strength, double w) {
        int steps = Math.max(1, (int) Math.ceil(length * 16));
        for (int i = 0; i < steps; i++) {
            double a = start + i * length / steps, b = start + (i + 1) * length / steps;
            glass.p.line(x + r * Math.cos(a), y + r * Math.sin(a), x + r * Math.cos(b), y + r * Math.sin(b),
                    rgb, strength, w * unit);
        }
    }

    void whole(double x, double y, double pixels) {
        double r = Math.min(area.w() * .40, Math.min(area.h() * .36, .84 * pixels));
        corners(x, y, r * slam(age), PICK, 1, 1.1, .28);
        for (int i = 0; i < 48; i++) {
            arc(x, y, r * 1.12, glass.time * .5 + i * Math.PI / 24, .7 * Math.PI / 24, PICK, .75, 1.1);
        }
        for (int i = 0; i < 2; i++) {
            arc(x, y, r * 1.2, -glass.time * .7 + i * Math.PI, 1.1, PICK, .6, .7);
        }
        for (int i = 0; i < 4; i++) {
            double a = (i + .5) * Math.PI * .5, u = Math.cos(a), v = Math.sin(a);
            double px = x + u * r * 1.2, py = y + v * r * 1.2, z = 5.6 * unit;
            glass.p.line(px + u * z - v * z * .8, py + v * z + u * z * .8, px, py, PICK, 1, .8 * unit);
            glass.p.line(px, py, px + u * z + v * z * .8, py + v * z - u * z * .8, PICK, 1, .8 * unit);
        }
        double ripple = (age - .1) / .42;
        if (ripple >= 0 && ripple < 1 && !glass.f.config.flashReduced()) {
            glass.p.ring(x, y, r * (1.4 + ripple * .5), WHITE, .9 * (1 - ripple), 1.4 * unit);
            glass.p.ring(x, y, r * (1.4 + ripple * .9), PICK, .5 * (1 - ripple), .9 * unit);
        }
    }

    void draw(TacticalHoloScreen screen, AimSpec.Salvo order, boolean firing) {
        if (pins.isEmpty() || order == null) {
            lead = -1;
            return;
        }
        var f = glass.f;
        int index = f.science.flatMap(report -> report.solution()).filter(solution -> !solution.staleSubsystem()
                && solution.contact().equals(f.designated.token())).map(s -> s.subsystemIndex().orElse(-1)).orElse(-1);
        Pin current = null;
        war += ((firing ? .4 : 1) - war) * (reduced || fresh ? 1 : 1 - Math.exp(-8 * dt));
        for (Pin pin : pins) {
            if (firing && f.lock == LockState.LOCKED && (pin.part.index() == index || pins.size() == 1)) {
                current = pin;
                continue;
            }
            double t = age - .32 * pin.stern;
            if (t < 0) {
                continue;
            }
            double r = Math.max(5.6 * unit, pin.pixels * .82);
            boolean flash = t < .3 && !f.config.flashReduced();
            corners(pin.x, pin.y, r * slam(t), flash ? WHITE : PICK, .95 * war, .72, .55);
            if (flash && t < .22) {
                glass.p.ring(pin.x, pin.y, r * (1.2 + t * 9), WHITE, .5 * (1 - t / .22), .6 * unit);
            }
        }
        if (firing) {
            combat(current);
        } else {
            lead = -1;
            if (!order.whole() && !screen.boxMode) {
                labels(screen, order);
            }
        }
    }

    private void combat(Pin focus) {
        int index = focus == null ? -1 : focus.part.index();
        if (index != lead && index >= 0 && lead >= 0 && !reduced) {
            previousX = sx.position;
            previousY = sy.position;
            jumped = last;
        }
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        for (Pin pin : pins) {
            if (focus != null && pin != focus) {
                continue;
            }
            double r = focus == null ? 7 * unit : Math.max(8 * unit, pin.pixels * 1.4);
            x0 = Math.min(x0, pin.x - r);
            y0 = Math.min(y0, pin.y - r);
            x1 = Math.max(x1, pin.x + r);
            y1 = Math.max(y1, pin.y + r);
        }
        x0 = Math.max(area.x() + 3 * unit, x0);
        x1 = Math.min(area.right() - 20 * unit, x1);
        y0 = Math.max(area.y() + 42 * unit, y0);
        y1 = Math.min(area.bottom() - 3 * unit, y1);
        if (x1 - x0 < 12 * unit || y1 - y0 < 8 * unit) {
            return;
        }
        boolean reset = reduced || fresh || lead == -1 && index != -1 || sw.position == 0;
        lead = index;
        double x = sx.follow((x0 + x1) / 2, 260, 26, dt, reset);
        double y = sy.follow((y0 + y1) / 2, 260, 26, dt, reset);
        double w = sw.follow((x1 - x0) / 2, 240, 22, dt, reset);
        double h = sh.follow((y1 - y0) / 2, 240, 22, dt, reset);
        double u = clamp(age / .34) - 1, turn = -u * u * u * 1.5;
        double far = -u * u * (2.4 * u + 1.4) * Math.max(60 * unit, 1.2 * w);
        double length = Math.min(12 * unit, Math.min(w, h) * .75 + 2 * unit);
        double co = Math.cos(turn), si = Math.sin(turn);
        int rgb = 0xff5a4a;
        for (int i = 0; i < 4; i++) {
            int a = (i & 1) == 0 ? -1 : 1, b = (i & 2) == 0 ? -1 : 1;
            double px = x + a * (w + far) * co - b * (h + far) * si;
            double py = y + a * (w + far) * si + b * (h + far) * co;
            glass.p.line(px, py, px - a * length * co, py - a * length * si, rgb, clamp(age / .08), 1.5 * unit);
            glass.p.line(px, py, px + b * length * si, py - b * length * co, rgb, clamp(age / .08), 1.5 * unit);
        }
        if (focus != null) {
            for (int i = 0; i < 2; i++) {
                arc(x, y, Math.min(w, h) * .62, glass.time * 2 + i * Math.PI, 1.7, rgb, .9, .9);
            }
            glass.fill(x - .7 * unit, y - .7 * unit, 1.4 * unit, 1.4 * unit, WHITE, 1);
        }
        if (last - jumped < 350) {
            glass.p.line(previousX, previousY, x, y, rgb, .8 * (1 - (last - jumped) / 350.0), unit);
        }
    }

    private static final class Cluster {
        long members;
        double x, y;
        Pin nearest;
        String name;

        Cluster(Pin pin) {
            members = 1L << pin.part.index();
            x = pin.x;
            y = pin.y;
            nearest = pin;
            name = pin.name();
        }

        String caption() {
            return Long.bitCount(members) == 1 ? name : name + " X" + Long.bitCount(members);
        }
    }

    private void labels(TacticalHoloScreen screen, AimSpec.Salvo order) {
        if (age < .22) {
            return;
        }
        List<Cluster> groups = new ArrayList<>();
        for (Pin pin : pins) {
            groups.add(new Cluster(pin));
        }
        while (groups.size() > 6) {
            double best = Double.MAX_VALUE;
            int a = 0, b = 1;
            for (int i = 0; i < groups.size(); i++) {
                for (int j = i + 1; j < groups.size(); j++) {
                    Cluster l = groups.get(i), r = groups.get(j);
                    if (l.nearest.part.index() / 16 != r.nearest.part.index() / 16) {
                        continue;
                    }
                    double d = Math.hypot(l.x - r.x, l.y - r.y) + (l.name.equals(r.name) ? 0 : area.w() * .35);
                    if (d < best) {
                        a = i;
                        b = j;
                        best = d;
                    }
                }
            }
            Cluster l = groups.get(a), r = groups.remove(b);
            double weight = Long.bitCount(r.members) / (double) Long.bitCount(l.members | r.members);
            l.x += (r.x - l.x) * weight;
            l.y += (r.y - l.y) * weight;
            l.members |= r.members;
            l.nearest = pins.stream().filter(p -> (l.members & 1L << p.part.index()) != 0)
                    .min(Comparator.comparingDouble(p -> Math.hypot(p.x - l.x, p.y - l.y))).orElseThrow();
            l.name = l.nearest.name();
        }
        if (groups.size() == 1) {
            single(groups.get(0).nearest);
            return;
        }
        groups.sort(Comparator.comparingDouble(group -> group.x));
        int half = groups.size() / 2;
        for (int side = 0; side < 2; side++) {
            List<Cluster> column = groups.subList(side == 0 ? 0 : half, side == 0 ? half : groups.size());
            column.sort(Comparator.comparingDouble(group -> group.y));
            double top = area.y() + 45 * unit, bottom = area.bottom() - 33 * unit;
            double[] y = new double[column.size()];
            for (int i = 0; i < y.length; i++) {
                y[i] = Math.max(i == 0 ? top : y[i - 1] + 19 * unit, column.get(i).y - 8 * unit);
            }
            for (int i = y.length - 1; i >= 0; i--) {
                y[i] = Math.max(top, Math.min(y[i], bottom - 16 * unit));
                bottom = y[i] - 3 * unit;
            }
            for (int i = 0; i < y.length; i++) {
                int slot = (side == 0 ? 0 : half) + i;
                Cluster group = column.get(i);
                double a = clamp((age - .46 - slot * .045) / .16);
                if (a <= 0) {
                    continue;
                }
                double q = 1 - Math.pow(1 - a, 3);
                if (Double.isNaN(tagYs[slot]) || reduced) {
                    tagYs[slot] = y[i];
                }
                tagYs[slot] += (y[i] - tagYs[slot]) * (1 - Math.exp(-11 * dt));
                String name = group.caption();
                double width = Math.max(30, Math.min(93, length(name) + 9)) * unit;
                double x = (side == 0 ? area.x() + 3 * unit : area.right() - 21 * unit - width)
                        + (side == 0 ? -1 : 1) * (1 - q) * 24 * unit;
                double ex = side == 0 ? x + width : x, ey = tagYs[slot] + 8 * unit;
                Pin pin = group.nearest;
                int rgb = order.networkIndex() > 0 ? BUS[order.networkIndex() - 1] : pin.part.colour();
                double dx = pin.x - ex, dy = pin.y - ey;
                double r = Math.max(3.4 * unit, Math.min(14 * unit, pin.pixels * .9));
                double f = Math.max(0, 1 - r / (Math.hypot(dx, dy) + .000001)) * q;
                glass.pass(BridgePrograms.LOCK);
                glass.p.line(ex, ey, ex + dx * f, ey + dy * f, rgb, .95 * a, .8 * unit);
                Box box = badge(x, tagYs[slot], width, name, rgb, a);
                int page = pin.part.index() / 16;
                glass.hit(box, () -> TargetDesk.select(screen, glass.f, page,
                        (int) (group.members >>> (page * 16)) & 65535),
                        TargetDesk.tooltip(pin.part));
            }
        }
    }

    private Box badge(double x, double y, double w, String name, int tint, double fade) {
        glass.pass(BridgePrograms.GLASS);
        Box box = new Box((int) Math.round(x), (int) Math.round(y), (int) Math.round(w), glass.u(16));
        double before = glass.p.alpha;
        glass.p.alpha *= fade;
        glass.plate(box, tint, .16, true);
        glass.text(name, x + 5 * unit, y + 8 * unit, w - 8 * unit, WHITE);
        glass.p.alpha = before;
        return box;
    }

    private void single(Pin pin) {
        String name = pin.name();
        name = name.substring(0, Math.min(name.length(), Math.max(0, (int) ((age - .22) / .018))));
        double fade = clamp((age - .22) / .12);
        double w = Math.max(34, length(name) + 8) * unit;
        double r = Math.max(8 * unit, pin.pixels * 1.4);
        boolean left = pin.x + r + w + 14 * unit > area.right() - 18 * unit;
        double x = left ? pin.x - r - w - 8 * unit : pin.x + r + 8 * unit;
        double y = Math.max(area.y() + 42 * unit, pin.y - r - 8 * unit);
        glass.p.line(pin.x + (left ? -r : r), pin.y - r, left ? x + w : x, y + 7 * unit,
                GOLD, fade, .8 * unit);
        badge(x, y, w, name, GOLD, fade);
        if (pin.part.hp() >= 0) {
            double hp = clamp(pin.part.hp() / 100.0);
            glass.fill(x + 4 * unit, y + 12 * unit, w - 8 * unit, 1.8 * unit, 0, .7 * fade);
            glass.fill(x + 4 * unit, y + 12 * unit, (w - 8 * unit) * hp, 1.8 * unit, hp > .45 ? GREEN : RED, fade);
        }
    }
}
