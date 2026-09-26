package dev.voidcraft.application.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShipLintReportTest {

    @Test
    void jsonPreservesFindingOrderCoordinatesAndEscapesUntrustedText() {
        ShipLintReport report = new ShipLintReport(
                new ShipKey(7), Optional.of("ship-patrol"), 42,
                List.of(
                        new ShipLintFinding(ShipLintSeverity.FAIL, "power.consumer",
                                "missing \"reactor\"\ncheck", Optional.of(new BlockCell(1, -2, 3))),
                        new ShipLintFinding(ShipLintSeverity.WARN, "atmosphere.unavailable",
                                "no published interior", Optional.empty())));

        assertEquals("{\"schemaVersion\":1,\"ship\":7,\"fixtureClass\":\"ship-patrol\","
                + "\"elapsedNanos\":42,\"complete\":true,\"findings\":["
                + "{\"severity\":\"FAIL\",\"code\":\"power.consumer\","
                + "\"message\":\"missing \\\"reactor\\\"\\ncheck\","
                + "\"cell\":{\"x\":1,\"y\":-2,\"z\":3}},"
                + "{\"severity\":\"WARN\",\"code\":\"atmosphere.unavailable\","
                + "\"message\":\"no published interior\",\"cell\":null}]}", report.toJson());
        assertEquals(1, report.failedCount());
        assertFalse(report.noFailures());
    }

    @Test
    void budgetWarningCannotBeAcceptedAsComplete() {
        ShipLintReport report = new ShipLintReport(new ShipKey(7), Optional.empty(), 1,
                List.of(new ShipLintFinding(ShipLintSeverity.WARN, "power.budget",
                        "power check skipped", Optional.empty())));

        assertFalse(report.complete());
        assertFalse(report.noFailures());
        assertTrue(report.toJson().contains("\"complete\":false"));
    }

    @Test
    void fixtureOnlyMissingAxisCannotClaimACompleteShipLint() {
        ShipLintReport report = new ShipLintReport(new ShipKey(7), Optional.empty(), 1,
                List.of(new ShipLintFinding(ShipLintSeverity.WARN,
                        "propulsion.fixture_axis_unavailable",
                        "pitch unavailable on developer rig", Optional.empty())));

        assertFalse(report.complete());
        assertFalse(report.noFailures());
    }

    @Test
    void unprovenHullDepthCannotClaimCompleteLint() {
        ShipLintReport report = new ShipLintReport(new ShipKey(7), Optional.empty(), 1,
                List.of(new ShipLintFinding(ShipLintSeverity.WARN,
                        "survivability.hull_depth_unproven",
                        "outer recesses have no published geometry", Optional.empty())));

        assertFalse(report.complete());
    }

    @Test
    void absentSystemsWithSkippedSubchecksCannotClaimCompleteLint() {
        for (String code : List.of("power.absent", "propulsion.absent",
                "propulsion.power_inapplicable", "shield.absent", "atmosphere.absent",
                "access.no_interior", "survivability.no_interior")) {
            ShipLintSeverity severity = code.equals("propulsion.absent")
                    || code.equals("shield.absent")
                    ? ShipLintSeverity.FAIL : ShipLintSeverity.WARN;
            ShipLintReport report = new ShipLintReport(new ShipKey(7), Optional.empty(), 1,
                    List.of(new ShipLintFinding(severity, code,
                            "subchecks unavailable", Optional.empty())));

            assertFalse(report.complete(), code);
            assertTrue(report.toJson().contains("\"complete\":false"), code);
        }
    }
}
