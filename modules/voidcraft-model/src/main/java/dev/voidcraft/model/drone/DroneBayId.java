package dev.voidcraft.model.drone;

/**
 * One drone bay's server identity: a cradle that docks, charges, services and fabricates one drone.
 *
 * @param value the positive bay number
 */
public record DroneBayId(long value) {

    public DroneBayId {
        if (value <= 0L) {
            throw new IllegalArgumentException("drone bay id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "bay#" + value;
    }
}
