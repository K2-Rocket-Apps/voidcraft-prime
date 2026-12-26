package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.physics.FlightProbeSample;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.List;
import java.util.Optional;

/** What the engine can say about itself, for operators and {@code /voidcraftdev}. Nothing may be decided from it. */
public interface ShipDiagnostics {

    /** @return lines on the world chunks the engine keeps loaded around each ship, and a header */
    List<String> physicsResidencyReport();

    /**
     * @param handle the incarnation
     * @return what the physics last did with her thrust and her body, or empty before it first stepped her
     */
    Optional<FlightProbeSample> lastFlightProbe(ShipHandle handle);
}
