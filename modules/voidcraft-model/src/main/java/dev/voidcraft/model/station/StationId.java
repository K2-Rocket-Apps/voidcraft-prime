package dev.voidcraft.model.station;

/**
 * The identity of one physical station instance on one ship.
 *
 * <p>Minted by the server when a station block is bound. It is not a client-facing capability:
 * naming a station in an envelope is a claim, and the lease the server holds is the authority.
 *
 * @param value the identity, positive; zero is refused so a default-initialised field cannot pass
 *     for a real station
 */
public record StationId(long value) {

    public StationId {
        if (value <= 0L) {
            throw new IllegalArgumentException("station id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "station#" + value;
    }
}
