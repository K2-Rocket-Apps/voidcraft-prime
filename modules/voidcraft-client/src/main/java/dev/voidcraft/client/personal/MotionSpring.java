package dev.voidcraft.client.personal;

/**
 * A damped spring solved exactly, so a frame can ask where it is at any moment inside a tick.
 *
 * <p>The client learns what a holder is doing 20 times a second and draws several times as often. Stepping a spring
 * once a tick and drawing straight lines between the steps puts a corner in the motion at every tick, which the eye
 * reads as stutter. Here a tick only changes the goal (or the stiffness); position and speed carry on, and every
 * frame evaluates the same curve.
 *
 * <p>Time is in ticks. Within a tick {@code at} runs from 0 to 1.
 */
final class MotionSpring {

    /** Closer to its goal than this, and as slow, a spring is there: blends must reach exactly 0 and 1. */
    private static final double SETTLED = 1.0e-3;

    private final double damping;
    private final double damped;
    private double stiffness;
    private double goal;
    private double x;
    private double speed;
    /** Where in this tick {@link #x} and {@link #speed} were taken: 0, or the moment of the last push. */
    private double from;

    /**
     * @param stiffness how fast it answers, radians a tick
     * @param damping 1 to arrive without overshoot, less to follow through
     */
    MotionSpring(double stiffness, double damping) {
        this.stiffness = stiffness;
        this.damping = Math.min(1.0, damping);
        this.damped = Math.sqrt(1.0 - this.damping * this.damping);
    }

    /** Puts it somewhere at a moment of this tick, at rest, heading nowhere. */
    void place(double value, double at) {
        x = value;
        goal = value;
        speed = 0.0;
        from = Math.max(0.0, Math.min(1.0, at));
    }

    /** Closes the tick just drawn. */
    void tick() {
        advance(1.0 - from);
        from = 0.0;
        if (Math.abs(x - goal) < SETTLED && Math.abs(speed) < SETTLED) {
            x = goal;
            speed = 0.0;
        }
    }

    void goal(double value) {
        goal = value;
    }

    void goal(double value, double newStiffness) {
        goal = value;
        stiffness = newStiffness;
    }

    /** Changes its mind part way through a tick, from where it is at that moment. */
    void goal(double value, double newStiffness, double at) {
        reach(at);
        goal(value, newStiffness);
    }

    /**
     * Strikes it: it leaves from where it is, and from rest would reach {@code peak} before coming back.
     *
     * @param peak how far the blow alone carries it
     * @param at when in this tick
     */
    void push(double peak, double at) {
        reach(at);
        double first = damped < 1.0e-6 ? Math.exp(-1.0) : Math.exp(-damping * Math.acos(damping) / damped);
        speed += peak * stiffness / first;
    }

    /** @return where it is at a moment of this tick */
    double at(double moment) {
        double t = Math.max(0.0, Math.min(1.0, moment) - from);
        double offset = x - goal;
        if (damped < 1.0e-6) {
            return goal + (offset + (speed + stiffness * offset) * t) * Math.exp(-stiffness * t);
        }
        double rate = stiffness * damped;
        double swing = (speed + damping * stiffness * offset) / rate;
        return goal + Math.exp(-damping * stiffness * t)
                * (offset * Math.cos(rate * t) + swing * Math.sin(rate * t));
    }

    private void reach(double at) {
        double moment = Math.max(from, Math.min(1.0, at));
        advance(moment - from);
        from = moment;
    }

    private void advance(double t) {
        double offset = x - goal;
        double next;
        if (damped < 1.0e-6) {
            double drive = speed + stiffness * offset;
            double decay = Math.exp(-stiffness * t);
            next = (offset + drive * t) * decay;
            speed = (speed - stiffness * drive * t) * decay;
        } else {
            double rate = stiffness * damped;
            double pull = damping * stiffness;
            double swing = (speed + pull * offset) / rate;
            double decay = Math.exp(-pull * t);
            double cos = Math.cos(rate * t);
            double sin = Math.sin(rate * t);
            next = decay * (offset * cos + swing * sin);
            speed = decay * (speed * cos - (pull * swing + offset * rate) * sin);
        }
        x = goal + next;
    }
}
