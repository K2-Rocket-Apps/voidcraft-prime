package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.WeaponBank;
import java.util.Objects;

/**
 * One of this hull's own weapon banks, as its own Tactical seat is shown it (Issue #272, ADR-0071):
 * how many mounts it holds, how many would fire now, and how many bear on this seat's own target.
 *
 * <p>Every count is over the whole bank, not over the mount rows the report happens to carry, so a
 * capital broadside of forty arrays reads "40 mounts, 31 ready, 12 bearing" even though only sixteen
 * rows ride the wire. It names no mount, cell or key: a bank is its two enums.
 *
 * @param bank the bank
 * @param mounts mounts in it, 1 to {@value #MAXIMUM_COUNT}
 * @param ready of those, the ones that would fire now
 * @param bearing of those, the ones whose arc holds this seat's target; 0 when the seat has none
 * @param readyBearing the ones both ready and bearing: what a bank fire at the target fires
 * @param grade the largest class in the bank, the glyph the console draws
 * @param hold why the not-ready ones are not ready; {@link BankHold#NONE} exactly when all are ready
 * @param heatPermille the hottest mount's heat over its tripping threshold, in
 *     {@link TacticalReadinessProjection#DISPLAY_STEP_PERMILLE} steps
 * @param cooldownSeconds whole seconds until the soonest not-ready mount is ready again, 0 when all
 *     are ready or none will be by waiting, at most {@value #MAXIMUM_SECONDS}
 * @param rounds for a launcher bank, rounds racked across the magazines feeding it; 0 for any other
 */
public record BankReadiness(
        WeaponBank bank,
        int mounts,
        int ready,
        int bearing,
        int readyBearing,
        ComponentGrade grade,
        BankHold hold,
        int heatPermille,
        int cooldownSeconds,
        int rounds) {

    /** The largest count a bank row carries: the byte it rides as. */
    public static final int MAXIMUM_COUNT = 255;

    /** The longest wait a bank row carries, in seconds. */
    public static final int MAXIMUM_SECONDS = 255;

    public BankReadiness {
        Objects.requireNonNull(bank, "bank");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(hold, "hold");
        TacticalReadinessProjection.requireRange(mounts, 1, MAXIMUM_COUNT, "mounts");
        TacticalReadinessProjection.requireRange(ready, 0, mounts, "ready");
        TacticalReadinessProjection.requireRange(bearing, 0, mounts, "bearing");
        TacticalReadinessProjection.requireRange(readyBearing, 0, Math.min(ready, bearing), "readyBearing");
        TacticalReadinessProjection.requireHeat(heatPermille);
        if (heatPermille % TacticalReadinessProjection.DISPLAY_STEP_PERMILLE != 0) {
            throw new IllegalArgumentException("a bank's heat rides in display steps, got " + heatPermille);
        }
        TacticalReadinessProjection.requireRange(cooldownSeconds, 0, MAXIMUM_SECONDS, "cooldownSeconds");
        TacticalReadinessProjection.requireRange(rounds, 0, MAXIMUM_COUNT, "rounds");
        if ((hold == BankHold.NONE) != (ready == mounts)) {
            throw new IllegalArgumentException("a bank holds for a reason exactly when a mount is not ready");
        }
        if (bank.family() != BankFamily.LAUNCHER && rounds != 0) {
            throw new IllegalArgumentException("only a launcher bank racks rounds");
        }
    }
}
