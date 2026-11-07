package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.transporter.TransporterEquipmentAnimation.Lens;
import dev.voidcraft.client.transporter.TransporterEquipmentAnimation.Motion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan sections 5.2 to 5.5: what the transporter parts' renderers draw from their motion. */
class TransporterEquipmentAnimationTest {

    @Test
    @DisplayName("a chosen pad chases clockwise, one petal at a time; a damaged pad keeps one petal dark")
    void petals() {
        int lit = -1;
        for (int petal = 0; petal < TransporterEquipmentAnimation.PETALS; petal++) {
            if (TransporterEquipmentAnimation.petal(Motion.TARGETED, petal, 0.0, false) == 1.0) {
                lit = petal;
            }
        }
        assertEquals(0, lit, "the chase starts at the north petal");
        assertEquals(1.0, TransporterEquipmentAnimation.petal(Motion.TARGETED, 1, 3.0, false), "and moves on");
        assertEquals(1.0, TransporterEquipmentAnimation.petal(Motion.TARGETED, 0, 18.0, false), "round again");
        for (int petal = 0; petal < TransporterEquipmentAnimation.PETALS; petal++) {
            assertEquals(1.0, TransporterEquipmentAnimation.petal(Motion.BEAMING, petal, 7.0, false));
        }
        assertEquals(0.0, TransporterEquipmentAnimation.petal(Motion.BEAMING,
                TransporterEquipmentAnimation.DARK_PETAL, 7.0, true));
        assertTrue(TransporterEquipmentAnimation.petalsAmber(Motion.OBSTRUCTED));
        assertFalse(TransporterEquipmentAnimation.petalsAmber(Motion.TARGETED));
        assertEquals(0.0, TransporterEquipmentAnimation.risingRing(Motion.IDLE, 5.0)[1]);
        assertTrue(TransporterEquipmentAnimation.risingRing(Motion.CHARGING, 5.0)[1] > 0.0);
    }

    @Test
    @DisplayName("the core's coil and column follow the capacitor; its lens is green, amber, white-cyan or red")
    void core() {
        assertTrue(TransporterEquipmentAnimation.coilTurnsPerSecond(Motion.CHARGING, 4)
                > TransporterEquipmentAnimation.coilTurnsPerSecond(Motion.CHARGING, 1));
        assertTrue(TransporterEquipmentAnimation.coilTurnsPerSecond(Motion.BEAMING, 0)
                > TransporterEquipmentAnimation.coilTurnsPerSecond(Motion.CHARGING, 4));
        assertTrue(TransporterEquipmentAnimation.column(Motion.CHARGING, 4, 0)[0]
                > TransporterEquipmentAnimation.column(Motion.CHARGING, 1, 0)[0], "the column fills");
        double low = 1.0;
        double high = 0.0;
        for (int tick = 0; tick < 40; tick++) {
            double brightness = TransporterEquipmentAnimation.column(Motion.IDLE, 0, tick)[1];
            low = Math.min(low, brightness);
            high = Math.max(high, brightness);
        }
        assertTrue(high - low > 0.1, "idle pulses over two seconds: " + low + " to " + high);
        assertEquals(Lens.GREEN, TransporterEquipmentAnimation.lens(Motion.IDLE, false));
        assertEquals(Lens.AMBER, TransporterEquipmentAnimation.lens(Motion.CHARGING, false));
        assertEquals(Lens.WHITE_CYAN, TransporterEquipmentAnimation.lens(Motion.BEAMING, false));
        assertEquals(Lens.RED, TransporterEquipmentAnimation.lens(Motion.BEAMING, true));
    }

    @Test
    @DisplayName("an emitter's vanes are still idle and turn while charging; its cone burns only while beaming")
    void emitter() {
        assertEquals(0.0, TransporterEquipmentAnimation.vaneTurnsPerSecond(Motion.IDLE));
        assertTrue(TransporterEquipmentAnimation.vaneTurnsPerSecond(Motion.CHARGING) > 0.0);
        assertEquals(1.0, TransporterEquipmentAnimation.cone(Motion.BEAMING));
        assertEquals(0.0, TransporterEquipmentAnimation.cone(Motion.CHARGING));
    }

    @Test
    @DisplayName("a buffer's motes drift idle and stream upward while beaming; a damaged part flickers")
    void bufferAndFlicker() {
        double idle = TransporterEquipmentAnimation.moteHeight(Motion.IDLE, 0, 10)
                - TransporterEquipmentAnimation.moteHeight(Motion.IDLE, 0, 0);
        double beaming = TransporterEquipmentAnimation.moteHeight(Motion.BEAMING, 0, 10)
                - TransporterEquipmentAnimation.moteHeight(Motion.BEAMING, 0, 0);
        assertTrue(beaming > idle * 5, "streams upward: " + idle + " vs " + beaming);
        for (int mote = 0; mote < TransporterEquipmentAnimation.MOTES; mote++) {
            double height = TransporterEquipmentAnimation.moteHeight(Motion.CHARGING, mote, 1234.5);
            assertTrue(height >= 0.0 && height < 1.0);
        }
        int out = 0;
        for (long tick = 0; tick < 400; tick++) {
            assertFalse(TransporterEquipmentAnimation.flickerOut(false, tick, 7));
            out += TransporterEquipmentAnimation.flickerOut(true, tick, 7) ? 1 : 0;
        }
        assertTrue(out > 40 && out < 200, "a damaged part is out about one tick in four: " + out);
        assertEquals(Motion.TARGETED, Motion.named("targeted"));
        assertEquals(Motion.IDLE, Motion.named("something_new"));
    }
}
