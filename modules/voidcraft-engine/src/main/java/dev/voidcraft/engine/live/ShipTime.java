package dev.voidcraft.engine.live;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyView;

/**
 * Saved with a ship, including the part of a ship tick already earned in a slowed collision.
 * Every active simulation tick is accounted for once, even if the whole region had to wait.
 * Skipped global ticks have no solver result and never call {@link #next(BodyView)}.
 *
 * @param tick elapsed ship ticks
 * @param remainder finished steps towards the next ship tick
 * @param finished the body's cumulative finished-step count at the last publication
 */
public record ShipTime(long tick, int remainder, long finished) {

    private static final int STEPS = RegionConfig.STANDARD.stepsPerTick();

    public ShipTime {
        if (tick < 0 || remainder < 0 || remainder >= STEPS || finished < 0) {
            throw new IllegalArgumentException("invalid ship time");
        }
    }

    /** Advance from one published solver result. Partial solves do not count as finished steps. */
    public ShipTime next(BodyView body) {
        return next(body.activity(), body.finishedSteps());
    }

    ShipTime next(Activity activity, long completed) {
        long delta = completed - finished;
        if (completed < finished || delta > STEPS) {
            throw new IllegalArgumentException("expected one tick of the same body");
        }
        // Coasting and resting bodies keep time even with no solver samples.
        int steps = activity == Activity.AWAKE ? (int) delta : STEPS;
        int total = remainder + steps;
        return new ShipTime(Math.addExact(tick, total / STEPS), total % STEPS, completed);
    }
}
