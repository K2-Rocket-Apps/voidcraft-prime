package dev.voidcraft.adapter.vs.networking;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * ADR-0146: the baseline every player is sent one tick's ship-data deltas from.
 *
 * <p>Valkyrien Skies 2.4.11 keeps one delta encoder per ship, which remembers the last tree it encoded and diffs the
 * next one against it. Its server ship world's network pass ({@code Et.i()}, with the encoder inlined) encodes that
 * ship once for <em>each player</em> tracking her, in turn, every tick, and moves the encoder's memory to the new tree
 * each time. The first player is sent the real change; every later player is diffed against a tree the first player's
 * encode just stored, which their client never had. Their positional patches then land on the wrong state, and a
 * spawned hull whose blocks were committed after her create is drawn without the columns she grew into.
 *
 * <p>One fan-out spans one pass. Each encode in it is asked for its baseline with the tree the encoder remembers and
 * the tree about to be encoded. A remembered tree that an earlier encode in this pass produced is answered with the
 * baseline that earlier encode started from, so every player of a ship is diffed from the tree the encoder held when the
 * pass began; any other remembered tree is its own answer. Trees are matched by identity: the engine builds a fresh
 * tree for every player and ship, so a tree from this pass is never mistaken for another ship's or another pass's. With
 * one player every answer is the encoder's own memory, and nothing the engine sends changes.
 *
 * <p>It holds no Valkyrien Skies type: trees are opaque here. Server thread only, like the pass it serves.
 */
public final class ShipDeltaFanOut {

    private final Map<Object, Object> startOf = new IdentityHashMap<>();

    /** Starts one pass: no tree has been encoded yet. */
    public void begin() {
        startOf.clear();
    }

    /**
     * The tree to diff {@code next} from, for one player's encode of one ship.
     *
     * @param remembered the tree the ship's encoder holds before this encode (what the engine would diff from)
     * @param next the tree this encode sends, which the engine stores in the encoder afterwards
     * @return the tree the encoder held when this pass first reached the ship
     */
    public Object baselineFor(Object remembered, Object next) {
        Object start = startOf.containsKey(remembered) ? startOf.get(remembered) : remembered;
        startOf.put(next, start);
        return start;
    }

    /** Ends the pass and lets go of the trees it held. */
    public void end() {
        startOf.clear();
    }

    /** How many trees this pass holds (tests only). */
    int held() {
        return startOf.size();
    }
}
