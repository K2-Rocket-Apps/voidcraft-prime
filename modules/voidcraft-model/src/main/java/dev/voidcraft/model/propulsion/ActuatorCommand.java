package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * What the allocator decided one actuator should do this tick.
 *
 * <p>Every command is traceable: the key names the physical component, the throttle is the
 * fraction of that actuator's <i>effective</i> limit, and the contribution is the exact
 * {@code Wrench.fromForceAt} composition of the resulting force at that actuator's position —
 * the same arithmetic Issue #11's golden tests pinned. Summing every contribution reproduces the
 * achieved wrench; nothing else is submitted, so no force reaches physics that does not appear
 * in some command.
 *
 * @param key the actuator this command drives
 * @param throttle the commanded fraction of the effective limit, in [0, 1]
 * @param forceNewtons the resulting force on ship axes: direction × effective limit × throttle
 * @param contribution that force composed about the centre of mass, per {@code Wrench.fromForceAt}
 */
public record ActuatorCommand(
        ComponentKey key, double throttle, ModelVector forceNewtons, Wrench contribution) {

    /**
     * A throttle within this distance of the limit counts as pinned.
     *
     * <p>The clamp produces exactly {@code 1.0} whenever a coordinate's unclamped optimum reaches
     * the limit, but a review showed that near-parallel columns can drive a throttle toward the
     * limit asymptotically and still sit fractionally below it when the sweep cap fires — and a
     * ship in that state is out of authority, not out of feasible directions. The tolerance is
     * shared with the allocator's outcome classification so the two can never disagree.
     */
    public static final double SATURATION_TOLERANCE = 1e-9;

    public ActuatorCommand {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(forceNewtons, "forceNewtons");
        Objects.requireNonNull(contribution, "contribution");
        if (!Double.isFinite(throttle) || throttle < 0.0 || throttle > 1.0) {
            throw new IllegalArgumentException("throttle must be in [0, 1], got " + throttle);
        }
    }

    /**
     * Whether this command pins the actuator at its limit.
     *
     * @return true when the throttle is within {@link #SATURATION_TOLERANCE} of one
     */
    public boolean saturated() {
        return throttle >= 1.0 - SATURATION_TOLERANCE;
    }
}
