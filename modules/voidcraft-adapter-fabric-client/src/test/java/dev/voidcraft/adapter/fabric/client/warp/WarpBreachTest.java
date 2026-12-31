package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.ChaseRoad;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A break-in frame by frame, as the server tells it and the ships come in: nothing in the picture may jump. */
class WarpBreachTest implements WarpBreach.Sight {

    private static final long HOST = 7;
    private static final long GUEST = 8;
    private static final double FRAME = 0.02;
    private static final double[] SHIP = {26, 14, 64};
    private static final double[] BIG = {60, 74, 400};

    private final Map<Long, WarpHull> hulls = new HashMap<>();
    private final List<Long> broken = new ArrayList<>();
    private Warp.Kind way = Warp.Kind.NORMAL;
    private long aboard = HOST;
    private long now = 50_000_000_000L;
    /** What is told of her, null for nothing any more; and when she tears in. */
    private Warp.BreachStage told = Warp.BreachStage.BREAKING_IN;
    private long tearAt;
    private boolean second;
    /** The second is told of no more, though the first keeps her place beside where she was. */
    private boolean alone;
    /** What she is watched doing, from outside. */
    private WarpCamera.Act act = WarpCamera.Act.UNDER_WAY;

    @BeforeEach
    void begin() {
        WarpBreach.sight(this);
    }

    @AfterEach
    void end() {
        WarpBreach.sight(new WarpBreachSight());
    }

    private static WarpHull at(double[] size, double x, double y, double z) {
        return new WarpHull(new double[] {x, y, z}, new double[] {1, 0, 0}, new double[] {0, 1, 0},
                new double[] {0, 0, 1}, size);
    }

    private void step() {
        now += (long) (FRAME * 1e9);
    }

    private static double far(double[] a, double[] b) {
        return Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
    }

    private double[][] picture(WarpShots.Angle angle) {
        WarpBreach.Film f = WarpBreach.lead(now);
        WarpShots.Shot s = WarpBreach.shot(angle, now);
        return new double[][] {s.eye(), s.at(), f.holeAt(), f.guestAt(), {s.zoom() * 10, s.roll() * 10, 0}};
    }

    /**
     * A chase can be told in the very tick she is in the lane, while the camera outside still shows her go: until she
     * is gone from that picture nobody she is after is in it, and the chase then begins where its clock stands.
     */
    @Test
    void nobodyIsDrawnIntoHerOwnJump() {
        WarpBreach.clear();
        aboard = GUEST;
        told = Warp.BreachStage.CLOSING;
        hulls.put(HOST, at(SHIP, 100, 200, 300));
        hulls.put(GUEST, at(SHIP, 100, 200, 0));
        tearAt = now + 17_000_000_000L;
        act = WarpCamera.Act.GOING;
        for (int i = 0; i < 60; i++) {
            assertTrue(WarpBreach.films(now).isEmpty(), "nobody at frame " + i);
            assertNull(WarpBreach.shot(WarpShots.Angle.MOVIE, now), "nor does it take the camera");
            step();
        }
        act = WarpCamera.Act.UNDER_WAY;
        now += 2_000_000;
        assertEquals(1, WarpBreach.films(now).size());
        assertNotNull(WarpBreach.shot(WarpShots.Angle.MOVIE, now));
    }

    /** Nor into her coming out: one she did not catch, or who got away, is not in the picture of her arrival. */
    @Test
    void nobodySheDidNotReachIsDrawnIntoHerOwnArrival() {
        for (Warp.BreachStage end : new Warp.BreachStage[] {Warp.BreachStage.CLOSING, Warp.BreachStage.GOT_AWAY}) {
            WarpBreach.clear();
            aboard = GUEST;
            told = Warp.BreachStage.CLOSING;
            act = WarpCamera.Act.UNDER_WAY;
            hulls.put(HOST, at(SHIP, 100, 200, 300));
            hulls.put(GUEST, at(SHIP, 100, 200, 0));
            tearAt = now + 9_000_000_000L;
            for (int i = 0; i < 50; i++) {
                WarpBreach.films(now);
                step();
            }
            told = end;
            for (int i = 0; i < 25; i++) {
                assertEquals(1, WarpBreach.films(now).size(), end + ": while she flies");
                step();
            }
            act = WarpCamera.Act.COMING;
            for (int i = 0; i < 40; i++) {
                assertTrue(WarpBreach.films(now).isEmpty(), end + ": as she comes out, frame " + i);
                step();
            }
        }
    }

