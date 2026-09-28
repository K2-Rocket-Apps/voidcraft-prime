package dev.voidcraft.domain.helm;

import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.NavFix;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * Where an autopilot's target is believed to be, asked of the seat that engaged it.
 *
 * <p>A port rather than a dependency on the sensor ledger, because the Helm session owns flight
 * control and nothing about knowledge; the composition root answers it from the seat's own
 * contacts ({@code NavigableContacts}), and a test answers it with a fixed point. An empty answer
 * is not an error: it is a target the seat can no longer navigate by, and the autopilot says so
 * ({@code TARGET_LOST}) and holds.
 */
@FunctionalInterface
public interface AutopilotTargetFixes {

    /** Nothing is ever resolvable: what a Helm with no knowledge wired in sees. */
    AutopilotTargetFixes NONE = (target, now) -> Optional.empty();

    /**
     * The believed position and velocity of one seat's contact.
     *
     * @param target the seat and its own token for the contact
     * @param now the solving tick
     * @return the fix, empty when that seat cannot navigate by that contact now
     */
    Optional<NavFix> fixOf(AutopilotTarget target, TickStamp now);
}
