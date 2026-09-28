package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankSector;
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
 * @param grade the launcher's class (Issue #271): a light rack, a standard tube, a capital heavy tube
 * @param sector the face it points out of: its bank's half (Issue #272, ADR-0071)
 * @param bearing whether this seat's own designated target lies within 45 degrees of its facing
 */
public record LauncherReadiness(
        int slot,
        MunitionKind chambered,
        Optional<LauncherFaultCode> blocking,
        PowerFeed power,
        ThermalAlarmLevel alarm,
        int heatPermille,
        int cooldownSeconds,
        Optional<MagazineReadiness> magazine,
        ComponentGrade grade,
        BankSector sector,
        boolean bearing) {

    /**
     * A row as a pre-bank report described it: a standard launcher, filed under the bow sector, not
     * bearing on anything. Kept for fixtures that exercise only the readiness columns.
     *
     * @param slot the launcher's slot
     * @param chambered what it is built for
     * @param blocking why it would be refused now
     * @param power what the network did for it
     * @param alarm its thermal alarm
     * @param heatPermille its heat
     * @param cooldownSeconds its cooldown
     * @param magazine the magazine feeding it
     */
    public LauncherReadiness(int slot, MunitionKind chambered, Optional<LauncherFaultCode> blocking, PowerFeed power,
            ThermalAlarmLevel alarm, int heatPermille, int cooldownSeconds, Optional<MagazineReadiness> magazine) {
        this(slot, chambered, blocking, power, alarm, heatPermille, cooldownSeconds, magazine,
                ComponentGrade.STANDARD, BankSector.BOW, false);
    }

    public LauncherReadiness {
        Objects.requireNonNull(chambered, "chambered");
        Objects.requireNonNull(blocking, "blocking");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(alarm, "alarm");
        Objects.requireNonNull(magazine, "magazine");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(sector, "sector");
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
