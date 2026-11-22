package dev.voidcraft.contract.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D8: both warp records round-trip, stay in budget, and refuse anything else. */
class WarpCodecTest {

    private final WarpCodec codec = new WarpCodec();

    private static Warp.Progress fullest() {
        List<Warp.Check> checks = new ArrayList<>();
        for (int i = 0; i < Warp.Progress.MAX_CHECKS; i++) {
            checks.add(new Warp.Check(Warp.Refusal.values()[i % Warp.Refusal.values().length], i % 2 == 0));
        }
        String name = "Å".repeat(Warp.Progress.MAX_NAME);
        return new Warp.Progress(Long.MAX_VALUE, Warp.State.TRANSIT, Warp.Refusal.COIL_OVERHEATED,
                Warp.DropCause.DESTINATION_LOST, name, name, 1000, Warp.Progress.MAX_HEAT_PERMILLE, 1000,
                Long.MAX_VALUE, true, 0.6f, -0.8f, checks);
    }

    @Test
    void theCrewRecordRoundTripsWithinItsBudget() {
        Warp.Progress progress = fullest();
        byte[] bytes = codec.encode(progress);
        assertTrue(bytes.length <= WarpCodec.MAX_STATE_BYTES, bytes.length + " > " + WarpCodec.MAX_STATE_BYTES);
        assertTrue(WarpCodec.MAX_STATE_BYTES <= 640, "the plan's 640-byte budget");
        assertEquals(progress, codec.decodeState(bytes));
        assertEquals(Warp.Progress.idle(), codec.decodeState(codec.encode(Warp.Progress.idle())));
    }

    @Test
    void theEventRoundTripsAtItsFixedSize() {
        Warp.Event event = new Warp.Event(Warp.EventKind.DROP_OUT, 5_000_000.25, 128.5, -4_880_000.75, 46f, 0.6f,
                -0.8f);
        byte[] bytes = codec.encode(event);
        assertEquals(WarpCodec.EVENT_BYTES, bytes.length);
        assertTrue(bytes.length <= 96, "the plan's 96-byte budget");
        assertEquals(event, codec.decodeEvent(bytes));
    }

    @Test
    void anythingElseIsRefused() {
        byte[] state = codec.encode(fullest());
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(Arrays.copyOf(state, state.length - 1)));
        byte[] trailing = Arrays.copyOf(state, state.length + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(trailing));
        byte[] version = state.clone();
        version[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(version));
        byte[] enumByte = state.clone();
        enumByte[9] = (byte) 200;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(enumByte));
        byte[] event = codec.encode(new Warp.Event(Warp.EventKind.DEPART, 0, 0, 0, 10f, 1f, 0f));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(Arrays.copyOf(event, 10)));
        byte[] badKind = event.clone();
        badKind[1] = 7;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(badKind));
    }
}
