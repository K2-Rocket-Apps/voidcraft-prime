package dev.voidcraft.client.schematic.hologram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Where a hull's decks are, for the hologram's cutaway (ADR-0084): the layers that are mostly floor.
 *
 * <p>A deck plate fills most of the hull's cross-section at its height, while the layers of the rooms
 * above it hold only their walls; so a deck is a layer holding several times the blocks of the layers a
 * few above and below it, and at least as many as the layers either side of it. Only the blocks are read
 * — nothing here knows a room from a corridor — so the cut lands on a floor on any hull that has floors,
 * and a hull that has none (a solid block, a plate) simply offers no decks to cut at.
 *
 * @param floors each deck's floor, as a grid y (0 is the extent's lowest layer), lowest first
 * @param widest the deck whose floor holds the most blocks — the one a cutaway opens on — or -1 for none
 */
public record HullDecks(int[] floors, int widest) {

    /** No decks: nothing to cut at. */
    public static final HullDecks NONE = new HullDecks(new int[0], -1);

    /** How many times its neighbours' blocks a layer must hold to be a floor. */
    public static final double FLOOR_RATIO = 1.8;

    /** How far above and below a layer its neighbours are looked for, in layers. */
    public static final int REACH = 3;

    /** The least share of the fullest layer a floor must hold, so a lone ledge is not a deck. */
    public static final double LEAST_SHARE = 0.02;

    public HullDecks {
        floors = floors.clone();
        if (widest < -1 || widest >= floors.length || widest == -1 && floors.length > 0) {
            throw new IllegalArgumentException("deck " + widest + " of " + floors.length);
        }
    }

    /**
     * Finds the decks.
     *
     * @param layers the blocks in each layer, lowest first ({@link HullVoxels#layerCounts()})
     * @return the decks, lowest first
     */
    public static HullDecks of(long[] layers) {
        Objects.requireNonNull(layers, "layers");
        long fullest = 0;
        for (long count : layers) {
            fullest = Math.max(fullest, count);
        }
        if (fullest == 0) {
            return NONE;
        }
        List<Integer> floors = new ArrayList<>();
        for (int y = 0; y < layers.length; y++) {
            long count = layers[y];
            if (count < LEAST_SHARE * fullest) {
                continue;
            }
            long below = y > 0 ? layers[y - 1] : 0;
            long above = y + 1 < layers.length ? layers[y + 1] : 0;
            if (count < below || count < above) {
                continue;
            }
            // The rooms either side: the emptiest layer within reach above and below, which is a room's
            // air and walls wherever there is a room.
            long room = Long.MAX_VALUE;
            for (int d = 2; d <= REACH; d++) {
                if (y - d >= 0) {
                    room = Math.min(room, layers[y - d]);
                }
                if (y + d < layers.length) {
                    room = Math.min(room, layers[y + d]);
                }
            }
            if (room == Long.MAX_VALUE || count >= FLOOR_RATIO * Math.max(1, room)) {
                // A double-thick plate is one floor: its upper layer, the one a crew stands on.
                if (!floors.isEmpty() && floors.get(floors.size() - 1) == y - 1) {
                    floors.set(floors.size() - 1, y);
                } else {
                    floors.add(y);
                }
            }
        }
        int[] out = new int[floors.size()];
        int widest = out.length == 0 ? -1 : 0;
        for (int i = 0; i < out.length; i++) {
            out[i] = floors.get(i);
            if (layers[out[i]] > layers[out[widest]]) {
                widest = i;
            }
        }
        return new HullDecks(out, widest);
    }

    /** @return each deck's floor, lowest first; a copy */
    @Override
    public int[] floors() {
        return floors.clone();
    }

    /** @return how many decks there are */
    public int count() {
        return floors.length;
    }

    /**
     * Where the cut stands to show one deck: just under the floor above it, so the deck's floor, its
     * rooms and their walls are all in view from above; or a room's height over the top deck.
     *
     * @param deck the deck, 0 the lowest
     * @param height the hull's height, blocks
     * @return the cut's height, blocks from the hull's lowest layer
     */
    public double cutAbove(int deck, int height) {
        if (deck < 0 || deck >= floors.length) {
            throw new IllegalArgumentException("no deck " + deck + " of " + floors.length);
        }
        if (deck + 1 < floors.length) {
            return floors[deck + 1] - 0.01;
        }
        return Math.min(height, floors[deck] + 4.0);
    }

    /**
     * A deck's number as the crew counts them: from the top, the uppermost deck being deck 1.
     *
     * @param deck the deck, 0 the lowest
     * @return its number
     */
    public int number(int deck) {
        return floors.length - deck;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof HullDecks decks && widest == decks.widest && Arrays.equals(floors, decks.floors);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(floors) + widest;
    }

    @Override
    public String toString() {
        return "HullDecks" + Arrays.toString(floors) + " widest " + widest;
    }
}
