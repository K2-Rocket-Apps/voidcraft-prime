package dev.voidcraft.model.station;

import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.power.PowerPriority;
import java.util.Objects;

/**
 * The arguments of one command, one variant per registered kind.
 *
 * <p>The interface is sealed and each variant validates its own ranges at construction, so stage
 * 2's payload-shape check is a type test plus an already-enforced invariant rather than a second
 * hand-written validator that can drift from the first. There are exactly three variants because
 * there are exactly three registered kinds: AGENTS.md prohibits declaring a surface whose only
 * purpose is to look finished, and ADR-0002 Decision D5 says a kind exists only together with its
 * application logic.
 */
public sealed interface CommandPayload {

    /**
     * Helm stick, assists, and emergency stop. Already range-checked by {@link HelmIntent}.
     *
     * @param intent the validated intent
     */
    record HelmIntentPayload(HelmIntent intent) implements CommandPayload {
        public HelmIntentPayload {
            Objects.requireNonNull(intent, "intent");
        }
    }

    /**
     * A consumer's shedding band. The consumer is named by the envelope's target, not here, so
     * stage 9 has one place to resolve it.
     *
     * @param priority the commanded band
     */
    record PowerPriorityPayload(PowerPriority priority) implements CommandPayload {
        public PowerPriorityPayload {
            Objects.requireNonNull(priority, "priority");
        }
    }

    /**
     * A breaker's commanded switch position.
     *
     * @param closed true to close the breaker
     */
    record BreakerPayload(boolean closed) implements CommandPayload {
    }
}
