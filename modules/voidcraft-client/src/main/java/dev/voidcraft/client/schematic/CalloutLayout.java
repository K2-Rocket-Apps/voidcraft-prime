package dev.voidcraft.client.schematic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Where the Master Systems Display's callout labels go: down the two margins of the stage, each on
 * the side of the hologram its anchor is on, stacked in the order their anchors are from top to
 * bottom so no two leader lines on one side cross, and never overlapping one another or leaving the
 * stage. A side that is full passes its overflow to the other; what fits on neither is dropped,
 * lowest ranked first, since the labels arrive worst first.
 */
public final class CalloutLayout {

    /** The space between two stacked labels, in GUI pixels. */
    public static final int GAP = 2;

    private CalloutLayout() {
    }

    /**
     * A label to place.
     *
     * @param anchorX where on screen the thing it names is, x
     * @param anchorY and y
     */
    public record Anchor(double anchorX, double anchorY) {
    }

    /**
     * A placed label.
     *
     * @param index which anchor it names, by its position in the list given
     * @param left whether it sits in the left margin
     * @param y its top edge
     */
    public record Placed(int index, boolean left, int y) {
    }

    /**
     * Places labels.
     *
     * @param anchors the labels to place, most important first
     * @param centreX the hologram's centre: anchors left of it are labelled on the left
     * @param top the highest a label may sit
     * @param bottom the lowest a label's bottom edge may reach
     * @param rowHeight a label's height
     * @return the labels that fit, in the order given
     */
    public static List<Placed> place(List<Anchor> anchors, double centreX, int top, int bottom, int rowHeight) {
        Objects.requireNonNull(anchors, "anchors");
        int capacity = Math.max(0, (bottom - top + GAP) / (rowHeight + GAP));
        List<Integer> left = new ArrayList<>();
        List<Integer> right = new ArrayList<>();
        for (int index = 0; index < anchors.size(); index++) {
            boolean wantsLeft = anchors.get(index).anchorX() < centreX;
            List<Integer> side = wantsLeft ? left : right;
            List<Integer> other = wantsLeft ? right : left;
            if (side.size() < capacity) {
                side.add(index);
            } else if (other.size() < capacity) {
                other.add(index);
            }
        }
        List<Placed> placed = new ArrayList<>();
        stack(anchors, left, true, top, bottom, rowHeight, placed);
        stack(anchors, right, false, top, bottom, rowHeight, placed);
        placed.sort(Comparator.comparingInt(Placed::index));
        return List.copyOf(placed);
    }

    private static void stack(List<Anchor> anchors, List<Integer> side, boolean left, int top, int bottom,
            int rowHeight, List<Placed> out) {
        if (side.isEmpty()) {
            return;
        }
        List<Integer> order = new ArrayList<>(side);
        order.sort(Comparator.comparingDouble(index -> anchors.get(index).anchorY()));
        int[] ys = new int[order.size()];
        for (int i = 0; i < ys.length; i++) {
            int wanted = (int) Math.round(anchors.get(order.get(i)).anchorY() - rowHeight / 2.0);
            ys[i] = Math.max(top, Math.min(bottom - rowHeight, wanted));
        }
        // Push down past the one above, then back up from the bottom edge: both passes keep the order.
        for (int i = 1; i < ys.length; i++) {
            ys[i] = Math.max(ys[i], ys[i - 1] + rowHeight + GAP);
        }
        ys[ys.length - 1] = Math.min(ys[ys.length - 1], bottom - rowHeight);
        for (int i = ys.length - 2; i >= 0; i--) {
            ys[i] = Math.min(ys[i], ys[i + 1] - rowHeight - GAP);
        }
        for (int i = 0; i < ys.length; i++) {
            out.add(new Placed(order.get(i), left, ys[i]));
        }
    }
}
