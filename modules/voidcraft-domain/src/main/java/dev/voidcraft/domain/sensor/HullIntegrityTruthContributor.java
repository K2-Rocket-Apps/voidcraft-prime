package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** Read the last structural recount. A sweep must never walk a ship's blocks. */
public final class HullIntegrityTruthContributor implements ShipTruthContributor {
    private final Function<ShipKey, Optional<ShipCombatRecord>> records;

    /** @param records authoritative combat records for the observed ships */
    public HullIntegrityTruthContributor(Function<ShipKey, Optional<ShipCombatRecord>> records) {
        this.records = Objects.requireNonNull(records, "records");
    }

    @Override
    public void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder) {
        if (!deepest.atLeast(ScanTier.BETTER)) {
            return;
        }
        records.apply(ship).ifPresent(record -> {
            var count = record.cause();
            if (count.blocks() >= 0 && count.peakBlocks() > 0 && count.peakBlocks() == record.peakBlocks()) {
                builder.scalar(KnowledgeField.HULL_INTEGRITY_BAND, count.blocks(), count.peakBlocks());
            }
        });
    }
}
