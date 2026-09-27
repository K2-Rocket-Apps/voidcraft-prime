package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShipLintConformanceTest {

    @Test
    void placedPowerGeneratorDoesNotCountAsAReactor() {
        assertTrue(ShipLint.isReactorSource(Optional.of(PowerTypes.REACTOR_CORE_BLOCK)));
        assertTrue(!ShipLint.isReactorSource(Optional.of(PowerTypes.GENERATOR_BLOCK)));
        assertTrue(ShipLint.isReactorSource(Optional.empty()),
                "legacy fixture generators have no placed-block provenance");
    }

    @Test
    void patrolReportsEveryOffByOneCount() {
        Map<String, Integer> systems = new LinkedHashMap<>(Map.of(
                "power-network", 2, "shield-quadrant", 6, "thruster-group", 4,
                "weapon-mount", 4, "life-support-unit", 2, "sensor-array", 2,
                "reactor", 1, "coolant-loop", 1, "bulkhead-controller", 2));
        systems.put("reactor", 2);

        var findings = ShipLintConformance.check(
                "ship-patrol", OptionalInt.of(25_001), 151, 31, systems);

        assertEquals(4, findings.stream().filter(f -> f.severity() == ShipLintSeverity.FAIL).count());
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("class.blocks")
                && f.message().contains("25,000") && f.message().contains("25,001")));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("class.components")));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("class.compartments")));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("class.system.reactor")));
        assertTrue(findings.stream().noneMatch(f -> f.severity() == ShipLintSeverity.WARN));
    }

    @Test
    void exactPatrolAndUnknownMetricsAreDistinguished() {
        Map<String, Integer> systems = Map.of(
                "power-network", 2, "shield-quadrant", 6, "thruster-group", 4,
                "weapon-mount", 4, "life-support-unit", 2, "sensor-array", 2,
                "reactor", 1, "coolant-loop", 1, "bulkhead-controller", 2);
        var exact = ShipLintConformance.check(
                "ship-patrol", OptionalInt.of(25_000), 150, 30, systems);
        assertEquals(ShipLintSeverity.PASS, exact.get(0).severity());
        assertTrue(exact.stream().allMatch(f -> f.severity() == ShipLintSeverity.PASS));

        var unknown = ShipLintConformance.check(
                "ship-patrol", OptionalInt.empty(), 150, 30, Map.of());
        assertTrue(unknown.stream().anyMatch(f -> f.code().equals("class.blocks")
                && f.severity() == ShipLintSeverity.WARN));
        assertEquals(9, unknown.stream().filter(f -> f.code().startsWith("class.system.")
                && f.severity() == ShipLintSeverity.WARN).count());
    }

    @Test
    void allTargetsMatchCanonicalAdr3Spec() throws Exception {
        Path spec = Path.of("verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt");
        String text = Files.readString(spec);
        for (String line : text.split("\\R")) {
            String[] fields = line.trim().split("\\s+");
            if (fields[0].equals("ship-class")) {
                var target = ShipLintConformance.targetFor(fields[1]);
                assertEquals(Integer.parseInt(fields[2]), target.blocks());
                assertEquals(Integer.parseInt(fields[3]), target.components());
                assertEquals(Integer.parseInt(fields[4]), target.compartments());
            } else if (fields[0].equals("system-kind")) {
                assertEquals(Integer.parseInt(fields[3]),
                        ShipLintConformance.targetFor(fields[1]).systemKinds().get(fields[2]));
            }
        }
    }

    @Test
    void unsupportedClassIsAnExplicitWarning() {
        ShipLintFinding finding = ShipLintConformance.check(
                "ship-fantasy", OptionalInt.empty(), 0, 0, Map.of()).get(0);
        assertEquals(ShipLintSeverity.WARN, finding.severity());
        assertEquals("class.unknown", finding.code());
    }

    @Test
    void unavailableSystemKindsNameTheMissingRuntimeIdentities() {
        var findings = ShipLintConformance.check("ship-patrol",
                OptionalInt.of(25_000), 150, 30, Map.of(
                        "power-network", 2, "shield-quadrant", 6,
                        "weapon-mount", 4, "life-support-unit", 2,
                        "sensor-array", 2, "reactor", 1));

        for (String kind : new String[] {
                "thruster-group", "coolant-loop", "bulkhead-controller"
        }) {
            ShipLintFinding finding = findings.stream()
                    .filter(item -> item.code().equals("class.system." + kind))
                    .findFirst().orElseThrow();
            assertEquals(ShipLintSeverity.WARN, finding.severity());
            assertTrue(finding.message().contains("runtime identity"), finding.message());
            assertTrue(finding.message().contains("#245"), finding.message());
        }
        assertTrue(!new ShipLintReport(new ShipKey(1), Optional.of("ship-patrol"),
                0L, findings).complete(), "unavailable counts must keep the report incomplete");
    }
}
