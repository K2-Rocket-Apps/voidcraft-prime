package dev.voidcraft.model.content;

import dev.voidcraft.model.space.BlockFacing;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;

/** What a declaration asked for, as one number, so an edit to it can be told from the ship that stands. */
public final class VesselSpec {

    private VesselSpec() {
    }

    /**
     * @param template the template the declaration names, as it reads now
     * @param spawn what the declaration asks to be built
     * @return the first 64 bits of the SHA-256 of the template's fingerprint, the plate centre and the bow
     */
    public static long fingerprint(VesselTemplate template, VesselSpawn spawn) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(spawn, "spawn");
        BlockFacing bow = spawn.bow();
        String text = String.format(Locale.ROOT, "template=%016x;at=%d,%d,%d;bow=%s", template.fingerprint(),
                spawn.x(), spawn.y(), spawn.z(), bow.name());
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (sum[i] & 0xffL);
            }
            return value;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("every JDK has SHA-256", impossible);
        }
    }
}
