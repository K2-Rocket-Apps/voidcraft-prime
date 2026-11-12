package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * A committed hull field outcome a client draws (ADR-0148 D8): derived only after the tick's commit, never
 * predicted. Every point is in the struck ship's model space; the client welds it to the hull through the ship's
 * render transform.
 */
public sealed interface HullFieldEvent {

    /** @return the ship it happened on */
    ShipKey ship();

    /**
     * A hit a polarized section absorbed: the flare and ripple.
     *
     * @param ship the ship
     * @param point where the hit met the hull
     * @param section the section that took it
     * @param absorbed energy it took
     * @param band the section's band afterwards
     */
    record PolarizedImpact(ShipKey ship, ModelPoint point, ShieldRegion section, int absorbed, HullFieldBand band)
            implements HullFieldEvent {
        public PolarizedImpact {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(section, "section");
            Objects.requireNonNull(band, "band");
        }
    }

    /**
     * A hit a breach field absorbed.
     *
     * @param ship the ship
     * @param cluster the field
     * @param point where the hit met it
     * @param absorbed energy it took
     * @param band its band afterwards
     */
    record FieldHit(ShipKey ship, int cluster, ModelPoint point, int absorbed, HullFieldBand band)
            implements HullFieldEvent {
        public FieldHit {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(band, "band");
        }
    }

    /**
     * A breach field went down.
     *
     * @param ship the ship
     * @param cluster the field
     * @param reason why
     */
    record FieldCollapse(ShipKey ship, int cluster, BlockCell anchor, HullFieldFaultCode reason)
            implements HullFieldEvent {
        public FieldCollapse {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(anchor, "anchor");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * A hull cell under a breach field was repaired: the field gave it up.
     *
     * @param ship the ship
     * @param cluster the field
     * @param cell the repaired cell
     */
    record CellRepaired(ShipKey ship, int cluster, BlockCell cell) implements HullFieldEvent {
        public CellRepaired {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /**
     * A stealthed ship was struck: the brief disturbance an outsider may see.
     *
     * @param ship the ship
     * @param point where the hit met her
     */
    record CloakedHit(ShipKey ship, ModelPoint point) implements HullFieldEvent {
        public CloakedHit {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(point, "point");
        }
    }

    /**
     * A camouflaged ship fired: the shimmer at the muzzle that gives her away.
     *
     * @param ship the ship
     * @param cell the firing mount's cell
     */
    record FireExposure(ShipKey ship, BlockCell cell) implements HullFieldEvent {
        public FireExposure {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /**
     * An emitter tripped, lost power, or was destroyed with a field up: sparks and a flicker at its cell.
     *
     * @param ship the ship
     * @param cell the emitter's cell
     */
    record EmitterFailure(ShipKey ship, BlockCell cell) implements HullFieldEvent {
        public EmitterFailure {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(cell, "cell");
        }
    }
}
