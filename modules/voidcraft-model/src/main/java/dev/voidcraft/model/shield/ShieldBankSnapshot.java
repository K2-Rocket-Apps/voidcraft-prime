package dev.voidcraft.model.shield;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable per-ship shield bank: geometry plus six independent region states, and the colour the
 * crew has chosen for the ship's bubble.
 *
 * <p>The colour is ship-level rather than per region because the bubble is one field around the
 * whole ship (ADR-0063 D10); it is presentation the crew commands, and nothing that classifies,
 * absorbs or collapses reads it (ADR-0063 D13).
 *
 * @param ship the owning ship
 * @param revision monotonic mutation counter, non-negative
 * @param geometry the field box used to classify impacts
 * @param regions all six regions, keyed by {@link ShieldRegion}
 * @param colour the colour the crew has chosen for the bubble
 */
public record ShieldBankSnapshot(
        ShipKey ship,
        long revision,
        ShieldFieldGeometry geometry,
        Map<ShieldRegion, ShieldRegionState> regions,
        ShieldColour colour) {

    public ShieldBankSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(regions, "regions");
        Objects.requireNonNull(colour, "colour");
        if (revision < 0L) {
            throw new IllegalArgumentException("shield revision must not be negative, got " + revision);
        }
        EnumMap<ShieldRegion, ShieldRegionState> copy = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = regions.get(region);
            if (state == null) {
                throw new IllegalArgumentException("shield bank missing region " + region);
            }
            if (state.region() != region) {
                throw new IllegalArgumentException(
                        "region " + region + " carries state for " + state.region());
            }
            copy.put(region, state);
        }
        if (regions.size() != ShieldRegion.values().length) {
            throw new IllegalArgumentException("shield bank has extra regions " + regions.keySet());
        }
        // An emitter feeding two regions would let one delivered watt charge both quadrants, so
        // association is disjoint across the bank, not merely unique within a region.
        java.util.HashSet<dev.voidcraft.model.component.ComponentKey> claimed =
                new java.util.HashSet<>();
        for (ShieldRegionState state : copy.values()) {
            for (dev.voidcraft.model.component.ComponentKey emitter : state.emitters()) {
                if (!claimed.add(emitter)) {
                    throw new IllegalArgumentException(
                            "emitter " + emitter + " is associated with more than one region");
                }
            }
        }
        regions = Map.copyOf(copy);
    }

    /**
     * A bank in the default colour, {@link ShieldColour#DEFAULT}: a fixture's or a fresh ship's.
     *
     * <p>Code that rebuilds an existing bank must use the canonical constructor and carry the bank's
     * own colour forward, or a crew's choice is silently reset by an unrelated mutation.
     *
     * @param ship the owning ship
     * @param revision monotonic mutation counter, non-negative
     * @param geometry the field box used to classify impacts
     * @param regions all six regions, keyed by {@link ShieldRegion}
     */
    public ShieldBankSnapshot(
            ShipKey ship,
            long revision,
            ShieldFieldGeometry geometry,
            Map<ShieldRegion, ShieldRegionState> regions) {
        this(ship, revision, geometry, regions, ShieldColour.DEFAULT);
    }

    /**
     * A charged bank with default geometry.
     *
     * @param ship the owning ship
     * @param capacity per-region capacity
     * @return the snapshot at revision zero, in the default colour
     */
    public static ShieldBankSnapshot charged(ShipKey ship, double capacity) {
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, ShieldRegionState.charged(region, capacity));
        }
        return new ShieldBankSnapshot(ship, 0L, ShieldFieldGeometry.standard(), regions);
    }

    /**
     * The state of one region.
     *
     * @param region the face
     * @return the state
     */
    public ShieldRegionState region(ShieldRegion region) {
        Objects.requireNonNull(region, "region");
        return regions.get(region);
    }

    /**
     * Regions in enum order, for codecs and diagnostics.
     *
     * @return six states
     */
    public List<ShieldRegionState> regionList() {
        List<ShieldRegionState> list = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            list.add(regions.get(region));
        }
        return List.copyOf(list);
    }
}
