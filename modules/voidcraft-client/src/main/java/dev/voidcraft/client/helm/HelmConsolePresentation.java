package dev.voidcraft.client.helm;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The pure derivation from raw Helm readings to {@link HelmConsoleView}: no Minecraft or rendering
 * import, so every decision here is unit-testable without a client. Nothing here recomputes what
 * the allocator, the session, or the station-lease protocol already decided — it only names a lang
 * key for what they reported, the same reuse-not-rebuild rule Issue #162's Tactical console
 * follows.
 */
public final class HelmConsolePresentation {

    /** Below this speed, the velocity has no meaningful dominant axis. */
    public static final double STATIONARY_THRESHOLD_METRES_PER_SECOND = 0.05;

    /** Below this force, the last command asked for nothing worth naming a direction. */
    public static final double IDLE_THRUST_THRESHOLD_NEWTONS = 1e-3;

    private HelmConsolePresentation() {
    }

    /**
     * Derives the whole console view from one tick's raw Helm reading.
     *
     * @param present whether this seat has a Helm reading for a ship at all
     * @param status the session/allocator status
     * @param tokenHeld whether a flight control token is currently live
     * @param velocityXMetresPerSecond ship-local velocity, x
     * @param velocityYMetresPerSecond ship-local velocity, y
     * @param velocityZMetresPerSecond ship-local velocity, z
     * @param attitude this client's own reading of the ship's orientation, empty when unavailable
     * @param allocatorFault why the last solve could not run at all, empty unless {@code status} is
     *     {@code ALLOCATOR_FAILED}
     * @param requestedXNewtons the last commanded force, ship-local, x
     * @param requestedYNewtons the last commanded force, ship-local, y
     * @param requestedZNewtons the last commanded force, ship-local, z
     * @param achievedPermille how much of the requested magnitude the allocator delivered
     * @param exclusions actuators excluded from the last solve, by named reason
     * @param feasibleCount actuators the last solve saw
     * @param excludedCount actuators the last solve removed before solving
     * @param degradedCount actuators the component registry reports as not fully healthy
     * @param dampingArmed whether the damping assist is armed
     * @param headingHoldArmed whether the heading-hold assist is armed
     * @param velocityMatchArmed whether the velocity-match assist is armed
     * @param control this seat's station lease state, empty until delivered
     * @param shipAlertOrdinal the ship's ambient {@code AlertLevel} ordinal
     * @return the view
     */
    public static HelmConsoleView viewOf(
            boolean present,
            HelmStatus status,
            boolean tokenHeld,
            double velocityXMetresPerSecond,
            double velocityYMetresPerSecond,
            double velocityZMetresPerSecond,
            Optional<ShipAttitude> attitude,
            Optional<PropulsionFaultCode> allocatorFault,
            double requestedXNewtons,
            double requestedYNewtons,
            double requestedZNewtons,
            int achievedPermille,
            ActuatorExclusionSummary exclusions,
            int feasibleCount,
            int excludedCount,
            int degradedCount,
            boolean dampingArmed,
            boolean headingHoldArmed,
            boolean velocityMatchArmed,
            Optional<ControlLeaseProjection> control,
            int shipAlertOrdinal) {
        return viewOf(present, status, tokenHeld, velocityXMetresPerSecond, velocityYMetresPerSecond,
                velocityZMetresPerSecond, attitude, allocatorFault, requestedXNewtons, requestedYNewtons,
                requestedZNewtons, achievedPermille, exclusions, feasibleCount, excludedCount, degradedCount,
                dampingArmed, headingHoldArmed, velocityMatchArmed, false, control, shipAlertOrdinal);
    }

