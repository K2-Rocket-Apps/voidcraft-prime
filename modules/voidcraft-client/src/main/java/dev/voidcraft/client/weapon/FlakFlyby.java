package dev.voidcraft.client.weapon;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Decides when a flak shell's pass is heard (Issue #716, Stage 6): once, at its closest approach to the listener, and
 * only when that approach is near enough to be a pass rather than a distant shot.
 *
 * <p>Fed once a client tick with every flak shell's distance from the listener. A shell is "passing" on the first
 * tick its distance grows again after shrinking, if the nearest it came is inside {@link #PASS_METRES}. A shell
 * fired by the listener's own ship never closes on them, so it is never heard whistling; one fired at them is.
 * Bounded by {@link #MAX_TRACKED} shells, oldest first out, and shells not seen in a tick are forgotten.
 */
public final class FlakFlyby {

    /** The nearest a shell must pass to be heard, metres. */
    public static final double PASS_METRES = 14.0;

    /** The most shells tracked at once. */
    public static final int MAX_TRACKED = 256;

    private final Map<Long, Double> nearest = new LinkedHashMap<>();
    private final Map<Long, Double> last = new LinkedHashMap<>();
    private final Set<Long> heard = new HashSet<>();
    private final Set<Long> approached = new HashSet<>();
    private final Set<Long> seen = new HashSet<>();

    /**
     * One shell's distance this tick.
     *
     * @param shellId the shell
     * @param distance metres from the listener
     * @return true exactly once, on the tick the shell is heard passing
     */
    public boolean observe(long shellId, double distance) {
        if (!Double.isFinite(distance)) {
            return false;
        }
        seen.add(shellId);
        Double previous = last.put(shellId, distance);
        double closest = Math.min(nearest.getOrDefault(shellId, distance), distance);
        nearest.put(shellId, closest);
        bound();
        if (previous == null || heard.contains(shellId)) {
            return false;
        }
        if (distance < previous) {
            approached.add(shellId);
            return false;
        }
        if (distance > previous && approached.contains(shellId) && closest <= PASS_METRES) {
            heard.add(shellId);
            return true;
        }
        return false;
    }

    /** The end of a tick: every shell not observed in it is forgotten. */
    public void endTick() {
        last.keySet().retainAll(seen);
        nearest.keySet().retainAll(seen);
        heard.retainAll(seen);
        approached.retainAll(seen);
        seen.clear();
    }

    /** @return how many shells are tracked */
    public int tracked() {
        return last.size();
    }

    /** Forgets everything. */
    public void reset() {
        last.clear();
        nearest.clear();
        heard.clear();
        approached.clear();
        seen.clear();
    }

    private void bound() {
        while (last.size() > MAX_TRACKED) {
            Iterator<Long> oldest = last.keySet().iterator();
            long id = oldest.next();
            oldest.remove();
            nearest.remove(id);
            heard.remove(id);
            approached.remove(id);
        }
    }
}
