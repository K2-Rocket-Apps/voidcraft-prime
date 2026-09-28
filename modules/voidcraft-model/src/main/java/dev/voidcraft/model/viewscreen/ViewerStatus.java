package dev.voidcraft.model.viewscreen;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * The ship's main viewer as a console shows it: what it is showing, whether that was chosen or is the
 * ship's default, tracking and zoom, whether the view has a picture, and what each hull sector's
 * cameras can show (ADR-0078 D4).
 *
 * <p>Everything here is a view of the viewer's own hardware: which faces have cameras and whether they
 * are fed. No component key, ship key or contact is in it, so a console can carry it to every officer
 * on the bridge — the screen it describes is on the wall for all of them to see anyway.
 *
 * <p>It travels as {@link #WORDS} sixteen-bit container words, each under {@code 0x8000} so vanilla's
 * signed-short sync cannot turn one negative:
 * <ul>
 *   <li>word 0: view (bits 0–2), tracking (3), zoom exponent (4–5), chosen (6), the view's signal
 *       (7–8), and a present bit (9) that tells a status from a console with no ship;</li>
 *   <li>word 1: the FWD, AFT, PORT and STBD sector states, three bits each;</li>
 *   <li>word 2: the UP and DOWN sector states.</li>
 * </ul>
 *
 * @param view what the screens show now
 * @param chosen whether an officer chose it, rather than it being the ship's default view
 * @param track whether it keeps the designated contact centred
 * @param zoom the magnification: 1, 2, 4 or 8
 * @param signal whether the view has a picture
 * @param sectors each sector's state, in {@link ViewerSector} order
 */
public record ViewerStatus(
        ViewerView view, boolean chosen, boolean track, int zoom, ViewscreenSignalState signal,
        ViewerSectorState[] sectors) {

    /** How many container words the status takes. */
    public static final int WORDS = 3;

    private static final int PRESENT = 1 << 9;
    private static final int STATE_BITS = 3;
    private static final int STATE_MASK = (1 << STATE_BITS) - 1;

    public ViewerStatus {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(signal, "signal");
        Objects.requireNonNull(sectors, "sectors");
        if (sectors.length != ViewerSector.values().length) {
            throw new IllegalArgumentException("one state per sector, got " + sectors.length);
        }
        sectors = sectors.clone();
        for (ViewerSectorState state : sectors) {
            Objects.requireNonNull(state, "sector state");
        }
        new ViewerSelection(Optional.of(view), track, zoom);
    }

    /**
     * One sector's state.
     *
     * @param sector the sector
     * @return its state
     */
    public ViewerSectorState state(ViewerSector sector) {
        return sectors[Objects.requireNonNull(sector, "sector").ordinal()];
    }

    /**
     * Whether a view can show a picture: a sector by its own cameras, the chase view by the best camera
     * on the hull.
     *
     * @param candidate the view
     * @return the state a button for it shows
     */
    public ViewerSectorState stateOf(ViewerView candidate) {
        Objects.requireNonNull(candidate, "candidate");
        return candidate.sector().map(this::state).orElseGet(this::chase);
    }

    /**
     * The chase view's state: it is fed while any camera on the hull is.
     *
     * @return the best sector state
     */
    public ViewerSectorState chase() {
        return best(sectors);
    }

    /**
     * The best of several sector states.
     *
     * @param states the states
     * @return the best, {@link ViewerSectorState#ABSENT} when there are none
     */
    public static ViewerSectorState best(ViewerSectorState... states) {
        ViewerSectorState best = ViewerSectorState.ABSENT;
        for (ViewerSectorState state : states) {
            best = best.better(state);
        }
        return best;
    }

    /**
     * The selection this status shows, as a request would change it.
     *
     * @return the selection, its view the one shown
     */
    public ViewerSelection selection() {
        return new ViewerSelection(Optional.of(view), track, zoom);
    }

    /**
     * Writes the status into container words.
     *
     * @param words the array
     * @param offset where the first word goes
     */
    public void write(int[] words, int offset) {
        Objects.requireNonNull(words, "words");
        int first = view.ordinal()
                | (track ? 1 << 3 : 0)
                | Integer.numberOfTrailingZeros(zoom) << 4
                | (chosen ? 1 << 6 : 0)
                | signal.ordinal() << 7
                | PRESENT;
        int second = 0;
        for (int index = 0; index < 4; index++) {
            second |= sectors[index].ordinal() << (index * STATE_BITS);
        }
        int third = 0;
        for (int index = 4; index < sectors.length; index++) {
            third |= sectors[index].ordinal() << ((index - 4) * STATE_BITS);
        }
        words[offset] = first;
        words[offset + 1] = second;
        words[offset + 2] = third;
    }

    /**
     * The status as its three words.
     *
     * @return a new array
     */
    public int[] words() {
        int[] words = new int[WORDS];
        write(words, 0);
        return words;
    }

    /**
     * Reads a status back from its words. A word read from vanilla's signed-short sync is masked back
     * to its sixteen bits first.
     *
     * @param first word 0
     * @param second word 1
     * @param third word 2
     * @return the status, empty when the present bit is clear: a console with no ship, or none sent yet
     */
    public static Optional<ViewerStatus> read(int first, int second, int third) {
        int head = first & 0xFFFF;
        if ((head & PRESENT) == 0) {
            return Optional.empty();
        }
        ViewerView view = ViewerView.ofOrdinal(head & 0x7);
        boolean track = (head & (1 << 3)) != 0;
        int zoom = ViewerSelection.zoomOfExponent((head >> 4) & 0x3);
        boolean chosen = (head & (1 << 6)) != 0;
        ViewscreenSignalState[] signals = ViewscreenSignalState.values();
        ViewscreenSignalState signal = signals[Math.min(signals.length - 1, (head >> 7) & 0x3)];
        ViewerSectorState[] sectors = new ViewerSectorState[ViewerSector.values().length];
        for (int index = 0; index < 4; index++) {
            sectors[index] = ViewerSectorState.ofOrdinal(((second & 0xFFFF) >> (index * STATE_BITS)) & STATE_MASK);
        }
        for (int index = 4; index < sectors.length; index++) {
            sectors[index] = ViewerSectorState.ofOrdinal(((third & 0xFFFF) >> ((index - 4) * STATE_BITS)) & STATE_MASK);
        }
        return Optional.of(new ViewerStatus(view, chosen, track, zoom, signal, sectors));
    }

    @Override
    public ViewerSectorState[] sectors() {
        return sectors.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ViewerStatus status
                && view == status.view
                && chosen == status.chosen
                && track == status.track
                && zoom == status.zoom
                && signal == status.signal
                && Arrays.equals(sectors, status.sectors);
    }

    @Override
    public int hashCode() {
        return Objects.hash(view, chosen, track, zoom, signal, Arrays.hashCode(sectors));
    }

    @Override
    public String toString() {
        return "ViewerStatus[" + view + (chosen ? "" : " (default)") + (track ? " track" : "") + " " + zoom + "x "
                + signal + " " + Arrays.toString(sectors) + "]";
    }
}
