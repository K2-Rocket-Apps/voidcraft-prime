package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class PunchThroughsTest {

    private static final Vector3d HOLE = new Vector3d(0, 0, 0);

    private static PunchThroughs with(double metres, double share, ShieldHitSource source) {
        PunchThroughs all = new PunchThroughs();
        all.accept(7L, HOLE, new Vector3d(0, 0, metres), share, source, 1L, 10.0);
        return all;
    }

    @Test
    void theJetCrossesFastAndTheBurstFollows() {
        PunchThroughs.Punch near = with(4.0, 0.5, ShieldHitSource.TORPEDO).live(10.0).get(0);
        PunchThroughs.Punch cosco = with(300.0, 0.5, ShieldHitSource.TORPEDO).live(10.0).get(0);
        assertEquals(0.05, near.travel(), 1e-9, "long enough to be seen");
        assertEquals(0.22, cosco.travel(), 1e-9, "the blocks are broken by then");
        assertTrue(near.jet(10.02) && !near.bursts(10.02));
        assertTrue(near.bursts(10.06));
        assertTrue(cosco.jet(10.3));
        assertTrue(!cosco.jet(11.0), "its fire has run out");
    }

    /** The shader's fire is out 1.9 to 3.1 s after the burst: marching through nothing after that costs as much. */
    @Test
    void theFireIsDrawnNoLongerThanItBurns() {
        PunchThroughs.Punch little = with(4.0, 0.05, ShieldHitSource.TORPEDO).live(10.0).get(0);
        PunchThroughs.Punch all = with(4.0, 1.0, ShieldHitSource.TORPEDO).live(10.0).get(0);
        assertTrue(!all.burns(10.04), "the jet is still on its way");
        assertTrue(little.burns(10.1) && little.burns(11.9) && !little.burns(12.1));
        assertTrue(all.burns(13.0) && !all.burns(13.2));
        assertTrue(little.bursts(13.0), "the torn plating glows on");
    }

    @Test
    void morePowerLeftIsALargerBurst() {
        double little = with(4.0, 0.05, ShieldHitSource.TORPEDO).live(10.0).get(0).reach();
        double half = with(4.0, 0.5, ShieldHitSource.TORPEDO).live(10.0).get(0).reach();
        double all = with(4.0, 1.0, ShieldHitSource.TORPEDO).live(10.0).get(0).reach();
        assertTrue(little >= 1.5 && little < half && half < all && all <= 6.0);
        assertTrue(with(4.0, 0.5, ShieldHitSource.MISSILE).live(10.0).get(0).reach() < half, "a smaller warhead");
    }

    @Test
    void itEndsAndTheOldestGivesWay() {
        PunchThroughs all = with(4.0, 0.5, ShieldHitSource.TORPEDO);
        assertEquals(1, all.live(13.9).size());
        assertEquals(List.of(), all.live(14.1));
        for (int i = 0; i < PunchThroughs.MOST + 3; i++) {
            all.accept(i, HOLE, new Vector3d(0, 0, 4), 0.5, ShieldHitSource.TORPEDO, i, 20.0 + i * 0.01);
        }
        List<PunchThroughs.Punch> live = all.live(20.2);
        assertEquals(PunchThroughs.MOST, live.size());
        assertEquals(3L, live.get(0).ship(), "the first three gave way");
        all.clear();
        assertEquals(List.of(), all.live(20.2));
    }

    @Test
    void nonsenseIsNotDrawn() {
        PunchThroughs all = new PunchThroughs();
        all.accept(7L, HOLE, new Vector3d(0, Double.NaN, 4), 0.5, ShieldHitSource.TORPEDO, 1L, 0.0);
        all.accept(7L, HOLE, new Vector3d(0, 0, 4), Double.NaN, ShieldHitSource.TORPEDO, 1L, 0.0);
        all.accept(7L, HOLE, new Vector3d(0, 0, 4), 0.0, ShieldHitSource.TORPEDO, 1L, 0.0);
        assertEquals(List.of(), all.live(0.0));
        all.accept(7L, HOLE, HOLE, 9.0, ShieldHitSource.TORPEDO, 1L, 0.0);
        PunchThroughs.Punch there = all.live(0.0).get(0);
        assertEquals(1.0, there.share(), 1e-9);
        assertTrue(there.strike().distance(there.hull()) > 0.4, "a jet has to have a way to go");
    }

    @Test
    void itsPlacesAreItsOwn() {
        Vector3d hull = new Vector3d(0, 0, 4);
        PunchThroughs all = new PunchThroughs();
        all.accept(7L, HOLE, hull, 0.5, ShieldHitSource.TORPEDO, 1L, 0.0);
        hull.set(9, 9, 9);
        all.live(0.0).get(0).hull().set(5, 5, 5);
        assertEquals(new Vector3d(0, 0, 4), all.live(0.0).get(0).hull());
    }
}
