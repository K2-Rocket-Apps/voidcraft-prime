package dev.voidcraft.contract.hullfield;

import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * One hull field moment for the clients near it (ADR-0148 D10, {@code voidcraft:hull_field_event}): an impact on
 * polarized plating, a hit on a breach field, a field collapsing, a sealed cell repaired, a hit on a cloaked hull, a
 * camouflaged ship firing, or an emitter failing. The point is ship-local.
 *
 * <p>While a ship is camouflaged or cloaked a player the server does not count aboard is sent only
 * {@link Kind#CLOAKED_HIT} for her: the brief ripple a hit leaves on her field, never where her fields are.
 *
 * @param engineId the ship's client-facing id
 * @param kind what happened
 * @param point where, in ship-local coordinates
 * @param cluster the breach field's id, or -1
 * @param amount the energy involved, 0 when none
 * @param band the band after it, {@link HullFieldBand#DEPLETED} when not applicable
 * @param section the section struck, for an impact on polarized plating
 */
public record HullFieldEventProjection(long engineId, Kind kind, ModelPoint point, int cluster, int amount,
        HullFieldBand band, Optional<ShieldRegion> section) {

    /** What happened. */
    public enum Kind {
        /** Polarized plating absorbed a hit. */
        POLARIZED_IMPACT,
        /** A breach field absorbed a hit. */
        FIELD_HIT,
        /** A breach field collapsed. */
        FIELD_COLLAPSE,
        /** A sealed cell was repaired and given up. */
        CELL_REPAIRED,
        /** A cloaked or camouflaged hull was struck. */
        CLOAKED_HIT,
        /** A camouflaged ship fired. */
        FIRE_EXPOSURE,
        /** An emitter failed. */
        EMITTER_FAILURE
    }

    public HullFieldEventProjection {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(section, "section");
        if (cluster < -1 || amount < 0) {
            throw new IllegalArgumentException("event out of range");
        }
    }
}
