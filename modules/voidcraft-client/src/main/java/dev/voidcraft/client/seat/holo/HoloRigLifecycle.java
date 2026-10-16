package dev.voidcraft.client.seat.holo;

/**
 * How a seat's hologram rig comes on and goes off (ADR-0130 D5, plan §6.4): a presentation state machine, pure, on
 * the client clock.
 *
 * <p>It is told one thing a frame: whether the rig should be lit, which the renderer decides from server-confirmed
 * state only (the player is riding the seat and the server has sent its first status for the seat). It never
 * decides anything itself. A boot is a fixed sequence in milliseconds from the moment it began:
 *
 * <table>
 *   <caption>The boot</caption>
 *   <tr><th>ms</th><th>what</th></tr>
 *   <tr><td>0-150</td><td>the emitter lenses ramp up; the floor ring's ripple runs out to 1.2 m</td></tr>
 *   <tr><td>150-400</td><td>two scan planes sweep up through the projections</td></tr>
 *   <tr><td>400-900</td><td>the sheets materialise 60 ms apart: corner brackets, then their frames, then their
 *       fill, then content at 30% with three short dropouts, then content in full</td></tr>
 *   <tr><td>600-1300</td><td>the own-ship hologram assembles bottom up; the radar globe draws its rings</td></tr>
 * </table>
 *
 * <p>A shutdown takes {@link #SHUTDOWN_MS}: content collapses to a line, frames retract, the lenses dim. A rig asked
 * to light again while shutting down boots again from where its lenses are; one asked to go dark while booting
 * shuts down from there. With reduced motion every phase becomes one {@link #REDUCED_FADE_MS} fade with no sweep,
 * ripple or dropout.
 */
public final class HoloRigLifecycle {

    /** The rig's state. */
    public enum State {
        /** Dark. */
        OFF,
        /** Coming on. */
        BOOTING,
        /** Lit. */
        ON,
        /** Going off. */
        SHUTTING_DOWN
    }

    /** The whole boot, ms. */
    public static final long BOOT_MS = 1_300;
    /** The whole shutdown, ms. */
    public static final long SHUTDOWN_MS = 400;
    /** The one fade reduced motion uses, either way. */
    public static final long REDUCED_FADE_MS = 150;
    /** When the sheets start to materialise. */
    static final long SHEETS_FROM_MS = 400;
    /** How far apart the sheets start. */
    static final long SHEET_STAGGER_MS = 60;
    /** How long one sheet takes from brackets to full content. */
    static final long SHEET_MS = 260;
    /** The floor ring's ripple's furthest reach, metres. */
    public static final double RING_REACH_METRES = 1.2;

    private State state = State.OFF;
    private long since;
    private double level;
    private double levelAtChange;
    private Frame frameAtChange = Frame.DARK;
    private boolean noDropouts;

    /**
     * Tells the rig whether it should be lit.
     *
     * @param lit whether it should
     * @param nowMs the client clock
     * @param reducedMotion whether the viewer asked for reduced motion
     */
    public void update(boolean lit, long nowMs, boolean reducedMotion) {
        update(lit, nowMs, reducedMotion, false);
    }

    /**
     * Tells the rig whether it should be lit, and whether the viewer asked for reduced flashing, which leaves out the
     * boot's content dropouts.
     *
     * @param lit whether it should
     * @param nowMs the client clock
     * @param reducedMotion whether the viewer asked for reduced motion
     * @param reducedFlash whether the viewer asked for reduced flashing
     */
    public void update(boolean lit, long nowMs, boolean reducedMotion, boolean reducedFlash) {
        this.noDropouts = reducedFlash;
        long boot = reducedMotion ? REDUCED_FADE_MS : BOOT_MS;
        long down = reducedMotion ? REDUCED_FADE_MS : SHUTDOWN_MS;
        level = levelAt(nowMs, reducedMotion);
        switch (state) {
            case OFF -> {
                if (lit) {
                    begin(State.BOOTING, nowMs);
                }
            }
            case BOOTING -> {
                if (!lit) {
                    begin(State.SHUTTING_DOWN, nowMs);
                } else if (nowMs - since >= boot) {
                    begin(State.ON, nowMs);
                }
            }
            case ON -> {
                if (!lit) {
                    begin(State.SHUTTING_DOWN, nowMs);
                }
            }
            case SHUTTING_DOWN -> {
                if (lit) {
                    begin(State.BOOTING, nowMs);
                } else if (nowMs - since >= down) {
                    begin(State.OFF, nowMs);
                }
            }
            default -> throw new IllegalStateException(state.name());
        }
        level = levelAt(nowMs, reducedMotion);
    }

    private void begin(State next, long nowMs) {
        // What was drawn at the change, so a shutdown starts from there: a boot cut short never flashes to full first.
        frameAtChange = state == State.OFF ? Frame.DARK : frame(nowMs, false);
        levelAtChange = level;
        state = next;
        since = nowMs;
    }

    /** @return the rig's state */
    public State state() {
        return state;
    }

    /** @return whether anything of the rig is drawn */
    public boolean visible() {
        return state != State.OFF;
    }

