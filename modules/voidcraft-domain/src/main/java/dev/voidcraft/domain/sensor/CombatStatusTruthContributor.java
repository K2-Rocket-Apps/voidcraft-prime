package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.function.Function;

/**
 * Issue #312: what a scan tells of whether a ship is still in the fight, read from the server's own
 * {@code ShipCombatStatusSystem}.
 *
 * <p>It contributes one bit, in the fight or out of it, and the disclosure matrix lets it through only
 * from a classification scan up ({@link KnowledgeField#COMBAT_STATUS}). Which of mission-killed or
 * destroyed she is, and the cause, stay with her own crew: they never enter the truth an enemy's scan
 * is reduced from.
 */
public final class CombatStatusTruthContributor implements ShipTruthContributor {

    private final Function<ShipKey, ShipCombatStatus> status;

    /**
     * @param status each ship's authoritative combat status
     */
    public CombatStatusTruthContributor(Function<ShipKey, ShipCombatStatus> status) {
        this.status = Objects.requireNonNull(status, "status");
    }

    @Override
    public void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(deepest, "deepest");
        Objects.requireNonNull(builder, "builder");
        if (!deepest.atLeast(ScanTier.BETTER)) {
            return;
        }
        builder.scalar(KnowledgeField.COMBAT_STATUS, status.apply(ship).inTheFight() ? 0L : 1L, 1L);
    }
}
