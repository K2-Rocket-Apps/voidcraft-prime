package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Objects;
import java.util.Optional;

/**
 * One of this hull's own energy-weapon mounts, as its own Tactical seat is shown it.
 *
 * <p>{@code blocking} is the answer {@code WeaponSystem.requestFire} would give right now for an
 * aim inside the mount's arc — computed by the same {@code WeaponPowerHeatMath.fire} the fire path
 * runs, from the same committed state, so the console and the pipeline cannot disagree about why a
 * mount will not fire. Out-of-arc and own hull in line are the refusals it cannot predict, because
 * they depend on an aim the report does not have.
 *
 * <p>The mount is named by its slot — its position in the hull's own mount order, starting at one
 * — and never by component key or cell. Slot one is the mount the console's fire control commands.
 *
 * @param slot the mount's position in this hull's mount order, starting at one
 * @param kind the mount's weapon family
 * @param blocking why a fire request would be refused now, empty when it would be accepted
 * @param capacitorPermille stored shot energy over capacitor capacity, 0 to 1000
 * @param shotPermille one shot's energy cost over capacitor capacity, 1 to 1000
 * @param power what the power network did for this mount this tick
 * @param alarm the mount's thermal alarm level
 * @param heatPermille heat over the tripping threshold, 0 to {@link TacticalReadinessProjection#MAXIMUM_HEAT_PERMILLE}
 * @param cooldownSeconds whole seconds before the mount may fire again, rounded up
 * @param grade the mount's class (Issue #271), the glyph the console draws beside it
 * @param sector the face it points out of: its bank's half (Issue #272, ADR-0071)
 * @param bearing whether this seat's own designated target lies inside the mount's arc
 */
public record WeaponMountReadiness(
        int slot,
        WeaponKind kind,
        Optional<WeaponFaultCode> blocking,
        int capacitorPermille,
        int shotPermille,
        PowerFeed power,
        ThermalAlarmLevel alarm,
        int heatPermille,
        int cooldownSeconds,
        ComponentGrade grade,
        BankSector sector,
        boolean bearing) {

    public WeaponMountReadiness {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(blocking, "blocking");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(alarm, "alarm");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(sector, "sector");
        TacticalReadinessProjection.requireSlot(slot);
        TacticalReadinessProjection.requireRange(capacitorPermille, 0, 1000, "capacitorPermille");
        TacticalReadinessProjection.requireRange(shotPermille, 1, 1000, "shotPermille");
        TacticalReadinessProjection.requireHeat(heatPermille);
        TacticalReadinessProjection.requireSeconds(cooldownSeconds, "cooldownSeconds");
        if (blocking.filter(code -> code == WeaponFaultCode.OUT_OF_ARC
                || code == WeaponFaultCode.WEAPON_UNKNOWN
                || code == WeaponFaultCode.OWN_HULL_IN_LINE).isPresent()) {
            throw new IllegalArgumentException(
                    "a readiness report cannot predict " + blocking.get() + "; it depends on the request");
        }
    }

    /**
     * A row as a pre-bank report described it: a standard mount, filed under the bow sector, not
     * bearing on anything. Kept for fixtures that exercise only the readiness columns.
     *
     * @param slot the mount's slot
     * @param kind its family
     * @param blocking why it would be refused now
     * @param capacitorPermille its charge
     * @param shotPermille one shot's cost
     * @param power what the network did for it
     * @param alarm its thermal alarm
     * @param heatPermille its heat
     * @param cooldownSeconds its cooldown
     */
    public WeaponMountReadiness(int slot, WeaponKind kind, Optional<WeaponFaultCode> blocking,
            int capacitorPermille, int shotPermille, PowerFeed power, ThermalAlarmLevel alarm, int heatPermille,
            int cooldownSeconds) {
        this(slot, kind, blocking, capacitorPermille, shotPermille, power, alarm, heatPermille, cooldownSeconds,
                ComponentGrade.STANDARD, BankSector.BOW, false);
    }

    /**
     * Whether a fire request aimed inside this mount's arc would be accepted now.
     *
     * @return true when nothing blocks it
     */
    public boolean ready() {
        return blocking.isEmpty();
    }
}
