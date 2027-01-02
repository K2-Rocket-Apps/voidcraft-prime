package dev.voidcraft.client.gamepad;

import java.util.ArrayList;
import java.util.List;

/**
 * The pad's pointer in a menu. The stick moves it freely, so it reaches everything a mouse does; it slows over a
 * control and settles on it when the stick is let go. The D-pad glides it to the next control.
 */
public final class Cursor {

    private static final double SCREENS_A_SECOND = 1.15;
    private static final double OVER_A_CONTROL = 0.5;
    private static final double GLIDES = 22;
    /** A control larger than this part of the screen is a surface to point at, not something to settle on. */
    private static final double LARGEST = 0.3;

    private double x;
    private double y;
    private double held;
    private Focus to;

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    /** Puts it somewhere, and leaves it there. */
    public void place(double atX, double atY) {
        x = atX;
        y = atY;
        to = null;
        held = 0;
    }

    /** @return the control under it, the smallest of several, or null */
    public Focus over(List<Focus> items) {
        Focus found = null;
        for (Focus each : items) {
            if (x >= each.x() && x < each.x() + each.width() && y >= each.y() && y < each.y() + each.height()
                    && (found == null || area(each) < area(found))) {
                found = each;
            }
        }
        return found;
    }

    private static long area(Focus one) {
        return (long) one.width() * one.height();
    }

    /** Glides to the next control that way, from the one it is on or from where it is. */
    public void jump(List<Focus> items, int dx, int dy) {
        if (items.isEmpty()) {
            return;
        }
        Focus from = to != null && items.contains(to) ? to : over(items);
        List<Focus> all = new ArrayList<>(items);
        int index = all.indexOf(from);
        if (index < 0) {
            index = all.size();
            all.add(new Focus((int) x, (int) y, 1, 1));
        }
        int next = Focus.next(all, index, dx, dy);
        glide(next == items.size() ? null : all.get(next));
    }

    /** Glides to the control so many places on in their order. */
    public void step(List<Focus> items, int by) {
        if (!items.isEmpty()) {
            int index = items.indexOf(to != null ? to : over(items));
            glide(items.get(index < 0 ? 0 : Math.floorMod(index + by, items.size())));
        }
    }

    public void glide(Focus target) {
        to = target;
    }

    /** Ends a glide at once: a press means the control it is on its way to. */
    public void arrive() {
        if (to != null) {
            x = to.x() + to.width() / 2.0;
            y = to.y() + to.height() / 2.0;
        }
    }

    /**
     * Moves it for one frame.
     *
     * @param sx the stick, right positive, after its dead zone
     * @param sy the stick, down positive
     * @param seconds since the last frame
     * @param speed this player's own factor
     * @param items the controls it helps with; none while something is dragged
     * @param width the screen's
     * @param height the screen's
     */
    public void move(double sx, double sy, double seconds, double speed, List<Focus> items, int width, int height) {
        double dt = Math.max(0, Math.min(.1, seconds));
        double push = Math.min(1, Math.hypot(sx, sy));
        if (push > 0) {
            to = null;
            held += dt;
            double rate = height * SCREENS_A_SECOND * speed * (.25 + .75 * push * push)
                    * (1 + .6 * Math.min(1, Math.max(0, held - .35) / .5));
            Focus under = over(items);
            if (under != null && small(under, width, height)) {
                rate *= OVER_A_CONTROL;
            }
            x += sx * rate * dt;
            y += sy * rate * dt;
        } else {
            held = 0;
            if (to == null) {
                Focus under = over(items);
                to = under != null && small(under, width, height) ? under : null;
            }
            if (to != null) {
                double part = 1 - Math.exp(-dt * GLIDES);
                x += (to.x() + to.width() / 2.0 - x) * part;
                y += (to.y() + to.height() / 2.0 - y) * part;
            }
        }
        x = Math.max(0, Math.min(width - 1, x));
        y = Math.max(0, Math.min(height - 1, y));
    }

    private static boolean small(Focus one, int width, int height) {
        return one.width() <= width * LARGEST && one.height() <= height * LARGEST;
    }
}
