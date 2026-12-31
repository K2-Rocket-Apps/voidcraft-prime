package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.Rotation;
import org.junit.jupiter.api.Test;

class WarpTurnAnswerTest {

    @Test
    void aShipLevellingOnHerLaneIsAnsweringTheField() {
        WarpTurnAnswer answer = new WarpTurnAnswer(Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2), 0);
        for (long t = 1; t <= 180; t++) {
            Rotation roll = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(90 - t * 0.5));
            assertFalse(answer.silent(roll, false, t), "levelling at " + t);
        }
        assertFalse(answer.silent(new Rotation(0, 0, 0, -1), false, 280));
        assertTrue(answer.silent(Rotation.IDENTITY, false, 281));
    }

    @Test
    void aClampedHullIsGivenUpOnHoweverItsLaneMoves() {
        WarpTurnAnswer answer = new WarpTurnAnswer(40, 0);
        for (long t = 1; t <= WarpTurnAnswer.SILENT_TICKS; t++) {
            assertFalse(answer.silent(40, false, t), "not yet at " + t);
        }
        assertTrue(answer.silent(40, false, WarpTurnAnswer.SILENT_TICKS + 1));
    }

    @Test
    void aHullThatIsTurningOrLinedUpIsNeverGivenUpOn() {
        WarpTurnAnswer answer = new WarpTurnAnswer(170, 0);
        double yaw = 170;
        for (long t = 1; t < 400; t++) {
            // The slowest she is asked to turn: after an orbiting body, 0.4 degrees a second, through the south.
            yaw += 0.02;
            assertFalse(answer.silent(yaw > 180 ? yaw - 360 : yaw, false, t), "turning, at " + t);
        }
        for (long t = 400; t < 900; t++) {
            assertFalse(answer.silent(yaw, true, t), "lined up, at " + t);
        }
        assertFalse(answer.silent(yaw, false, 950), "knocked off it a moment ago");
    }
}
