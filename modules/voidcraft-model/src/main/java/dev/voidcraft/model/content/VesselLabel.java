package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * The name a content vessel's ship carries in the physics engine, which is how the ship is found again after a
 * restart (ADR-0111 D6). It is a recovery tag the engine saves with the ship, never the ship's identity: every
 * operation on the ship still goes through its {@code ShipKey}.
 *
 * <p>{@code vessel-<path>-r<revision>-<hash>}, inside the engine's slug rule {@code [a-z0-9-]{1,64}}: the path is
 * lower-cased, runs of anything else become one dash, and it is cut to {@value #MAX_PATH_CHARS} characters; the hash is
 * eight hex digits of 32-bit FNV-1a over the whole key, so two keys with the same path in different namespaces differ.
 */
public final class VesselLabel {

    /** The longest part of the key's path the label keeps. */
    public static final int MAX_PATH_CHARS = 36;

    private VesselLabel() {
    }

    /**
     * @param key the vessel's content key
     * @param revision the declaration's revision, 1 to 9,999
     * @return the label, at most 58 characters
     */
    public static String of(CelestialKey key, int revision) {
        Objects.requireNonNull(key, "key");
        if (revision < VesselSpawn.MIN_REVISION || revision > VesselSpawn.MAX_REVISION) {
            throw new IllegalArgumentException("revision out of range: " + revision);
        }
        String path = key.path().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (path.length() > MAX_PATH_CHARS) {
            path = path.substring(0, MAX_PATH_CHARS).replaceAll("-+$", "");
        }
        if (path.isEmpty()) {
            path = "x";
        }
        int hash = 0x811c9dc5;
        for (byte b : key.toString().getBytes(StandardCharsets.UTF_8)) {
            hash = (hash ^ (b & 0xff)) * 0x01000193;
        }
        return "vessel-" + path + "-r" + revision + "-" + String.format(Locale.ROOT, "%08x", hash);
    }
}
