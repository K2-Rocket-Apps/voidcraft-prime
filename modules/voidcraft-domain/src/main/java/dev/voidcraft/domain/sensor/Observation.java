package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;

/**
 * What a sensor implementation hands the ledger: one observer's return on one target, already
 * reduced to the precision the earned tier grants.
 *
 * <p>This is the ingress contract for the sensor issue that follows Issue #34. It is deliberately
 * an <em>outcome of observing</em>, not a request to observe: the ledger never reads a ship, never
 * consults a truth object, and therefore cannot be the place a leak is introduced. Everything that
 * decides whether a target is visible, at what depth, and with what error lives on the other side
 * of this record.
 *
 * @param target the observed ship
 * @param tier the depth this return earned
 * @param confidence how good the return was
 * @param estimate the believed kinematics
 * @param provenance where the return came from
 * @param believed the reduced field values, each stamped with the precision that earned it
 * @param at the tick of the observation
 * @param spoofed whether an electronic-warfare effect produced or altered these values; server-side
 *     only, and never carried into a projection
 */
public record Observation(
        ShipKey target,
        ScanTier tier,
        Confidence confidence,
        ContactEstimate estimate,
        Provenance provenance,
        List<BelievedField> believed,
        TickStamp at,
        boolean spoofed) {

    /**
     * A genuine return.
     *
     * @param target the observed ship
     * @param tier the depth earned
     * @param confidence how good the return was
     * @param estimate the believed kinematics
     * @param provenance where it came from
     * @param believed the reduced values
     * @param at the tick
     * @return an unspoofed observation
     */
    public static Observation genuine(
            ShipKey target,
            ScanTier tier,
            Confidence confidence,
            ContactEstimate estimate,
            Provenance provenance,
            List<BelievedField> believed,
            TickStamp at) {
        return new Observation(target, tier, confidence, estimate, provenance, believed, at, false);
    }

    public Observation {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(estimate, "estimate");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(believed, "believed");
        Objects.requireNonNull(at, "at");
        if (tier == ScanTier.NONE) {
            throw new IllegalArgumentException("an observation that earns nothing is not a return");
        }
        believed = List.copyOf(believed);
        for (BelievedField field : believed) {
            if (!field.survivesAt(tier)) {
                throw new IllegalArgumentException(
                        "a " + tier + " return cannot carry a " + field.precision() + " value for "
                                + field.field());
            }
        }
    }
}
