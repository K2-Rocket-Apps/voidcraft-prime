package dev.voidcraft.contract.bugreport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BugRecorderCodecTest {

    @Test
    void aControlRoundTrips() {
        for (BugRecorderCodec.Op op : BugRecorderCodec.Op.values()) {
            BugRecorderCodec.Control control = new BugRecorderCodec.Control(op, 42L, op == BugRecorderCodec.Op.MARK
                    ? "shield did not drop — expected it to" : "");
            assertEquals(control, BugRecorderCodec.decodeControl(BugRecorderCodec.encodeControl(control)));
        }
    }

    @Test
    void aMalformedControlIsRefusedWhole() {
        byte[] good = BugRecorderCodec.encodeControl(new BugRecorderCodec.Control(BugRecorderCodec.Op.STOP, 0, ""));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(IllegalArgumentException.class, () -> BugRecorderCodec.decodeControl(trailing));
        assertThrows(IllegalArgumentException.class,
                () -> BugRecorderCodec.decodeControl(Arrays.copyOf(good, good.length - 1)));
        byte[] badVersion = good.clone();
        badVersion[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> BugRecorderCodec.decodeControl(badVersion));
        byte[] badOp = good.clone();
        badOp[1] = 99;
        assertThrows(IllegalArgumentException.class, () -> BugRecorderCodec.decodeControl(badOp));
        assertThrows(IllegalArgumentException.class,
                () -> BugRecorderCodec.decodeControl(new byte[BugRecorderCodec.MAX_CONTROL_BYTES + 1]));
    }

    @Test
    void aBatchRoundTripsInOrder() {
        List<BugTraceEvent> events = List.of(
                BugTraceEvent.builder("server.submit", 100).action(7).put("kind", "voidcraft:tactical.fire")
                        .put("status", "ACCEPTED").put("session", 3).build(),
                BugTraceEvent.builder("server.drain", 101).put("status", "REJECTED").put("reason", "NO_LEASE")
                        .build());
        List<BugTraceEvent> decoded = BugRecorderCodec.decodeBatch(BugRecorderCodec.encodeBatch(events));
        assertEquals(events, decoded);
        assertEquals(List.of("kind", "status", "session"), new ArrayList<>(decoded.get(0).fields().keySet()));
    }

    @Test
    void theBuilderCutsInsteadOfRefusing() {
        BugTraceEvent.Builder builder = BugTraceEvent.builder("server.log", 1).put("line", "x".repeat(5000));
        for (int index = 0; index < 40; index++) {
            builder.put("f" + index, index);
        }
        BugTraceEvent event = builder.build();
        assertEquals(BugTraceEvent.MAX_FIELDS, event.fields().size());
        assertEquals(BugTraceEvent.MAX_VALUE, event.field("line").length());
        assertTrue(event.field("line").endsWith("…"));
        assertEquals(event, BugRecorderCodec.decodeBatch(BugRecorderCodec.encodeBatch(List.of(event))).get(0));
    }

    @Test
    void aBatchOverItsBoundsIsRefused() {
        List<BugTraceEvent> many = new ArrayList<>();
        for (int index = 0; index <= BugRecorderCodec.MAX_BATCH_EVENTS; index++) {
            many.add(new BugTraceEvent("e", index, 0, Map.of()));
        }
        assertThrows(IllegalArgumentException.class, () -> BugRecorderCodec.encodeBatch(many));
        byte[] good = BugRecorderCodec.encodeBatch(many.subList(0, 2));
        assertThrows(IllegalArgumentException.class,
                () -> BugRecorderCodec.decodeBatch(Arrays.copyOf(good, good.length + 1)));
        byte[] count = good.clone();
        count[1] = (byte) 0xff;
        assertThrows(IllegalArgumentException.class, () -> BugRecorderCodec.decodeBatch(count));
    }
}