    /**
     * The rig's look at a moment.
     *
     * @param nowMs the client clock
     * @param reducedMotion whether the viewer asked for reduced motion
     * @return what to draw
     */
    public Frame frame(long nowMs, boolean reducedMotion) {
        long t = Math.max(0, nowMs - since);
        return switch (state) {
            case OFF -> Frame.DARK;
            case ON -> Frame.LIT;
            case BOOTING -> reducedMotion ? fade(levelAt(nowMs, true)) : boot(t);
            case SHUTTING_DOWN -> reducedMotion ? fade(levelAt(nowMs, true)) : shutdown(t, frameAtChange);
        };
    }

    /** How lit the lenses are, 0 to 1, continuous across a change of direction. */
    private double levelAt(long nowMs, boolean reducedMotion) {
        long t = Math.max(0, nowMs - since);
        return switch (state) {
            case OFF -> 0.0;
            case ON -> 1.0;
            case BOOTING -> Math.min(1.0, levelAtChange + t / (double) (reducedMotion ? REDUCED_FADE_MS : 150));
            case SHUTTING_DOWN -> Math.max(0.0,
                    levelAtChange - t / (double) (reducedMotion ? REDUCED_FADE_MS : SHUTDOWN_MS));
        };
    }

    private static Frame fade(double level) {
        return new Frame(level, -1.0, 0.0, -1.0, level, level, level, level, 0.0, level, level);
    }

    private Frame boot(long t) {
        double lens = clamp(t / 150.0);
        double ring = t < 400 ? RING_REACH_METRES * clamp(t / 400.0) : -1.0;
        double ringAlpha = t < 400 ? 1.0 - clamp(t / 400.0) : 0.0;
        double scan = t >= 150 && t < 400 ? (t - 150) / 250.0 : -1.0;
        double brackets = clamp((t - SHEETS_FROM_MS) / 60.0);
        double frames = clamp((t - SHEETS_FROM_MS - 60) / 80.0);
        double fill = clamp((t - SHEETS_FROM_MS - 140) / 60.0);
        double content = t < SHEETS_FROM_MS + 200 ? 0.0
                : t < SHEETS_FROM_MS + 260 ? 0.3 * (noDropouts ? 1.0 : dropout(t)) : 1.0;
        double hull = clamp((t - 600) / 700.0);
        double globe = clamp((t - 600) / 500.0);
        return new Frame(lens, ring, ringAlpha, scan, brackets, frames, fill, content, 0.0, hull, globe);
    }

    /** The shutdown, scaled from what was drawn when it began. */
    private static Frame shutdown(long t, Frame from) {
        double collapse = clamp(t / 200.0);
        double frames = 1.0 - clamp((t - 150) / 200.0);
        double lens = 1.0 - clamp(t / (double) SHUTDOWN_MS);
        double content = 1.0 - collapse;
        return new Frame(from.lens() * lens, -1.0, 0.0, -1.0, from.brackets() * frames, from.frames() * frames,
                from.fill() * content, from.content() * content, collapse, from.hull() * content,
                from.globe() * content);
    }

    /** The three short dropouts of a sheet's first content: dark for 10 ms at 15, 30 and 45 ms in. */
    private static double dropout(long t) {
        long inside = (t - SHEETS_FROM_MS - 200) % 60;
        return inside % 15 < 10 ? 1.0 : 0.0;
    }

    /**
     * How far one sheet has materialised, given the rig's frame, by its place in the boot order: a later sheet
     * starts {@link #SHEET_STAGGER_MS} after the one before.
     *
     * @param frame the rig's frame
     * @param order the sheet's place, 0 first
     * @param nowMs the client clock
     * @param reducedMotion whether the viewer asked for reduced motion, which staggers nothing
     * @return the sheet's own frame
     */
    public Frame sheet(Frame frame, int order, long nowMs, boolean reducedMotion) {
        if (state != State.BOOTING || reducedMotion) {
            return frame;
        }
        long t = Math.max(0, nowMs - since) - order * SHEET_STAGGER_MS;
        Frame own = boot(t);
        return new Frame(frame.lens(), frame.ring(), frame.ringAlpha(), frame.scan(), own.brackets(), own.frames(),
                own.fill(), own.content(), 0.0, frame.hull(), frame.globe());
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    /**
     * What a rig draws at a moment, every value 0 to 1 unless said otherwise.
     *
     * @param lens how lit the emitter lenses are
     * @param ring the floor ripple's radius in metres, negative when there is none
     * @param ringAlpha the ripple's brightness
     * @param scan how far the scan planes have swept, negative when there are none
     * @param brackets the sheets' corner brackets
     * @param frames the sheets' frames
     * @param fill the sheets' glass fill
     * @param content the sheets' content
     * @param collapse how far the content has collapsed to a line (shutdown), 0 none
     * @param hull how much of the own-ship hologram has assembled, bottom up
     * @param globe how much of the radar globe has drawn
     */
    public record Frame(double lens, double ring, double ringAlpha, double scan, double brackets, double frames,
            double fill, double content, double collapse, double hull, double globe) {

        /** Nothing drawn. */
        public static final Frame DARK = new Frame(0, -1, 0, -1, 0, 0, 0, 0, 0, 0, 0);
        /** Everything drawn in full. */
        public static final Frame LIT = new Frame(1, -1, 0, -1, 1, 1, 1, 1, 0, 1, 1);
    }
}
