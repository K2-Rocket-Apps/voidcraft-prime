package dev.voidcraft.domain.ship.surface;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One answer of the hull surface index (Issue #661): every cell of a bounded ship-local box, labelled.
 *
 * @param ship the hull
 * @param box the box asked about
 * @param freshness how far the answer can be trusted; act only on {@link SurfaceFreshness#CURRENT}
 * @param revision the structure revision the answer was built against: the count of committed changes the index
 *     had read when it answered
 * @param observedRevision the count of committed changes the index has been told of; equal to {@code revision} unless
 *     the answer is {@link SurfaceFreshness#STALE}
 * @param answeredTick the tick it was answered on
 * @param states one {@link SurfaceCellState} ordinal per cell of {@code box}, x-major, then y, then z
 */
public record SurfaceQuery(ShipKey ship, BlockRegion box, SurfaceFreshness freshness, long revision,
        long observedRevision, long answeredTick, byte[] states) {

    private static final SurfaceCellState[] VALUES = SurfaceCellState.values();

    /** Checks its fields; the states array is kept, not copied: the index hands each answer its own. */
    public SurfaceQuery {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(freshness, "freshness");
        Objects.requireNonNull(states, "states");
    }

    /** @return whether a consumer may act on it as it stands */
    public boolean usable() {
        return freshness == SurfaceFreshness.CURRENT;
    }

    /**
     * @param cell a cell of the box
     * @return what is known of it
     * @throws IllegalArgumentException when it is outside the box
     */
    public SurfaceCellState state(BlockCell cell) {
        if (!box.contains(cell)) {
            throw new IllegalArgumentException(cell + " is outside " + box);
        }
        return VALUES[states[index(cell.x(), cell.y(), cell.z())]];
    }

    /**
     * @param state a state
     * @return every cell of the box in that state, in index order
     */
    public List<BlockCell> cells(SurfaceCellState state) {
        List<BlockCell> cells = new ArrayList<>();
        int ordinal = state.ordinal();
        for (int i = 0; i < states.length; i++) {
            if (states[i] == ordinal) {
                cells.add(cellAt(i));
            }
        }
        return cells;
    }

    /**
     * @param state a state
     * @return how many cells of the box are in it
     */
    public int count(SurfaceCellState state) {
        int count = 0;
        int ordinal = state.ordinal();
        for (byte value : states) {
            if (value == ordinal) {
                count++;
            }
        }
        return count;
    }

    private int index(int x, int y, int z) {
        int sy = box.max().y() - box.min().y() + 1;
        int sz = box.max().z() - box.min().z() + 1;
        return ((x - box.min().x()) * sy + (y - box.min().y())) * sz + (z - box.min().z());
    }

    private BlockCell cellAt(int index) {
        int sy = box.max().y() - box.min().y() + 1;
        int sz = box.max().z() - box.min().z() + 1;
        int z = index % sz;
        int rest = index / sz;
        return new BlockCell(box.min().x() + rest / sy, box.min().y() + rest % sy, box.min().z() + z);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SurfaceQuery that && ship.equals(that.ship) && box.equals(that.box)
                && freshness == that.freshness && revision == that.revision
                && observedRevision == that.observedRevision && answeredTick == that.answeredTick
                && java.util.Arrays.equals(states, that.states);
    }

    @Override
    public int hashCode() {
        return Objects.hash(ship, box, freshness, revision, observedRevision, answeredTick,
                java.util.Arrays.hashCode(states));
    }

    @Override
    public String toString() {
        return "SurfaceQuery[" + ship + " " + box + " " + freshness + " rev " + revision + "/" + observedRevision
                + "]";
    }
}
