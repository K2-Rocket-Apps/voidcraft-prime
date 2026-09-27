package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Read-only power checks over the exact topology view P5 consumes. */
final class ShipLintPower {

    private static final int MAX_NODES = 8_192;
    private static final int MAX_RATED_LINKS = 64;
    private static final int MAX_RATED_PROBES = 64;
    private static final int MAX_FINDINGS = 128;

    private ShipLintPower() {
    }

    static List<ShipLintFinding> check(PowerPublishedView view) {
        Findings findings = new Findings();
        if (view.dirty() || !view.ownershipValid()) {
            findings.add(ShipLintSeverity.WARN, "power.unpublished",
                    "power topology is dirty or ownership-invalid", null);
            return findings.freeze();
        }
        if (view.contributions().isEmpty()) {
            findings.add(ShipLintSeverity.WARN, "power.absent",
                    "no power components are published for this ship", null);
            return findings.freeze();
        }
        if (view.contributions().size() > MAX_NODES) {
            findings.add(ShipLintSeverity.WARN, "power.budget",
                    "power topology exceeds " + MAX_NODES + " nodes; check incomplete", null);
            return findings.freeze();
        }

        List<PowerNetworkId> networks = new ArrayList<>(view.members().keySet());
        networks.sort(Comparator.comparingLong(PowerNetworkId::value));
        boolean allNetworksGenerated = true;
        for (PowerNetworkId network : networks) {
            PowerNetworkAggregates aggregate = view.aggregates().get(network);
            BlockCell firstCell = view.contributions().get(view.members().get(network).get(0)).cell();
            if (aggregate.generationCapacity() == 0) {
                allNetworksGenerated = false;
                findings.add(ShipLintSeverity.FAIL, "power.network_no_generator",
                        "network " + network.value() + " has no generator", firstCell);
            }
            if (aggregate.consumerDemand()
                    > (long) aggregate.generationCapacity() + aggregate.storageCapacity()) {
                findings.add(ShipLintSeverity.WARN, "power.network_overcommitted",
                        "network " + network.value() + " cannot serve all declared demand"
                                + " simultaneously", firstCell);
            }
        }
        if (allNetworksGenerated && !networks.isEmpty()) {
            findings.add(ShipLintSeverity.PASS, "power.networks_generated",
                    "all published power networks contain generation", null);
        }

        boolean hasUsableStorage = false;
        boolean allConsumersReachGenerator = true;
        boolean allConsumersFitCapacity = true;
        boolean capacityDeferred = false;
        int ratedProbes = 0;
        Map<PowerNodeId, Integer> fullStorage = fullStorage(view);
        Set<PowerNetworkId> ratedNetworks = view.delivery()
                .byNetwork(view.networkOf()).keySet();
        List<PowerNodeId> nodes = new ArrayList<>(view.contributions().keySet());
        nodes.sort(Comparator.comparingLong(PowerNodeId::value));
        for (PowerNodeId node : nodes) {
            PowerNodeContribution contribution = view.contributions().get(node);
            PowerNetworkId network = view.networkOf().get(node);
            if (network == null || view.aggregates().get(network).generationCapacity() == 0) {
                findings.add(ShipLintSeverity.FAIL, "power.isolated_node",
                        "power node " + node.value() + " has no path to generation",
                        contribution.cell());
            }
            if (contribution.role() == PowerNodeRole.STORAGE
                    && network != null
                    && view.aggregates().get(network).generationCapacity() > 0) {
                hasUsableStorage = true;
            }
            if (contribution.role() != PowerNodeRole.CONSUMER) {
                continue;
            }
            if (network == null
                    || view.aggregates().get(network).generationCapacity() == 0) {
                allConsumersReachGenerator = false;
                allConsumersFitCapacity = false;
                findings.add(ShipLintSeverity.FAIL, "power.consumer_no_generator",
                        "consumer " + node.value() + " cannot reach a generator",
                        contribution.cell());
                continue;
            }
            PowerNetworkAggregates aggregate = view.aggregates().get(network);
            long available = (long) aggregate.generationCapacity()
                    + aggregate.storageCapacity();
            if (contribution.declaredCapacity() > available) {
                allConsumersFitCapacity = false;
                findings.add(ShipLintSeverity.FAIL, "power.consumer_capacity",
                        "consumer " + node.value() + " exceeds its network's"
                                + " generation plus full storage at any priority",
                        contribution.cell());
                continue;
            }
            if (!ratedNetworks.contains(network)) {
                continue;
            }
            if (view.delivery().links().size() > MAX_RATED_LINKS) {
                capacityDeferred = true;
                continue;
            }
            if (ratedProbes >= MAX_RATED_PROBES) {
                capacityDeferred = true;
                continue;
            }
            ratedProbes++;
            PowerAllocationView hypothetical = highestPriorityProbe(view, node, fullStorage);
            PowerConsumerShare share = hypothetical.consumers().get(node);
            if (share == null || share.served() < contribution.declaredCapacity()) {
                allConsumersFitCapacity = false;
                findings.add(ShipLintSeverity.FAIL, "power.consumer_capacity",
                        "consumer " + node.value() + " cannot receive its declared watts"
                                + " through rated links at any priority",
                        contribution.cell());
            }
        }
        if (allConsumersReachGenerator) {
            findings.add(ShipLintSeverity.PASS, "power.consumer_reachable",
                    "all consumers reach generation", null);
        }
        if (capacityDeferred) {
            findings.add(ShipLintSeverity.WARN, "power.budget",
                    "rated-link capacity checks exceed " + MAX_RATED_PROBES
                            + " consumer probes or " + MAX_RATED_LINKS
                            + " rated links; remaining checks incomplete", null);
        } else if (allConsumersFitCapacity) {
            findings.add(ShipLintSeverity.PASS, "power.consumer_capacity",
                    "each consumer fits its reachable supply at highest priority", null);
        }
        if (hasUsableStorage) {
            findings.add(ShipLintSeverity.PASS, "power.storage_present",
                    "a storage component conducts in a generated network", null);
        } else {
            findings.add(ShipLintSeverity.FAIL, "power.storage_absent",
                    "no storage component conducts in a generated network", null);
        }
        return findings.freeze();
    }

