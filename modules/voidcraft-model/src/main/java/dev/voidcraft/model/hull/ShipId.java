package dev.voidcraft.model.hull;

import java.util.HexFormat;

/** Persistent identity independent of the connection and the engine number. */
public record ShipId(long high, long low) implements Comparable<ShipId> {

    private static final HexFormat HEX = HexFormat.of();

    /** Parse exactly one file stem, without a path, signs or separators. */
    public static ShipId parse(String text) {
        if (text.length() != 32) {
            throw new IllegalArgumentException("a ship id needs 32 hexadecimal digits");
        }
        return new ShipId(HexFormat.fromHexDigitsToLong(text, 0, 16), HexFormat.fromHexDigitsToLong(text, 16, 32));
    }

    @Override
    public String toString() {
        return HEX.toHexDigits(high) + HEX.toHexDigits(low);
    }

    @Override
    public int compareTo(ShipId other) {
        int first = Long.compareUnsigned(high, other.high);
        return first != 0 ? first : Long.compareUnsigned(low, other.low);
    }
}
