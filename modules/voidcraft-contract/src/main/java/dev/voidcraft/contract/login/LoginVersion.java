package dev.voidcraft.contract.login;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Login-only protocol and artifact identity; never contains gameplay state. */
public record LoginVersion(int protocol, String build) {
    public static final int CURRENT_PROTOCOL = 1;
    public static final int MAX_BUILD_BYTES = 256;

    public LoginVersion {
        Objects.requireNonNull(build, "build");
        if (protocol < 0 || build.length() > MAX_BUILD_BYTES || !build.matches("[A-Za-z0-9._+-]+")) {
            throw new IllegalArgumentException("Invalid login version");
        }
    }

    public boolean compatibleWith(LoginVersion other) {
        return protocol == other.protocol;
    }

    public byte[] encode() {
        byte[] name = build.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + name.length).putInt(protocol).putInt(name.length).put(name).array();
    }

    public static LoginVersion decode(byte[] bytes) {
        if (bytes == null || bytes.length < 8 || bytes.length > 8 + MAX_BUILD_BYTES) {
            throw new IllegalArgumentException("Invalid login version length");
        }
        ByteBuffer input = ByteBuffer.wrap(bytes);
        int protocol = input.getInt();
        int length = input.getInt();
        if (length < 1 || length != input.remaining()) {
            throw new IllegalArgumentException("Invalid login build length");
        }
        try {
            String build = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(input).toString();
            return new LoginVersion(protocol, build);
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Invalid login build encoding", e);
        }
    }
}