    /** One who is in with her stays with her to the end. */
    @Test
    void whoBrokeInIsKeptAsTheyComeOut() {
        WarpBreach.clear();
        hulls.put(HOST, at(SHIP, 100, 200, 300));
        hulls.put(GUEST, at(SHIP, 140, 200, 300));
        told = Warp.BreachStage.JOINED;
        tearAt = now - 4_000_000_000L;
        assertEquals(1, WarpBreach.films(now).size());
        act = WarpCamera.Act.COMING;
        step();
        assertEquals(1, WarpBreach.films(now).size());
    }

    /** The chaser's size comes late, the way it does over the wire: that frame is a frame like the one before it. */
    @Test
    void theCameraTheHoleAndTheShipAreLedOverWhenItIsLaidAnew() {
        String[] what = {"the camera", "what it looks at", "the hole", "the ship", "the lens"};
        double furthest = 0;
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (double when : new double[] {-11.5, -8, -5.2}) {
                for (WarpShots.Angle angle : WarpShots.Angle.values()) {
                    WarpBreach.clear();
                    way = kind;
                    hulls.clear();
                    hulls.put(HOST, at(SHIP, 100, 200, 300));
                    tearAt = now + 14_000_000_000L;
                    while ((now - tearAt) / 1e9 < when) {
                        WarpBreach.shot(angle, now);
                        step();
                    }
                    double[][] first = picture(angle);
                    now += 2_000_000;
                    double[][] was = picture(angle);
                    ChaseRoad laid = WarpBreach.lead(now).road();
                    hulls.put(GUEST, at(BIG, 100, 200, -900));
                    now += 2_000_000;
                    double[][] is = picture(angle);
                    WarpBreach.Film f = WarpBreach.lead(now);
                    String at = kind + " " + angle + " at " + when + ": ";
                    assertNotSame(laid, f.road(), at + "it was laid anew");
                    furthest = Math.max(furthest, far(laid.hole(), f.road().hole()));
                    for (int i = 0; i < what.length; i++) {
                        assertEquals(far(first[i], was[i]), far(was[i], is[i]), 0.25, at + what[i]);
                    }
                    now += 2_000_000_000L;
                    f = WarpBreach.lead(now);
                    assertEquals(0, far(f.hole(), f.road().hole()), 1e-6, at + "and it has come over");
                }
            }
        }
        assertTrue(furthest > 5, "the hole had somewhere to go: " + furthest);
    }

    /** Another is told of behind her: the camera makes room for her, it does not jump. */
    @Test
    void theCameraIsLedOverWhenAnotherComes() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (WarpShots.Angle angle : WarpShots.Angle.values()) {
                for (double when : new double[] {-10.5, -8.6, -6.5, -4.5, -0.9, 1}) {
                    WarpBreach.clear();
                    second = false;
                    way = kind;
                    hulls.put(HOST, at(SHIP, 0, 0, 0));
                    tearAt = now + 14_000_000_000L;
                    while ((now - tearAt) / 1e9 < when) {
                        WarpBreach.shot(angle, now);
                        step();
                    }
                    double[][] first = picture(angle);
                    now += 2_000_000;
                    double[][] was = picture(angle);
                    second = true;
                    now += 2_000_000;
                    double[][] is = picture(angle);
                    assertEquals(2, WarpBreach.films(now).size());
                    for (int i = 0; i < 2; i++) {
                        assertEquals(far(first[i], was[i]), far(was[i], is[i]), 0.25, kind + " " + angle + " at " + when
                                + ": " + i);
                    }
                }
            }
        }
    }

    /** One of two gives up: what is seen of her fades, and when she is gone the camera has not jumped. */
    @Test
    void theCameraIsLedOverWhenOneOfThemIsGone() {
        double furthest = 0;
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (double when = -12; when < -1.5; when += 0.5) {
                WarpBreach.clear();
                second = true;
                alone = false;
                way = kind;
                hulls.put(HOST, at(SHIP, 0, 0, 0));
                tearAt = now + 14_000_000_000L;
                while ((now - tearAt) / 1e9 < when) {
                    WarpBreach.shot(WarpShots.Angle.MOVIE, now);
                    step();
                }
                alone = true;
                double[] was = null;
                double[] is = null;
                for (int i = 0; i < 200 && (i == 0 || WarpBreach.films(now).size() == 2); i++) {
                    step();
                    was = is;
                    is = WarpBreach.shot(WarpShots.Angle.MOVIE, now).at();
                }
                assertEquals(1, WarpBreach.films(now).size(), "she is gone");
                assertTrue(far(was, is) < 2, kind + " at " + when + ": " + far(was, is) + " m in one frame");
                now += 3_000_000_000L;
                furthest = Math.max(furthest, far(is, WarpBreach.shot(WarpShots.Angle.MOVIE, now).at()));
            }
        }
        assertTrue(furthest > 5, "the camera had somewhere to go: " + furthest);
    }

    /** From the moment she leans on it the wall and her way through it stand, whoever else is told meanwhile. */
    @Test
    void whileSheLeansOnItNothingMoves() {
        hulls.put(HOST, at(BIG, 0, 0, 0));
        hulls.put(GUEST, at(SHIP, 0, 0, -900));
        tearAt = now + 3_000_000_000L;
        for (int i = 0; i < 30; i++) {
            WarpBreach.films(now);
            step();
        }
        double[] hole = WarpBreach.lead(now).holeAt();
        broken.add(9L);
        broken.add(10L);
        hulls.put(9L, at(SHIP, 0, 260, 0));
        hulls.put(10L, at(SHIP, 330, 0, 40));
        for (int i = 0; i < 60; i++) {
            step();
            assertEquals(0, far(hole, WarpBreach.lead(now).holeAt()), 1e-6);
        }
    }

    /** The hole that is drawn in the wall is where she comes through it, however wide the wall is just then. */
    @Test
    void sheComesThroughTheHoleThatIsDrawn() {
        for (double[] size : new double[][] {SHIP, BIG}) {
            WarpBreach.clear();
            hulls.put(HOST, at(size, 0, 0, 0));
            hulls.put(GUEST, at(SHIP, 0, 0, -900));
            tearAt = now + 14_000_000_000L;
            while (now < tearAt) {
                WarpBreach.together(now);
                step();
            }
            told = Warp.BreachStage.TEAR;
            double[] r = WarpBreach.together(now).radii();
            double[] h = WarpBreach.lead(now).hole();
            double on = Math.sqrt(Math.pow(h[0] / r[0], 2) + Math.pow(h[1] / r[1], 2) + Math.pow(h[2] / r[2], 2));
            assertEquals(1, on, 0.02, "on the wall");
            told = Warp.BreachStage.BREAKING_IN;
        }
    }

    /** It comes to nothing: the last frame of it has everybody where they really are, seen from either ship. */
    @Test
    void whenItComesToNothingNobodyJumps() {
        for (long viewer : new long[] {HOST, GUEST}) {
            WarpBreach.clear();
            told = Warp.BreachStage.BREAKING_IN;
            aboard = viewer;
            long other = viewer == HOST ? GUEST : HOST;
            hulls.put(HOST, at(SHIP, 0, 0, 0));
            hulls.put(GUEST, at(SHIP, 40, 0, -500));
            tearAt = now + 2_000_000_000L;
            for (int i = 0; i < 40; i++) {
                WarpBreach.films(now);
                step();
            }
            told = null;
            double[] by = WarpBreach.aside(other, now);
            assertNotNull(by, "she is drawn on her road");
            double[] before = by;
            for (int i = 0; i < 100 && by != null; i++) {
                step();
                before = by;
                by = WarpBreach.aside(other, now);
            }
            assertNull(by, "and then it is over");
            assertTrue(far(before, new double[3]) < 20, "let go from " + far(before, new double[3]) + " m, viewer "
                    + viewer);
        }
        aboard = HOST;
    }

    /** A picture drawn twice in one frame, as for a viewscreen, is the same picture. */
    @Test
    void theSameMomentIsTheSamePicture() {
        hulls.put(HOST, at(SHIP, 0, 0, 0));
        tearAt = now + 9_000_000_000L;
        for (int i = 0; i < 20; i++) {
            WarpShots.Shot a = WarpBreach.shot(WarpShots.Angle.MOVIE, now);
            WarpShots.Shot b = WarpBreach.shot(WarpShots.Angle.MOVIE, now);
            assertEquals(0, far(a.eye(), b.eye()), 0);
            assertEquals(WarpBreach.together(now).round(), WarpBreach.together(now).round(), 0);
            if (i == 9) {
                hulls.put(HOST, at(BIG, 0, 0, 0));
            }
            step();
        }
    }

    /** The words are "The main ship's stream is ahead": it is there as soon as she is told of, not seconds later. */
    @Test
    void theStreamSheChasesIsThereAsSoonAsTheChaseIsTold() {
        way = Warp.Kind.RIPTIDE;
        aboard = GUEST;
        told = Warp.BreachStage.CLOSING;
        hulls.put(GUEST, at(SHIP, 100, 200, 300));
        tearAt = now + 17_000_000_000L;
        assertEquals(0, WarpBreachLook.streamed(WarpBreach.lead(now), now), 1e-9, "it comes in, it does not jump in");
        double was = 0;
        for (int i = 0; i < 40; i++) {
            step();
            double is = WarpBreachLook.streamed(WarpBreach.lead(now), now);
            assertTrue(is >= was, "it only grows");
            was = is;
        }
        assertEquals(1, was, 1e-9, "all of it, 16 s and more before she reaches it");
    }

    /** It is only the film that has a road: with nothing told there is nothing. */
    @Test
    void withNothingToldThereIsNothing() {
        told = null;
        hulls.put(HOST, at(SHIP, 0, 0, 0));
        assertTrue(WarpBreach.films(now).isEmpty());
        assertNull(WarpBreach.shot(WarpShots.Angle.MOVIE, now));
        assertNull(WarpBreach.together(now));
        assertTrue(ChaseRoad.TOUCH < ChaseRoad.RIP);
    }

    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public List<WarpBreachCues.View> views(long at) {
        if (told == null) {
            return List.of();
        }
        List<WarpBreachCues.View> out = new ArrayList<>();
        // As the server stages it: a second who catches her in time makes it a tear of two, and the first is told so.
        int together = second ? 2 : 1;
        out.add(new WarpBreachCues.View(HOST, GUEST, aboard == GUEST ? Warp.BreachRole.CHASER : Warp.BreachRole.HOST,
                0, told, (at - tearAt) / 1e9, 0, ChaseBerths.of(0, 0), 0, together, 0,
                told == Warp.BreachStage.GOT_AWAY));
        if (second && !alone) {
            out.add(new WarpBreachCues.View(HOST, 11, Warp.BreachRole.HOST, 1, told,
                    (at - tearAt) / 1e9 - ChaseBerths.beat(way, 1) / 20.0, 0, ChaseBerths.of(1, 0), 1, together, 0,
                    false));
        }
        return out;
    }

    @Override
    public boolean transit() {
        return true;
    }

    @Override
    public WarpCamera.Act act(long at) {
        return act;
    }

    @Override
    public Warp.Kind way() {
        return way;
    }

    @Override
    public long aboard() {
        return aboard;
    }

    @Override
    public Optional<WarpHull> hull(long id) {
        return Optional.ofNullable(hulls.get(id));
    }

    @Override
    public List<Long> broken() {
        return broken;
    }

    @Override
    public List<Long> formation() {
        return List.of();
    }

    @Override
    public long host() {
        return HOST;
    }

    @Override
    public boolean hides(long id) {
        return false;
    }

    @Override
    public boolean calm() {
        return false;
    }

    @Override
    public WarpShots.Flock flock(WarpHull own, long at) {
        return WarpShots.Flock.alone(own.length());
    }

    @Override
    public WarpShots.Angle watched(long at) {
        return WarpShots.Angle.MOVIE;
    }

    @Override
    public double aspect() {
        return 16 / 9.0;
    }
}
