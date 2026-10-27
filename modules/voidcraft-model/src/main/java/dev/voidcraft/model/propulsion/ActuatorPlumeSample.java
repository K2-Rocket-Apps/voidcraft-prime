package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * One firing actuator as a client is allowed to see it: where it sits on the hull, which way it
 * pushes, which family it belongs to, and how hard it is actually firing.
 *
 * <p><b>This is Issue #157's whole presentation contract, and it is deliberately the minimum.</b>
 * It carries no component key, no newtons, no health or power fraction, no alignment cone, and no
 * {@link ActuatorExclusionReason}: a plume is a picture of emitted light, not a mirror of the
 * propulsion solution. Everything here is derived on the server from the committed
 * {@link PropulsionSolution} and is read-only by the time it reaches a client, which never derives
 * a plume from its own physics, from the hull's velocity, or from a key press.
 *
 * <p><b>The magnitude is normalised against the <i>rated</i> maximum</b>, not against the effective
 * limit the allocator was working under, so it is {@code |applied force| / maxThrustNewtons}. That
 * is the number a viewer's eye actually reads: a half-powered engine commanded to full throttle
 * burns visibly weaker than a healthy one at the same throttle, and normalising against the
 * effective limit would draw both identically.
 *
 * <p><b>The direction is the thrust direction — the force on the ship — not the exhaust
 * direction.</b> {@link ActuatorDescriptor} fixes that convention for the whole propulsion model
 * and this record keeps it, because a presentation contract that silently flips a sign is how a
 * fleet ends up drawing its plumes out of its noses. {@link #exhaustDirection()} is the one place
 * the flip happens.
 *
 * @param position the application point's displacement from the publication's explicit model anchor,
 *     on unscaled model axes; the anchor is retained alongside the ship's sample set
 * @param thrustDirection the unit direction of force on the ship, on ship axes
 * @param actuatorClass maneuvering thruster or main engine, which selects the presentation style
 * @param magnitude the applied thrust as a fraction of the rated maximum, in {@code [0, 1]},
 *     quantised to {@link #MAGNITUDE_STEPS} so a server and a client hold the same value
 * @param impaired whether health or power is holding this actuator below its rating, which the
 *     renderer shows as a sputtering, discoloured plume
 */
public record ActuatorPlumeSample(
        ModelPoint position,
        ModelVector thrustDirection,
        ActuatorClass actuatorClass,
        double magnitude,
        boolean impaired) {

    /**
     * How many steps the normalised magnitude is quantised to.
     *
     * <p>255, because one unsigned wire byte is what carries it. Quantising in the model rather
     * than in the packet writer is what lets the server's change detector, the client's store, and
     * the renderer all compare the same numbers: a coalescing rule that compares unquantised
     * values against quantised ones republishes forever over differences no viewer can see.
     */
    public static final int MAGNITUDE_STEPS = 255;

    /**
     * The magnitude below which an actuator is dark, and therefore not published at all.
     *
     * <p>Five wire steps, a shade under two percent of rated thrust. It is a <b>disclosure</b>
     * bound before it is a bandwidth one: an actuator that is not emitting light is one an observer
     * outside the hull cannot see, and publishing its position would hand every nearby player a
     * map of a ship's thruster layout for free. Below this floor nothing is sent, so what reaches
     * a client is only what the ship is visibly doing.
     */
    public static final double MIN_VISIBLE_MAGNITUDE = 5.0 / MAGNITUDE_STEPS;

    /**
     * The resolution a ship-local position is held at, in metres.
     *
     * <p>A quarter of a block. An actuator sits at the centre of a cell on a metre grid, so this
     * is four times finer than anything a placement can express, and it is what lets the wire
     * carry a coordinate as one signed short per axis instead of a float. That is not only a
     * bandwidth decision: a short cannot be {@code NaN}, cannot be an infinity, and cannot reach
     * {@code 1e30}, so the whole class of "a hostile or broken server sends a coordinate that
     * becomes {@code Infinity} in a vertex buffer" stops being representable rather than being
     * guarded against.
     */
    public static final double POSITION_STEP_METRES = 0.25;

    /**
     * The furthest a ship-local coordinate may be from the ship's own origin, in metres.
     *
     * <p>{@link Short#MAX_VALUE} steps, so every value this bound admits survives the wire exactly
     * and every value it refuses could not have been encoded. Four times the largest hull any
     * ADR-0003 tier describes.
     */
    public static final double MAX_POSITION_METRES = Short.MAX_VALUE * POSITION_STEP_METRES;

    public ActuatorPlumeSample {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(thrustDirection, "thrustDirection");
        Objects.requireNonNull(actuatorClass, "actuatorClass");
        if (!Double.isFinite(magnitude) || magnitude < 0.0 || magnitude > 1.0) {
            throw new IllegalArgumentException(
                    "magnitude must be a fraction of the rating in [0, 1], got " + magnitude);
        }
        if (Math.abs(thrustDirection.length() - 1.0) > AlignmentConstraint.UNIT_TOLERANCE) {
            throw new IllegalArgumentException(
                    "thrust direction must be unit length, got length "
                            + thrustDirection.length());
        }
        if (!withinWireRange(position)) {
            throw new IllegalArgumentException(
                    "a plume position must be within " + MAX_POSITION_METRES
                            + "m of the ship origin, got " + position);
        }
    }

    /**
     * A sample whose direction is normalised and whose magnitude is quantised here, as one act.
     *
     * <p>Mirrors {@link ActuatorDescriptor#of}: the callers that build these — the server-side
     * projector and the packet decoder — both hold a direction that is only approximately unit
     * (a descriptor's axis, or three bytes off the wire), so normalising once here is what keeps
     * the canonical constructor free to insist on a real unit vector.
     *
     * @param position the application point relative to the publication's explicit model anchor
     * @param direction any non-zero finite direction of force on the ship
     * @param actuatorClass the family
     * @param magnitude the applied fraction of the rating; clamped into {@code [0, 1]} and
     *     quantised
     * @param impaired whether health or power is holding the actuator below its rating
     * @return the sample
     */
    public static ActuatorPlumeSample of(
            ModelPoint position,
            ModelVector direction,
            ActuatorClass actuatorClass,
            double magnitude,
            boolean impaired) {
        Objects.requireNonNull(direction, "direction");
        double length = direction.length();
        if (length == 0.0 || !Double.isFinite(length)) {
            throw new IllegalArgumentException("thrust direction must be non-zero and finite");
        }
        Objects.requireNonNull(position, "position");
        return new ActuatorPlumeSample(
                quantizePosition(position),
                direction.scaled(1.0 / length),
                actuatorClass,
                quantize(magnitude),
                impaired);
    }

    /**
     * Whether a ship-local position is one the wire can carry exactly.
     *
     * @param position the candidate position
     * @return true when every axis is inside {@link #MAX_POSITION_METRES}
     */
    public static boolean withinWireRange(ModelPoint position) {
        Objects.requireNonNull(position, "position");
        return Math.abs(position.x()) <= MAX_POSITION_METRES
                && Math.abs(position.y()) <= MAX_POSITION_METRES
                && Math.abs(position.z()) <= MAX_POSITION_METRES;
    }

    /**
     * A position snapped to the wire's own resolution.
     *
     * <p>Snapped here rather than in the packet writer for the same reason the magnitude is: the
     * server's change detector compares what it is about to publish against what it published
     * last, and the client compares an arriving plume against the one it is already drawing. All
     * three comparisons have to be over the same numbers.
     *
     * @param position the ship-local position
     * @return the snapped position
     * @throws IllegalArgumentException when the position is outside {@link #MAX_POSITION_METRES}
     */
    public static ModelPoint quantizePosition(ModelPoint position) {
        Objects.requireNonNull(position, "position");
        if (!withinWireRange(position)) {
            throw new IllegalArgumentException(
                    "a plume position must be within " + MAX_POSITION_METRES
                            + "m of the ship origin, got " + position);
        }
        return new ModelPoint(
                snap(position.x()), snap(position.y()), snap(position.z()));
    }

    private static double snap(double metres) {
        return Math.round(metres / POSITION_STEP_METRES) * POSITION_STEP_METRES;
    }

    /**
     * The magnitude snapped to the wire's own resolution.
     *
     * @param magnitude any value; a non-finite or negative one becomes zero and anything at or
     *     above one becomes one
     * @return the quantised magnitude, in {@code [0, 1]}
     */
    public static double quantize(double magnitude) {
        if (!Double.isFinite(magnitude) || magnitude <= 0.0) {
            return 0.0;
        }
        if (magnitude >= 1.0) {
            return 1.0;
        }
        return Math.round(magnitude * MAGNITUDE_STEPS) / (double) MAGNITUDE_STEPS;
    }

    /**
     * Whether this actuator is emitting enough light to be worth drawing, and to be told about.
     *
     * @return true at or above {@link #MIN_VISIBLE_MAGNITUDE}
     */
    public boolean visible() {
        return magnitude >= MIN_VISIBLE_MAGNITUDE;
    }

    /**
     * The direction the exhaust leaves the nozzle in: opposite the force on the hull.
     *
     * @return the unit exhaust direction, on ship axes
     */
    public ModelVector exhaustDirection() {
        return thrustDirection.scaled(-1.0);
    }
}
