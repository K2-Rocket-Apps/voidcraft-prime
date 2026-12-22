package dev.voidcraft.contract.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D8: both warp records round-trip, stay in budget, and refuse anything else. */
class WarpCodecTest {

    private final WarpCodec codec = new WarpCodec();

    /** Version 3's appended ship and aboard flag, at the end of every record this codec writes. */
    private static final int V3_APPENDED = 8 + 1;

    private static Warp.CrewReport aboard(Warp.Progress progress) {
        return Warp.CrewReport.aboard(Long.MAX_VALUE, progress);
    }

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
        Warp.CrewReport progress = aboard(fullest());
        byte[] bytes = codec.encode(progress);
        assertTrue(bytes.length <= WarpCodec.MAX_STATE_BYTES, bytes.length + " > " + WarpCodec.MAX_STATE_BYTES);
        assertTrue(WarpCodec.MAX_STATE_BYTES <= 640, "the plan's 640-byte budget");
        assertEquals(progress, codec.decodeState(bytes));
        assertEquals(aboard(Warp.Progress.idle()), codec.decodeState(codec.encode(aboard(Warp.Progress.idle()))));
    }

    /** ADR-0171 Amendment 5: an authorised emergency with its coils, its block and every override it can name. */
    private static Warp.Progress emergency() {
        Warp.Progress base = fullest();
        List<Warp.Refusal> overridden = new ArrayList<>();
        for (Warp.Refusal r : Warp.Refusal.values()) {
            if (r.overridable()) {
                overridden.add(r);
            }
        }
        return new Warp.Progress(base.request(), Warp.State.CHARGING, Warp.Refusal.INSUFFICIENT_POWER,
                Warp.DropCause.NONE, base.fromName(), base.toName(), 400, 100, 0, 1234, false, 0.6f, -0.8f,
                base.checks(), true, Warp.Progress.MAX_COILS, 3, Warp.Refusal.IN_GRAVITY_WELL, overridden);
    }

    @Test
    void theEmergencyOverrideRoundTripsWithinTheSameBudget() {
        Warp.CrewReport progress = aboard(emergency());
        byte[] bytes = codec.encode(progress);
        assertEquals(WarpCodec.STATE_VERSION, bytes[0]);
        assertTrue(bytes.length <= WarpCodec.MAX_STATE_BYTES, bytes.length + " > " + WarpCodec.MAX_STATE_BYTES);
        assertEquals(progress, codec.decodeState(bytes));
        assertTrue(codec.decodeState(bytes).progress().emergency());
    }

    @Test
    void aVersionOneRecordStillReadsAsADriveWithNoOverride() {
        Warp.Progress plain = fullest();
        byte[] v3 = codec.encode(aboard(plain));
        // Version 1 is version 2 without its appended override: flag, two coil counts, block, an empty list.
        byte[] v1 = Arrays.copyOf(v3, v3.length - V3_APPENDED - (1 + 2 + 2 + 1 + 1));
        v1[0] = (byte) WarpCodec.VERSION;
        assertTrue(v1.length <= WarpCodec.MAX_STATE_V1_BYTES);
        assertEquals(new Warp.CrewReport(Warp.CrewReport.UNKNOWN_SHIP, true, plain), codec.decodeState(v1));
        Warp.Progress read = codec.decodeState(v1).progress();
        assertEquals(false, read.emergency());
        assertEquals(List.of(), read.overridden());
    }

    /** ADR-0171 Amendment 7: a record from before it named no ship, and only ever went to someone aboard. */
    @Test
    void aVersionTwoRecordStillReadsAsOneToSomeoneAboardAShipItDoesNotName() {
        byte[] v3 = codec.encode(aboard(emergency()));
        byte[] v2 = Arrays.copyOf(v3, v3.length - V3_APPENDED);
        v2[0] = (byte) WarpCodec.STATE_V2;
        assertTrue(v2.length <= WarpCodec.MAX_STATE_V2_BYTES);
        assertEquals(new Warp.CrewReport(Warp.CrewReport.UNKNOWN_SHIP, true, emergency()), codec.decodeState(v2));
        byte[] trailing = v3.clone();
        trailing[0] = (byte) WarpCodec.STATE_V2;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(trailing), "a version 2 is not a 3");
    }

    @Test
    void aRecordToSomeoneWhoHasLeftNamesTheShipAndNothingAboutHerDrive() {
        byte[] bytes = codec.encode(Warp.CrewReport.left(42));
        assertEquals(Warp.CrewReport.left(42), codec.decodeState(bytes));
        assertEquals(Warp.Progress.idle(), codec.decodeState(bytes).progress());
        assertThrows(IllegalArgumentException.class, () -> new Warp.CrewReport(42, false, fullest()));
        byte[] tellsTooMuch = codec.encode(aboard(fullest()));
        tellsTooMuch[tellsTooMuch.length - 1] = 0;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(tellsTooMuch), "refused off the wire too");
        byte[] noSuchShip = codec.encode(Warp.CrewReport.left(42));
        Arrays.fill(noSuchShip, noSuchShip.length - V3_APPENDED, noSuchShip.length - 1, (byte) 0x80);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(noSuchShip));
    }

    @Test
    void anOverrideListThatNamesAPhysicalLimitOrIsTooLongIsRefused() {
        byte[] bytes = codec.encode(aboard(emergency()));
        int count = bytes.length - V3_APPENDED - 1 - (int) Arrays.stream(Warp.Refusal.values())
                .filter(Warp.Refusal::overridable).count();
        byte[] physical = bytes.clone();
        physical[count + 1] = (byte) Warp.Refusal.IN_GRAVITY_WELL.ordinal();
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(physical));
        byte[] tooMany = bytes.clone();
        tooMany[count] = (byte) (Warp.Progress.MAX_OVERRIDES + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(tooMany));
        byte[] overridableBlock = bytes.clone();
        overridableBlock[count - 1] = (byte) Warp.Refusal.NOT_CONFIRMED.ordinal();
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(overridableBlock));
        assertThrows(IllegalArgumentException.class, () -> new Warp.Progress(1, Warp.State.IDLE, Warp.Refusal.NONE,
                Warp.DropCause.NONE, "", "", 0, 0, 0, 0, false, 0f, 0f, List.of(), false, 1, 2, Warp.Refusal.NONE,
                List.of()), "more working coils than coils");
    }

    /** ADR-0171 Amendment 9: the ship as she is seen, and which picture it is, all come through. */
    @Test
    void theEventRoundTripsAtItsFixedSize() {
        for (Warp.EventKind kind : Warp.EventKind.values()) {
            Warp.Event event = new Warp.Event(kind, -4_611_686_018_427_387_905L, new Warp.Sighting(5_000_000.25, 128.5,
                    -4_880_000.75, 64.5f, 22, 128, Rotation.normalized(.1, -.7, .2, .6), -12.5f, .25f, 39),
                    kind == Warp.EventKind.DROP_OUT, 700);
            byte[] bytes = codec.encode(event);
            assertEquals(WarpCodec.EVENT_BYTES, bytes.length);
            assertTrue(bytes.length <= 96, "the plan's 96-byte budget");
            assertEquals(event, codec.decodeEvent(bytes));
        }
    }

    /** A version 1 event holds a radius and a heading: it is read as a ship of those, seen from the first moment. */
    @Test
    void aVersionOneEventIsStillRead() throws java.io.IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(bytes)) {
            out.writeByte(1);
            out.writeByte(Warp.EventKind.DROP_OUT.ordinal());
            out.writeDouble(5_000_000.25);
            out.writeDouble(128.5);
            out.writeDouble(-4_880_000.75);
            out.writeFloat(46);
            out.writeFloat(.6f);
            out.writeFloat(-.8f);
        }
        Warp.Event event = codec.decodeEvent(bytes.toByteArray());
        assertEquals(new Warp.Event(Warp.EventKind.DROP_OUT, 5_000_000.25, 128.5, -4_880_000.75, 46f, .6f, -.8f),
                event);
        assertEquals(46, event.ship().radius(), 1e-4);
        assertEquals(.6, event.ship().attitude().rotate(new ModelVector(0, 0, 1)).x(), 1e-6);
        assertEquals(-.8, event.ship().attitude().rotate(new ModelVector(0, 0, 1)).z(), 1e-6);
        assertTrue(event.emergency());
        bytes.write(0);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(bytes.toByteArray()));
    }

    @Test
    void anythingElseIsRefused() {
        byte[] state = codec.encode(aboard(fullest()));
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
        badKind[1] = (byte) Warp.EventKind.values().length;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(badKind));
        byte[] badVersion = event.clone();
        badVersion[0] = 3;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(badVersion));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(Arrays.copyOf(event, event.length + 1)));
        byte[] badMoment = event.clone();
        badMoment[event.length - 2] = 127;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(badMoment));
    }
}
