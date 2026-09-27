package dev.voidcraft.client.helm;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.station.ControlLeaseProjection;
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
                control,
                alertText(shipAlertOrdinal),
                clampAlert(shipAlertOrdinal));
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
