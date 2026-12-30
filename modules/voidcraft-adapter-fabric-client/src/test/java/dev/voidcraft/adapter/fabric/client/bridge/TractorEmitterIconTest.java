package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.tractor.TractorEmitterPhase;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The small picture of an emitter tells its state by its shape, not by its colour alone. */
class TractorEmitterIconTest {

    private static InkRecorder draw(TractorEmitterPhase phase, double progress, double strain, double r, double t) {
        InkRecorder ink = new InkRecorder(3);
        TractorEmitterIcon.draw(ink, 50, 50, r, new TractorEmitterIcon.Look(phase, progress, strain, 0.2), t, false);
        return ink;
    }

    @Test
    @DisplayName("no two states have the same shape, large or small")
    void apart() {
        TractorEmitterPhase[] phases = TractorEmitterPhase.values();
        for (double r : new double[] {4, 14}) {
            for (int a = 0; a < phases.length; a++) {
                for (int b = a + 1; b < phases.length; b++) {
                    List<String> one = draw(phases[a], 0.4, 0, r, 2).shapes;
                    assertNotEquals(one, draw(phases[b], 0.4, 0, r, 2).shapes, phases[a] + " looks like " + phases[b]);
                }
            }
        }
    }

    @Test
    @DisplayName("it stays inside its circle in every state, however far through and however strained")
    void inside() {
        for (TractorEmitterPhase phase : TractorEmitterPhase.values()) {
            for (double part = 0; part <= 1.0; part += 0.25) {
                for (double t = 0; t < 3; t += 0.21) {
                    InkRecorder ink = draw(phase, part, part, 14, t);
                    assertTrue(ink.left >= 35.9 && ink.top >= 35.9 && ink.right <= 64.1 && ink.bottom <= 64.1,
                            phase + " reaches " + ink.left + ".." + ink.right + ", " + ink.top + ".." + ink.bottom);
                }
            }
        }
    }

    @Test
    @DisplayName("strain shows on a beam that holds")
    void strain() {
        assertNotEquals(draw(TractorEmitterPhase.HOLDING, 0, 0, 14, 1).shapes,
                draw(TractorEmitterPhase.HOLDING, 0, 0.7, 14, 1).shapes);
    }

    @Test
    @DisplayName("its arms open as it boots, stand open when it is ready and sag without power")
    void arms() {
        double shut = tip(TractorEmitterPhase.COLD, 0);
        double open = tip(TractorEmitterPhase.READY, 0);
        double booting = tip(TractorEmitterPhase.BOOTING, 0.5);
        double sagging = tip(TractorEmitterPhase.NO_POWER, 0);
        assertTrue(shut < sagging && sagging < booting && booting < open,
                shut + ", " + sagging + ", " + booting + ", " + open);
        assertEquals(open, tip(TractorEmitterPhase.BOOTING, 1), 0.01);
        assertEquals(shut, tip(TractorEmitterPhase.CLOSING, 1), 0.01);
    }

    /** How far from the middle an arm's tip is: the arms are the shapes with four corners. */
    private static double tip(TractorEmitterPhase phase, double progress) {
        String arm = draw(phase, progress, 0, 14, 0).shapes.stream()
                .filter(shape -> shape.startsWith("polygon") && shape.split(" ").length == 9).findFirst().orElseThrow();
        String[] at = arm.split(" ");
        double x = (Double.parseDouble(at[5]) + Double.parseDouble(at[7])) / 2.0;
        double y = (Double.parseDouble(at[6]) + Double.parseDouble(at[8])) / 2.0;
        return Math.hypot(x - 50, y - 50);
    }
}