    /**
     * The same, with the hover assist's state.
     *
     * @return the view
     */
    public static HelmConsoleView viewOf(
            boolean present,
            HelmStatus status,
            boolean tokenHeld,
            double velocityXMetresPerSecond,
            double velocityYMetresPerSecond,
            double velocityZMetresPerSecond,
            Optional<ShipAttitude> attitude,
            Optional<PropulsionFaultCode> allocatorFault,
            double requestedXNewtons,
            double requestedYNewtons,
            double requestedZNewtons,
            int achievedPermille,
            ActuatorExclusionSummary exclusions,
            int feasibleCount,
            int excludedCount,
            int degradedCount,
            boolean dampingArmed,
            boolean headingHoldArmed,
            boolean velocityMatchArmed,
            boolean hoverArmed,
            Optional<ControlLeaseProjection> control,
            int shipAlertOrdinal) {
        return viewOf(present, status, tokenHeld, velocityXMetresPerSecond, velocityYMetresPerSecond,
                velocityZMetresPerSecond, attitude, allocatorFault, requestedXNewtons, requestedYNewtons,
                requestedZNewtons, achievedPermille, exclusions, feasibleCount, excludedCount, degradedCount,
                dampingArmed, headingHoldArmed, velocityMatchArmed, hoverArmed, control, shipAlertOrdinal,
                HelmNavReadings.NONE);
    }

    /**
     * The same, with Issue #283's throttle, altitude, autopilot, keypad and navigation target.
     *
     * @param nav the Issue #283 readings
     * @return the view
     */
    public static HelmConsoleView viewOf(
            boolean present,
            HelmStatus status,
            boolean tokenHeld,
            double velocityXMetresPerSecond,
            double velocityYMetresPerSecond,
            double velocityZMetresPerSecond,
            Optional<ShipAttitude> attitude,
            Optional<PropulsionFaultCode> allocatorFault,
            double requestedXNewtons,
            double requestedYNewtons,
            double requestedZNewtons,
            int achievedPermille,
            ActuatorExclusionSummary exclusions,
            int feasibleCount,
            int excludedCount,
            int degradedCount,
            boolean dampingArmed,
            boolean headingHoldArmed,
            boolean velocityMatchArmed,
            boolean hoverArmed,
            Optional<ControlLeaseProjection> control,
            int shipAlertOrdinal,
            HelmNavReadings nav) {
        return viewOf(present, status, tokenHeld, velocityXMetresPerSecond, velocityYMetresPerSecond,
                velocityZMetresPerSecond, attitude, allocatorFault, requestedXNewtons, requestedYNewtons,
                requestedZNewtons, achievedPermille, exclusions, feasibleCount, excludedCount, degradedCount,
                dampingArmed, headingHoldArmed, velocityMatchArmed, hoverArmed, false, false, false,
                control, shipAlertOrdinal, nav);
    }

    /** Derives the same view with independent fighter stabilization, damping and weight support. */
    public static HelmConsoleView viewOf(
            boolean present,
            HelmStatus status,
            boolean tokenHeld,
            double velocityXMetresPerSecond,
            double velocityYMetresPerSecond,
            double velocityZMetresPerSecond,
            Optional<ShipAttitude> attitude,
            Optional<PropulsionFaultCode> allocatorFault,
            double requestedXNewtons,
            double requestedYNewtons,
            double requestedZNewtons,
            int achievedPermille,
            ActuatorExclusionSummary exclusions,
            int feasibleCount,
            int excludedCount,
            int degradedCount,
            boolean dampingArmed,
            boolean headingHoldArmed,
            boolean velocityMatchArmed,
            boolean hoverArmed,
            boolean angularDampingArmed,
            boolean linearDampingArmed,
            boolean weightSupportArmed,
            Optional<ControlLeaseProjection> control,
            int shipAlertOrdinal,
            HelmNavReadings nav) {
        Objects.requireNonNull(nav, "nav");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(attitude, "attitude");
        Objects.requireNonNull(allocatorFault, "allocatorFault");
        Objects.requireNonNull(exclusions, "exclusions");
        Objects.requireNonNull(control, "control");
        if (!present) {
            return HelmConsoleView.absent();
        }
        double speed = length(velocityXMetresPerSecond, velocityYMetresPerSecond, velocityZMetresPerSecond);
        double requested = length(requestedXNewtons, requestedYNewtons, requestedZNewtons);
        return new HelmConsoleView(
                true,
                statusText(status),
                statusState(status),
                allocatorFaultText(allocatorFault),
                tokenHeld,
                speed,
                directionOf(velocityXMetresPerSecond, velocityYMetresPerSecond, velocityZMetresPerSecond,
                        STATIONARY_THRESHOLD_METRES_PER_SECOND),
                attitude,
                requested,
                achievedPermille,
                directionOf(requestedXNewtons, requestedYNewtons, requestedZNewtons,
                        IDLE_THRUST_THRESHOLD_NEWTONS),
                exclusionRows(exclusions),
                feasibleCount,
                excludedCount,
                degradedCount,
                dampingArmed,
                headingHoldArmed,
                velocityMatchArmed,
                hoverArmed,
                angularDampingArmed,
                linearDampingArmed,
                weightSupportArmed,
                control,
                alertText(shipAlertOrdinal),
                clampAlert(shipAlertOrdinal),
                newtonsText(requested),
                navViewOf(nav));
    }

