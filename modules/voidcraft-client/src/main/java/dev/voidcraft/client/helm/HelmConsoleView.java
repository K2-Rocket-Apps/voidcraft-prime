package dev.voidcraft.client.helm;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything the Helm console shows, fully decided.
 *
 * <p>Unlike Tactical's nine independently-disclosed sections, every field here is either always
 * present once {@link #present} is true (one seat's own ship never withholds part of its own
 * flight picture from itself) or is one of the two fields sourced independently of the console's
 * own status array — {@link #attitude}, read off this client's own render transform, and {@link
 * #control}, read off the {@code bridge_readout} channel — which is why only those two are {@link
 * Optional} rather than a graded {@code UNKNOWN} reading.
 *
 * @param present whether this seat has a Helm reading for a ship at all
 * @param statusText the session/allocator status, coloured by {@link #statusState}
 * @param statusState how the status reads: severity for a fault, {@link ConsoleState#NORMAL} for
 *     {@code ACHIEVED}/{@code IDLE}
 * @param allocatorFaultText why the last solve could not run at all, empty unless {@link
 *     #statusText} names {@code ALLOCATOR_FAILED}
 * @param tokenHeld whether a flight control token is currently live on this ship
 * @param speedMetresPerSecond the ship's speed, the magnitude of its velocity
 * @param speedDirection which ship-local axis the velocity is dominantly along
 * @param attitude this ship's orientation relative to the world, empty when this client's own
 *     render transform for it is not yet available
 * @param thrustRequestedNewtons the magnitude of the last commanded force
 * @param thrustAchievedPermille how much of that magnitude the allocator delivered, in
 *     thousandths; the gap {@code 1000 - this} is what saturation or starvation costs
 * @param thrustDirection which ship-local axis the requested force is dominantly along
 * @param exclusions actuators excluded from the last solve, by named reason, zero counts omitted
 * @param feasibleCount actuators the last solve saw
 * @param excludedCount actuators the last solve removed before solving
 * @param degradedCount actuators this ship's component registry reports as not fully healthy
 * @param dampingArmed whether the damping assist is armed
 * @param headingHoldArmed whether the heading-hold assist is armed
 * @param velocityMatchArmed whether the velocity-match assist is armed
 * @param hoverArmed whether the hover assist (weight support) is armed
 * @param angularDampingArmed whether independent angular stabilization is armed
 * @param linearDampingArmed whether independent linear velocity damping is armed
 * @param weightSupportArmed whether independent weight support is armed
 * @param control this seat's station lease state, empty until the {@code bridge_readout} channel
 *     has delivered one
 * @param shipConditionText the ship's ambient alert level in words
 * @param shipAlertOrdinal the ship's ambient {@code AlertLevel} ordinal, {@code [0, 3]} — carried
 *     raw rather than degraded through {@link ConsoleState}'s three-tier severity, so the panel can
 *     still draw the alert ramp's own four colours the way every bridge console's border already
 *     does
 * @param thrustText {@code thrustRequestedNewtons} with an SI prefix — {@code 25.4 MN}, not
 *     {@code 25410221 N} (Issue #283)
 * @param nav the throttle, altitude, autopilot, keypad and navigation-target readouts (Issue #283)
 */
public record HelmConsoleView(
        boolean present,
        ConsoleText statusText,
        ConsoleState statusState,
        Optional<ConsoleText> allocatorFaultText,
        boolean tokenHeld,
        double speedMetresPerSecond,
        ConsoleText speedDirection,
        Optional<ShipAttitude> attitude,
        double thrustRequestedNewtons,
        int thrustAchievedPermille,
        ConsoleText thrustDirection,
        List<ExclusionRow> exclusions,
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
        ConsoleText shipConditionText,
        int shipAlertOrdinal,
        ConsoleText thrustText,
        HelmNavView nav) {

    public HelmConsoleView {
        Objects.requireNonNull(thrustText, "thrustText");
        Objects.requireNonNull(nav, "nav");
        Objects.requireNonNull(statusText, "statusText");
        Objects.requireNonNull(statusState, "statusState");
        Objects.requireNonNull(allocatorFaultText, "allocatorFaultText");
        Objects.requireNonNull(speedDirection, "speedDirection");
        Objects.requireNonNull(attitude, "attitude");
        Objects.requireNonNull(thrustDirection, "thrustDirection");
        Objects.requireNonNull(exclusions, "exclusions");
        exclusions = List.copyOf(exclusions);
        Objects.requireNonNull(control, "control");
        Objects.requireNonNull(shipConditionText, "shipConditionText");
        if (thrustAchievedPermille < 0 || thrustAchievedPermille > 1000) {
            throw new IllegalArgumentException(
                    "thrustAchievedPermille must be in [0, 1000], got " + thrustAchievedPermille);
        }
        if (feasibleCount < 0 || excludedCount < 0 || degradedCount < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
        if (shipAlertOrdinal < 0 || shipAlertOrdinal > 3) {
            throw new IllegalArgumentException("shipAlertOrdinal must be in [0, 3], got " + shipAlertOrdinal);
        }
    }

    /** All reported assist names, preserving the difference between hover and independent support. */
    public List<ConsoleText> assistLabels() {
        java.util.ArrayList<ConsoleText> labels = new java.util.ArrayList<>();
        if (hoverArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.hover"));
        if (dampingArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.damping"));
        if (angularDampingArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.angular_damping"));
        if (linearDampingArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.linear_damping"));
        if (weightSupportArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.weight_support"));
        if (headingHoldArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.heading_hold"));
        if (velocityMatchArmed) labels.add(ConsoleText.of("voidcraft.helm.assists.velocity_match"));
        return List.copyOf(labels);
    }

    /**
     * A "no signal" view: the console has nothing to show for this ship.
     *
     * @return the empty view
     */
    public static HelmConsoleView absent() {
        return new HelmConsoleView(
                false,
                ConsoleText.of("voidcraft.helm.status.idle"),
                ConsoleState.DISABLED,
                Optional.empty(),
                false,
                0.0,
                ConsoleText.of("voidcraft.helm.direction.none"),
                Optional.empty(),
                0.0,
                1000,
                ConsoleText.of("voidcraft.helm.direction.none"),
                List.of(),
                0,
                0,
                0,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                Optional.empty(),
                ConsoleText.of("voidcraft.alert.nominal"),
                0,
                HelmConsolePresentation.newtonsText(0.0),
                HelmConsolePresentation.navViewOf(HelmNavReadings.NONE));
    }

    /**
     * How many actuators one named reason excluded from the last solve.
     *
     * @param label the reason's lang key
     * @param count how many, always positive: a zero count is omitted rather than carried as a row
     */
    public record ExclusionRow(ConsoleText label, int count) {

        public ExclusionRow {
            Objects.requireNonNull(label, "label");
            if (count <= 0) {
                throw new IllegalArgumentException("an exclusion row's count must be positive, got " + count);
            }
        }
    }
}
