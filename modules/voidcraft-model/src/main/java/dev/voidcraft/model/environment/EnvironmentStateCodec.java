package dev.voidcraft.model.environment;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * Versioned bytes for one ship's environmental state.
 *
 * <p>Layout, big-endian: version byte {@code 1}, ship key {@code long}, hull millidegrees Celsius
 * {@code int}, interior millidegrees Celsius {@code int}, accumulated dose {@code long}. A newer version
 * is refused and the caller keeps the previous state. The bytes carry no client authority.
 */
public final class EnvironmentStateCodec {

    /** The only version this build writes. */
    public static final int VERSION = 1;

    /** Encoded length of version 1. */
    public static final int BYTES = 1 + 8 + 4 + 4 + 8;

    private EnvironmentStateCodec() {
    }

    /**
     * Encodes one ship.
     *
     * @param ship the ship key
     * @param thermal temperatures
     * @param dose accumulated representative dose
     * @return a new byte array
     */
    public static byte[] encode(ShipKey ship, ShipThermalState thermal, CrewDoseState dose) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(dose, "dose");
        byte[] bytes = new byte[BYTES];
        bytes[0] = VERSION;
        putLong(bytes, 1, ship.value());
        putInt(bytes, 9, thermal.hullMillicelsius());
        putInt(bytes, 13, thermal.interiorMillicelsius());
        putLong(bytes, 17, dose.accumulatedNanoGray());
        return bytes;
    }

    /**
     * Decodes one ship.
     *
     * @param bytes the file contents
     * @return the snapshot
     * @throws IllegalArgumentException when the version or the length is wrong
     */
    public static Snapshot decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length != BYTES) {
            throw new IllegalArgumentException(
                    "environment state is " + bytes.length + " bytes, expected " + BYTES);
        }
        int version = bytes[0] & 0xff;
        if (version != VERSION) {
            throw new IllegalArgumentException(
                    "environment state version " + version + " is not " + VERSION);
        }
        ShipKey ship = new ShipKey(getLong(bytes, 1));
        ShipThermalState thermal = new ShipThermalState(getInt(bytes, 9), getInt(bytes, 13));
        CrewDoseState dose = new CrewDoseState(getLong(bytes, 17));
        return new Snapshot(ship, thermal, dose);
    }

    /**
     * One decoded ship.
     *
     * @param ship the key
     * @param thermal temperatures
     * @param dose dose
     */
    public record Snapshot(ShipKey ship, ShipThermalState thermal, CrewDoseState dose) {
    }

    private static void putInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    private static void putLong(byte[] bytes, int offset, long value) {
        for (int i = 7; i >= 0; i--) {
            bytes[offset + (7 - i)] = (byte) (value >>> (i * 8));
        }
    }

    private static int getInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xff) << 24)
                | ((bytes[offset + 1] & 0xff) << 16)
                | ((bytes[offset + 2] & 0xff) << 8)
                | (bytes[offset + 3] & 0xff);
    }

    private static long getLong(byte[] bytes, int offset) {
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (bytes[offset + i] & 0xffL);
        }
        return value;
    }
}
