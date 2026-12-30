package dev.voidcraft.client.warp;

import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Where everything on the page of the survey ahead goes (ADR-0193), in panel-relative pixels, and where a place it
 * found is drawn. The view down the lane is a picture and not a chart: the server sends no coordinates, so a place's
 * own key decides where it is drawn, and it is drawn there on every screen and every trip.
 *
 * @param back the key back to the warp panel
 * @param view the round view's square
 * @param heading the two lines that say where she is bound and how the survey stands
 * @param instruments one row for each kind of instrument
 * @param finds the rows of the list of finds, the first at the top
 * @param foot the two lines about the chosen find
 */
public record WarpSurveyLayout(Rect back, Rect view, Rect heading, List<Rect> instruments, List<Rect> finds,
        Rect foot) {

    /** The panel's size: the same on every screen, for the least of them has just room for it. */
    public static final int WIDTH = 400;
    public static final int HEIGHT = 236;
    /** How many kinds of instrument read ahead, and how many finds the list shows at once. */
    public static final int INSTRUMENTS = 3;
    public static final int ROWS = 5;
    /** From the panel's edge to what is on it. */
    public static final int EDGE = 9;
    /** The orbits drawn round the star before they are used again, and how flat they are seen. */
    public static final int ORBITS = 5;
    public static final double FLAT = 0.42;
    private static final int GAP = 4;
    private static final int TOP = 28;
    private static final int HEADING_HIGH = 21;
    private static final int INSTRUMENT_HIGH = 21;
    private static final int ROW_HIGH = 13;
    private static final int FOOT_HIGH = 19;

    public WarpSurveyLayout {
        instruments = List.copyOf(instruments);
        finds = List.copyOf(finds);
    }

    /** @return the layout */
    public static WarpSurveyLayout of() {
        int bottom = HEIGHT - EDGE;
        int side = bottom - TOP;
        int x = EDGE + side + GAP + 2;
        int wide = WIDTH - EDGE - x;
        Rect heading = new Rect(x, TOP, wide, HEADING_HIGH);
        List<Rect> instruments = new ArrayList<>(INSTRUMENTS);
        for (int i = 0; i < INSTRUMENTS; i++) {
            instruments.add(new Rect(x, heading.bottom() + 2 + i * (INSTRUMENT_HIGH + 2), wide, INSTRUMENT_HIGH));
        }
        Rect foot = new Rect(x, bottom - FOOT_HIGH, wide, FOOT_HIGH);
        int first = foot.y() - 3 - ROWS * (ROW_HIGH + 1);
        List<Rect> finds = new ArrayList<>(ROWS);
        for (int i = 0; i < ROWS; i++) {
            finds.add(new Rect(x, first + i * (ROW_HIGH + 1), wide, ROW_HIGH));
        }
        return new WarpSurveyLayout(new Rect(WIDTH - EDGE - 44, 6, 44, 15), new Rect(EDGE, TOP, side, side), heading,
                instruments, finds, foot);
    }

    /**
     * @param system a system's chart key
     * @param place a place's chart key
     * @return whether the place is one of that system's own
     */
    public static boolean within(CelestialKey system, CelestialKey place) {
        return place.namespace().equals(system.namespace()) && place.path().startsWith(system.path() + "/");
    }

    /**
     * Where a place of the system ahead stands round its star.
     *
     * @param place its chart key
     * @param orbit which orbit it is on, 0 nearest the star
     * @param seconds the clock it is carried round by, or a constant to hold it still
     * @return right and down of the star, in view radii
     */
    public static double[] body(CelestialKey place, int orbit, double seconds) {
        double out = orbitOut(orbit);
        double turn = start(place) + seconds * 0.05 / Math.sqrt(out);
        return new double[] {Math.cos(turn) * out, Math.sin(turn) * out * FLAT};
    }

    /**
     * @param orbit which orbit, 0 nearest the star
     * @return its half width, in view radii
     */
    public static double orbitOut(int orbit) {
        return 0.24 + 0.11 * Math.floorMod(orbit, ORBITS);
    }

    /**
     * Where another system stands: near the rim, clear of the orbits.
     *
     * @param place its chart key
     * @return right and down of the middle, in view radii
     */
    public static double[] star(CelestialKey place) {
        double turn = start(place);
        return new double[] {Math.cos(turn) * 0.78, Math.sin(turn) * 0.78};
    }

    private static double start(CelestialKey place) {
        // The key's own text mixed, so that "a/b1" and "a/b2" do not stand side by side.
        int seed = place.path().hashCode() * 0x9E3779B1;
        seed = (seed ^ seed >>> 15) * 0x85EBCA6B;
        return ((seed ^ seed >>> 13) & 0xFFFF) / 65536.0 * Math.PI * 2;
    }

    /**
     * @param first the first row shown
     * @param size how many finds there are
     * @return the nearest place the list may stand at
     */
    public static int scrolled(int first, int size) {
        return Math.max(0, Math.min(first, size - ROWS));
    }
}