    /**
     * A force with an SI prefix and three significant figures: {@code 840 N}, {@code 8.40 kN},
     * {@code 25.4 MN}. The owner's report read {@code Thrust 25410221 N Up}, which nobody can read at
     * a glance (Issue #283).
     *
     * @param newtons a magnitude, non-negative
     * @return the text
     */
    public static ConsoleText newtonsText(double newtons) {
        double magnitude = Double.isFinite(newtons) ? Math.abs(newtons) : 0.0;
        if (magnitude < 1_000.0) {
            return ConsoleText.of("voidcraft.unit.newtons", Math.round(magnitude));
        }
        if (magnitude < 999_500.0) {
            return ConsoleText.of("voidcraft.unit.kilonewtons", significant(magnitude / 1.0e3));
        }
        if (magnitude < 999_500_000.0) {
            return ConsoleText.of("voidcraft.unit.meganewtons", significant(magnitude / 1.0e6));
        }
        return ConsoleText.of("voidcraft.unit.giganewtons", significant(magnitude / 1.0e9));
    }

    /**
     * A distance in metres below a kilometre, in kilometres above it.
     *
     * @param metres the distance
     * @return the text
     */
    static ConsoleText distanceText(double metres) {
        double magnitude = Math.abs(metres);
        if (magnitude < 1_000.0) {
            return ConsoleText.of("voidcraft.unit.metres", tenths(magnitude));
        }
        return ConsoleText.of("voidcraft.unit.kilometres", Math.round(magnitude / 10.0) / 100.0);
    }

    /**
     * Three significant figures of a value in {@code [1, 1000)}, as a number the lang key's
     * {@code %s} prints plainly.
     */
    private static Number significant(double value) {
        if (value < 10.0) {
            return Math.round(value * 100.0) / 100.0;
        }
        if (value < 100.0) {
            return Math.round(value * 10.0) / 10.0;
        }
        return Math.round(value);
    }

