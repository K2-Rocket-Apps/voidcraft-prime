package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What holds them all is her own at first, the Movie's in the end, and never smaller than those in it. */
class ChaseWallTest {

    private static final double[] SHIP = {26, 14, 64};

    @Test
    void itGoesFromHersToTheirsWhicheverIsWider() {
        double[] own = {20, 80, 45};
        double[] shared = {60, 50, 90};
        assertArrayEquals(own, ChaseWall.bubble(own, shared, 0, new double[] {1, 1, 1}, List.of()), 1e-9);
        assertArrayEquals(shared, ChaseWall.bubble(own, shared, 1, new double[] {1, 1, 1}, List.of()), 1e-9);
        assertEquals(760, ChaseWall.round(760, 120, 0, List.of()), 1e-9);
        assertEquals(120, ChaseWall.round(760, 120, 1, List.of()), 1e-9);
        assertEquals(30, ChaseWall.round(30, 50, 0, List.of()), 1e-9);
        assertEquals(50, ChaseWall.round(30, 50, 1, List.of()), 1e-9);
    }

    /** Whoever runs down a much bigger ship comes through the wall that is drawn, not deep inside a wider one. */
    @Test
    void sheComesThroughTheWallThatIsDrawn() {
        double[][] ships = {SHIP, {60, 74, 400}, {4, 3, 6}, {90, 60, 400}, {9, 6, 14}};
        for (double[] host : ships) {
            for (double[] guest : ships) {
                double la = ChaseBerths.length(guest);
                double lh = WarpMotion.shipLength(host[0], host[1], host[2]);
                for (double room : new double[] {1, 1.4}) {
                    String who = List.of(host[2], guest[2], room).toString();
                    ChaseRoad.Stage s = new ChaseRoad.Stage(Warp.Kind.NORMAL, host, la, 1, room);
                    double[] wall = ChaseWall.bubble(WarpMotion.bubbleRadii(host[0], host[1], host[2]), s.radii(), 1,
                            host, List.of());
                    double[] h = s.hole(0, guest);
                    assertEquals(1, Math.sqrt(Math.pow(h[0] / wall[0], 2) + Math.pow(h[1] / wall[1], 2)
                            + Math.pow(h[2] / wall[2], 2)), 1e-6, "her bubble " + who);
                    s = new ChaseRoad.Stage(Warp.Kind.TRANSWARP, host, la, 1, room);
                    h = s.hole(0, guest);
                    assertEquals(ChaseWall.round(lh * TranswarpMotion.TUNNEL_RADIUS, s.round(), 1, List.of()),
                            Math.hypot(h[0], h[1]), 1e-6, "her tunnel " + who);
                    s = new ChaseRoad.Stage(Warp.Kind.RIPTIDE, host, la, 1, room);
                    h = s.hole(0, guest);
                    double skin = ChaseWall.round(lh * 0.8, s.round() * 0.9, 1, List.of());
                    assertTrue(Math.hypot(h[0], h[1]) > skin, "she comes alongside the stream, not in it " + who);
                }
            }
        }
    }

    /** Those who broke in before have their room before the next one comes, so the wall she meets stands still. */
    @Test
    void thoseAlreadyInHaveTheirRoomBeforeSheComes() {
        ChaseWall.Held in = new ChaseWall.Held(new double[] {70, -20, -90}, SHIP, 1);
        double la = ChaseBerths.length(SHIP);
        ChaseRoad.Stage s = new ChaseRoad.Stage(Warp.Kind.NORMAL, SHIP, la, 2);
        double room = ChaseWall.room(s.radii(), List.of(in));
        assertTrue(room >= 1);
        double[] wall = new ChaseRoad.Stage(Warp.Kind.NORMAL, SHIP, la, 2, room).radii();
        assertArrayEquals(wall, ChaseWall.bubble(wall, wall, 1, SHIP, List.of(in)), 1e-6);
        ChaseRoad.Stage t = new ChaseRoad.Stage(Warp.Kind.TRANSWARP, SHIP, la, 2);
        double wide = t.round() * ChaseWall.room(t.round(), List.of(in));
        assertEquals(wide, ChaseWall.round(wide, wide, 1, List.of(in)), 1e-6);
        assertEquals(1, ChaseWall.room(s.radii(), List.of()), 0);
    }

    @Test
    void herHullNeverSticksOutOfIt() {
        double[] r = ChaseWall.bubble(new double[] {20, 15, 45}, new double[] {5, 5, 5}, 1, SHIP, List.of());
        assertTrue(Math.pow(13 / r[0], 2) + Math.pow(7 / r[1], 2) + Math.pow(32 / r[2], 2) < 1);
    }

    @Test
    void nobodySticksOutOfIt() {
        ChaseWall.Held far = new ChaseWall.Held(new double[] {70, -20, -90}, SHIP, 1);
        double[] r = ChaseWall.bubble(new double[] {20, 15, 45}, new double[] {40, 30, 60}, 1, SHIP, List.of(far));
        double x = (70 + 13) / r[0];
        double y = (20 + 7) / r[1];
        double z = (90 + 32) / r[2];
        assertTrue(x * x + y * y + z * z < 1, "her farthest corner is inside");
        assertTrue(ChaseWall.round(20, 30, 1, List.of(far)) > Math.hypot(83, 27));
    }

    @Test
    void oneNotYetHeldDoesNotStretchIt() {
        ChaseWall.Held coming = new ChaseWall.Held(new double[] {500, 0, -900}, SHIP, 0);
        double[] r = {60, 50, 90};
        assertArrayEquals(r, ChaseWall.bubble(r, r, 1, SHIP, List.of(coming)), 1e-9);
        assertEquals(50, ChaseWall.round(50, 50, 1, List.of(coming)), 1e-9);
    }
}
