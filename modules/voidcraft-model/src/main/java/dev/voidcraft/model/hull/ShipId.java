package dev.voidcraft.model.hull;

/** Persistent identity independent of the connection and the engine number. */
public record ShipId(long high, long low) implements Comparable<ShipId> {

    public static ShipId parse(String text) {
        return new ShipId(0, Long.parseLong(text, 16));
    }

    @Override
    public int compareTo(ShipId other) {
        return Long.compare(high, other.high);
    }
}
