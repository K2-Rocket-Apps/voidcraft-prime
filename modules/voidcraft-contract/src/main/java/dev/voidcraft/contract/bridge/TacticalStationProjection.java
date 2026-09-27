package dev.voidcraft.contract.bridge;

import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Tactical's own station display: every shield region's commanded and live state, no ordinary
 * ship observer receives.
 *
 * <p>Gated by role, not merely by ship relation, matching {@link EngineeringStationProjection}'s
 * own rule (ADR-0019 Decision D3): only an observer seated at a station whose permission table
 * grants {@code SHIELDS} receives region detail here. {@link #omitted()} is what everyone else,
 * including a Science- or Helm-seated crew member, receives.
 *
 * <p>Weapon, launcher, and point-defense mount status, target locks, and interference are
 * deliberately not repeated here: they already reach any {@code WEAPONS}-permitted seat —
 * Tactical's own role grant — through the existing per-observer {@code voidcraft:science} channel
 * ({@code dev.voidcraft.contract.sensor.ScienceProjection}), which this projection does not
 * duplicate.
 *
 * <p>ADR-0063 D13 adds the colour the crew has chosen for the ship's bubble: one value for the
 * ship rather than a per-region field, because the bubble is one field. It is here so the seat that
 * commands the colour can see the setting it is changing.
 *
 * @param present whether this observer is entitled
 * @param regions every shield region's state, in {@link ShieldRegion} ordinal order when present
 * @param colour the ship's bubble colour when present, empty when omitted
 */
public record TacticalStationProjection(
        boolean present, List<ShieldRegionRow> regions, Optional<ShieldColour> colour) {

    /** Exactly one row per {@link ShieldRegion}; the enum is closed, so this is fixed. */
    public static final int REGION_COUNT = ShieldRegion.values().length;

    public TacticalStationProjection {
        Objects.requireNonNull(regions, "regions");
        Objects.requireNonNull(colour, "colour");
        regions = List.copyOf(regions);
        if (present && (regions.size() != REGION_COUNT || colour.isEmpty())) {
            throw new IllegalArgumentException(
                    "a present projection must carry exactly " + REGION_COUNT + " regions and a colour");
        }
        if (!present && (!regions.isEmpty() || colour.isPresent())) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * A present projection.
     *
     * @param regions every shield region's state, in {@link ShieldRegion} ordinal order
     * @param colour the ship's bubble colour
     * @return the projection
     */
    public static TacticalStationProjection of(List<ShieldRegionRow> regions, ShieldColour colour) {
        return new TacticalStationProjection(true, regions, Optional.of(Objects.requireNonNull(colour, "colour")));
    }

    /**
     * An omitted projection: an unentitled observer receives this, not redacted rows.
     *
     * @return no regions and no colour
     */
    public static TacticalStationProjection omitted() {
        return new TacticalStationProjection(false, List.of(), Optional.empty());
    }

    /**
     * One shield region's commanded and live state.
     *
     * @param region which face
     * @param chargePermille current charge over capacity, 0 to 1000 (may exceed 1000 while
     *     overcharged)
     * @param enabled whether this region is currently allocated any power at all
     * @param collapsed whether this region has tripped and is recovering
     * @param overchargeTargetPermille the commanded overcharge ceiling; 1000 is no overcharge
     * @param targetFrequencyDeciGhz the commanded modulation frequency, tenths of a GHz
     * @param reinforcementPermille the commanded reinforcement level, 0 to 1000
     * @param feed what the power network did for this region this tick (Issue #162): whether its
     *     emitters asked for watts, and whether they got them
     * @param feedPermille watts delivered over watts demanded, in the display step the tactical
     *     readiness report uses; 1000 when fed in full and zero when the region asked for nothing
     */
    public record ShieldRegionRow(
            ShieldRegion region,
            int chargePermille,
            boolean enabled,
            boolean collapsed,
            int overchargeTargetPermille,
            int targetFrequencyDeciGhz,
            int reinforcementPermille,
            PowerFeed feed,
            int feedPermille) {

        public ShieldRegionRow {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(feed, "feed");
            if (feedPermille < 0 || feedPermille > 1000) {
                throw new IllegalArgumentException("feed permille must be 0..1000, got " + feedPermille);
            }
            if (feed == PowerFeed.FED && feedPermille != 1000
                    || (feed == PowerFeed.IDLE || feed == PowerFeed.UNFED) && feedPermille != 0) {
                throw new IllegalArgumentException(feed + " cannot carry " + feedPermille + " permille");
            }
            if (chargePermille < 0) {
                throw new IllegalArgumentException("charge permille must not be negative");
            }
        }
    }
}
