package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;

/**
 * What a transporter may beam to that is not a ship (plan section 8, mode 5; ADR-0152 Amendment 22): the block-built
 * stations and derelicts of the space content (ADR-0109), and the world blocks a landing on one stands on. The
 * platform implements it; the domain decides everything. Every method is non-blocking and loads nothing: a cell in a
 * chunk that is not resident is neither a floor nor clear. Game thread only.
 */
public interface TransportStations {

    /** No stations anywhere: for rigs and dimensions without space content. */
    TransportStations NONE = new TransportStations() {
        @Override
        public List<Station> near(DimensionKey dimension, WorldPoint at, double rangeMetres, int limit) {
            return List.of();
        }

        @Override
        public void demand(Station station, long holdTicks) {
        }

        @Override
        public boolean ready(Station station) {
            return false;
        }

        @Override
        public boolean floor(DimensionKey dimension, BlockCell cell) {
            return false;
        }

        @Override
        public boolean clear(DimensionKey dimension, BlockCell cell) {
            return false;
        }

        @Override
        public boolean occupied(DimensionKey dimension, BlockCell feet) {
            return false;
        }
    };

    /**
     * A structure a transporter may beam to.
     *
     * @param key its content key, the token a console sends back
     * @param name what the console calls it
     * @param dimension the dimension it stands in
     * @param centre its centre, world metres
     * @param radiusMetres its radius
     */
    record Station(CelestialKey key, String name, DimensionKey dimension, WorldPoint centre, long radiusMetres) {

        public Station {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(centre, "centre");
            if (radiusMetres < 1) {
                throw new IllegalArgumentException("a station's radius is positive, got " + radiusMetres);
            }
        }
    }

    /**
     * @param dimension the dimension to look in
     * @param at where to look from
     * @param rangeMetres how far, to a station's centre
     * @param limit the most to return
     * @return the stations and derelicts there, nearest first
     */
    List<Station> near(DimensionKey dimension, WorldPoint at, double rangeMetres, int limit);

    /**
     * Holds a station realized, built and resident, for a while longer: a transporter has chosen it (cause
     * {@code TRANSPORT_DESTINATION}). Asked again every tick while chosen. The hold is counted on the content's own
     * clock, which is not the transport pipeline's.
     *
     * @param station the station
     * @param holdTicks how many more ticks it is wanted for
     */
    void demand(Station station, long holdTicks);

    /**
     * @param station a station
     * @return whether it is built and its chunks resident now, so a transport may land in it
     */
    boolean ready(Station station);

    /**
     * @param dimension a dimension
     * @param cell a world cell
     * @return whether a person may stand on top of it: loaded, and its top face solid
     */
    boolean floor(DimensionKey dimension, BlockCell cell);

    /**
     * @param dimension a dimension
     * @param cell a world cell
     * @return whether a person's body may be in it: loaded, and nothing in it collides
     */
    boolean clear(DimensionKey dimension, BlockCell cell);

    /**
     * @param dimension a dimension
     * @param feet the cell a landing puts a person's feet in
     * @return whether someone stands there now
     */
    boolean occupied(DimensionKey dimension, BlockCell feet);

    /**
     * @param dimension a dimension
     * @param feet a world cell
     * @return the players whose feet are in it now, for an extraction from a world beacon (Amendment 23)
     */
    default List<java.util.UUID> standingAt(DimensionKey dimension, BlockCell feet) {
        return List.of();
    }
}
