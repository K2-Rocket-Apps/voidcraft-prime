package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerCutLink;
import dev.voidcraft.model.power.PowerDeliveryLimits;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerSegmentId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShipLintPowerTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final PowerNetworkId NETWORK = new PowerNetworkId(1);
    private static final PowerNodeId GENERATOR = new PowerNodeId(1);
    private static final PowerNodeId STORAGE = new PowerNodeId(2);
    private static final PowerNodeId CONSUMER = new PowerNodeId(3);
    private static final BlockCell CONSUMER_CELL = new BlockCell(4, 5, 6);

    @Test
    void poweredNetworkWithStorageHasNoFailures() {
        PowerPublishedView view = view(
                Map.of(GENERATOR, NETWORK, STORAGE, NETWORK, CONSUMER, NETWORK),
                Map.of(NETWORK, List.of(GENERATOR, STORAGE, CONSUMER)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 100, 20, 40, 0, 0, 3)));

        List<ShipLintFinding> findings = ShipLintPower.check(view);

        assertFalse(findings.isEmpty());
        assertTrue(findings.stream().noneMatch(f -> f.severity() == ShipLintSeverity.FAIL),
                findings.toString());
        assertTrue(findings.stream().allMatch(f -> f.severity() == ShipLintSeverity.PASS),
                findings.toString());
    }

    @Test
    void isolatedConsumerNamesItsOwnShipLocalCell() {
        PowerNetworkId isolated = new PowerNetworkId(2);
        PowerPublishedView view = view(
                Map.of(GENERATOR, NETWORK, STORAGE, NETWORK, CONSUMER, isolated),
                Map.of(NETWORK, List.of(GENERATOR, STORAGE), isolated, List.of(CONSUMER)),
                Map.of(
                        NETWORK, new PowerNetworkAggregates(NETWORK, 100, 20, 0, 0, 0, 2),
                        isolated, new PowerNetworkAggregates(isolated, 0, 0, 40, 0, 0, 1)));

        ShipLintFinding failure = ShipLintPower.check(view).stream()
                .filter(f -> f.code().equals("power.consumer_no_generator"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, failure.severity());
        assertEquals(CONSUMER_CELL, failure.cell().orElseThrow());
    }

    @Test
    void ratedCutLinkCanMakeConsumerImpossibleAtAnyPriority() {
        PowerNodeId near = new PowerNodeId(4);
        PowerNodeId far = new PowerNodeId(5);
        PowerSegmentId a = new PowerSegmentId(1);
        PowerSegmentId b = new PowerSegmentId(2);
        Map<PowerNodeId, PowerNodeContribution> contributions = Map.of(
                GENERATOR, contribution(PowerNodeRole.GENERATOR, 100, 0),
                STORAGE, contribution(PowerNodeRole.STORAGE, 20, 1),
                near, contribution(PowerNodeRole.CONDUIT, 0, 2),
                far, contribution(PowerNodeRole.CONDUIT, 0, 3),
                CONSUMER, contribution(PowerNodeRole.CONSUMER, 8, 4));
        PowerPublishedView view = new PowerPublishedView(SHIP, 1, true, false,
                Map.of(GENERATOR, NETWORK, STORAGE, NETWORK, near, NETWORK,
                        far, NETWORK, CONSUMER, NETWORK),
                Map.of(NETWORK, List.of(GENERATOR, STORAGE, near, far, CONSUMER)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 100, 20, 8, 0, 0, 5)),
                Map.of(), contributions,
                new PowerDeliveryLimits(Map.of(GENERATOR, a, STORAGE, a, near, a,
                        far, b, CONSUMER, b),
                        List.of(new PowerCutLink(new PowerEdgeId(1), near, far, a, b, 4))));

        assertTrue(ShipLintPower.check(view).stream()
                .anyMatch(f -> f.code().equals("power.consumer_capacity")
                        && f.cell().orElseThrow().equals(CONSUMER_CELL)));
    }

    @Test
    void isolatedStorageDoesNotSatisfyStorageCheck() {
        PowerNetworkId isolated = new PowerNetworkId(2);
        PowerPublishedView view = view(
                Map.of(GENERATOR, NETWORK, CONSUMER, NETWORK, STORAGE, isolated),
                Map.of(NETWORK, List.of(GENERATOR, CONSUMER), isolated, List.of(STORAGE)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 100, 0, 40, 0, 0, 2),
                        isolated, new PowerNetworkAggregates(isolated, 0, 20, 0, 0, 0, 1)));

        List<ShipLintFinding> findings = ShipLintPower.check(view);
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("power.storage_absent")));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("power.isolated_node")));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("power.consumer_reachable")
                && f.severity() == ShipLintSeverity.PASS));
    }

    @Test
    void aggregateDemandAboveGenerationDoesNotFailFeasibleIndividualConsumers() {
        PowerNodeId second = new PowerNodeId(4);
        PowerPublishedView view = new PowerPublishedView(SHIP, 1, true, false,
                Map.of(GENERATOR, NETWORK, STORAGE, NETWORK, CONSUMER, NETWORK,
                        second, NETWORK),
                Map.of(NETWORK, List.of(GENERATOR, STORAGE, CONSUMER, second)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 100, 1, 120, 0, 0, 4)),
                Map.of(), Map.of(GENERATOR, contribution(PowerNodeRole.GENERATOR, 100, 0),
                        STORAGE, contribution(PowerNodeRole.STORAGE, 1, 1),
                        CONSUMER, contribution(PowerNodeRole.CONSUMER, 60, 4),
                        second, contribution(PowerNodeRole.CONSUMER, 60, 5)));

        assertTrue(ShipLintPower.check(view).stream()
                .noneMatch(f -> f.severity() == ShipLintSeverity.FAIL));
    }

    @Test
    void independentPowerChecksKeepPassesWhenAnotherCheckFails() {
        PowerNetworkId isolated = new PowerNetworkId(2);
        PowerPublishedView view = view(
                Map.of(GENERATOR, NETWORK, CONSUMER, NETWORK, STORAGE, isolated),
                Map.of(NETWORK, List.of(GENERATOR, CONSUMER), isolated, List.of(STORAGE)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 100, 0, 40, 0, 0, 2),
                        isolated, new PowerNetworkAggregates(isolated, 0, 20, 0, 0, 0, 1)));

        List<ShipLintFinding> findings = ShipLintPower.check(view);
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("power.consumer_reachable")
                && f.severity() == ShipLintSeverity.PASS));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("power.consumer_capacity")
                && f.severity() == ShipLintSeverity.PASS));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("power.storage_absent")
                && f.severity() == ShipLintSeverity.FAIL));
    }

    @Test
    void findingCapReportsTheNumberOmitted() {
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contribution(PowerNodeRole.GENERATOR, 100, 0));
        contributions.put(STORAGE, contribution(PowerNodeRole.STORAGE, 20, 1));
        for (int i = 3; i < 143; i++) {
            contributions.put(new PowerNodeId(i),
                    contribution(PowerNodeRole.CONSUMER, 1, i));
        }
        PowerPublishedView view = new PowerPublishedView(SHIP, 1, true, false,
                Map.of(GENERATOR, NETWORK, STORAGE, NETWORK),
                Map.of(NETWORK, List.of(GENERATOR, STORAGE)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 100, 20, 0, 0, 0, 2)),
                Map.of(), contributions);

        List<ShipLintFinding> findings = ShipLintPower.check(view);
        assertTrue(findings.size() <= 128);
        ShipLintFinding summary = findings.stream()
                .filter(f -> f.code().equals("power.findings_truncated.budget"))
                .findFirst().orElseThrow();
        assertEquals(ShipLintSeverity.WARN, summary.severity());
        assertTrue(summary.message().contains("omitted"), summary.message());
    }

    private static PowerNodeContribution contribution(
            PowerNodeRole role, int watts, int x) {
        return new PowerNodeContribution(role, watts, new BlockCell(x, 5, 6));
    }

    private static PowerPublishedView view(
            Map<PowerNodeId, PowerNetworkId> networkOf,
            Map<PowerNetworkId, List<PowerNodeId>> members,
            Map<PowerNetworkId, PowerNetworkAggregates> aggregates) {
        return new PowerPublishedView(SHIP, 1, true, false, networkOf, members, aggregates,
                Map.of(), Map.of(
                        GENERATOR, new PowerNodeContribution(PowerNodeRole.GENERATOR, 100,
                                new BlockCell(0, 0, 0)),
                        STORAGE, new PowerNodeContribution(PowerNodeRole.STORAGE, 20,
                                new BlockCell(1, 0, 0)),
                        CONSUMER, new PowerNodeContribution(PowerNodeRole.CONSUMER, 40,
                                CONSUMER_CELL)));
    }
}
