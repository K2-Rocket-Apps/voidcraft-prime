package dev.voidcraft.client.farhull;

import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.LongFunction;

/**
 * The outside blocks of the hulls this client is shown block for block (ADR-0182 Amendment 2), by engine id, fenced by
 * incarnation as the break-in's far hulls are ({@code FarHullClient}'s breach store), and let go with them
 * ({@link #retain}). Pure: palette entries are {@link FarHullBlocksWire.State}s, which the adapter makes block states
 * of.
 *
 * <p>A hull's pieces fill her in section by section. A shell is {@link Blocks#complete()} once every piece the header
 * promised has come and the counts agree; until then the far hull is what is drawn. A newer revision fills in beside a
 * complete one, which stays shown until the newer is complete too. Anything inconsistent drops that hull's shell whole
 * and is counted. {@link Shown#version()} moves when, and only when, what is shown of her changes: another shell, or
 * more of the one that is still coming. It is drawn from one count for the whole store that never goes back, not even
 * on {@link #clear()}, so no other shell, of her or of anyone, ever has it: a mesh made at a version is current while
 * the version holds. Not thread-safe: the client thread's.
 */
public final class FarHullBlockStore {

    /** The most hulls held: a break-in shows at most 16. */
    public static final int MAX_HULLS = 16;

    /** One shell of one revision, as far as it has come. */
    public static final class Blocks {
        private final long id;
        private final int incarnation;
        private final int revision;
        private final int count;
        private final FarHullBlocksWire.Header header;
        private final Map<BlockCell, FarHullBlocksWire.Cells> sections = new LinkedHashMap<>();
        private final boolean[] have;
        private int missing;
        private int blocks;

        Blocks(FarHullBlocksWire.Piece first, FarHullBlocksWire.Header header) {
            this.id = first.id();
            this.incarnation = first.incarnation();
            this.revision = first.revision();
            this.count = first.count();
            this.header = header;
            this.have = new boolean[first.count()];
            this.have[0] = true;
            this.missing = first.count() - 1;
        }

        /** @return her engine id */
        public long id() {
            return id;
        }

        /** @return her incarnation */
        public int incarnation() {
            return incarnation;
        }

        /** @return her shell's revision */
        public int revision() {
            return revision;
        }

        /** @return the lowest cell of her bounds, ship-local (the grid her far hull's levels are on) */
        public BlockCell min() {
            return header.min();
        }

        /** @return the highest cell of her bounds */
        public BlockCell max() {
            return header.max();
        }

        /** @return her kinds of block; a value {@code v > 0} is {@code palette().get(v - 1)} */
        public List<FarHullBlocksWire.State> palette() {
            return header.palette();
        }

        /**
         * @param x a ship-local block
         * @param y a ship-local block
         * @param z a ship-local block
         * @return 0 where nothing was sent, else the palette index plus 1
         */
        public int value(int x, int y, int z) {
            BlockCell min = BlockSection.sectionMinOf(new BlockCell(x, y, z));
            FarHullBlocksWire.Cells cells = sections.get(min);
            return cells == null ? 0 : cells.cells()[BlockSection.index(x - min.x(), y - min.y(), z - min.z())];
        }

        /** @return her sections that have come, each holding at least one block, in the order they came */
        public Collection<FarHullBlocksWire.Cells> sections() {
            return Collections.unmodifiableCollection(sections.values());
        }

        /** @return the blocks that have come */
        public int blocks() {
            return blocks;
        }

        /** @return the blocks she holds once whole */
        public int expectedBlocks() {
            return header.blocks();
        }

        /** @return whether every piece has come */
        public boolean complete() {
            return missing == 0;
        }
    }

    /**
     * What is drawn of one hull now.
     *
     * @param blocks her latest complete shell, or the one coming while none is
     * @param version moves on when, and only when, what is shown changes: another shell, or more of a shell coming;
     *     never the same as any other shell's in this store
     */
    public record Shown(Blocks blocks, long version) {
        /** @return whether what is drawn is whole */
        public boolean complete() {
            return blocks.complete();
        }
    }

    private static final class Slot {
        Blocks shown;
        Blocks incoming;
        long version;
    }

    private final Map<Long, Slot> hulls = new LinkedHashMap<>();
    /** The last version given out: every change to what is shown, of any hull, takes the next. */
    private long versions;
    private long piecesTaken;
    private long dropped;
    private long malformed;

