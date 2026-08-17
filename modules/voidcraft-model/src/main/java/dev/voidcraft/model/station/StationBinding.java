package dev.voidcraft.model.station;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * What one attempt to bind a physical console block to a station produced.
 *
 * <p>Carries the resolved ship and station when there is one, and the named
 * {@link StationBindingDiagnosis} either way. A caller that wants only the happy path reads
 * {@link #station()}; a caller that wants to tell a developer why nothing happened reads
 * {@link #diagnosis()}.
 *
 * @param diagnosis why this attempt ended the way it did
 * @param ship the owning ship, when one was resolved
 * @param cell the ship-local cell the console occupies, when one was resolved
 * @param station the bound station, present exactly when {@link StationBindingDiagnosis#isBound()}
 */
public record StationBinding(
        StationBindingDiagnosis diagnosis,
        Optional<ShipHandle> ship,
        Optional<BlockCell> cell,
        Optional<StationDescriptor> station) {

    public StationBinding {
        Objects.requireNonNull(diagnosis, "diagnosis");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(station, "station");
        if (diagnosis.isBound() != station.isPresent()) {
            throw new IllegalArgumentException(
                    "diagnosis " + diagnosis + " and station " + station + " disagree about whether"
                            + " this console is bound");
        }
    }

    /**
     * A console that is now bound.
     *
     * @param diagnosis {@link StationBindingDiagnosis#BOUND} or
     *     {@link StationBindingDiagnosis#ALREADY_BOUND}
     * @param ship the owning ship
     * @param station the station
     * @return the outcome
     */
    public static StationBinding bound(
            StationBindingDiagnosis diagnosis, ShipHandle ship, StationDescriptor station) {
        Objects.requireNonNull(station, "station");
        return new StationBinding(
                diagnosis, Optional.of(ship), Optional.of(station.cell()), Optional.of(station));
    }

    /**
     * A console that could not be bound, before any ship was resolved.
     *
     * @param diagnosis the reason
     * @return the outcome
     */
    public static StationBinding refused(StationBindingDiagnosis diagnosis) {
        return new StationBinding(
                diagnosis, Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * A console that could not be bound, after its ship and cell were resolved.
     *
     * @param diagnosis the reason
     * @param ship the owning ship
     * @param cell the ship-local cell
     * @return the outcome
     */
    public static StationBinding refused(
            StationBindingDiagnosis diagnosis, ShipHandle ship, BlockCell cell) {
        return new StationBinding(
                diagnosis, Optional.of(ship), Optional.of(cell), Optional.empty());
    }

    /**
     * Whether this console ended the attempt bound to a station.
     *
     * @return true when {@link #station()} is present
     */
    public boolean isBound() {
        return diagnosis.isBound();
    }
}
