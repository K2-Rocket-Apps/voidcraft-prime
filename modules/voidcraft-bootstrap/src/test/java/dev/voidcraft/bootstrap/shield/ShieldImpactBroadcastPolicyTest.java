package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one disclosure decision the impact broadcast makes: which committed severities a client may
 * be told about at all.
 *
 * <p>Worth a test rather than a comment because the failure it guards against is invisible in
 * play. A fully bypassed hit renders nothing on an honest client, so shipping the event anyway
 * would look harmless while handing a modified one a "that frequency matched" signal it could
 * binary-search against — the sensor oracle Issue #22's non-goals forbid and Issue #35 owns.
 */
class ShieldImpactBroadcastPolicyTest {

    @Test
    @DisplayName("a fully bypassed impact is never put on the wire")
    void noneIsNotBroadcast() {
        assertFalse(ShieldImpactBroadcastHook.broadcasts(ShieldImpactSeverity.NONE));
    }

    @Test
    @DisplayName("every severity a client can actually draw is broadcast")
    void everyVisibleSeverityIsBroadcast() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            if (severity == ShieldImpactSeverity.NONE) {
                continue;
            }
            assertTrue(ShieldImpactBroadcastHook.broadcasts(severity), severity.name());
        }
    }
}
