package dev.voidcraft.contract.collision;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * The byte form of {@code voidcraft:crew_jolt} (Issue #684, E2): what one crash did to the player it is sent to, from
 * D5's assessment after the inertial dampers (D6). Sent only to that player and only when D5 found a tier above none,
 * so it reveals nothing the player did not feel. The client shakes the view by it and nothing else: it is presentation
 * only. Strict both ways: a version byte, a finite non-negative felt pulse no larger than {@link #MAX_FELT}, a tier of
 * 1 to {@link #MAX_TIER}, and exactly {@link #BYTES} bytes.
 */
public final class CrewJoltWire {

    /** The wire version. */
    public static final int VERSION = 1;
    /** Version 1, the felt pulse as a float, the tier as a byte. */
    public static final int BYTES = 1 + 4 + 1;
    /** The largest felt pulse carried, m/s. */
    public static final float MAX_FELT = 1000f;
    /** The highest tier: JOLT 1, STAGGER 2, KNOCKDOWN 3, INJURY 4. */
    public static final int MAX_TIER = 4;

    /**
     * One jolt.
     *
     * @param felt the velocity change the player experienced after the dampers, m/s
     * @param tier how hard D5 judged it, 1 (jolt) to 4 (injury)
     */
    public record Jolt(float felt, int tier) {
        public Jolt {
            if (!Float.isFinite(felt) || felt < 0 || felt > MAX_FELT || tier < 1 || tier > MAX_TIER) {
                throw new IllegalArgumentException("jolt out of range");
            }
        }
    }

    private CrewJoltWire() {
    }

    /**
     * @param jolt the jolt
     * @return its bytes
     */
    public static byte[] encode(Jolt jolt) {
        Objects.requireNonNull(jolt, "jolt");
        return ByteBuffer.allocate(BYTES).put((byte) VERSION).putFloat(jolt.felt()).put((byte) jolt.tier()).array();
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the jolt
     * @throws MalformedCollisionEventPayloadException the bytes are not one jolt
     */
    public static Jolt decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length != BYTES) {
            throw new MalformedCollisionEventPayloadException("a jolt is " + BYTES + " bytes");
        }
        ByteBuffer in = ByteBuffer.wrap(data);
        if ((in.get() & 0xFF) != VERSION) {
            throw new MalformedCollisionEventPayloadException("unsupported jolt version");
        }
        try {
            return new Jolt(in.getFloat(), in.get() & 0xFF);
        } catch (IllegalArgumentException outOfRange) {
            throw new MalformedCollisionEventPayloadException("jolt is not decodable: " + outOfRange.getMessage());
        }
    }
}