    /**
     * Takes one piece.
     *
     * @param piece a piece the wire decoded
     * @return whether it was taken
     */
    public boolean accept(FarHullBlocksWire.Piece piece) {
        Objects.requireNonNull(piece, "piece");
        Slot slot = hulls.get(piece.id());
        if (piece.index() == 0) {
            return header(piece, slot);
        }
        Blocks target = slot == null ? null : match(slot, piece);
        if (target == null || target.count != piece.count() || target.have[piece.index()]) {
            dropped++;
            return false;
        }
        List<FarHullBlocksWire.Cells> cells;
        try {
            cells = FarHullBlocksWire.decodeSections(piece.body(), target.header);
        } catch (FarHullBlocksWire.MalformedFarHullBlocksException bad) {
            fail(slot, target);
            return false;
        }
        for (FarHullBlocksWire.Cells each : cells) {
            if (target.sections.putIfAbsent(each.min(), each) != null) {
                fail(slot, target); // a section twice
                return false;
            }
            target.blocks += each.blocks();
        }
        target.have[piece.index()] = true;
        target.missing--;
        if (target.sections.size() > target.header.sections() || target.blocks > target.header.blocks()
                || target.missing == 0 && (target.sections.size() != target.header.sections()
                        || target.blocks != target.header.blocks())) {
            fail(slot, target);
            return false;
        }
        if (target.missing == 0 && target == slot.incoming) {
            slot.shown = target;
            slot.incoming = null;
        }
        if (target == slot.shown) {
            slot.version = ++versions; // more of her, or a newer revision whole; a piece of one coming beside is not
        }
        piecesTaken++;
        return true;
    }

    private boolean header(FarHullBlocksWire.Piece piece, Slot slot) {
        FarHullBlocksWire.Header header;
        try {
            header = FarHullBlocksWire.decodeHeader(piece.body());
        } catch (FarHullBlocksWire.MalformedFarHullBlocksException bad) {
            malformed++;
            return false;
        }
        if (slot != null) {
            Blocks newest = slot.incoming != null ? slot.incoming : slot.shown;
            if (newest.incarnation == piece.incarnation() && newest.revision >= piece.revision()) {
                dropped++; // the same, or older
                return false;
            }
            if (newest.incarnation != piece.incarnation()) {
                hulls.remove(piece.id()); // another incarnation: nothing of the old one is hers
                slot = null;
            }
        }
        if (slot == null) {
            if (hulls.size() >= MAX_HULLS) {
                dropped++;
                return false;
            }
            slot = new Slot();
            hulls.put(piece.id(), slot);
        }
        Blocks fresh = new Blocks(piece, header);
        if (slot.shown != null && slot.shown.complete()) {
            slot.incoming = fresh;
        } else {
            slot.shown = fresh;
            slot.incoming = null;
            slot.version = ++versions;
        }
        piecesTaken++;
        return true;
    }

    private static Blocks match(Slot slot, FarHullBlocksWire.Piece piece) {
        for (Blocks each : new Blocks[] {slot.incoming, slot.shown}) {
            if (each != null && each.incarnation == piece.incarnation() && each.revision == piece.revision()) {
                return each;
            }
        }
        return null;
    }

    private void fail(Slot slot, Blocks bad) {
        malformed++;
        if (slot.incoming == bad) {
            slot.incoming = null; // what is shown is untouched
        } else if (slot.shown == bad) {
            slot.shown = slot.incoming;
            slot.incoming = null;
            if (slot.shown != null) {
                slot.version = ++versions;
            }
        }
        if (slot.shown == null) {
            hulls.remove(bad.id);
        }
    }

    /**
     * Lets go of every hull the far hulls no longer hold as she was.
     *
     * @param incarnation each engine id's incarnation as the break-in's far hulls hold her, or empty when they do not
     */
    public void retain(LongFunction<OptionalInt> incarnation) {
        Objects.requireNonNull(incarnation, "incarnation");
        for (Iterator<Map.Entry<Long, Slot>> it = hulls.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Slot> entry = it.next();
            OptionalInt held = incarnation.apply(entry.getKey());
            if (held.isEmpty() || held.getAsInt() != entry.getValue().shown.incarnation) {
                it.remove();
            }
        }
    }

    /**
     * @param id an engine id
     * @return what is drawn of her now, while anything of her has come
     */
    public Optional<Shown> shown(long id) {
        Slot slot = hulls.get(id);
        return slot == null ? Optional.empty() : Optional.of(new Shown(slot.shown, slot.version));
    }

    /** @return the engine ids held */
    public Collection<Long> ids() {
        return Collections.unmodifiableCollection(hulls.keySet());
    }

    /** Forgets everything: the client left the world. */
    public void clear() {
        hulls.clear();
    }

    /** @return the counters, for {@code /voidcraftfar} */
    public String describe() {
        long complete = hulls.values().stream().filter(slot -> slot.shown.complete()).count();
        return "blocks=" + hulls.size() + " complete=" + complete + " piecesTaken=" + piecesTaken + " dropped="
                + dropped + " malformed=" + malformed;
    }
}
