package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Validated Helm intent: stick, throttle, optional heading/velocity targets, assists, e-stop.
 *
 * <p>This is what a client may send. It is not a force, not an allocation, and not a claim that
 * the ship can do what was asked. The server admits it through the session surface, a controller
 * turns it into an {@link dev.voidcraft.model.propulsion.AccelerationRequest}, and Issue #12's
 * allocator meets that request with real actuators or reports the residual.
 *
 * <p>Axes are ship-local and right-handed: translation {@code (x, y, z)} is port/up/forward stick in
 * {@code [-1, 1]} (with the bow at +Z and +Y up, +X is the helmsman's left, ADR-0062); rotation
 * {@code (x, y, z)} is angular stick about those same ship axes (pitch about +X, yaw about +Y — a
 * positive yaw swings the bow to port — roll about +Z) in {@code [-1, 1]}. Throttle
 * scales translation only, in {@code [0, 1]}. A heading target is a unit world direction the bow
 * should point; a velocity target is a world linear velocity in m/s.
 *
 * @param translation stick translation, each axis in {@code [-1, 1]}
 * @param rotation stick rotation, each axis in {@code [-1, 1]}
 * @param headingTarget unit world heading, empty when unused
 * @param velocityTarget world linear velocity to match, empty when unused
 * @param throttle translation scale in {@code [0, 1]}
 * @param assists which assists are armed
 * @param emergencyStop when true, stick is ignored and the controller damps toward rest
 * @param handling the server-bounded response profile; legacy callers retain their existing gains
 */
public record HelmIntent(
        ModelVector translation,
        ModelVector rotation,
        Optional<WorldVector> headingTarget,
        Optional<WorldVector> velocityTarget,
        double throttle,
        AssistFlags assists,
        boolean emergencyStop,
        Handling handling) {

    /** How admitted stick input is interpreted; neither profile grants additional physical authority. */
    public enum Handling {
        LEGACY,
        FIGHTER
    }

    /** Existing capital, automation and saved intents keep the original controller semantics. */
    public HelmIntent(ModelVector translation, ModelVector rotation, Optional<WorldVector> headingTarget,
            Optional<WorldVector> velocityTarget, double throttle, AssistFlags assists, boolean emergencyStop) {
        this(translation, rotation, headingTarget, velocityTarget, throttle, assists, emergencyStop, Handling.LEGACY);
    }

    /** Idle stick, no assists, no e-stop. */
    public static final HelmIntent IDLE = new HelmIntent(
            ModelVector.ZERO,
            ModelVector.ZERO,
            Optional.empty(),
            Optional.empty(),
            0.0,
            AssistFlags.NONE,
            false);

    /**
     * Station keeping: stick centred, velocity damped, weight carried. What a helm nobody holds
     * keeps a ship in once she was carrying her own weight.
     */
    public static final HelmIntent HOLD = new HelmIntent(
            ModelVector.ZERO,
            ModelVector.ZERO,
            Optional.empty(),
            Optional.empty(),
            0.0,
            AssistFlags.HOLD,
            false);

    /** Fighter control loss keeps weight carried and damps rates without levelling the hull. */
    public static final HelmIntent FIGHTER_HOLD = new HelmIntent(
            ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(), 0.0,
            AssistFlags.FIGHTER_HOLD, false, Handling.FIGHTER);

    private static final double AXIS_LIMIT = 1.0;
    private static final double UNIT_TOLERANCE = 1.0e-9;
    /** Maximum admitted world-velocity target length, in m/s. */
    public static final double MAX_VELOCITY_METRES_PER_SECOND = 500.0;

    public HelmIntent {
        Objects.requireNonNull(translation, "translation");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(headingTarget, "headingTarget");
        Objects.requireNonNull(velocityTarget, "velocityTarget");
        Objects.requireNonNull(assists, "assists");
        Objects.requireNonNull(handling, "handling");
        requireAxis(translation, "translation");
        requireAxis(rotation, "rotation");
        if (!Double.isFinite(throttle) || throttle < 0.0 || throttle > 1.0) {
            throw new IllegalArgumentException("throttle must be in [0, 1], got " + throttle);
        }
        headingTarget.ifPresent(target -> requireUnit(target, "headingTarget"));
        velocityTarget.ifPresent(target -> {
            if (target.length() > MAX_VELOCITY_METRES_PER_SECOND) {
                throw new IllegalArgumentException(
                        "velocityTarget length must be <= " + MAX_VELOCITY_METRES_PER_SECOND
                                + ", got " + target.length());
            }
        });
    }

    /**
     * Parse an intent, mapping construction failures to {@link HelmFaultCode#INVALID_INTENT}.
     *
     * @param translation stick translation
     * @param rotation stick rotation
     * @param headingTarget optional unit world heading
     * @param velocityTarget optional world velocity
     * @param throttle translation scale
     * @param assists assist flags
     * @param emergencyStop e-stop
     * @return the intent, or {@code INVALID_INTENT}
     */
    public static HelmResult<HelmIntent> parse(
            ModelVector translation,
            ModelVector rotation,
            Optional<WorldVector> headingTarget,
            Optional<WorldVector> velocityTarget,
            double throttle,
            AssistFlags assists,
            boolean emergencyStop) {
        try {
            return HelmResult.of(new HelmIntent(
                    translation, rotation, headingTarget, velocityTarget, throttle, assists, emergencyStop));
        } catch (RuntimeException invalid) {
            return HelmResult.unavailable(HelmFaultCode.INVALID_INTENT);
        }
    }

    /**
     * This intent with e-stop set, stick zeroed, damping armed, and weight support kept if it was armed.
     *
     * @return an emergency-stop intent
     */
    public HelmIntent emergencyStopped() {
        return new HelmIntent(
                ModelVector.ZERO,
                ModelVector.ZERO,
                Optional.empty(),
                Optional.empty(),
                0.0,
                // In the air the stop keeps her weight carried, and a pilot who then walks away
                // leaves her holding station rather than falling (ADR-0064 D10).
                assists.hover() ? AssistFlags.HOLD
                        : assists.weightSupport() ? AssistFlags.FIGHTER_HOLD : AssistFlags.DAMPING,
                true, handling);
    }

    private static void requireAxis(ModelVector vector, String name) {
        if (!Double.isFinite(vector.x()) || !Double.isFinite(vector.y()) || !Double.isFinite(vector.z())) {
            throw new IllegalArgumentException(name + " axes must be finite, got " + vector);
        }
        if (Math.abs(vector.x()) > AXIS_LIMIT
                || Math.abs(vector.y()) > AXIS_LIMIT
                || Math.abs(vector.z()) > AXIS_LIMIT) {
            throw new IllegalArgumentException(name + " axes must be in [-1, 1], got " + vector);
        }
    }

    private static void requireUnit(WorldVector vector, String name) {
        double length = vector.length();
        if (Math.abs(length - 1.0) > UNIT_TOLERANCE) {
            throw new IllegalArgumentException(name + " must be a unit vector, length was " + length);
        }
    }
}
