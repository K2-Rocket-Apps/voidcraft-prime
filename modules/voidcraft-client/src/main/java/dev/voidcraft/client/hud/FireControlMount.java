package dev.voidcraft.client.hud;

import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * The round speed the lead pip is solved for: the mount the Tactical console's fire control commands.
 *
 * <p>Issue #216 drew the pip for a <em>selected</em> mount and, with mount selection still open
 * (#211), passed none, so no seated overlay ever showed one. But the console already has a mount it
 * fires: slot one of its own {@code voidcraft:tactical_readiness} report, which that projection's own
 * contract names as "the mount the console's fire control commands" (Issue #224). That is the mount
 * the pip leads for until #211 lets a crew choose another.
 *
 * <p>Every energy-weapon kind resolves as a raycast in the tick they fire (ADR-0028), so their round
 * speed is {@link LeadSolution#HITSCAN}. Nothing here invents a muzzle speed: a hull with no energy
 * mount in slot one has no fire-control round speed, and no pip.
 */
public final class FireControlMount {

    /** The readiness slot the console's fire control commands. */
    public static final int FIRE_CONTROL_SLOT = 1;

    private FireControlMount() {
    }

    /**
     * The fire-control mount's round speed.
     *
     * @param report this seat's own readiness report, empty before one has arrived
     * @return {@link LeadSolution#HITSCAN} for a beam or spinal mount in slot one; NaN when there is no
     *     report, no mount in that slot, or that mount is inoperative
     */
    public static double roundSpeed(Optional<TacticalReadinessProjection> report) {
        Objects.requireNonNull(report, "report");
        if (report.isEmpty()) {
            return Double.NaN;
        }
        for (WeaponMountReadiness mount : report.orElseThrow().weapons()) {
            if (mount.slot() == FIRE_CONTROL_SLOT) {
                if (mount.blocking().filter(WeaponFaultCode.INOPERATIVE::equals).isPresent()) {
                    // A destroyed or disabled mount fires nothing. A charging or cooling one is still
                    // the mount being aimed, and keeps its pip.
                    return Double.NaN;
                }
                return switch (mount.kind()) {
                    case BEAM, SPINAL, PHASER_ARRAY -> LeadSolution.HITSCAN;
                    // A Nullstar homes on its own lock or flies to its aim point: no lead pip.
                    case NULLSTAR -> Double.NaN;
                    // Issue #716: a flak shell is ballistic, not hitscan; its lead is Stage 6's.
                    case FLAK -> Double.NaN;
                };
            }
        }
        return Double.NaN;
    }
}
