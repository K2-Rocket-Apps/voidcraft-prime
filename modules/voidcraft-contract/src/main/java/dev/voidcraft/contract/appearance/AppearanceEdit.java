package dev.voidcraft.contract.appearance;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.Optional;

/** A panel request bound to one server-issued visit. Only the v2 channel accepts this envelope. */
public record AppearanceEdit(long visit, AppearanceRequest request) {

    private static final AppearanceRequestCodec BODY = new AppearanceRequestCodec();
    public static final int MAX_BYTES = Long.BYTES + AppearanceRequestCodec.MAX_BYTES;

    public AppearanceEdit {
        Objects.requireNonNull(request, "request");
        if (visit <= 0) {
            throw new IllegalArgumentException("missing world visit");
        }
    }

    /** @return the visit followed by the bounded, versioned request body */
    public byte[] encode() {
        byte[] body = BODY.encode(request);
        return ByteBuffer.allocate(Long.BYTES + body.length).putLong(visit).put(body).array();
    }

    /** @return empty for a missing visit or an invalid request */
    public static Optional<AppearanceEdit> decode(byte[] bytes) {
        if (bytes == null || bytes.length <= Long.BYTES || bytes.length > MAX_BYTES) {
            return Optional.empty();
        }
        ByteBuffer data = ByteBuffer.wrap(bytes);
        long visit = data.getLong();
        if (visit <= 0) {
            return Optional.empty();
        }
        byte[] body = new byte[data.remaining()];
        data.get(body);
        return BODY.decode(body).map(request -> new AppearanceEdit(visit, request));
    }
}
