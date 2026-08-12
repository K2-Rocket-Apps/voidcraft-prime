package dev.voidcraft.verification.issue3.fixture;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** SHA-256 over a canonical line sequence. */
public final class Digest {

    private Digest() {
    }

    public static String ofLines(List<String> lines) {
        return ofText(String.join("\n", lines) + "\n");
    }

    public static String ofText(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", failure);
        }
    }

    /** Folds a hex digest into a 64-bit seed so a generator can be derived from a document. */
    public static long seedOf(String hex) {
        long seed = 0xCBF29CE484222325L;
        for (int index = 0; index < hex.length(); index++) {
            seed ^= hex.charAt(index);
            seed *= 0x100000001B3L;
        }
        return seed;
    }
}
