package dev.voidcraft.model.atmosphere;

/**
 * Session-stable identity of one connection aperture on one ship.
 *
 * <p>Same continuity policy and same reload caveat as {@link CompartmentId}: the id follows the
 * largest surviving part of a changed connector cluster and is reminted after a reload.
 *
 * @param value the identity, positive
 */
public record ConnectionId(long value) {

    public ConnectionId {
        if (value <= 0L) {
            throw new IllegalArgumentException("connection id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "connection#" + value;
    }
}
