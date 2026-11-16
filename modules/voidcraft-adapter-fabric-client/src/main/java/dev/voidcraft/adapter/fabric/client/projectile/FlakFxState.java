package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.client.weapon.FlakBurstPlan;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The client's live flak effects (Issue #716): every burst still playing, and the class of every shell in
 * flight so its tracer is drawn at the right size.
 *
 * <p>Advanced once per client tick and only read by the renderer, so a viewscreen's nested pass draws
 * the same bursts again rather than spawning or ageing them. Bounded by the graphics quality's burst
 * budget, oldest first out, and by {@link #MAX_SHELLS} remembered shells.
 */
public final class FlakFxState {

    /** The most shells whose class is remembered. */
    public static final int MAX_SHELLS = 512;

    /** How long a shell's class is remembered after its shot, client ticks: longer than any flight. */
    public static final int SHELL_TICKS = 200;

    /**
     * One playing burst.
     *
     * @param plan its choreography
     * @param x world x
     * @param y world y
     * @param z world z
     * @param spawnTick the client tick it started
     */
    public record Burst(FlakBurstPlan.Plan plan, double x, double y, double z, long spawnTick) {
    }

    /**
     * A shell in flight.
     *
     * @param grade its class
     * @param shotTick the client tick it was fired
     */
    public record Shell(ComponentGrade grade, long shotTick) {
    }

    /**
     * A muzzle that just fired, in world space: where its flash glows.
     *
     * @param shellId the shell it fired
     * @param x world x
     * @param y world y
     * @param z world z
     * @param tick the client tick
     */
    public record Muzzle(long shellId, double x, double y, double z, long tick) {
    }

    /** The most muzzle flashes remembered at once. */
    public static final int MAX_MUZZLES = 64;

    private static final ArrayDeque<Muzzle> MUZZLES = new ArrayDeque<>();
    private static final ArrayDeque<Burst> BURSTS = new ArrayDeque<>();
    private static final Map<Long, Shell> SHELLS = new LinkedHashMap<>();
    private static long tick;

    private FlakFxState() {
    }

    /** A burst the server reported. */
    public static void burst(long shellId, double x, double y, double z, ComponentGrade grade,
            FlakBurstPlan.Quality quality) {
        if (!Double.isFinite(x + y + z)) {
            return;
        }
        BURSTS.addLast(new Burst(FlakBurstPlan.plan(grade, shellId, quality), x, y, z, tick));
        while (BURSTS.size() > quality.maxBursts()) {
            BURSTS.removeFirst();
        }
        SHELLS.remove(shellId);
    }

    /** A flak shell's launch point, from the projectile launch moment. */
    public static void muzzle(long shellId, double x, double y, double z) {
        if (!Double.isFinite(x + y + z)) {
            return;
        }
        MUZZLES.addLast(new Muzzle(shellId, x, y, z, tick));
        while (MUZZLES.size() > MAX_MUZZLES) {
            MUZZLES.removeFirst();
        }
    }

    /** @return the muzzles that fired recently, oldest first */
    public static List<Muzzle> muzzles() {
        return new ArrayList<>(MUZZLES);
    }

    /** A shell the server fired. */
    public static void shell(long shellId, ComponentGrade grade) {
        SHELLS.remove(shellId);
        SHELLS.put(shellId, new Shell(grade, tick));
        while (SHELLS.size() > MAX_SHELLS) {
            Iterator<Long> oldest = SHELLS.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    /** One client tick: the clock, then every finished burst and forgotten shell dropped. */
    public static void advance() {
        tick++;
        BURSTS.removeIf(burst -> burst.plan().finished(tick - burst.spawnTick()));
        SHELLS.values().removeIf(shell -> tick - shell.shotTick() > SHELL_TICKS);
        MUZZLES.removeIf(muzzle -> tick - muzzle.tick() > 8);
    }

    /** @return the playing bursts, oldest first */
    public static List<Burst> bursts() {
        return new ArrayList<>(BURSTS);
    }

    /** @return a shell's class and shot tick, or null when this client never saw it fired */
    public static Shell shell(long shellId) {
        return SHELLS.get(shellId);
    }

    /** @return the client tick */
    public static long tick() {
        return tick;
    }

    /** Forgets everything: a new connection. */
    public static void reset() {
        BURSTS.clear();
        SHELLS.clear();
        MUZZLES.clear();
        tick = 0L;
    }
}
