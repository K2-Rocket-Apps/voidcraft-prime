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
            return part.name().getString().toUpperCase(Locale.ROOT);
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

    /** Keep tracking the picked group even when only its individual tags are visible. */
    static final class LockFrame {
        private final Spring sx = new Spring(), sy = new Spring(), sw = new Spring(), sh = new Spring();
        private boolean ready;

        void clear() {
            ready = false;
        }

        void follow(double x, double y, double w, double h, double dt, boolean reduced) {
            boolean reset = reduced || !ready;
            sx.follow(x, 260, 26, dt, reset);
            sy.follow(y, 260, 26, dt, reset);
            sw.follow(w, 240, 22, dt, reset);
            sh.follow(h, 240, 22, dt, reset);
            ready = true;
        }

        double x() {
            return sx.position;
        }

        double y() {
            return sy.position;
        }

        double width() {
            return sw.position;
        }

        double height() {
            return sh.position;
        }
    }

    private final LockFrame frame = new LockFrame();
    private final List<Pin> pins = new ArrayList<>();
    private final double[] tagYs = new double[6], tagXs = new double[6];
    private BridgeGlass glass;
    private Box area;
    private double unit, age, dt, previousX, previousY, war;
    private long set = -1, last, confirmed, jumped = -10000;
    private dev.voidcraft.model.sensor.DisclosedValue.Vector lead;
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
            frame.clear();
            jumped = -10000;
            lead = null;
            java.util.Arrays.fill(tagYs, Double.NaN);
            java.util.Arrays.fill(tagXs, Double.NaN);
        }
        age = reduced ? 10 : (g.f.nowMs - set) * .001;
        dt = Math.min(.05, Math.max(0, (g.f.nowMs - last) * .001));
        last = g.f.nowMs;
    }

    // Damage and the replacement solution can arrive on separate ticks. The spent
    // cell anchors the handoff only while the seat still has a lock on that cell.
    static boolean keepPin(long health, int slot, int focus, boolean locked) {
        return health != 0 || locked && slot == focus;
    }

    static boolean canBridge(dev.voidcraft.model.sensor.DisclosedValue.Vector cell,
            List<TargetDesk.Part> parts, long elapsed, boolean locked) {
        if (!locked || cell == null || elapsed < 0 || elapsed >= 350) {
            return false;
        }
        for (var part : parts) {
            if (cell.equals(part.cell())) {
                return true;
            }
        }
        return false;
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
        double r = Math.min(area.w() * .40, Math.min(area.h() * .36, 1.95 * .42 * pixels));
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

    void draw(TacticalHoloScreen screen, AimSpec.Salvo order, boolean firing, int index, List<TargetDesk.Part> parts) {
        if (pins.isEmpty() || order == null) {
            frame.clear();
            jumped = -10000;
            lead = null;
            return;
        }
        var f = glass.f;
        Pin current = null;
        int count = pins.size();
        double base = count > 90 ? 2.8 : count > 30 ? 3.9 : 5.6;
        war += ((firing ? .4 : 1) - war) * (reduced || fresh ? 1 : 1 - Math.exp(-8 * dt));
        for (Pin pin : pins) {
            if (firing && f.lock == LockState.LOCKED && pin.part.index() == index) {
                current = pin;
                continue;
            }
            double t = age - .32 * pin.stern;
            if (t < 0) {
                continue;
            }
            double r = Math.max(base * unit, pin.pixels * (count > 90 ? .62 : .82));
            boolean flash = t < .3 && !f.config.flashReduced();
            corners(pin.x, pin.y, r * slam(t), flash ? WHITE : PICK, (count > 90 ? .7 : .95) * war, .72, .55);
            if (flash && t < .22) {
                glass.p.ring(pin.x, pin.y, r * (1.2 + t * 9), WHITE, .5 * (1 - t / .22), .6 * unit);
            }
        }
        if (firing) {
            if (current != null) {
                confirmed = last;
                combat(current, true, -1, false);
            } else if (!canBridge(lead, parts, last - confirmed, f.lock == LockState.LOCKED)) {
                // No reticle is drawn during a gap, even when the previous endpoint is still known.
                frame.clear();
                jumped = -10000;
                lead = null;
            }
        } else {
            lead = null;
            jumped = -10000;
            if (order.whole()) {
                combat(null, false, wholeHealth(parts), false);
            } else {
                boolean visible = track(count == 1 ? pins.get(0) : null);
                if (!screen.boxMode && screen.tab < 2 && (count > 1 || visible)) {
                    labels(screen, order);
                } else if (count == 1 && visible && !screen.boxMode) {
                    single(pins.get(0), frame.x(), frame.y(), frame.width(), frame.height(), GOLD, false);
                }
            }
        }
    }

    private static double wholeHealth(List<TargetDesk.Part> parts) {
        int known = 0, live = 0;
        for (var part : parts) {
            if (part.hp() >= 0) {
                known++;
                live += part.hp() > 0 ? 1 : 0;
            }
        }
        return known == 0 ? -1 : (double) live / known;
    }

    void finish(List<TargetDesk.Part> parts, double elapsed) {
        if (pins.isEmpty()) {
            return;
        }
        double alpha = glass.p.alpha;
        glass.p.alpha *= 1 - clamp((elapsed - 1.6) / .6);
        combat(null, false, wholeHealth(parts), true);
        glass.p.alpha = alpha;
    }

    private boolean track(Pin focus) {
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
            return false;
        }
        var cell = focus == null ? null : focus.part.cell();
        if (cell != null && lead != null && !cell.equals(lead) && !reduced) {
            previousX = frame.x();
            previousY = frame.y();
            jumped = last;
        }
        frame.follow((x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2, dt, reduced);
        return true;
    }

    private void combat(Pin focus, boolean firing, double ratio, boolean finished) {
        if (!track(focus)) {
            return;
        }
        lead = focus == null ? null : focus.part.cell();
        double x = frame.x(), y = frame.y(), w = frame.width(), h = frame.height();
        if (!firing && !finished) {
            wholeCaption(ratio, x, y, w, h);
            return;
        }
        double u = clamp(age / .34) - 1, turn = -u * u * u * 1.5;
        double far = -u * u * (2.4 * u + 1.4) * Math.max(60 * unit, 1.2 * w);
        double length = Math.min(12 * unit, Math.min(w, h) * .75 + 2 * unit);
        double co = Math.cos(turn), si = Math.sin(turn);
        int rgb = finished ? GOLD : 0xff5a4a;
        for (int i = 0; i < 4; i++) {
            int a = (i & 1) == 0 ? -1 : 1, b = (i & 2) == 0 ? -1 : 1;
            double px = x + a * (w + far) * co - b * (h + far) * si;
            double py = y + a * (w + far) * si + b * (h + far) * co;
            glass.p.line(px, py, px - a * length * co, py - a * length * si, rgb, clamp(age / .08), 1.5 * unit);
            glass.p.line(px, py, px + b * length * si, py - b * length * co, rgb, clamp(age / .08), 1.5 * unit);
        }
        if (!reduced && !glass.f.config.flashReduced() && age > .30 && age < .62) {
            double q = (age - .30) / .32;
            double l = x - w - q * 9 * unit, r = x + w + q * 9 * unit, t = y - h - q * 9 * unit;
            double b = y + h + q * 9 * unit, cut = 5 * unit;
            glass.p.outline(new double[] {l + cut, t, r, t, r, b - cut, r - cut, b, l, b, l, t + cut},
                    6, WHITE, .9 * (1 - q), 1.4 * unit);
        }
        if (finished) {
            // Leave one line below the completion banner and the fading picture-in-picture.
            double below = Math.max(area.y() + area.h() * .4 + 16 * unit, area.y() + 110 * unit);
            wholeCaption(ratio, x, Math.max(y, below + h + 8 * unit), w, h);
            return;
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
        if (focus != null) {
            single(focus, x, y, w, h, rgb, true);
        }
    }

    private static final class Cluster {
        final java.util.BitSet members = new java.util.BitSet();
        double x, y, u, v, w;
        Pin nearest;
        String name;
        int slot;

        Cluster(Pin pin) {
            members.set(pin.part.index());
            x = pin.x;
            y = pin.y;
            nearest = pin;
            name = pin.name();
            u = pin.part.cell().x();
            v = pin.part.cell().y();
            w = pin.part.cell().z();
        }

        double distance(double px, double py, double pz) {
            return Math.sqrt((u - px) * (u - px) + (v - py) * (v - py) + (w - pz) * (w - pz));
        }

        void include(Cluster other) {
            double weight = other.members.cardinality()
                    / (double) (members.cardinality() + other.members.cardinality());
            x += (other.x - x) * weight;
            y += (other.y - y) * weight;
            u += (other.u - u) * weight;
            v += (other.v - v) * weight;
            w += (other.w - w) * weight;
            members.or(other.members);
        }

        String caption() {
            return members.cardinality() == 1 ? name : name + " X" + members.cardinality();
        }
    }

    private record Bin(String name, int x, int y, int z) {
    }

    /** Group in disclosed ship space so that turning the eye cannot move a part into a different tag. */
    private List<Cluster> groups(int limit) {
        double x = Double.POSITIVE_INFINITY, y = x, z = x, u = -x, v = -x, w = -x;
        for (var pin : pins) {
            var c = pin.part.cell();
            x = Math.min(x, c.x());
            y = Math.min(y, c.y());
            z = Math.min(z, c.z());
            u = Math.max(u, c.x());
            v = Math.max(v, c.y());
            w = Math.max(w, c.z());
        }
        double span = Math.max(2, Math.max(u - x, Math.max(v - y, w - z)));
        var bins = new java.util.LinkedHashMap<Bin, Cluster>();
        for (double step = pins.size() <= limit ? .5 : Math.max(1.5, span * .08); ; step *= 1.4) {
            bins.clear();
            for (Pin pin : pins) {
                var p = pin.part.cell();
                var bin = new Bin(pin.name(), (int) ((p.x() - x) / step), (int) ((p.y() - y) / step),
                        (int) ((p.z() - z) / step));
                bins.merge(bin, new Cluster(pin), (left, right) -> {
                    left.include(right);
                    return left;
                });
            }
            if (bins.size() <= 48 || step > span * 2) {
                break;
            }
        }
        List<Cluster> groups = new ArrayList<>(bins.values());
        while (groups.size() > limit) {
            double best = Double.MAX_VALUE;
            int a = 0, b = 1;
            for (int i = 0; i < groups.size(); i++) {
                for (int j = i + 1; j < groups.size(); j++) {
                    Cluster l = groups.get(i), r = groups.get(j);
                    double d = l.distance(r.u, r.v, r.w) + (l.name.equals(r.name) ? 0 : span * .35);
                    d *= 1 + .02 * (l.members.cardinality() + r.members.cardinality()) / pins.size();
                    if (d < best) {
                        a = i;
                        b = j;
                        best = d;
                    }
                }
            }
            Cluster l = groups.get(a), r = groups.remove(b);
            if (!l.name.equals(r.name)) {
                l.name = TargetDesk.shortName(l.nearest.part.type()).getString().toUpperCase(Locale.ROOT);
            }
            l.include(r);
        }
        int slot = 0;
        for (var cluster : groups) {
            cluster.slot = slot++;
            double best = Double.POSITIVE_INFINITY;
            for (Pin p : pins) {
                if (cluster.members.get(p.part.index())) {
                    var cell = p.part.cell();
                    double d = cluster.distance(cell.x(), cell.y(), cell.z());
                    if (d < best) {
                        best = d;
                        cluster.nearest = p;
                    }
                }
            }
        }
        return groups;
    }

    private double width(Cluster group) {
        return Math.max(30, Math.min(93, length(group.caption()) + 9)) * unit;
    }

    private void labels(TacticalHoloScreen screen, AimSpec.Salvo order) {
        if (age < .22) {
            return;
        }
        List<Cluster> groups = groups(6);
        boolean rows = area.w() < 330 * unit;
        if (rows) {
            for (int limit = 5; groups.size() > 2 && limit >= 2; limit--) {
                double[] widths = groups.stream().mapToDouble(c -> width(c) + 3 * unit).sorted().toArray();
                if (java.util.Arrays.stream(widths, widths.length / 2, widths.length).sum() <= area.w() - 24 * unit) {
                    break;
                }
                groups = groups(limit);
            }
        }
        if (groups.size() == 1) {
            Pin pin = groups.get(0).nearest;
            single(pin, frame.x(), frame.y(), frame.width(), frame.height(), GOLD, false);
            return;
        }
        groups.sort(Comparator.comparingDouble(group -> rows ? group.y : group.x));
        int half = (groups.size() + (rows ? 1 : 0)) / 2;
        for (int side = 0; side < 2; side++) {
            List<Cluster> column = groups.subList(side == 0 ? 0 : half, side == 0 ? half : groups.size());
            column.sort(Comparator.comparingDouble(group -> rows ? group.x : group.y));
            double top = area.y() + 45 * unit, bottom = area.bottom() - 33 * unit;
            double lo = rows ? area.x() + 3 * unit : top;
            double hi = rows ? area.right() - 21 * unit : bottom;
            double[] pos = new double[column.size()];
            for (int i = 0; i < pos.length; i++) {
                Cluster c = column.get(i);
                double span = rows ? width(c) : 16 * unit;
                pos[i] = Math.max(lo, (rows ? c.x : c.y) - span * .5);
                lo = pos[i] + span + 3 * unit;
            }
            for (int i = pos.length - 1; i >= 0; i--) {
                pos[i] = Math.min(pos[i], hi - (rows ? width(column.get(i)) : 16 * unit));
                hi = pos[i] - 3 * unit;
            }
            for (int i = 0; i < pos.length; i++) {
                Cluster group = column.get(i);
                int slot = group.slot;
                double a = clamp((age - .46 - slot * .045) / .16);
                if (a <= 0) {
                    continue;
                }
                double q = 1 - Math.pow(1 - a, 3);
                double slide = (side == 0 ? -1 : 1) * (1 - q) * 24 * unit;
                String name = group.caption();
                double width = width(group);
                double px = rows ? Math.max(area.x() + 3 * unit, pos[i])
                        : side == 0 ? area.x() + 3 * unit : area.right() - 21 * unit - width;
                double py = rows ? side == 0 ? top - 2 * unit : bottom - 16 * unit : Math.max(top, pos[i]);
                double gain = 1 - Math.exp(-11 * dt);
                tagXs[slot] = Double.isNaN(tagXs[slot]) || reduced || !rows ? px
                        : tagXs[slot] + (px - tagXs[slot]) * gain;
                tagYs[slot] = Double.isNaN(tagYs[slot]) || reduced ? py : tagYs[slot] + (py - tagYs[slot]) * gain;
                double x = tagXs[slot] + (rows ? 0 : slide);
                double y = tagYs[slot] + (rows ? slide * .5 : 0);
                double ex = rows ? Math.max(x + 6 * unit, Math.min(x + width - 6 * unit, group.nearest.x))
                        : side == 0 ? x + width : x;
                double ey = y + (rows ? side == 0 ? 16 : 0 : 8) * unit;
                Pin pin = group.nearest;
                int rgb = order.networkIndex() > 0 ? BUS[order.networkIndex() - 1] : pin.part.colour();
                double dx = pin.x - ex, dy = pin.y - ey;
                double r = Math.max(3.4 * unit, Math.min(14 * unit, pin.pixels * .9));
                double f = Math.max(0, 1 - r / (Math.hypot(dx, dy) + .000001)) * q;
                glass.pass(BridgePrograms.LOCK);
                glass.p.line(ex, ey, ex + dx * f, ey + dy * f, rgb, .95 * a, .8 * unit);
                Box box = badge(x, y, width, name, rgb, a);
                glass.hit(box, () -> TargetDesk.selectBits(screen, glass.f, group.members),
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

    private void wholeCaption(double ratio, double x, double y, double w, double h) {
        String label = net.minecraft.network.chat.Component.translatable("voidcraft.tactical.holo.whole_ship")
                .getString().toUpperCase(Locale.ROOT);
        caption(label, ratio, x, y, w, h, GOLD, false);
    }

    private void single(Pin pin, double cx, double cy, double hw, double hh, int tint, boolean firing) {
        caption(pin.name(), pin.part.hp() / 100., cx, cy, hw, hh, tint, firing);
    }

    private void caption(String name, double health, double cx, double cy, double hw, double hh,
            int tint, boolean firing) {
        if (age <= .22) {
            return;
        }
        name = name.substring(0, Math.min(name.length(), Math.max(0, (int) ((age - .22) / .018))));
        double fade = clamp((age - .22) / .12);
        double w = Math.max(34, length(name) + 8) * unit;
        boolean left = cx + hw + w + 14 * unit > area.right() - 18 * unit;
        double x = left ? cx - hw - w - 8 * unit : cx + hw + 8 * unit;
        double y = Math.max(area.y() + 42 * unit, cy - hh - 8 * unit);
        double edge = area.x() + 3 * unit;
        boolean above = left && x < edge;
        if (above) {
            x = Math.max(edge, Math.min(cx - w / 2, area.right() - 20 * unit - w));
            y = cy - hh - 22 * unit;
            if (y < area.y() + 42 * unit) {
                y = Math.min(cy + hh + 5 * unit, area.bottom() - 48 * unit);
            }
        }
        if (firing && x + w > area.right() - 162 * unit && y < area.y() + 107.4 * unit
                && y + 16 * unit > area.y() + 26 * unit) {
            x = Math.max(edge, area.right() - 166 * unit - w);
        }
        // The assessment card and shot inset sit above the glass. Keep the lock
        // badge in the free strip between them even as the spring crosses a card.
        double clear = area.x() + Math.min(156 * unit, area.w() * .6 + 16 * unit);
        if (!firing && x < clear && clear + w < area.right() - 20 * unit) {
            x = Math.min(cx + hw + 8 * unit, area.right() - 20 * unit - w);
            x = Math.max(clear, x);
            left = false;
            above = x < cx + hw;
        }
        if (firing) {
            if (x < clear && clear + w < area.right() - 20 * unit) {
                x = clear;
                left = false;
                above = false;
                if (y < area.y() + 108 * unit && x + w > area.right() - 166 * unit) {
                    y = area.y() + 108 * unit;
                }
            }
        }
        if (!above) {
            glass.p.line(cx + (left ? -hw : hw), cy - hh, left ? x + w : x, y + 7 * unit, tint, fade, .8 * unit);
        }
        badge(x, y, w, name, tint, fade);
        if (health >= 0) {
            double hp = clamp(health);
            glass.fill(x + 4 * unit, y + 12 * unit, w - 8 * unit, 1.8 * unit, 0, .7 * fade);
            glass.fill(x + 4 * unit, y + 12 * unit, (w - 8 * unit) * hp, 1.8 * unit, hp > .45 ? GREEN : RED, fade);
        }
    }
}
