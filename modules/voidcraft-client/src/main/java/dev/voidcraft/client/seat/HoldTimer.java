package dev.voidcraft.client.seat;

/**
 * A key that acts only once it has been held long enough (ADR-0129 D6): standing up and releasing control are
 * deliberate, so a modifier tap never throws a pilot out of the chair. It fires once per hold.
 */
public final class HoldTimer {

    private final int ticks;
    private int held;
    private boolean fired;

    /** @param ticks how many client ticks the key must be held */
    public HoldTimer(int ticks) {
        if (ticks < 1) {
            throw new IllegalArgumentException("a hold is at least one tick");
        }
        this.ticks = ticks;
    }

    /**
     * @param down whether the key is held this tick
     * @return true on the one tick the hold completes
     */
    public boolean tick(boolean down) {
        return tick(down, false);
    }

    /** Includes press events that began and ended between tick samples. */
    public boolean tick(boolean down, boolean pressed) {
        if (!down) {
            boolean tapped = (held > 0 || pressed) && !fired;
            held = 0;
            fired = false;
            lastTap = tapped;
            return false;
        }
        lastTap = false;
        held++;
        if (!fired && held >= ticks) {
            fired = true;
            return true;
        }
        return false;
    }

    private boolean lastTap;

    /** @return true on the tick a short press (released before the hold completed) ends */
    public boolean tapped() {
        return lastTap;
    }

    /** @return how far through the hold the key is, 0 to 1, for drawing its progress */
    public double progress() {
        return fired ? 1.0 : Math.min(1.0, held / (double) ticks);
    }
}