    private static Map<PowerNodeId, Integer> fullStorage(PowerPublishedView view) {
        Map<PowerNodeId, Integer> full = new HashMap<>();
        for (Map.Entry<PowerNodeId, PowerNodeContribution> entry
                : view.contributions().entrySet()) {
            if (entry.getValue().role() == PowerNodeRole.STORAGE
                    && view.networkOf().containsKey(entry.getKey())) {
                full.put(entry.getKey(), entry.getValue().declaredCapacity());
            }
        }
        return full;
    }

    private static PowerAllocationView highestPriorityProbe(
            PowerPublishedView view, PowerNodeId target,
            Map<PowerNodeId, Integer> fullStorage) {
        // The allocator is pure. Put the target first while keeping the published
        // topology and all rated links intact; this answers "at any priority".
        return PowerAllocator.allocate(view, fullStorage,
                Map.of(target, PowerPriority.CRITICAL), Map.of(), List.of());
    }

    private static final class Findings {

        private final List<ShipLintFinding> kept = new ArrayList<>();
        private int omitted;

        void add(ShipLintSeverity severity, String code, String message, BlockCell cell) {
            ShipLintFinding finding = new ShipLintFinding(
                    severity, code, message, Optional.ofNullable(cell));
            if (kept.size() < MAX_FINDINGS - 1) {
                kept.add(finding);
            } else {
                omitted++;
            }
        }

        List<ShipLintFinding> freeze() {
            if (omitted > 0) {
                kept.add(new ShipLintFinding(ShipLintSeverity.WARN,
                        "power.findings_truncated.budget",
                        omitted + " power findings omitted at the " + MAX_FINDINGS
                                + "-line output cap", Optional.empty()));
            }
            return List.copyOf(kept);
        }
    }
}
