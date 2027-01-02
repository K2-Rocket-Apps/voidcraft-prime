package dev.voidcraft.client.gamepad;

/** Turns a held stick or trigger into whole steps, the first at once, then as many a second as it is pushed. */
public final class Steps {
    private double owed;
    private int way;

    /**
     * Counts one frame.
     *
     * @param push -1 to 1, 0 for let go
     * @param seconds since the last frame
     * @param most steps a second at a full push
     * @return the steps due now, negative for a negative push
     */
    public int take(double push, double seconds, double most) {
        int now = (int) Math.signum(push);
        if (now == 0) {
            way = 0;
            return 0;
        }
        if (now != way) {
            way = now;
            owed = 0;
            return now;
        }
        owed += Math.abs(push) * Math.min(.1, Math.max(0, seconds)) * most;
        int due = (int) owed;
        owed -= due;
        return now * due;
    }
}
