package dev.voidcraft.contract.hull;

import dev.voidcraft.model.space.ModelPoint;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Function;

/** Shared framing for the private-level channels. All sizes include the version byte. */
final class HullBytes {
    private static final byte VERSION = 1;

    private HullBytes() {
    }

    static ByteBuffer start(int limit) {
        return ByteBuffer.allocate(limit).put(VERSION);
    }

    static byte[] finish(ByteBuffer out) {
        return Arrays.copyOf(out.array(), out.position());
    }

    static <T> T read(byte[] bytes, int limit, Function<ByteBuffer, T> decode) {
        if (bytes.length == 0 || bytes.length > limit || bytes[0] != VERSION) {
            throw new IllegalArgumentException("invalid hull packet size or version");
        }
        ByteBuffer in = ByteBuffer.wrap(bytes);
        in.get();
        try {
            T value = decode.apply(in);
            if (in.hasRemaining()) {
                throw new IllegalArgumentException("trailing hull packet bytes");
            }
            return value;
        } catch (BufferUnderflowException truncated) {
            throw new IllegalArgumentException("short hull packet", truncated);
        }
    }

    static int connection(int number) {
        if (number <= 0) {
            throw new IllegalArgumentException("no ship on this connection");
        }
        return number;
    }

    static void angles(float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch) > 90) {
            throw new IllegalArgumentException("invalid player angles");
        }
    }

    static boolean flag(ByteBuffer in) {
        return switch (in.get()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IllegalArgumentException("invalid hull flag");
        };
    }

    static <T extends Enum<T>> T kind(ByteBuffer in, T[] values) {
        int index = Byte.toUnsignedInt(in.get());
        if (index >= values.length) {
            throw new IllegalArgumentException("unknown hull packet value");
        }
        return values[index];
    }

    static void put(ByteBuffer out, ModelPoint point) {
        out.putDouble(point.x()).putDouble(point.y()).putDouble(point.z());
    }

    static ModelPoint point(ByteBuffer in) {
        return new ModelPoint(in.getDouble(), in.getDouble(), in.getDouble());
    }

    static void text(ByteBuffer out, String value, int max) {
        if (value.length() > max) {
            throw new IllegalArgumentException("oversize hull text");
        }
        try {
            ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
            if (bytes.remaining() > max) {
                throw new IllegalArgumentException("oversize hull text");
            }
            out.putShort((short) bytes.remaining()).put(bytes);
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("invalid hull text", invalid);
        }
    }

    static String text(ByteBuffer in, int max) {
        int size = Short.toUnsignedInt(in.getShort());
        if (size > max || size > in.remaining()) {
            throw new IllegalArgumentException("invalid hull text size");
        }
        try {
            String value = StandardCharsets.UTF_8.newDecoder().decode(in.slice(in.position(), size)).toString();
            in.position(in.position() + size);
            return value;
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("invalid hull text", invalid);
        }
    }
}
