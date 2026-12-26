package dev.voidcraft.domain.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import dev.voidcraft.model.planet.PlanetTransition.Target;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #41, ADR-0170 D1: the one entry to a planet transition. The Helm's station command reaches it through
 * {@code PlanetTransitionHandler}; any later navigation or warp system (#42, #43), automation or AI crew submits the
 * same {@link Ask} through the same station command from a server seat, never a parallel path. The server alone
 * resolves the destination; a refusal is always named.
 */
@CalledOn(ThreadRole.GAME)
public interface PlanetTransitionRequests {

    /**
     * One request. {@code key} identifies the press that made it (session and sequence), so a replayed press is
     * recognised as the same request; {@code requester} is for the log and diagnostics only.
     */
    record Ask(ShipHandle ship, Intent intent, CelestialKey body, Optional<Target> target, String requester,
            String key, TickStamp tick) {
        public Ask {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(intent, "intent");
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(requester, "requester");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(tick, "tick");
            if (key.isBlank() || key.length() > 128 || requester.length() > 128) {
                throw new IllegalArgumentException("invalid request key or requester");
            }
            if (target.isPresent() && intent != Intent.ENTER_ORBIT) {
                throw new IllegalArgumentException("only an orbit entry takes a chart target");
            }
        }
    }

    /** What a request was answered: accepted (queued or begun), a duplicate of one in hand, or refused by name. */
    record Answer(Refusal refusal, boolean duplicate, int queuePosition, String detail) {
        public Answer {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(detail, "detail");
        }

        public boolean accepted() { return refusal == Refusal.NONE; }

        public static Answer refused(Refusal refusal, String detail) {
            return new Answer(refusal, false, 0, detail);
        }
    }

    Answer request(Ask ask);

    /**
     * ADR-0181: told once an accepted orbit entry's interception autopilot was or was not engaged, and under which
     * control token, so a crossing prepared and not made can hand the stick back to the same pilot's interception.
     *
     * @param ship the ship
     * @param tokenId the lease the entry was pressed under
     * @param engaged whether the interception autopilot took the stick
     */
    default void interceptEngaged(dev.voidcraft.model.ship.ShipKey ship, long tokenId, boolean engaged) { }

    /**
     * ADR-0181: whether the ship has an orbit entry being flown now. An accepted answer replayed from the desk after
     * its approach ended has none, and engages no interception (it would hold her on nothing).
     *
     * @param ship the ship
     * @return whether an approach is in hand
     */
    default boolean approaching(dev.voidcraft.model.ship.ShipKey ship) {
        return true;
    }
}
