package dev.voidcraft.adapter.vs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;

/** Server-thread range recorder. Keep the exact ordered SHA-256 input for modest hulls between samples. */
final class RangeDigest {
    private final int cellLimit;
    private final int byteLimit;
    private TreeMap<BlockPos, byte[]> lines;
    private int bytes;
    private String last;

    RangeDigest(int cellLimit, int byteLimit) {
        this.cellLimit = cellLimit;
        this.byteLimit = byteLimit;
    }

    boolean retainingLines() {
        return lines != null;
    }

    /** The caller owns one stable census and supplies every coordinate touched since its previous observation. */
    String digest(Map<BlockPos, ?> states, Set<BlockPos> dirty) {
        if (last != null && dirty.isEmpty()) { return last; }
        MessageDigest whole = sha256();
        if (states.size() <= cellLimit && refresh(states, dirty)) {
            for (byte[] line : lines.values()) { whole.update(line); }
        } else {
            lines = null;
            bytes = 0;
            states.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                    whole.update(encode(entry.getKey(), entry.getValue())));
        }
        last = HexFormat.of().formatHex(whole.digest());
        return last;
    }

    private boolean refresh(Map<BlockPos, ?> states, Set<BlockPos> dirty) {
        if (lines == null) {
            lines = new TreeMap<>();
            dirty = states.keySet();
        }
        for (BlockPos at : dirty) {
            byte[] previous = lines.remove(at);
            if (previous != null) { bytes -= previous.length; }
            Object state = states.get(at);
            if (state != null) {
                byte[] line = encode(at, state);
                if (line.length > byteLimit - bytes) { return false; }
                lines.put(at.immutable(), line);
                bytes += line.length;
            }
        }
        return true;
    }

    static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static byte[] encode(BlockPos at, Object state) {
        return (at.toShortString() + "=" + state + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
