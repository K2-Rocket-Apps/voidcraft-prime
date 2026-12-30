package dev.voidcraft.contract.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.warp.Warp;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The exacthull review's findings 3 and 4 on the wire: a held tear and a guest let go are breach cues of version 3,
 * which alone may carry them (every other cue is still written as version 2, so a client reading only version 2 loses
 * only what it could not know), and the crew record's version 6 says what her move is waiting for.
 */
class WarpCodecHeldFreeTest {

    private final WarpCodec codec = new WarpCodec();

    @Test
    void aHeldTearAndAGuestLetGoAreVersionThreeCuesAndRoundTrip() {
        for (Warp.BreachStage stage : List.of(Warp.BreachStage.HELD, Warp.BreachStage.FREE)) {
            Warp.Breach cue = new Warp.Breach(stage, Warp.BreachRole.CHASER, 41, -9, 1, 0, 0, 0).staged(2, 1, 3, 70);
            byte[] told = codec.encode(cue);
            assertEquals(3, told[0], stage + " is a version 3 cue");
            assertEquals(WarpCodec.BREACH_BYTES, told.length, "the same bytes as version 2");
            assertEquals(cue, codec.decodeBreach(told));
        }
        for (Warp.BreachStage stage : List.of(Warp.BreachStage.CLOSING, Warp.BreachStage.BREAKING_IN,
                Warp.BreachStage.TEAR, Warp.BreachStage.JOINED, Warp.BreachStage.FAILED, Warp.BreachStage.GOT_AWAY)) {
            byte[] told = codec.encode(new Warp.Breach(stage, Warp.BreachRole.HOST, 1, 2, 0, 0, 0, 0));
            assertEquals(2, told[0], stage + " is still written as version 2");
        }
    }

    @Test
    void aVersionTwoCueThatNamesAStageAppendedAfterItIsRefused() {
        byte[] told = codec.encode(new Warp.Breach(Warp.BreachStage.FREE, Warp.BreachRole.CHASER, 1, 2, 0, 0, 0, 0));
        byte[] asTwo = told.clone();
        asTwo[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(asTwo));
        byte[] four = told.clone();
        four[0] = 4;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(four));
    }

    @Test
    void theCrewRecordSaysWhatHerMoveWaitsForAndVersionFiveStillReads() {
        Warp.Progress waiting = Warp.Progress.idle().waitingFor(Warp.Waiting.DESTINATION_LOADING);
        byte[] bytes = codec.encode(waiting);
        assertEquals(6, bytes[0]);
        assertEquals(Warp.Waiting.DESTINATION_LOADING, codec.decodeState(bytes).waiting());
        assertEquals("waiting for the destination to load", codec.decodeState(bytes).waiting().text());
        byte[] five = Arrays.copyOf(bytes, bytes.length - 1);
        five[0] = 5;
        assertEquals(Warp.Waiting.NONE, codec.decodeState(five).waiting(), "a version 5 record waits for nothing");
        byte[] unknown = bytes.clone();
        unknown[unknown.length - 1] = (byte) Warp.Waiting.values().length;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(unknown));
    }
}