    private static double tenths(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /**
     * A signed reading, with its sign spelled rather than left to a bare minus.
     *
     * @param value the value, rounded to tenths
     * @return {@code +1.2}, {@code -0.4} or {@code 0.0}
     */
    static ConsoleText signedTenths(double value) {
        double rounded = tenths(value);
        if (rounded > 0.0) {
            return ConsoleText.of("voidcraft.helm.signed.positive", rounded);
        }
        if (rounded < 0.0) {
            return ConsoleText.of("voidcraft.helm.signed.negative", -rounded);
        }
        return ConsoleText.of("voidcraft.helm.signed.zero", 0.0);
    }

    /**
     * Issue #283's readouts: throttle, altitude, autopilot, keypad and the seat's navigation target;
     * and Issue #276's tow row.
     *
     * @param nav the readings
     * @return the view
     */
    public static HelmNavView navViewOf(HelmNavReadings nav) {
        Objects.requireNonNull(nav, "nav");
        HelmNavReadings.Autopilot autopilot = nav.autopilot();
        boolean engaged = autopilot.mode() != AutopilotMode.OFF;
        ConsoleText autopilotText = engaged
                ? ConsoleText.of("voidcraft.helm.autopilot.line",
                        modeText(autopilot.mode()), statusText(autopilot.status()))
                : autopilot.lastRelease()
                        .map(release -> ConsoleText.of("voidcraft.helm.autopilot.released", releaseText(release)))
                        .orElseGet(() -> modeText(AutopilotMode.OFF));
        ConsoleText destination = engaged && autopilot.destination().isPresent()
                ? ConsoleText.of("voidcraft.helm.destination_line",
                        autopilot.destination().get().x(), autopilot.destination().get().y(),
                        autopilot.destination().get().z())
                : ConsoleText.of("voidcraft.helm.direction.none");
        ConsoleText route = engaged && autopilot.distanceMetres().isPresent()
                ? ConsoleText.of("voidcraft.helm.route_line",
                        distanceText(autopilot.distanceMetres().getAsDouble()),
                        autopilot.bearingDegrees().isPresent()
                                ? ConsoleText.of("voidcraft.helm.bearing", autopilot.bearingDegrees().getAsInt())
                                : ConsoleText.of("voidcraft.helm.direction.none"),
                        etaText(autopilot))
                : ConsoleText.of("voidcraft.helm.direction.none");
        ConsoleText target;
        ConsoleState targetState;
        if (nav.navTarget().isEmpty()) {
            target = ConsoleText.of("voidcraft.helm.target.none");
            targetState = ConsoleState.NORMAL;
        } else if (nav.navTarget().get().resolved()) {
            target = ConsoleText.of("voidcraft.helm.target_line", nav.navTarget().get().contactToken(),
                    distanceText(nav.navTarget().get().rangeMetres()));
            targetState = ConsoleState.SELECTED;
        } else {
            target = ConsoleText.of("voidcraft.helm.target_lost", nav.navTarget().get().contactToken());
            targetState = ConsoleState.WARNING;
        }
        return new HelmNavView(
                nav.fineHover()
                        ? ConsoleText.of("voidcraft.helm.throttle.fine", nav.throttlePermille() / 10)
                        : ConsoleText.of("voidcraft.console.permille_percent", nav.throttlePermille() / 10),
                nav.throttlePermille(),
                ConsoleText.of("voidcraft.helm.altitude_line", tenths(nav.altitudeMetres()),
                        signedTenths(nav.verticalSpeedMetresPerSecond())),
                autopilotText,
                autopilotState(autopilot),
                destination,
                route,
                target,
                targetState,
                List.of(keypadLine(nav.keypad(), 0), keypadLine(nav.keypad(), 1), keypadLine(nav.keypad(), 2)),
                nav.keypad().selected(),
                towText(nav.tow()),
                towState(nav.tow()));
    }

    /**
     * Issue #276's tow row: TOWING, HELD, both, or a dash — the words and nothing else, since the
     * readout names neither the other hull nor the beam.
     *
     * @param tow the hull's tow state
     * @return the line's value
     */
    static ConsoleText towText(TowState tow) {
        return ConsoleText.of(switch (tow) {
            case NONE -> "voidcraft.helm.direction.none";
            case TOWING -> "voidcraft.helm.tow.towing";
            case HELD -> "voidcraft.helm.tow.held";
            case TOWING_AND_HELD -> "voidcraft.helm.tow.towing_and_held";
        });
    }

    /**
     * How the tow row reads: a tow the Helm is flying is selected, and being held by another hull is a
     * warning, since it fights every command she flies.
     *
     * @param tow the hull's tow state
     * @return the line's state
     */
    static ConsoleState towState(TowState tow) {
        if (tow.held()) {
            return ConsoleState.WARNING;
        }
        return tow.towing() ? ConsoleState.SELECTED : ConsoleState.NORMAL;
    }

    private static ConsoleText etaText(HelmNavReadings.Autopilot autopilot) {
        if (autopilot.etaSeconds().isEmpty()) {
            return ConsoleText.of("voidcraft.helm.direction.none");
        }
        int seconds = autopilot.etaSeconds().getAsInt();
        if (seconds < 100) {
            return ConsoleText.of("voidcraft.helm.eta.seconds", seconds);
        }
        if (seconds < 100 * 60) {
            return ConsoleText.of("voidcraft.helm.eta.minutes", (seconds + 59) / 60);
        }
        return ConsoleText.of("voidcraft.helm.eta.hours", (seconds + 3599) / 3600);
    }

    private static ConsoleText keypadLine(HelmNavReadings.Keypad keypad, int axis) {
        HelmNavReadings.Axis entry = keypad.axes().get(axis);
        ConsoleText value;
        if (entry.entered()) {
            value = entry.negative()
                    ? ConsoleText.of("voidcraft.helm.keypad.value.negative", entry.magnitude())
                    : ConsoleText.of("voidcraft.helm.keypad.value.positive", entry.magnitude());
        } else {
            value = ConsoleText.of(
                    entry.negative() ? "voidcraft.helm.keypad.minus_only" : "voidcraft.helm.direction.none");
        }
        return ConsoleText.of(
                keypad.selected() == axis ? "voidcraft.helm.keypad.line.selected" : "voidcraft.helm.keypad.line",
                axisText(axis), value);
    }

    private static ConsoleText axisText(int axis) {
        return ConsoleText.of(switch (axis) {
            case 0 -> "voidcraft.helm.keypad.x";
            case 1 -> "voidcraft.helm.keypad.y";
            default -> "voidcraft.helm.keypad.z";
        });
    }

    /**
     * The autopilot's mode in words.
     *
     * @param mode the mode
     * @return the key, exhaustive over every {@link AutopilotMode}
     */
    static ConsoleText modeText(AutopilotMode mode) {
        return ConsoleText.of(switch (mode) {
            case OFF -> "voidcraft.helm.autopilot.mode.off";
            case HOLD -> "voidcraft.helm.autopilot.mode.hold";
            case GOTO -> "voidcraft.helm.autopilot.mode.goto";
            case APPROACH -> "voidcraft.helm.autopilot.mode.approach";
            case FOLLOW -> "voidcraft.helm.autopilot.mode.follow";
            case CRUISE -> "voidcraft.helm.autopilot.mode.cruise";
            case ORBIT -> "voidcraft.helm.autopilot.mode.orbit";
            case INTERCEPT -> "voidcraft.helm.autopilot.mode.intercept";
        });
    }

    /**
     * The autopilot's status in words.
     *
     * @param status the status
     * @return the key, exhaustive over every {@link AutopilotStatus}
     */
    static ConsoleText statusText(AutopilotStatus status) {
        return ConsoleText.of(switch (status) {
            case OFF -> "voidcraft.helm.autopilot.status.off";
            case HOLDING -> "voidcraft.helm.autopilot.status.holding";
            case EN_ROUTE -> "voidcraft.helm.autopilot.status.en_route";
            case ARRIVED -> "voidcraft.helm.autopilot.status.arrived";
            case TRACKING -> "voidcraft.helm.autopilot.status.tracking";
            case TARGET_LOST -> "voidcraft.helm.autopilot.status.target_lost";
            case NO_THRUST -> "voidcraft.helm.autopilot.status.no_thrust";
        });
    }

    /**
     * Why the autopilot let go, in words.
     *
     * @param release the reason
     * @return the key, exhaustive over every {@link AutopilotRelease}
     */
    static ConsoleText releaseText(AutopilotRelease release) {
        return ConsoleText.of(switch (release) {
            case COMMANDED_OFF -> "voidcraft.helm.autopilot.release.commanded_off";
            case MANUAL_INPUT -> "voidcraft.helm.autopilot.release.manual_input";
            case ALL_STOP -> "voidcraft.helm.autopilot.release.all_stop";
            case EMERGENCY_STOP -> "voidcraft.helm.autopilot.release.emergency_stop";
            case CONTROL_LOST -> "voidcraft.helm.autopilot.release.control_lost";
            case SHIP_UNLOADED -> "voidcraft.helm.autopilot.release.ship_unloaded";
            case WARP -> "voidcraft.helm.autopilot.release.warp";
        });
    }

    private static ConsoleState autopilotState(HelmNavReadings.Autopilot autopilot) {
        return switch (autopilot.status()) {
            case OFF -> ConsoleState.NORMAL;
            case TARGET_LOST, NO_THRUST -> ConsoleState.WARNING;
            default -> ConsoleState.SELECTED;
        };
    }

    /**
     * The status's lang key.
     *
     * @param status the status
     * @return the key, exhaustive over every {@link HelmStatus} member
     */
    static ConsoleText statusText(HelmStatus status) {
        Objects.requireNonNull(status, "status");
        return ConsoleText.of(switch (status) {
            case IDLE -> "voidcraft.helm.status.idle";
            case UNDER_CONTROL -> "voidcraft.helm.status.under_control";
            case EMERGENCY_STOP -> "voidcraft.helm.status.e_stop";
            case ACHIEVED -> "voidcraft.helm.status.achieved";
            case SATURATED -> "voidcraft.helm.status.saturated";
            case INFEASIBLE -> "voidcraft.helm.status.infeasible";
            case POWER_STARVED -> "voidcraft.helm.status.power_starved";
            case ALLOCATOR_FAILED -> "voidcraft.helm.status.allocator_failed";
            case DISCONNECTED -> "voidcraft.helm.status.disconnected";
            case UNLOADED -> "voidcraft.helm.status.unloaded";
        });
    }

    /**
     * How the status reads: a fault reads as a severity a pilot can act on, a nominal status reads
     * as {@link ConsoleState#NORMAL}. {@code POWER_STARVED} and {@code ALLOCATOR_FAILED} are both
     * committed faults with different fixes and are given the same severity here on purpose — the
     * distinction a pilot needs is which one it is, not which is worse, and {@link #statusText}
     * already keeps their words apart.
     *
     * @param status the status
     * @return the state, exhaustive over every {@link HelmStatus} member
     */
    static ConsoleState statusState(HelmStatus status) {
        Objects.requireNonNull(status, "status");
        return switch (status) {
            case IDLE, ACHIEVED -> ConsoleState.NORMAL;
            case UNDER_CONTROL -> ConsoleState.SELECTED;
            case SATURATED -> ConsoleState.WARNING;
            case EMERGENCY_STOP, INFEASIBLE, POWER_STARVED, ALLOCATOR_FAILED, DISCONNECTED, UNLOADED ->
                    ConsoleState.CRITICAL;
        };
    }

    /**
     * Why the last solve could not run at all, in player-readable terms.
     *
     * @param allocatorFault the fault, empty when the status is not {@code ALLOCATOR_FAILED}
     * @return the key, empty when {@code allocatorFault} is empty; exhaustive over every
     *     {@link PropulsionFaultCode} member otherwise
     */
    static Optional<ConsoleText> allocatorFaultText(Optional<PropulsionFaultCode> allocatorFault) {
        Objects.requireNonNull(allocatorFault, "allocatorFault");
        return allocatorFault.map(fault -> ConsoleText.of(switch (fault) {
            case SHIP_UNKNOWN -> "voidcraft.helm.allocator_fault.ship_unknown";
            case EPOCH_SUPERSEDED -> "voidcraft.helm.allocator_fault.epoch_superseded";
            case PHYSICS_VIEW_UNAVAILABLE -> "voidcraft.helm.allocator_fault.physics_view_unavailable";
            case UNAUTHORIZED_ORIGIN -> "voidcraft.helm.allocator_fault.unauthorized_origin";
        }));
    }

    /**
     * Which ship-local axis a vector is dominantly along, matching {@code HelmManeuvers}' own
     * button vocabulary: {@code +Z} forward, {@code -Z} back, {@code +Y} up, {@code -Y} down,
     * {@code +X} port, {@code -X} starboard (ADR-0062).
     *
     * @param x the vector's ship-local x component
     * @param y the vector's ship-local y component
     * @param z the vector's ship-local z component
     * @param threshold below this magnitude, the vector has no meaningful direction
     * @return the direction's lang key
     */
    static ConsoleText directionOf(double x, double y, double z, double threshold) {
        if (length(x, y, z) < threshold) {
            return ConsoleText.of("voidcraft.helm.direction.none");
        }
        double absX = Math.abs(x);
        double absY = Math.abs(y);
        double absZ = Math.abs(z);
        if (absZ >= absX && absZ >= absY) {
            return ConsoleText.of(z >= 0 ? "voidcraft.helm.forward" : "voidcraft.helm.back");
        }
        if (absY >= absX) {
            return ConsoleText.of(y >= 0 ? "voidcraft.helm.up" : "voidcraft.helm.down");
        }
        return ConsoleText.of(x >= 0 ? "voidcraft.helm.port" : "voidcraft.helm.starboard");
    }

    /**
     * Every named exclusion reason with at least one actuator, in the allocator's own reduction
     * order, zero counts omitted.
     *
     * @param exclusions the tally
     * @return the rows
     */
    static List<HelmConsoleView.ExclusionRow> exclusionRows(ActuatorExclusionSummary exclusions) {
        Objects.requireNonNull(exclusions, "exclusions");
        List<HelmConsoleView.ExclusionRow> rows = new ArrayList<>();
        addIfPositive(rows, "voidcraft.helm.exclusion.destroyed", exclusions.destroyed());
        addIfPositive(rows, "voidcraft.helm.exclusion.inoperative", exclusions.inoperative());
        addIfPositive(rows, "voidcraft.helm.exclusion.disabled", exclusions.disabled());
        addIfPositive(rows, "voidcraft.helm.exclusion.heat_locked", exclusions.heatLocked());
        addIfPositive(rows, "voidcraft.helm.exclusion.power_starved", exclusions.powerStarved());
        addIfPositive(rows, "voidcraft.helm.exclusion.alignment_excluded", exclusions.alignmentExcluded());
        return List.copyOf(rows);
    }

    private static void addIfPositive(List<HelmConsoleView.ExclusionRow> rows, String key, int count) {
        if (count > 0) {
            rows.add(new HelmConsoleView.ExclusionRow(ConsoleText.of(key), count));
        }
    }

    /**
     * The ship's ambient alert level in words, the same vocabulary every bridge console shares.
     *
     * @param shipAlertOrdinal the {@code AlertLevel} ordinal, clamped into range
     * @return the key
     */
    static ConsoleText alertText(int shipAlertOrdinal) {
        return ConsoleText.of(switch (clampAlert(shipAlertOrdinal)) {
            case 0 -> "voidcraft.alert.nominal";
            case 1 -> "voidcraft.alert.caution";
            case 2 -> "voidcraft.alert.warning";
            default -> "voidcraft.alert.critical";
        });
    }

    private static int clampAlert(int shipAlertOrdinal) {
        return Math.max(0, Math.min(3, shipAlertOrdinal));
    }

    private static double length(double x, double y, double z) {
        return Math.sqrt(x * x + y * y + z * z);
    }
}
