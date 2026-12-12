package dev.voidcraft.client.helm;

import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * The raw Issue #283 Helm readings a console receives, before anything is decided about them: the
 * throttle lever, her altitude and vertical speed, the autopilot, this console's own keypad, and
 * this seat's own navigation target; and, Issue #276, whether the hull is towing or held.
 *
 * @param throttlePermille the Helm's throttle lever, {@code [0, 1000]}
 * @param altitudeMetres her position's world y
 * @param verticalSpeedMetresPerSecond her world vertical speed
 * @param autopilot the autopilot as the server last stepped it
 * @param keypad this console's waypoint keypad
 * @param navTarget this seat's navigation target, empty when none is selected or none has arrived
 * @param tow whether the hull is towing or held, as this seat's readout last carried it
 * @param fineHover whether her hover flies Up and Down on the FINE 10 m/s climb rather than at full power
 *     (ADR-0064 Amendment 1)
 */
public record HelmNavReadings(
        int throttlePermille,
        double altitudeMetres,
        double verticalSpeedMetresPerSecond,
        Autopilot autopilot,
        Keypad keypad,
        Optional<NavTargetProjection> navTarget,
        TowState tow,
        boolean fineHover) {

    /** What a console shows before any Issue #283 reading has arrived: full throttle, nothing else. */
    public static final HelmNavReadings NONE = new HelmNavReadings(
            1000, 0.0, 0.0, Autopilot.OFF, Keypad.EMPTY, Optional.empty(), TowState.NONE);

    public HelmNavReadings {
        Objects.requireNonNull(autopilot, "autopilot");
        Objects.requireNonNull(keypad, "keypad");
        Objects.requireNonNull(navTarget, "navTarget");
        Objects.requireNonNull(tow, "tow");
        throttlePermille = Math.max(0, Math.min(1000, throttlePermille));
    }

    /**
     * The readings of a hull whose hover flies at full power.
     *
     * @param throttlePermille the Helm's throttle lever, {@code [0, 1000]}
     * @param altitudeMetres her position's world y
     * @param verticalSpeedMetresPerSecond her world vertical speed
     * @param autopilot the autopilot as the server last stepped it
     * @param keypad this console's waypoint keypad
     * @param navTarget this seat's navigation target
     * @param tow whether the hull is towing or held
     */
    public HelmNavReadings(int throttlePermille, double altitudeMetres, double verticalSpeedMetresPerSecond,
            Autopilot autopilot, Keypad keypad, Optional<NavTargetProjection> navTarget, TowState tow) {
        this(throttlePermille, altitudeMetres, verticalSpeedMetresPerSecond, autopilot, keypad, navTarget, tow, false);
    }

    /**
     * The readings of a hull neither towing nor held.
     *
     * @param throttlePermille the Helm's throttle lever, {@code [0, 1000]}
     * @param altitudeMetres her position's world y
     * @param verticalSpeedMetresPerSecond her world vertical speed
     * @param autopilot the autopilot as the server last stepped it
     * @param keypad this console's waypoint keypad
     * @param navTarget this seat's navigation target
     */
    public HelmNavReadings(int throttlePermille, double altitudeMetres, double verticalSpeedMetresPerSecond,
            Autopilot autopilot, Keypad keypad, Optional<NavTargetProjection> navTarget) {
        this(throttlePermille, altitudeMetres, verticalSpeedMetresPerSecond, autopilot, keypad, navTarget,
                TowState.NONE);
    }

    /**
     * The autopilot as the server last stepped it.
     *
     * @param mode what it is flying
     * @param status how it is getting on
     * @param lastRelease why it last let go, empty if it never has
     * @param destination where it is flying her to, whole world metres
     * @param distanceMetres how far that is
     * @param bearingDegrees the compass bearing of it, {@code [0, 359]}
     * @param etaSeconds how soon at her current closing speed
     */
    public record Autopilot(
            AutopilotMode mode,
            AutopilotStatus status,
            Optional<AutopilotRelease> lastRelease,
            Optional<Destination> destination,
            OptionalDouble distanceMetres,
            OptionalInt bearingDegrees,
            OptionalInt etaSeconds) {

        /** Never engaged. */
        public static final Autopilot OFF = new Autopilot(AutopilotMode.OFF, AutopilotStatus.OFF, Optional.empty(),
                Optional.empty(), OptionalDouble.empty(), OptionalInt.empty(), OptionalInt.empty());

        public Autopilot {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(lastRelease, "lastRelease");
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(distanceMetres, "distanceMetres");
            Objects.requireNonNull(bearingDegrees, "bearingDegrees");
            Objects.requireNonNull(etaSeconds, "etaSeconds");
        }
    }

    /**
     * A destination in whole world metres.
     *
     * @param x world x
     * @param y world y
     * @param z world z
     */
    public record Destination(long x, long y, long z) {
    }

    /**
     * One keypad axis.
     *
     * @param entered whether anything has been typed or marked into it
     * @param negative its sign
     * @param magnitude its digits
     */
    public record Axis(boolean entered, boolean negative, long magnitude) {

        /** An axis nobody has typed into. */
        public static final Axis BLANK = new Axis(false, false, 0L);
    }

    /**
     * This console's waypoint keypad.
     *
     * @param selected which axis digits go to, {@code [0, 2]}
     * @param axes X, Y and Z
     */
    public record Keypad(int selected, List<Axis> axes) {

        /** A keypad nobody has touched. */
        public static final Keypad EMPTY = new Keypad(0, List.of(Axis.BLANK, Axis.BLANK, Axis.BLANK));

        public Keypad {
            Objects.requireNonNull(axes, "axes");
            axes = List.copyOf(axes);
            if (axes.size() != 3) {
                throw new IllegalArgumentException("a keypad has three axes, got " + axes.size());
            }
            selected = Math.max(0, Math.min(2, selected));
        }
    }
}
