package dev.voidcraft.model.environment;

import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * One environmental strike on a ship: a damage-pipeline ray from the source's side onto one hull cell, or a point
 * strike on one cell of equipment in an overheated room (issue #1055).
 *
 * <p>The ray starts just outside the cell along the direction to the source and walks toward it, so whatever stands
 * between the source and that cell (a turret, a fin, another deck) is met first, as it would shade the cell. The walk
 * is bounded by {@link #MAX_TRAVEL_CELLS}. The kind and ingress are both {@code ENVIRONMENT}: the shield face and the
 * polarized section already took their share of this energy in the environmental ledger, so the pipeline does not ask
 * them again; it resolves armour, toughness, integrity and the components in each cell exactly as for a weapon.
 */
public final class EnvironmentHullStrike {

    /** The most cells one strike walks. */
    public static final int MAX_TRAVEL_CELLS = 512;

    /** Cells past the target a ray may still burn through. */
    public static final int BURN_DEPTH_CELLS = 8;

    /** The cause written on the request and the journal. */
    public static final String CAUSE = "voidcraft:environment";

    /** The cause written on a strike against equipment in an overheated room. */
    public static final String ROOM_CAUSE = "voidcraft:environment:room";

    private EnvironmentHullStrike() {
    }

    /**
     * A ray from the source's side onto one hull cell.
     *
     * @param ship the live incarnation
     * @param frameVersion the damage driver's bound frame
     * @param frame the ship's current frame
     * @param target the hull cell to strike, ship-local
     * @param toward ship-local direction to the source, any non-zero length
     * @param approachCells how far outside the target the ray starts, cells
     * @param energy the strike's energy
     * @param sequence the minted request sequence
     * @return the request
     */
    public static DamageRequest ray(
            ShipHandle ship, long frameVersion, ShipFrame frame, BlockCell target, ModelVector toward,
            int approachCells, int energy, long sequence) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(toward, "toward");
        double length = toward.length();
        if (!(length > 1e-9) || !Double.isFinite(length)) {
            throw new IllegalArgumentException("a strike needs a direction to its source");
        }
        if (approachCells < 1) {
            throw new IllegalArgumentException("approachCells must be at least one");
        }
        ModelVector unit = toward.scaled(1.0 / length);
        ModelPoint centre = target.centreInModel();
        // The walk counts grid cells, not metres: a diagonal ray crosses up to |ux|+|uy|+|uz| cells a metre.
        double cellsPerMetre = Math.abs(unit.x()) + Math.abs(unit.y()) + Math.abs(unit.z());
        int reach = Math.max(1, Math.min(approachCells,
                (int) ((MAX_TRAVEL_CELLS - BURN_DEPTH_CELLS) / cellsPerMetre - 0.5)));
        ModelPoint start = centre.plus(unit.scaled(reach + 0.5));
        WorldPoint origin = frame.toWorld(start);
        return new DamageRequest(
                ship,
                frameVersion,
                origin,
                origin,
                Optional.of(frame.toWorld(unit.scaled(-1.0))),
                clamp(energy),
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                DamageKind.ENVIRONMENT,
                DamageIngress.ENVIRONMENT,
                0,
                Math.min(MAX_TRAVEL_CELLS, (int) Math.ceil((reach + 0.5) * cellsPerMetre) + BURN_DEPTH_CELLS),
                CAUSE,
                sequence,
                Optional.of(DamageProvenance.environment()),
                Optional.empty());
    }

    /**
     * A point strike on one cell of equipment in a room too hot for it.
     *
     * @param ship the live incarnation
     * @param frameVersion the damage driver's bound frame
     * @param frame the ship's current frame
     * @param cell the equipment's cell, ship-local
     * @param energy the strike's energy
     * @param sequence the minted request sequence
     * @return the request
     */
    public static DamageRequest room(
            ShipHandle ship, long frameVersion, ShipFrame frame, BlockCell cell, int energy, long sequence) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(cell, "cell");
        WorldPoint at = frame.toWorld(cell.centreInModel());
        return new DamageRequest(
                ship,
                frameVersion,
                at,
                at,
                Optional.empty(),
                clamp(energy),
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                DamageKind.ENVIRONMENT,
                DamageIngress.ENVIRONMENT,
                0,
                1,
                ROOM_CAUSE,
                sequence,
                Optional.of(DamageProvenance.environment()),
                Optional.empty());
    }

    private static int clamp(int energy) {
        return Math.max(1, Math.min(MaterialProfile.MAX_ENERGY, energy));
    }
}
