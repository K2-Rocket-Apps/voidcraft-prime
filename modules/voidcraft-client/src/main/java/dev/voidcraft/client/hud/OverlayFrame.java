package dev.voidcraft.client.hud;

import dev.voidcraft.model.ewar.InterferenceBand;
import java.util.ArrayList;
import java.util.List;

/**
 * One frame of the conformal overlay: the marks {@link TacticalOverlay} decided, in the order they
 * earned their place, how many contacts did not fit, and the seat's own jamming wash.
 *
 * <p>The marks are pooled. A frame is made once and handed back to {@link TacticalOverlay#compute}
 * every frame, which overwrites it in place; nothing in that loop allocates. A caller that wants to
 * keep a mark past the frame copies it ({@link OverlayMark#copy}, {@link #snapshot}).
 */
public final class OverlayFrame {

    /**
     * The most marks the overlay draws at once: the issue's proposed 24. Past it, contacts are counted
     * in {@link #hidden} in priority order, so the ones left out are always the least important.
     */
    public static final int DRAW_CAP = 24;

    private final OverlayMark[] marks = new OverlayMark[DRAW_CAP];
    int size;
    int hidden;
    InterferenceBand interference = InterferenceBand.NONE;
    int speckles;
    long noiseSeed;

    /** Scratch the per-frame loop projects into, so it never allocates. */
    final ViewProjection.ViewPoint scratchA = new ViewProjection.ViewPoint();

    /** Scratch a hull-box corner is projected into, so the bracket's own point survives. */
    final ViewProjection.ViewPoint scratchB = new ViewProjection.ViewPoint();

    /** Scratch a clipped strobe edge is written into: x1, y1, x2, y2. */
    final double[] clipped = new double[4];

    /** What {@link OverlayTagStacker} is laying out, held here so stacking allocates nothing. */
    int[] stackWidths = new int[0];
    /** Each tag's own height, or null when every tag is one line high. */
    int[] stackHeights;
    int stackLineHeight;
    int stackHeight;
    int reservedLeft;
    int reservedTop;
    int reservedRight;
    int reservedBottom;
    int secondReservedLeft;
    int secondReservedTop;
    int secondReservedRight;
    int secondReservedBottom;

    /** A frame with nothing in it. */
    public OverlayFrame() {
        for (int index = 0; index < DRAW_CAP; index++) {
            marks[index] = new OverlayMark();
        }
    }

    void reset() {
        size = 0;
        hidden = 0;
        interference = InterferenceBand.NONE;
        speckles = 0;
        noiseSeed = 0L;
    }

    /** Claims the next pooled mark, cleared. Only called when {@link #full} is false. */
    OverlayMark next() {
        OverlayMark mark = marks[size++];
        mark.clear();
        return mark;
    }

    boolean full() {
        return size == DRAW_CAP;
    }

    /** @return how many marks this frame holds, at most {@link #DRAW_CAP} */
    public int size() {
        return size;
    }

    /**
     * One mark.
     *
     * @param index 0 to {@link #size} − 1, most important first
     * @return the pooled mark, overwritten by the next {@link TacticalOverlay#compute}
     */
    public OverlayMark mark(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("mark " + index + " of " + size);
        }
        return marks[index];
    }

    /** @return how many drawable contacts the draw cap left out */
    public int hidden() {
        return hidden;
    }

    /** @return the seat's own interference band, which names no direction */
    public InterferenceBand interference() {
        return interference;
    }

    /** @return how many noise speckles to wash the whole view with; zero when not jammed */
    public int speckles() {
        return speckles;
    }

    /**
     * @return what scatters the speckles this frame: it moves with the client tick, and holds still for
     *     a viewer who reduced motion or flashing
     */
    public long noiseSeed() {
        return noiseSeed;
    }

    /**
     * Independent copies of this frame's marks.
     *
     * @return a new list of copied marks, most important first
     */
    public List<OverlayMark> snapshot() {
        List<OverlayMark> copies = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            copies.add(marks[index].copy());
        }
        return copies;
    }
}
