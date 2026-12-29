package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a target's shield bank tells a scan.
 *
 * <p>This is the contributor that makes shield-frequency warfare a sensor problem. Issue #22 gave
 * every region a real radiated frequency and Issue #25's weapons already bypass a shield they are
 * tuned to; what was missing was any way to learn the number without being told it. A deep scan
 * read by a Science officer now discloses it exactly, and the same reading decays like everything
 * else, so a frequency is a perishable advantage rather than a permanent one.
 *
 * <p>Three fidelities of the same bank, deliberately. Whether shields are up at all is a
 * classification-tier existence flag; how much is left is a classification-tier band over the whole
 * bank; the per-region charge and the exact frequency are analysis-tier and role-gated. A crew that
 * has only classified a target knows it is shielded and roughly how badly hurt, which is what a
 * gunner needs; the rest is what a scan is for.
 *
 * <p>A collapsed or disabled region contributes no frequency, because it is not radiating one. That
 * is not a redaction — it is the absence of the thing, and ADR-0031 Decision D2 is explicit that
 * absence is disclosed by omitting the field rather than by sending a zero.
 */
public final class ShieldTruthContributor implements ShipTruthContributor {

    private final ShieldSnapshotSource shields;

    /**
     * @param shields read-only access to the authoritative shield banks
     */
    public ShieldTruthContributor(ShieldSnapshotSource shields) {
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    Optional<SurveyRegion.Partition> partitionOf(ShipKey ship) {
        return shields.snapshotOf(ship).map(bank -> SurveyRegion.partition(bank.geometry()));
    }

    @Override
    public void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(deepest, "deepest");
        Objects.requireNonNull(builder, "builder");
        if (deepest == ScanTier.NONE) {
            return;
        }
        Optional<ShieldBankSnapshot> held = shields.snapshotOf(ship);
        if (held.isEmpty()) {
            return;
        }
        Map<ShieldRegion, ShieldRegionState> regions = held.get().regions();
        List<ShieldRegion> raised = regions.entrySet().stream()
                .filter(entry -> isRaised(entry.getValue()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
        if (raised.isEmpty()) {
            return;
        }
        builder.scalar(KnowledgeField.SHIELD_PRESENCE, 1L, 1L);
        contributeStrength(builder, regions, raised);
        if (!deepest.atLeast(ScanTier.DEEP)) {
            return;
        }
        contributeRegionCharge(builder, regions, raised);
        contributeFrequency(builder, regions, raised);
    }

    /**
     * The bank-wide band is charge over capacity across every raised region, so a ship with one
     * flattened facing and five full ones reads as mostly intact — which is true, and is why the
     * per-region numbers are a separate, deeper, role-gated disclosure.
     */
    private static void contributeStrength(
            ShipTruth.Builder builder,
            Map<ShieldRegion, ShieldRegionState> regions,
            List<ShieldRegion> raised) {
        double charge = 0.0;
        double capacity = 0.0;
        for (ShieldRegion region : raised) {
            ShieldRegionState state = regions.get(region);
            charge += state.charge();
            capacity += state.capacity();
        }
        if (capacity <= 0.0) {
            return;
        }
        long scale = 1000L;
        long value = Math.max(0L, Math.min(scale, Math.round(charge / capacity * scale)));
        builder.scalar(KnowledgeField.SHIELD_STRENGTH_BAND, value, scale);
    }

    private static void contributeRegionCharge(
            ShipTruth.Builder builder,
            Map<ShieldRegion, ShieldRegionState> regions,
            List<ShieldRegion> raised) {
        int cap = DisclosureMatrix.INSTANCE.row(KnowledgeField.SHIELD_REGION_CHARGE).maximumEntries();
        int emitted = 0;
        for (ShieldRegion region : raised) {
            if (emitted >= cap) {
                return;
            }
            ShieldRegionState state = regions.get(region);
            if (state.capacity() <= 0.0) {
                continue;
            }
            long scale = 1000L;
            long value = Math.max(0L,
                    Math.min(scale, Math.round(state.charge() / state.capacity() * scale)));
            builder.scalar(KnowledgeField.SHIELD_REGION_CHARGE, value, scale);
            emitted++;
        }
    }

    /**
     * One frequency for the bank, taken from the strongest raised region.
     *
     * <p>The matrix allows one entry, and the strongest region is the honest choice: it is the
     * facing a shooter is most likely to meet, and picking the weakest would hand an attacker the
     * one number that helps them least. Regions are tie-broken by their own order so the answer is
     * deterministic rather than dependent on map iteration.
     */
    private static void contributeFrequency(
            ShipTruth.Builder builder,
            Map<ShieldRegion, ShieldRegionState> regions,
            List<ShieldRegion> raised) {
        ShieldRegion strongest = null;
        double best = -1.0;
        for (ShieldRegion region : raised) {
            double charge = regions.get(region).charge();
            if (charge > best) {
                best = charge;
                strongest = region;
            }
        }
        if (strongest == null) {
            return;
        }
        long deciGhz = Math.round(regions.get(strongest).frequency() * 10.0);
        long clamped = Math.max(ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                Math.min(ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ, deciGhz));
        builder.scalar(KnowledgeField.SHIELD_FREQUENCY_EXACT,
                clamped, ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ);
    }

    private static boolean isRaised(ShieldRegionState state) {
        return state.enabled() && !state.collapsed() && state.capacity() > 0.0;
    }
}
