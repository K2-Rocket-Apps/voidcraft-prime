package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** A burst belongs to one observed health drop, not whichever shot last reached the table. */
final class TacticalImpacts {
    record Burst(int index, long at, boolean dead, ModelVector face) { }

    private final long[] changed = new long[144];
    private final List<Burst> bursts = new ArrayList<>(40);
    private List<TargetDesk.Part> previous = List.of();

    static double flash(double age) {
        return age < 0 ? 0 : .9 * Math.max(0, 1 - age * 2.5);
    }

    void reset() {
        previous = List.of();
        Arrays.fill(changed, 0);
        bursts.clear();
    }

    int count() {
        return bursts.size();
    }

    Burst burst(int index) {
        return bursts.get(index);
    }

    void observe(List<TargetDesk.Part> parts, long now, ModelVector face) {
        boolean updated = !previous.equals(parts);
        for (int i = bursts.size() - 1; i >= 0; i--) {
            var event = bursts.get(i);
            int slot = event.index();
            if (now < event.at() || now - event.at() > 2200 || slot >= parts.size()
                    || updated && !retained(parts.get(slot), previous.get(slot))) {
                bursts.remove(i);
            }
        }
        if (!updated) {
            return;
        }
        for (var part : parts) {
            int index = part.index();
            var old = index < previous.size() ? previous.get(index) : null;
            if (!retained(part, old)) {
                changed[index] = 0;
            } else if (part.hp() < old.hp()) {
                changed[index] = now;
                if (bursts.size() == 40) {
                    bursts.remove(0);
                }
                bursts.add(new Burst(index, now, part.hp() == 0, face));
            }
        }
        Arrays.fill(changed, parts.size(), changed.length, 0);
        previous = List.copyOf(parts);
    }

    private static boolean retained(TargetDesk.Part part, TargetDesk.Part old) {
        return old != null && old.index() == part.index() && old.type() == part.type()
                && old.function() == part.function() && part.cell() != null && Objects.equals(old.cell(), part.cell())
                && part.hp() >= 0 && part.hp() <= old.hp();
    }

    boolean hot(int index, long now) {
        return recent(index, now, 140);
    }

    boolean recent(int index, long now, long duration) {
        return changed[index] > 0 && now >= changed[index] && now - changed[index] < duration;
    }

    // The demo uses table units. The camera here works in the normalised coordinates of the ship.
    private static final double UNIT = 1 / BridgeTable.hullScale(false);

    void draw(BridgeTable table, BufferBuilder buffer, long now, HullSilhouetteProjection shell, double high,
            double[] radii, List<TacticalWaves.Hit> waves) {
        for (var wave : waves) {
            double age = (now - wave.atMs()) * .001;
            if (age >= 0 && age < 1) {
                shield(table, buffer, wave, radii, age);
            }
        }
        for (var event : bursts) {
            var part = previous.get(event.index());
            var p = part.marker(shell).orElse(null);
            if (p == null || p.y() > high) {
                continue;
            }
            double age = (now - event.at()) * .001;
            table.glow(buffer, p.x(), p.y(), p.z(), (.15 + age * .5) * UNIT, 0xffc27a, Math.exp(-age * 7) * 1.2);
            table.glow(buffer, p.x(), p.y(), p.z(), (.05 + age * .12) * UNIT, 0xff7a2a, Math.exp(-age * 2.2) * .9);
            sparks(table, buffer, p, age, (int) (event.at() * .977) + event.index(), event.dead(), event.face());
        }
    }

    private static void shield(BridgeTable table, BufferBuilder buffer, TacticalWaves.Hit wave, double[] radii,
            double age) {
        double d = TacticalWaves.distance(wave.dx(), wave.dy(), wave.dz(), radii);
        double x = wave.dx() * d, y = wave.dy() * d, z = wave.dz() * d;
        table.glow(buffer, x, y, z, (.10 + age * .5) * UNIT, 0x9fd8ff, Math.exp(-age * 7) * 1.2);
        if (age < .3) {
            double fade = 1 - age / .3, width = .010 + .012 * Math.min(1, wave.absorbed() / 150.);
            double u = x + wave.dx() * 3.2 * UNIT, v = y + (wave.dy() * 3.2 + .25) * UNIT;
            double w = z + wave.dz() * 3.2 * UNIT;
            table.light(buffer, u, v, w, x, y, z, width * UNIT, wave.tint(), fade * 1.1);
            table.light(buffer, u, v, w, x, y, z, .004 * UNIT, 0xffffff, fade);
        }
    }

    private static double rnd(int seed) {
        double n = Math.sin(seed * 12.9898) * 43758.5453;
        return n - Math.floor(n);
    }

    private static void sparks(BridgeTable table, BufferBuilder buffer,
            HullSilhouetteProjection.Marker p, double age,
            int seed, boolean dead, ModelVector face) {
        double start = 1 - Math.exp(-Math.max(0, age - .05) * 2.6), end = 1 - Math.exp(-age * 2.6);
        double dx = face == null ? 0 : face.x() * .9, dy = face == null ? 0 : face.y() * .9;
        double dz = face == null ? 0 : face.z() * .9, y = p.y() - age * age * .10 * UNIT;
        for (int i = 0; i < (dead ? 22 : 7); i++) {
            double life = .35 + rnd(seed + i * 7) * (dead ? 1.5 : .6);
            if (age > life) {
                continue;
            }
            double angle = rnd(seed + i * 3) * 6.283, w = rnd(seed + i * 3 + 1) * 2 - 1;
            double radius = Math.sqrt(1 - w * w), speed = (dead ? .55 : .32) * (.3 + rnd(seed + i * 3 + 2)) * UNIT;
            double vx = (Math.cos(angle) * radius + dx) * speed, vy = (w * .9 + dy) * speed;
            double vz = (Math.sin(angle) * radius + dz) * speed;
            boolean hot = i % 3 == 0;
            table.light(buffer, p.x() + vx * start, y + vy * start, p.z() + vz * start,
                    p.x() + vx * end, y + vy * end, p.z() + vz * end,
                    (hot ? .011 : .006) * UNIT, hot ? 0xffe2b0 : 0xff8a3c, 1 - age / life);
        }
        if (dead && age < .7) {
            double r = age * .75 * UNIT, x = r, z = 0;
            for (int j = 1; j <= 28; j++) {
                double t = j * 6.2831853 / 28, u = r * Math.cos(t), v = r * Math.sin(t);
                table.light(buffer, p.x() + x, p.y(), p.z() + z, p.x() + u, p.y(), p.z() + v,
                        .005 * UNIT, 0xffb05a, (1 - age / .7) * .8);
                x = u;
                z = v;
            }
        }
    }
}
