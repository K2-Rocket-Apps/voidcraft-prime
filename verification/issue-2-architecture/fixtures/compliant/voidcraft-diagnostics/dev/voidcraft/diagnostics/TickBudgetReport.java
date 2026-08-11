// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.diagnostics;

import dev.voidcraft.model.ShipRuntimeId;

import java.util.Map;

/** Illustrative bounded metrics view over the approved phase budget ids. */
public record TickBudgetReport(ShipRuntimeId ship, Map<String, Long> phaseNanos) {
}
