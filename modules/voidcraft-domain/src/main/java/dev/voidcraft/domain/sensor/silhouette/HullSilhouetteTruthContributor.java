package dev.voidcraft.domain.sensor.silhouette;

import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.ShipTruthContributor;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;

/**
 * Every hull has an exterior shape, so every hull's truth says {@link KnowledgeField#HULL_SILHOUETTE} exists
 * (ADR-0134). The matrix decides who is told; the shape itself is built and sent elsewhere, only for the few contacts
 * an observer would be sent one for.
 *
 * <p>Unconditional on purpose. Saying "exists" only once a shell had been scanned would make the field's arrival time a
 * reading of the scanner's queue, and a decoy (which imitates this contributor through its launcher) would then arrive
 * with it at a different moment from the hull it copies.
 */
public final class HullSilhouetteTruthContributor implements ShipTruthContributor {

    @Override
    public void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder) {
        builder.scalar(KnowledgeField.HULL_SILHOUETTE, 1L, 1L);
    }
}
