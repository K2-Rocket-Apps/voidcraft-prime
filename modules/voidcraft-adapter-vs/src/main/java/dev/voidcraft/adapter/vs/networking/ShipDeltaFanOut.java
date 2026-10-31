package dev.voidcraft.adapter.vs.networking;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * ADR-0146: one tick's ship-data delta for a ship, the same for every player tracking her.
 *
 * <p>Valkyrien Skies 2.4.11 keeps one delta encoder per ship, which remembers the last tree it encoded and diffs the
 * next one against it. Its server ship world's network pass ({@code Et.i()}, with the encoder inlined) encodes the ship
 * once for <em>each player</em> tracking her, in turn, every tick, and moves the encoder's memory to the new tree after
 * each one. The first player is diffed from what their client holds; every later player is diffed from the tree the
 * first player's encode just stored, which their client never had. Their positional patches then land on the wrong
 * state, and a spawned hull whose blocks were committed after her create is drawn without the columns she grew into.
 *
 * <p>One fan-out spans one pass. Each encode in it gives {@link #diff} the tree the encoder remembers and the tree to
 * encode. A remembered tree that an earlier encode in this pass produced resolves to the tree that earlier encode
 * started from, so every player of a ship is diffed from the tree the encoder held when the pass began. That diff is
 * made once per ship per pass, by the engine's own codec, and its bytes are written for every later player. Trees are
 * matched by identity: the engine builds a fresh tree for every player and ship, so a tree of this pass is never taken
 * for another ship's or another pass's. With one player every diff is the engine's own, byte for byte.
 *
 * <p>Within one pass the engine builds every player's tree of a ship from the same, unchanged ship data, so the trees
 * are equal and so are their diffs; that is what makes writing the first player's bytes for the rest exact.
 *
 * <p>It holds no Valkyrien Skies type: trees are opaque here, and the codec is handed in. Server thread only, like the
 * pass it serves.
 */
public final class ShipDeltaFanOut {

    /** The engine's diff of two trees of one ship into a buffer. */
    @FunctionalInterface
    public interface Codec {
        void diff(Object from, Object to, ByteBuf out);
    }

    private final Map<Object, Object> startOf = new IdentityHashMap<>();
    private final Map<Object, byte[]> encoded = new IdentityHashMap<>();

    /** Starts one pass: no tree has been encoded yet. */
    public void begin() {
        startOf.clear();
        encoded.clear();
    }

    /**
     * One player's delta of one ship, written to {@code out}.
     *
     * @param remembered the tree the encoder of the ship holds before this encode (what the engine would diff from)
     * @param tree the tree this encode sends, which the engine stores in the encoder afterwards
     * @param out the buffer of that player
     * @param codec the engine's diff
     * @return {@code out}
     */
    public ByteBuf diff(Object remembered, Object tree, ByteBuf out, Codec codec) {
        Object start = startOf.containsKey(remembered) ? startOf.get(remembered) : remembered;
        startOf.put(tree, start);
        byte[] bytes = encoded.get(start);
        if (bytes != null) {
            out.writeBytes(bytes);
            return out;
        }
        int before = out.writerIndex();
        codec.diff(start, tree, out);
        encoded.put(start, ByteBufUtil.getBytes(out, before, out.writerIndex() - before));
        return out;
    }

    /** Ends the pass and lets go of the trees and bytes it held. */
    public void end() {
        startOf.clear();
        encoded.clear();
    }

    /** How many trees this pass holds (tests only). */
    int held() {
        return startOf.size() + encoded.size();
    }
}
