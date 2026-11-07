package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.sensor.silhouette.AppearanceShellService;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import dev.voidcraft.model.transporter.TransportStage;
import java.util.Objects;
import java.util.Optional;

/**
 * What a transporter operator is shown of a hostile contact (ADR-0154 D3, decision D-04): which appearance shell, if
 * any, and whether her attitude. Pure: the tier is what the operator's ship knows her at, and the locks are the
 * server's. A friendly ship is drawn from the client's own blocks and never needs a shell.
 */
public final class ContactAppearance {

    private ContactAppearance() {
    }

    /**
     * @param tier how well the operator's ship knows her
     * @param shells her shells, when built
     * @return the DEEP shell at DEEP, the BETTER one at BETTER, nothing below or before they are built
     */
    public static Optional<HullAppearanceShell> shellFor(ScanTier tier,
            Optional<AppearanceShellService.Shells> shells) {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(shells, "shells");
        if (!tier.atLeast(ScanTier.BETTER)) {
            return Optional.empty();
        }
        return shells.map(built -> tier.atLeast(ScanTier.DEEP) ? built.deep() : built.better());
    }

    /**
     * Decision D-04: her attitude is disclosed only at DEEP while the installation's own lock on her holds (LOCKED or
     * any later stage of a transport still under way) or one of the ship's fire-control seats holds a lock on her.
     *
     * @param tier how well the operator's ship knows her
     * @param stage the installation's stage, with her as its destination
     * @param fireLocked whether a fire-control seat of the ship holds a lock on her
     * @return whether her attitude may be shown
     */
    public static boolean attitudeDisclosed(ScanTier tier, Optional<TransportStage> stage, boolean fireLocked) {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(stage, "stage");
        if (!tier.atLeast(ScanTier.DEEP)) {
            return false;
        }
        boolean transporterLock = stage.filter(held -> held.ordinal() >= TransportStage.LOCKED.ordinal()
                && held != TransportStage.CANCELLED && held != TransportStage.COMPLETED).isPresent();
        return transporterLock || fireLocked;
    }
}
