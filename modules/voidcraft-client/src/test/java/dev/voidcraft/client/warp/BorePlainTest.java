package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The bore without its shader: bounded, whole, and still a square barrel with a light at its end. */
class BorePlainTest {

    /** Sums up the quads of one picture. */
    private static final class Tally implements BorePlain.Sink {
        private int quads;
        private int aheadOfShip;
        private int astern;
        private int bad;
        private float strongest;
        private final float[] last = new float[12];
        private final float[] lastColour = new float[16];

        @Override
        public void quad(float[] corners, float[] colours) {
            quads++;
            float z = 0;
            for (float corner : corners) {
                bad += Float.isFinite(corner) && Math.abs(corner) <= 100 ? 0 : 1;
            }
            for (int i = 0; i < 16; i++) {
                bad += colours[i] >= 0 && colours[i] <= 1 ? 0 : 1;
                strongest = i % 4 == 3 ? Math.max(strongest, colours[i]) : strongest;
            }
            for (int i = 2; i < 12; i += 3) {
                z += corners[i];
            }
            aheadOfShip += z > 0 ? 1 : 0;
            astern += z < 0 ? 1 : 0;
            System.arraycopy(corners, 0, last, 0, 12);
            System.arraycopy(colours, 0, lastColour, 0, 16);
        }
    }

    private static WarpConductor.Input at(WarpVisuals.Stage stage, double t) {
        WarpConductor.Input in = new WarpConductor.Input();
        in.stage = stage;
        in.t = t;
        in.clock = 57 + t;
        in.charge = stage == WarpVisuals.Stage.CHARGE ? .7 : 1;
        in.progress = stage == WarpVisuals.Stage.TRANSIT ? t / 34 : stage == WarpVisuals.Stage.EXIT ? 1 : 0;
        in.duration = 34;
        in.turbulence = -1;
        return in;
    }

    private static Tally draw(WarpConductor.Input in) {
        WarpConductor.Frame frame = new WarpConductor.Frame();
        WarpConductor.conduct(in, frame);
        Tally tally = new Tally();
        int said = new BorePlain().build(frame, tally);
        assertEquals(said, tally.quads, "it says how many it drew");
        return tally;
    }

    @Test
    @DisplayName("a whole warp stays inside its number of quads, and every one of them can be drawn")
    void bounded() {
        int most = 0;
        for (WarpVisuals.Stage stage : new WarpVisuals.Stage[] {WarpVisuals.Stage.CHARGE, WarpVisuals.Stage.SPIN,
                WarpVisuals.Stage.TRANSIT, WarpVisuals.Stage.EXIT}) {
            for (int i = 0; i < 60; i++) {
                for (int mood = 0; mood < 4; mood++) {
                    WarpConductor.Input in = at(stage, i * .05);
                    in.emergency = mood == 1;
                    in.reducedMotion = mood == 2;
                    in.reducedFlash = mood == 3;
                    Tally tally = draw(in);
                    assertEquals(0, tally.bad, stage + " " + in.t);
                    most = Math.max(most, tally.quads);
                }
            }
        }
        assertTrue(most > 200, "a barrel of blocks, not a card: " + most);
        assertTrue(most <= BorePlain.MOST_QUADS, "no more than it promises: " + most);
    }

    @Test
    @DisplayName("in transit the barrel is all round her, and its light is drawn last, straight ahead")
    void transit() {
        Tally tally = draw(at(WarpVisuals.Stage.TRANSIT, 12));
        assertTrue(tally.aheadOfShip > 100 && tally.astern > 20, tally.aheadOfShip + " ahead, " + tally.astern
                + " astern");
        assertEquals(1, tally.strongest, 1e-6, "nothing of the stars shows through the walls");
        for (int i = 0; i < 12; i += 3) {
            assertTrue(tally.last[i + 2] > 20 && Math.abs(tally.last[i]) < 6 && Math.abs(tally.last[i + 1]) < 6,
                    "a small square far ahead");
        }
        assertTrue(tally.lastColour[0] > .8 && tally.lastColour[1] > .7, "and it is bright");
    }

    @Test
    @DisplayName("an effect that has gone draws nothing")
    void gone() {
        Tally tally = draw(at(WarpVisuals.Stage.EXIT, 2.19));
        assertEquals(0, tally.strongest, 1e-3, "no cover left at the end of the exit");
        WarpConductor.Input in = at(WarpVisuals.Stage.TRANSIT, 12);
        assertTrue(draw(in).quads > 0, "and there is one in transit to compare it with");
    }

    @Test
    @DisplayName("the same moment is the same picture, and the walls run past as she flies")
    void moves() {
        Tally one = draw(at(WarpVisuals.Stage.TRANSIT, 12));
        Tally same = draw(at(WarpVisuals.Stage.TRANSIT, 12));
        assertEquals(one.quads, same.quads);
        assertTrue(one.quads > 0);
        float[] first = new float[1];
        float[] later = new float[1];
        for (int run = 0; run < 2; run++) {
            float[] sum = run == 0 ? first : later;
            WarpConductor.Frame frame = new WarpConductor.Frame();
            WarpConductor.conduct(at(WarpVisuals.Stage.TRANSIT, 12 + run * .02), frame);
            new BorePlain().build(frame, (corners, colours) -> sum[0] += corners[2] + corners[5]);
        }
        assertTrue(Math.abs(first[0] - later[0]) > 1, "the blocks have moved in a fiftieth of a second");
    }
}
