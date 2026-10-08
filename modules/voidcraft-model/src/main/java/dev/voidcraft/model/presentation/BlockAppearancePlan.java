package dev.voidcraft.model.presentation;

import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The cells whose emissive band follows one ship's committed thermal picture.
 *
 * <p>Built only from {@link ReactorThermalView} and {@link PowerPublishedView}. A generator cell
 * is included when that view already names the reactor. A conduit cell takes the load band of the
 * network the published view already places it on. Nothing here is a client wish, and nothing
 * here names a cell the published view does not already contain.
 */
public final class BlockAppearancePlan {

    private final Map<BlockCell, Integer> reactorBands;
    private final Map<BlockCell, Integer> conduitBands;

    private BlockAppearancePlan(Map<BlockCell, Integer> reactorBands, Map<BlockCell, Integer> conduitBands) {
        this.reactorBands = reactorBands;
        this.conduitBands = conduitBands;
    }

    /**
     * Plans appearance for one ship.
     *
     * @param thermal the committed reactor and network picture
     * @param published the published power nodes and their cells
     * @return the plan
     */
    public static BlockAppearancePlan of(ReactorThermalView thermal, PowerPublishedView published) {
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(published, "published");
        Map<BlockCell, Integer> reactors = new LinkedHashMap<>();
        Map<BlockCell, Integer> conduits = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, PowerNodeContribution> entry : published.contributions().entrySet()) {
            PowerNodeContribution contribution = entry.getValue();
            if (contribution.role() == PowerNodeRole.GENERATOR) {
                ReactorStatus status = thermal.reactors().get(entry.getKey());
                if (status != null) {
                    reactors.put(contribution.cell(),
                            EmissiveAppearance.reactorBand(status.alarmLevel(), status.state().heat()));
                }
            } else if (contribution.role() == PowerNodeRole.CONDUIT) {
                conduits.put(contribution.cell(), conduitBand(thermal, published, entry.getKey()));
            }
        }
        return new BlockAppearancePlan(
                Collections.unmodifiableMap(reactors),
                Collections.unmodifiableMap(conduits));
    }

    /** Reactor cells and their committed heat bands. */
    public Map<BlockCell, Integer> reactorBands() {
        return reactorBands;
    }

    /** Conduit cells and their committed load bands. */
    public Map<BlockCell, Integer> conduitBands() {
        return conduitBands;
    }

    /**
     * A stable digest of the committed inputs the plan reads.
     *
     * <p>Equal pictures hash equal. A change of alarm, heat, network load, rating, or of which
     * cell a generator or conduit occupies changes the digest, so the projection can skip
     * rebuilding its write queue while the picture is unchanged.
     *
     * @param thermal the committed reactor and network picture
     * @param published the published power nodes and their cells
     * @return the digest
     */
    public static long digest(ReactorThermalView thermal, PowerPublishedView published) {
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(published, "published");
        long hash = 0x9E3779B97F4A7C15L;
        hash = mix(hash, thermal.reactors().size());
        hash = mix(hash, thermal.networks().size());
        hash = mix(hash, published.contributions().size());
        for (PowerNodeId node : sorted(thermal.reactors().keySet())) {
            ReactorStatus status = thermal.reactors().get(node);
            hash = mix(hash, node.value());
            hash = mix(hash, status.state().heat());
            hash = mix(hash, status.alarmLevel().ordinal());
        }
        for (PowerNetworkId network : sortedNetworks(thermal.networks().keySet())) {
            NetworkLoadStatus load = thermal.networks().get(network);
            hash = mix(hash, network.value());
            hash = mix(hash, load.loadWatts());
            hash = mix(hash, load.ratingWatts());
        }
        for (PowerNodeId node : sorted(published.contributions().keySet())) {
            PowerNodeContribution contribution = published.contributions().get(node);
            if (contribution.role() != PowerNodeRole.GENERATOR
                    && contribution.role() != PowerNodeRole.CONDUIT) {
                continue;
            }
            hash = mix(hash, node.value());
            hash = mix(hash, contribution.role().ordinal());
            hash = mix(hash, contribution.cell().x());
            hash = mix(hash, contribution.cell().y());
            hash = mix(hash, contribution.cell().z());
            hash = mix(hash, published.networkOf(node).map(PowerNetworkId::value).orElse(0L));
        }
        return hash;
    }

    private static List<PowerNodeId> sorted(Set<PowerNodeId> nodes) {
        List<PowerNodeId> ordered = new ArrayList<>(nodes);
        ordered.sort(Comparator.comparingLong(PowerNodeId::value));
        return ordered;
    }

    private static List<PowerNetworkId> sortedNetworks(Set<PowerNetworkId> networks) {
        List<PowerNetworkId> ordered = new ArrayList<>(networks);
        ordered.sort(Comparator.comparingLong(PowerNetworkId::value));
        return ordered;
    }

    private static long mix(long hash, long value) {
        hash ^= value + 0x9E3779B97F4A7C15L + (hash << 6) + (hash >> 2);
        return hash;
    }

    private static int conduitBand(
            ReactorThermalView thermal, PowerPublishedView published, PowerNodeId node) {
        PowerNetworkId network = published.networkOf(node).orElse(null);
        if (network == null) {
            return 0;
        }
        NetworkLoadStatus load = thermal.networks().get(network);
        if (load == null) {
            return 0;
        }
        return EmissiveAppearance.conduitBand(load.loadWatts(), load.ratingWatts());
    }
}
