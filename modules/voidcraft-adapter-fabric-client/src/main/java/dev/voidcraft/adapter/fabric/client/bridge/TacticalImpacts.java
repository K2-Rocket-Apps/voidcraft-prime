package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.space.ModelVector;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Part sparks follow the last observation of the same cell. An inventory reorder is never a hit. */
final class TacticalImpacts {
    private final long[] changed = new long[144];
    private List<TargetDesk.Part> previous = List.of();
    private final double[] a = new double[4], b = new double[4];

    void reset() {
        previous = List.of();
        Arrays.fill(changed, 0);
    }

    void observe(List<TargetDesk.Part> parts, long now) {
        if (previous.equals(parts)) {
            return;
        }
        for (var part : parts) {
            int index = part.index();
            var old = index < previous.size() ? previous.get(index) : null;
            if (old == null || old.type() != part.type() || !Objects.equals(old.cell(), part.cell())
                    || part.cell() == null || part.hp() < 0 || old.hp() < 0 || part.hp() > old.hp()) {
                changed[index] = 0;
            } else if (part.hp() < old.hp()) {
                changed[index] = now;
            }
        }
        previous = List.copyOf(parts);
    }

    boolean hot(int index, long now) {
        return recent(index, now, 140);
    }

    boolean recent(int index, long now, long duration) {
        return changed[index] > 0 && now - changed[index] < duration;
    }

    void draw(BridgeGlass g, HoloCam eye, HullSilhouetteProjection shell, double high, double[] radii,
            ModelVector face, double since, FireResult hit) {
        if (g.f.config.motionReduced() || g.f.config.flashReduced()) {
            return;
        }
        if (face != null && hit != null && since >= 0 && since < 1 && high >= 0) {
            g.pass(BridgePrograms.PROJECTION);
            double x = face.x() * radii[0], y = face.y() * radii[1], z = face.z() * radii[2];
            if (eye.project(x, y, z, a)) {
                double radius = (.10 + since * .5) * a[3];
                g.p.bloom(a[0], a[1], radius, 0x9fd8ff, Math.exp(-since * 7) * 1.2);
                if (since < .3 && eye.project(x + 3.2 * face.x(), y + 3.2 * face.y() + .25,
                        z + 3.2 * face.z(), b)) {
                    double fade = 1 - since / .3, width = .010 + .012 * Math.min(1, hit.absorbed() / 150.);
                    g.p.line(b[0], b[1], a[0], a[1], 0x9fd8ff, fade * 1.1, width * a[3]);
                    g.p.line(b[0], b[1], a[0], a[1], 0xffffff, fade, .004 * a[3]);
                }
            }
        }
        for (var part : previous) {
            long at = changed[part.index()];
            double age = (g.f.nowMs - at) * .001;
            var cell = part.cell();
            if (cell == null || at == 0 || age > 2.2 || age < 0) {
                continue;
            }
            var p = part.marker(shell).orElse(null);
            if (p == null || p.y() > high || !eye.project(p.x(), p.y(), p.z(), a)) {
                continue;
            }
            g.pass(BridgePrograms.PROJECTION);
            g.p.bloom(a[0], a[1], (.15 + age * .5) * a[3], 0xffc27a, Math.exp(-age * 7) * 1.2);
            g.p.bloom(a[0], a[1], (.05 + age * .12) * a[3], 0xff7a2a, Math.exp(-age * 2.2) * .9);
            sparks(g, eye, p, age, (int) (at * .977) + part.index(), part.hp() == 0, face);
        }
    }

    private static double rnd(int seed) {
        double n = Math.sin(seed * 12.9898) * 43758.5453;
        return n - Math.floor(n);
    }

    private void sparks(BridgeGlass g, HoloCam eye, HullSilhouetteProjection.Marker p, double age,
            int seed, boolean dead, ModelVector face) {
        double start = 1 - Math.exp(-Math.max(0, age - .05) * 2.6), end = 1 - Math.exp(-age * 2.6);
        double dx = face == null ? 0 : face.x() * .9, dy = face == null ? 0 : face.y() * .9;
        double dz = face == null ? 0 : face.z() * .9, y = p.y() - age * age * .10;
        for (int i = 0; i < (dead ? 22 : 7); i++) {
            double life = .35 + rnd(seed + i * 7) * (dead ? 1.5 : .6);
            if (age > life) {
                continue;
            }
            double angle = rnd(seed + i * 3) * 6.283, w = rnd(seed + i * 3 + 1) * 2 - 1;
            double radius = Math.sqrt(1 - w * w), speed = (dead ? .55 : .32) * (.3 + rnd(seed + i * 3 + 2));
            double vx = (Math.cos(angle) * radius + dx) * speed, vy = (w * .9 + dy) * speed;
            double vz = (Math.sin(angle) * radius + dz) * speed;
            if (eye.project(p.x() + vx * start, y + vy * start, p.z() + vz * start, a)
                    && eye.project(p.x() + vx * end, y + vy * end, p.z() + vz * end, b)) {
                boolean hot = i % 3 == 0;
                g.p.line(a[0], a[1], b[0], b[1], hot ? 0xffe2b0 : 0xff8a3c, 1 - age / life,
                        (hot ? .011 : .006) * a[3]);
            }
        }
        if (dead && age < .7) {
            double r = age * .75;
            for (int j = 0; j < 28; j++) {
                double u = j * Math.PI / 14, v = u + Math.PI / 14;
                if (eye.project(p.x() + r * Math.cos(u), p.y(), p.z() + r * Math.sin(u), a)
                        && eye.project(p.x() + r * Math.cos(v), p.y(), p.z() + r * Math.sin(v), b)) {
                    g.p.line(a[0], a[1], b[0], b[1], 0xffb05a, (1 - age / .7) * .8, .005 * a[3]);
                }
            }
        }
    }
}
