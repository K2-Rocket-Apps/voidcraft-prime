package dev.voidcraft.application.time;

import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;

/**
 * Decides, once per server tick, whether Voidcraft's whole P0 to P10 pipeline runs this tick, and
 * which Voidcraft tick number every stamp carries.
 *
 * <p>Developer tooling only (ADR-0059). At the default {@link SimulationTimescale#NORMAL} every
 * server tick is a simulation step and {@link #simulationTick} is the identity, so a server nobody
 * has slowed stamps exactly the numbers it always stamped.
 *
 * <p><b>The accumulator is integer.</b> Each server tick adds the scale's thousandths; a step runs,
 * and a thousand is paid back, whenever the sum reaches a thousand. After {@code n} server ticks at
 * one scale the number of steps is exactly {@code floor((carried + n * thousandths) / 1000)}: 0.25
 * steps on every fourth tick, 0.1 on every tenth, and a long run cannot drift off either. A step is
 * never split and never repeated, because there is no fractional step to split or round.
 *
 * <p><b>The Voidcraft tick is the server tick minus the ticks it skipped.</b> Every cooldown,
 * deadline, lease and duration in Voidcraft is counted in ticks, so the tick it is counted against
 * must advance only when the simulation does, or a slowed weapon would recharge at full speed
 * while firing at a quarter. Subtracting skipped ticks rather than counting steps keeps two things:
 * the number is non-decreasing on every server tick, including a skipped one; a console that
 * stamps a press between steps stamps the tick the next step will run at, exactly as a console
 * does between two ticks at 1.0; and it never jumps when the scale returns to 1.0, so nothing
 * expires early because the scale changed.
 *
 * <p><b>A change takes effect on the next server tick and keeps the carried fraction.</b> Nothing
 * accumulated is thrown away or double-counted when a developer changes the scale mid-run.
 */
@CalledOn(ThreadRole.GAME)
public final class SimulationClock {

    private static final int STEP = SimulationTimescale.MAX_THOUSANDTHS;

    private SimulationTimescale scale = SimulationTimescale.NORMAL;
    private int carried;
    private long skipped;
    private long serverTicks;
    private long steps;
    private boolean steppedThisTick;

    /**
     * Advances one server tick, deciding whether this tick is a simulation step.
     *
     * <p>Called exactly once per server tick, before anything reads {@link #simulationTick}.
     *
     * @return true when the Voidcraft pipeline runs this tick
     */
    public boolean advance() {
        serverTicks++;
        carried += scale.thousandths();
        if (carried >= STEP) {
            carried -= STEP;
            steps++;
            steppedThisTick = true;
        } else {
            skipped++;
            steppedThisTick = false;
        }
        return steppedThisTick;
    }

    /**
     * What the last {@link #advance} decided.
     *
     * @return true when the current server tick is a simulation step
     */
    public boolean steppedThisTick() {
        return steppedThisTick;
    }

    /**
     * The Voidcraft tick that corresponds to a server tick number read now.
     *
     * @param serverTick the server's own tick counter
     * @return the server tick less every tick the simulation has skipped, never negative
     */
    public long simulationTick(long serverTick) {
        return Math.max(0L, serverTick - skipped);
    }

    /**
     * The scale in force.
     *
     * @return the current scale
     */
    public SimulationTimescale scale() {
        return scale;
    }

    /**
     * Changes the scale from the next server tick on.
     *
     * @param next the new scale
     * @return the scale it replaced
     */
    public SimulationTimescale set(SimulationTimescale next) {
        SimulationTimescale previous = scale;
        scale = Objects.requireNonNull(next, "next");
        return previous;
    }

    /**
     * Server ticks advanced since this clock was created.
     *
     * @return the count
     */
    public long serverTicks() {
        return serverTicks;
    }

    /**
     * Simulation steps run since this clock was created.
     *
     * @return the count
     */
    public long steps() {
        return steps;
    }

    /**
     * Server ticks on which the simulation did not step.
     *
     * @return the count, which is also how far the Voidcraft tick trails the server tick
     */
    public long skipped() {
        return skipped;
    }
}
