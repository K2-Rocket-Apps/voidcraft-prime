package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-thread store of live Nullstar flashes and shockwave rings, keyed by projectile visual id.
 * Capped at {@link #MAX_ACTIVE}; the oldest is dropped first.
 */
public final class NullstarFxState {

    public static final int MAX_ACTIVE = 16;

    private static final Map<Long, Fx> ACTIVE = new LinkedHashMap<>();
    private static long tick;

    private NullstarFxState() {
    }

    /** One live detonation. */
    public static final class Fx {
        public final long id;
        public final ComponentGrade grade;
        public final double x;
        public final double y;
        public final double z;
        public final long startTick;
        public double serverRadius;
        public double finalRadius;
        public long endedAt = -1;

        Fx(long id, ComponentGrade grade, double x, double y, double z, long startTick) {
            this.id = id;
            this.grade = grade;
            this.x = x;
            this.y = y;
            this.z = z;
            this.startTick = startTick;
            this.finalRadius = NullstarRingMath.provisionalRadius(grade);
        }

        public double age(long now, double partial) {
            return (now - startTick) + partial;
        }
    }

    public static synchronized long tick() {
        return tick;
    }

    public static synchronized void advance() {
        tick++;
        List<Long> drop = new ArrayList<>();
        for (Fx fx : ACTIVE.values()) {
            if (NullstarRingMath.done(fx.grade, fx.age(tick, 0), fx.endedAt)) {
                drop.add(fx.id);
            }
        }
        drop.forEach(ACTIVE::remove);
    }

    public static synchronized void detonate(long id, ComponentGrade grade, double x, double y, double z) {
        ACTIVE.remove(id);
        while (ACTIVE.size() >= MAX_ACTIVE) {
            ACTIVE.remove(ACTIVE.keySet().iterator().next());
        }
        ACTIVE.put(id, new Fx(id, grade, x, y, z, tick));
    }

    public static synchronized void progress(long id, int radius) {
        Fx fx = ACTIVE.get(id);
        if (fx != null) {
            fx.serverRadius = Math.max(fx.serverRadius, radius);
            fx.finalRadius = Math.max(fx.finalRadius, radius);
        }
    }

    public static synchronized void end(long id, int finalRadius) {
        Fx fx = ACTIVE.get(id);
        if (fx != null) {
            fx.serverRadius = Math.max(fx.serverRadius, finalRadius);
            fx.finalRadius = Math.max(1, finalRadius);
            fx.endedAt = tick - fx.startTick;
        }
    }

    public static synchronized Collection<Fx> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(ACTIVE.values()));
    }

    public static synchronized void reset() {
        ACTIVE.clear();
    }
}
