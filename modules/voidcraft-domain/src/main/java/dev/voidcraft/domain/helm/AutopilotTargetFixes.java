package dev.voidcraft.domain.helm;

import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.InterceptAim;
import dev.voidcraft.model.helm.NavFix;
import dev.voidcraft.model.ship.ShipKey;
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

    /**
     * A ship's own hull box (ADR-0095): what a standoff is measured from on her side, as the fix's
     * {@link NavFix#hull()} is on the target's. Her own shape is hers to know.
     *
     * @param ship the flying ship
     * @return her box, empty when nothing measures it and her standoff is flown from her position
     */
    default Optional<HullBox> hullOf(ShipKey ship) {
        return Optional.empty();
    }

    /**
     * Where a ship's planetary interception flies her this tick (ADR-0181), as the planet runtime last solved it.
     *
     * @param ship the flying ship
     * @param now the solving tick
     * @return the aim, empty when she has no interception in hand (the autopilot then holds and says so)
     */
    default Optional<InterceptAim> interceptOf(ShipKey ship, TickStamp now) {
        return Optional.empty();
    }
}
