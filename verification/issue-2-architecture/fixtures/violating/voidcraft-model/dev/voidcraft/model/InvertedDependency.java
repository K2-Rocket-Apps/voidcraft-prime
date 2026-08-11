// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: the innermost module reaching outward into the domain.
package dev.voidcraft.model;

import dev.voidcraft.domain.power.PowerNetworkSolver;

/** Illustrative value type that inverts the dependency rule. */
public record InvertedDependency(PowerNetworkSolver solver) {
}
