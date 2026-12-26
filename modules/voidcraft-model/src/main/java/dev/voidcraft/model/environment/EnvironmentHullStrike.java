package dev.voidcraft.model.environment;

import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One environmental hull strike: a ray that starts outside the ship and walks through her anchor.
 *
 * <p>The walk is the damage pipeline's own ray, bounded by {@link #TRAVEL_CELLS}. It is not a
 * per-block scan. The first occupied cell on that line is the skin the heat reaches. The kind and
 * ingress are both {@code ENVIRONMENT}, so the weapon shield is not asked a second time.
 */
public final class EnvironmentHullStrike {

    /** How far the ray starts outside the world anchor, in metres. */
    public static final int OFFSET_METRES = 4_096;

    /** How far the ray walks, in cells. Under the damage scan ceiling. */
    public static final int TRAVEL_CELLS = 8_192;

    /** The cause written on the request and the journal. */
    public static final String CAUSE = "voidcraft:environment";

    private EnvironmentHullStrike() {
    }

    /**
     * A request that walks from outside the ship through her world anchor.
     *
     * @param ship the live incarnation
     * @param frameVersion the damage driver's bound frame
     * @param frame the ship's current frame
     * @param energy the damage-band hull energy
     * @param sequence the minted request sequence
     * @return the request
     */
    public static DamageRequest request(
            ShipHandle ship, long frameVersion, ShipFrame frame, int energy, long sequence) {
        return request(ship, frameVersion, frame, energy, sequence, Optional.empty());
    }

    /**
     * As {@link #request(ShipHandle, long, ShipFrame, int, long)}, striking the side of the hull that faces the star.
     *
     * @param ship the live incarnation
     * @param frameVersion the damage driver's bound frame
     * @param frame the ship's current frame
     * @param energy the damage-band hull energy
     * @param sequence the minted request sequence
     * @param sunward world direction from the ship to the star; empty or zero strikes from -X
     * @return the request
     */
    public static DamageRequest request(
            ShipHandle ship, long frameVersion, ShipFrame frame, int energy, long sequence,
            Optional<WorldVector> sunward) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(sunward, "sunward");
        WorldVector from = sunward.filter(direction -> direction.length() > 0.0)
                .map(direction -> direction.scaled(1.0 / direction.length()))
                .orElseGet(() -> new WorldVector(-1.0, 0.0, 0.0));
        WorldPoint anchor = frame.worldAnchor();
        WorldPoint impact = anchor.plus(from.scaled(OFFSET_METRES));
        return new DamageRequest(
                ship,
                frameVersion,
                impact,
                impact,
                Optional.of(from.scaled(-1.0)),
                energy,
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                DamageKind.ENVIRONMENT,
                DamageIngress.ENVIRONMENT,
                0,
                TRAVEL_CELLS,
                CAUSE,
                sequence,
                Optional.empty(),
                Optional.empty());
    }
}
