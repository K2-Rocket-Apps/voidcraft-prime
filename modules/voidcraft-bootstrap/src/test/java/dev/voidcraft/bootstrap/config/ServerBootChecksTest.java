package dev.voidcraft.bootstrap.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.engine.ShipLoadDistances;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

final class ServerBootChecksTest {

    @Test
    void shortAdapterDistanceWarnsWithTheRequiredHullSize() {
        List<ServerBootChecks.Check> checks = ServerBootChecks.environment(
                () -> new ShipLoadDistances(32, 96), 4L << 30, 95, 3L << 30, false, true);
        assertTrue(checks.stream().anyMatch(check -> check.warning() && check.message().contains("shipLoadDistance")
                && check.message().contains("32") && check.message().contains("95")));
    }

    @Test
    void expandedFleetIsCheckedAgainstTheAdapter() {
        List<ServerBootChecks.Check> checks = ServerBootChecks.environment(
                () -> new ShipLoadDistances(1, 160), 4L << 30, MatchDefinition.alphaFleetBattle(2), false, true);
        assertTrue(checks.stream().anyMatch(check -> check.warning() && check.message().contains("largestRosterHull")));
        assertTrue(checks.stream().anyMatch(check -> check.warning() && check.message().contains("5.00 GiB")));
    }

    @Test
    void productionWarnsAboutDevCommandsAndLowHeap() {
        List<ServerBootChecks.Check> checks = ServerBootChecks.environment(
                () -> new ShipLoadDistances(128, 160), 1L << 30, 95, 3L << 30, true, true);
        assertTrue(checks.stream().anyMatch(check -> check.warning() && check.message().contains("devCommands=true")));
        assertTrue(checks.stream().anyMatch(check -> check.warning() && check.message().contains("heap")));
        assertTrue(checks.stream().anyMatch(check -> !check.warning() && check.message().contains("shipLoadDistance")));
        assertFalse(ServerBootChecks.environment(() -> new ShipLoadDistances(128, 160), 4L << 30, 95, 3L << 30,
                true, false).stream().anyMatch(ServerBootChecks.Check::warning));
    }
}
