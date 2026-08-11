// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.contract;

import dev.voidcraft.model.StateVersion;

/** Illustrative shared wire contract: stream identity plus the version it carries. */
public record ReplicationStreamId(String stream, StateVersion version) {
}
