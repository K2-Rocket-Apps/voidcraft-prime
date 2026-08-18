package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.model.physics.FlightProbeSample;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Optional;

/**
 * Where {@code /voidcraftdev inspect flight} reads the physics thread's own account of a wrench.
 *
 * <p>A callback rather than a dependency, for the same reason the dev context takes its tick and
 * its ship spawner as callbacks: the last link of the flight chain is observed inside the
 * Valkyrien Skies physics callback, and the dev command suite is composed and tested without any
 * Valkyrien Skies type on its classpath. The composition root supplies the adapter's method
 * reference; a test supplies whatever it wants to assert against, including nothing.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface DevFlightProbeSource {

    /** A source with no physics behind it, for a runtime or a test that has none. */
    DevFlightProbeSource NONE = ship -> Optional.empty();

    /**
     * What the physics thread last did with a ship's actuator frame.
     *
     * @param ship the incarnation
     * @return the sample, empty when the physics thread has not served this incarnation
     */
    Optional<FlightProbeSample> lastFlightProbe(ShipHandle ship);
}
