package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.conformance.CheckOutcome;
import dev.voidcraft.domain.conformance.ConformanceReport;
import dev.voidcraft.domain.conformance.ShipApiConformance;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The shared contract suite, run against the fake on every build.
 *
 * <p>The same suite runs against the live Valkyrien Skies adapter inside a dedicated server, driven
 * by this issue's harness. Running it here as well is what makes "both adapters pass the same suite"
 * a fact rather than an intention: this half runs in twenty milliseconds on every commit, so a
 * change that breaks the contract is caught before anybody boots a server.
 */
class FakeAdapterConformanceTest {

    /**
     * Every check the suite declares, pinned.
     *
     * <p>A deleted check is otherwise invisible: the run still passes, with one fewer row. Pinning
     * the list is the same discipline ADR-0002 applies to a {@code permit} line and Issue #6 applies
     * to its phase-scoped operations — adding or removing one is a reviewed edit to this list.
     */
    private static final List<String> DECLARED_CHECKS = List.of(
            "discovery.active-set-contains-fixture",
            "discovery.active-set-is-unmodifiable",
            "discovery.resolve-returns-the-current-handle",
            "discovery.state-of-the-fixture-is-active",
            "discovery.unknown-key-is-ship-unknown",
            "discovery.unknown-key-state-is-ship-unknown",
            "staleness.superseded-handle-refused-by-state",
            "staleness.superseded-handle-refused-by-blocks",
            "staleness.future-handle-is-refused",
            "staleness.drain-with-a-stale-handle-delivers-nothing",
            "transform.frame-is-available",
            "transform.scale-is-exactly-one",
            "transform.model-world-round-trip-is-within-tolerance",
            "transform.a-point-and-a-vector-transform-differently",
            "transform.body-offset-round-trips-through-the-frame",
            "transform.frame-dimension-is-the-fixture-dimension",
            "kinematics.snapshot-is-available-or-explicitly-unavailable",
            "kinematics.mass-is-positive-and-finite",
            "kinematics.frame-matches-frame-of",
            "kinematics.carries-both-clocks",
            "kinematics.velocities-are-finite",
            "blocks.max-sample-region-is-declared-and-positive",
            "blocks.extent-contains-the-occupied-cell",
            "blocks.the-occupied-cell-samples-as-solid",
            "blocks.a-vacant-cell-samples-as-not-solid",
            "blocks.sample-region-returns-one-sample-per-cell",
            "blocks.sample-region-is-unmodifiable",
            "blocks.an-oversized-region-is-request-too-large",
            "locator.finds-the-ship-from-an-occupied-cell",
            "locator.a-claim-is-not-occupancy",
            "locator.another-dimension-finds-nothing",
            "locator.max-intersection-edge-is-declared-and-positive",
            "locator.an-oversized-box-is-request-too-large",
            "locator.a-box-around-the-ship-finds-it",
            "physics.publish-accepts-an-advancing-frame",
            "physics.publish-refuses-a-non-advancing-frame",
            "physics.publish-refuses-a-frame-for-another-ship",
            "physics.draining-reports-a-bounded-summary",
            "proximity.a-stationed-actor-is-within-range",
            "proximity.a-distant-station-is-out-of-range",
            "proximity.an-absent-actor-is-not-present",
            "lifecycle.a-listener-can-be-registered",
            "lifecycle.every-state-publishes-a-refusal-except-active",
            "scale.a-scaled-ship-is-refused-by-frame-of",
            "scale.a-scaled-ship-is-refused-by-kinematics-of");

    private static ConformanceReport report() {
        return ShipApiConformance.run(FakeShipApiBackend.standard());
    }

    @TestFactory
    @DisplayName("the fake adapter satisfies the shared Ship API contract")
    Stream<DynamicTest> theFakeSatisfiesTheContract() {
        return report().results().stream().map(result -> DynamicTest.dynamicTest(
                result.id(),
                () -> assertEquals(CheckOutcome.PASSED, result.outcome(), result.detail())));
    }

    @Test
    @DisplayName("the suite ran every check it declares, in order")
    void everyDeclaredCheckRan() {
        assertEquals(DECLARED_CHECKS, report().checkIds());
    }

    @Test
    @DisplayName("the fake skips nothing, so no row of the contract goes unexecuted anywhere")
    void theFakeSkipsNothing() {
        // The live backend legitimately skips the scaled-ship rows — Valkyrien Skies cannot be asked
        // for one on demand. If the fake skipped them too, the refusal ADR-0006 D3 is proudest of
        // would be executed by neither backend, which is how a rule becomes dead code.
        assertEquals(List.of(), report().skips());
    }

    @Test
    @DisplayName("the report is a usable verdict on its own")
    void theReportIsSelfContained() {
        ConformanceReport report = report();
        assertEquals("fake", report.backend());
        assertTrue(report.passed());
        assertEquals(DECLARED_CHECKS.size(), report.count(CheckOutcome.PASSED));
    }
}
