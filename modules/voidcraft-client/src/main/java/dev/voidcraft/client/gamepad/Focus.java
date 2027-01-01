package dev.voidcraft.client.gamepad;

import java.util.List;

/** Bounds in GUI coordinates. Prefer neighbours in the same row or column, wrap at the edge. */
public record Focus(int x, int y, int width, int height) {
    public int cx() {
        return x + width / 2;
    }

    public int cy() {
        return y + height / 2;
    }

    public static int next(List<Focus> items, int current, int dx, int dy) {
        if (items.isEmpty()) {
            return -1;
        }
        if (current < 0 || current >= items.size()) {
            return 0;
        }
        Focus from = items.get(current);
        int selected = current;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < items.size(); i++) {
            Focus to = items.get(i);
            int along = dx * (to.cx() - from.cx()) + dy * (to.cy() - from.cy());
            if (along == 0) {
                continue;
            }
            int cross = Math.abs(dx * (to.cy() - from.cy()) + dy * (to.cx() - from.cx()));
            int half = (dx == 0 ? from.width + to.width : from.height + to.height) / 2;
            double cost = (along < 0 ? 1_000_000 : 0) + along + cross * 2 + Math.max(0, cross - half) * 6;
            if (cost < best) {
                best = cost;
                selected = i;
            }
        }
        return selected;
    }
}
