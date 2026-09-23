package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Objects;
import java.util.Optional;

/**
 * One of this hull's own launchers and the magazine feeding it, as its own Tactical seat is shown
 * it.
 *
 * <p>{@code blocking} is the answer {@code LauncherSystem.requestLaunch} would give right now for
 * an aim inside the launcher's arc with a target designated, in the order that method checks: the
 * launcher's own operating state, its cooldown and heat (by the same
 * {@code LauncherPowerHeatMath.launch}), then the magazine. A launcher with no magazine wired to it
 * reports {@link LauncherFaultCode#LAUNCHER_UNKNOWN}, which is what the launch path itself answers,
 * and carries no {@code magazine}. Out-of-arc and no-target are the two refusals it cannot predict,
 * because both depend on the request.
 *
 * @param slot the launcher's position in this hull's launcher order, starting at one
 * @param chambered the munition family the launcher is built for
 * @param blocking why a launch request would be refused now, empty when it would be accepted
 * @param power what the power network did for this launcher this tick
 * @param alarm the launcher's thermal alarm level
 * @param heatPermille heat over the tripping threshold, 0 to {@link TacticalReadinessProjection#MAXIMUM_HEAT_PERMILLE}
 * @param cooldownSeconds whole seconds before the launcher may launch again, rounded up
 * @param magazine the magazine feeding it, empty when none is wired
 */
public record LauncherReadiness(
        int slot,
        MunitionKind chambered,
        Optional<LauncherFaultCode> blocking,
        PowerFeed power,
        ThermalAlarmLevel alarm,
        int heatPermille,
        int cooldownSeconds,
        Optional<MagazineReadiness> magazine) {

    public LauncherReadiness {
        Objects.requireNonNull(chambered, "chambered");
        Objects.requireNonNull(blocking, "blocking");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(alarm, "alarm");
        Objects.requireNonNull(magazine, "magazine");
        TacticalReadinessProjection.requireSlot(slot);
        TacticalReadinessProjection.requireHeat(heatPermille);
        TacticalReadinessProjection.requireSeconds(cooldownSeconds, "cooldownSeconds");
        if (blocking.filter(code -> code == LauncherFaultCode.OUT_OF_ARC
                || code == LauncherFaultCode.NO_TARGET_FOR_GUIDED_ROUND).isPresent()) {
            throw new IllegalArgumentException(
                    "a readiness report cannot predict " + blocking.get() + "; it depends on the request");
        }
        if (magazine.isEmpty() && blocking.isEmpty()) {
            throw new IllegalArgumentException("a launcher with no magazine cannot be ready to launch");
        }
        if (magazine.isPresent() && blocking.filter(LauncherFaultCode.LAUNCHER_UNKNOWN::equals).isPresent()) {
            throw new IllegalArgumentException("a launcher with a magazine wired is never refused for having none");
        }
        if (magazine.isEmpty() && blocking.get() == LauncherFaultCode.MAGAZINE_EMPTY) {
            throw new IllegalArgumentException("an empty magazine is a magazine; this launcher has none");
        }
    }

    /**
     * Whether a launch request aimed inside this launcher's arc, with a target designated, would be
     * accepted now.
     *
     * @return true when nothing blocks it
     */
    public boolean ready() {
        return blocking.isEmpty();
    }
}
