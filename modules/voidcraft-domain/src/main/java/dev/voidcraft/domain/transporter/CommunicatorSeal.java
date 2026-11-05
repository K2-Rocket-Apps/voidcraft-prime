package dev.voidcraft.domain.transporter;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The seal on a communicator item's copy of its pairing (ADR-0152 Amendment 8, plan section 9.1): HMAC-SHA256 over the
 * id, epoch, holder and home ship under the world's own secret. A client cannot make one, so an item edited or copied
 * from another player's is refused before the registry is even asked; the registry is still the authority.
 */
public final class CommunicatorSeal {

    /** The secret's length, bytes. */
    public static final int SECRET_BYTES = 32;

    private final byte[] secret;

    /** @param secret the world's secret, {@value #SECRET_BYTES} bytes */
    public CommunicatorSeal(byte[] secret) {
        Objects.requireNonNull(secret, "secret");
        if (secret.length != SECRET_BYTES) {
            throw new IllegalArgumentException("a seal's secret is " + SECRET_BYTES + " bytes, got " + secret.length);
        }
        this.secret = secret.clone();
    }

    /**
     * @param id the communicator
     * @param epoch its pairing's epoch
     * @param holder its holder
     * @param home its home ship's key
     * @return the seal, hex
     */
    public String seal(long id, long epoch, UUID holder, long home) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            ByteBuffer body = ByteBuffer.allocate(8 + 8 + 16 + 8);
            body.putLong(id).putLong(epoch).putLong(holder.getMostSignificantBits())
                    .putLong(holder.getLeastSignificantBits()).putLong(home);
            mac.update("voidcraft:communicator:1".getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(mac.doFinal(body.array()));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is part of every Java runtime", impossible);
        }
    }

    /**
     * @param id the communicator
     * @param epoch its epoch
     * @param holder who holds it
     * @param home its home ship's key
     * @param seal the seal its item carries
     * @return whether the seal is this world's for exactly those values
     */
    public boolean verify(long id, long epoch, UUID holder, long home, String seal) {
        if (seal == null) {
            return false;
        }
        return MessageDigest.isEqual(seal(id, epoch, holder, home).getBytes(StandardCharsets.US_ASCII),
                seal.getBytes(StandardCharsets.US_ASCII));
    }
}
