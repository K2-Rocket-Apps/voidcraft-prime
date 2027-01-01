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
    /** Version 5's tail: the factor, the top factor and the drives she may choose, a byte each (ADR-0185). */
    private static final int V5_TAIL = 3;
    /** Version 6's one byte, what her move waits for, after version 5's tail. */
    private static final int V6_TAIL = 1;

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
        Warp.Progress progress = emergency();
        byte[] bytes = codec.encode(progress);
        assertEquals(WarpCodec.STATE_VERSION, bytes[0]);
        assertTrue(bytes.length <= WarpCodec.MAX_STATE_BYTES, bytes.length + " > " + WarpCodec.MAX_STATE_BYTES);
        assertEquals(progress, codec.decodeState(bytes));
        assertTrue(codec.decodeState(bytes).emergency());
    }

    @Test
    void aVersionOneRecordStillReadsAsADriveWithNoOverride() {
        Warp.Progress plain = fullest();
        byte[] v2 = codec.encode(plain);
        // Version 1 is version 5 without its appended override (flag, two coil counts, block, an empty list), leg,
        // way, and the factor tail.
        byte[] v1 = Arrays.copyOf(v2, v2.length - (1 + 2 + 2 + 1 + 1) - 8 - 1 - V5_TAIL - V6_TAIL);
        v1[0] = (byte) WarpCodec.VERSION;
        assertTrue(v1.length <= WarpCodec.MAX_STATE_V1_BYTES);
        Warp.Progress read = codec.decodeState(v1);
        assertEquals(plain, read);
        assertEquals(false, read.emergency());
        assertEquals(List.of(), read.overridden());
    }

    @Test
    void anOverrideListThatNamesAPhysicalLimitOrIsTooLongIsRefused() {
        byte[] bytes = codec.encode(emergency());
        int count = bytes.length - V5_TAIL - V6_TAIL - 8 - 1 - 1 - (int) Arrays.stream(Warp.Refusal.values())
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

    /** Version 3: the leg's length, for her sensors' speed and distance, round-trips; version 2 reads as none. */
    @Test
    void theLegLengthRoundTripsAndAVersionTwoRecordReadsWithout() {
        Warp.Progress base = emergency();
        Warp.Progress leg = new Warp.Progress(base.request(), Warp.State.TRANSIT, Warp.Refusal.NONE,
                Warp.DropCause.NONE, base.fromName(), base.toName(), 1000, 100, 420, 600, true, 0.6f, -0.8f,
                base.checks(), true, 9, 9, Warp.Refusal.NONE, List.of(), 4.13e16);
        byte[] bytes = codec.encode(leg);
        assertEquals(WarpCodec.STATE_VERSION, bytes[0]);
        assertTrue(bytes.length <= WarpCodec.MAX_STATE_BYTES, bytes.length + " > " + WarpCodec.MAX_STATE_BYTES);
        assertEquals(leg, codec.decodeState(bytes));
        byte[] v2 = Arrays.copyOf(bytes, bytes.length - V5_TAIL - V6_TAIL - 9);
        v2[0] = (byte) WarpCodec.STATE_V2;
        assertEquals(0.0, codec.decodeState(v2).legMetres());
        byte[] negative = bytes.clone();
        java.nio.ByteBuffer.wrap(negative, negative.length - V5_TAIL - V6_TAIL - 9, 8).putDouble(-1);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(negative));
    }

    @Test
    void theWayRoundTripsAndOlderRecordsReadAsAnOrdinaryWarp() {
        Warp.Progress base = fullest();
        for (Warp.Kind way : Warp.Kind.values()) {
            Warp.Progress sent = new Warp.Progress(base.request(), Warp.State.TRANSIT, Warp.Refusal.NONE,
                    Warp.DropCause.NONE, base.fromName(), base.toName(), 1000, 100, 420, 600, true, 0.6f, -0.8f,
                    base.checks(), false, 9, 9, Warp.Refusal.NONE, List.of(), 4.13e16, way);
            byte[] bytes = codec.encode(sent);
            assertEquals(sent, codec.decodeState(bytes));
            byte[] v3 = Arrays.copyOf(bytes, bytes.length - V5_TAIL - V6_TAIL - 1);
            v3[0] = 3;
            assertEquals(Warp.Kind.NORMAL, codec.decodeState(v3).kind());
            assertEquals(4.13e16, codec.decodeState(v3).legMetres());

            Warp.Event event = new Warp.Event(Warp.EventKind.OPENING, 1, 2, 3, 46f, 0.6f, -0.8f, way);
            byte[] told = codec.encode(event);
            assertEquals(event, codec.decodeEvent(told));
            byte[] old = Arrays.copyOf(told, WarpCodec.EVENT_V1_BYTES);
            assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(old));
            old[0] = (byte) WarpCodec.VERSION;
            assertEquals(Warp.Kind.NORMAL, codec.decodeEvent(old).way());
        }
    }

    /** ADR-0185: version 5 says the factor she flies at, her top, and which drives she can choose now. */
    @Test
    void versionFiveRoundTripsFactorTopAndDrives() {
        Warp.Progress base = fullest();
        for (int top = 1; top <= 9; top++) {
            for (int drives : new int[] {0b001, 0b011, 0b101, 0b111}) {
                Warp.Progress sent = new Warp.Progress(base.request(), Warp.State.TRANSIT, Warp.Refusal.NONE,
                        Warp.DropCause.NONE, base.fromName(), base.toName(), 1000, 100, 420, 600, true, 0.6f, -0.8f,
                        base.checks(), false, 9, 9, Warp.Refusal.NONE, List.of(), 4.13e16, Warp.Kind.RIPTIDE,
                        (top + 1) / 2, top, drives);
                byte[] bytes = codec.encode(sent);
                assertEquals(WarpCodec.STATE_VERSION, bytes[0]);
                assertEquals(6, WarpCodec.STATE_VERSION);
                assertTrue(bytes.length <= WarpCodec.MAX_STATE_BYTES);
                assertEquals(sent, codec.decodeState(bytes));
            }
        }
        Warp.Progress sent = new Warp.Progress(base.request(), Warp.State.IDLE, Warp.Refusal.NONE,
                Warp.DropCause.NONE, "", "", 0, 0, 0, 0, false, 0f, 0f, List.of(), false, 4, 4, Warp.Refusal.NONE,
                List.of(), 0, Warp.Kind.NORMAL, 3, 5, 0b001);
        byte[] bytes = codec.encode(sent);
        byte[] tooFast = bytes.clone();
        tooFast[tooFast.length - V6_TAIL - 3] = 10;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(tooFast), "no factor 10");
        byte[] pastTop = bytes.clone();
        pastTop[pastTop.length - V6_TAIL - 3] = 6;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(pastTop), "never past her top");
        byte[] noSuchDrive = bytes.clone();
        noSuchDrive[noSuchDrive.length - V6_TAIL - 1] = 0b1000;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeState(noSuchDrive), "three drives, three bits");
    }

    @Test
    void versionFourStillReads() {
        Warp.Progress base = fullest();
        Warp.Progress sent = new Warp.Progress(base.request(), Warp.State.CHARGING, Warp.Refusal.NONE,
                Warp.DropCause.NONE, base.fromName(), base.toName(), 400, 100, 0, 600, false, 0.6f, -0.8f,
                base.checks(), false, 9, 9, Warp.Refusal.NONE, List.of(), 4.13e16, Warp.Kind.TRANSWARP, 4, 7, 0b011);
        byte[] v4 = Arrays.copyOf(codec.encode(sent), codec.encode(sent).length - V5_TAIL - V6_TAIL);
        v4[0] = 4;
        Warp.Progress read = codec.decodeState(v4);
        assertEquals(0, read.factor(), "a version 4 sender said no factor");
        assertEquals(0, read.topFactor());
        assertEquals(0b001, read.drives(), "and offered Warp alone");
        assertEquals(Warp.Kind.TRANSWARP, read.kind());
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
    void aTurbulenceCarriesItsSeedAndAnOlderEventIsStillRead() {
        Warp.Event storm = new Warp.Event(Warp.EventKind.TURBULENCE, 1, 2, 3, 32f, 0.6f, -0.8f, Warp.Kind.RIPTIDE,
                -0x123456789ABCDEFL);
        byte[] told = codec.encode(storm);
        assertEquals(WarpCodec.EVENT_BYTES, told.length);
        assertEquals(storm, codec.decodeEvent(told));
        assertEquals(-0x123456789ABCDEFL, codec.decodeEvent(told).seed());
        byte[] v2 = Arrays.copyOf(told, WarpCodec.EVENT_V2_BYTES);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeEvent(v2));
        v2[0] = 2;
        assertEquals(0, codec.decodeEvent(v2).seed(), "a version 2 event has no seed");
        assertEquals(Warp.Kind.RIPTIDE, codec.decodeEvent(v2).way());
        assertEquals(0, new Warp.Event(Warp.EventKind.DEPART, 0, 0, 0, 10f, 1f, 0f).seed());
    }

    @Test
    void aGroupIsToldInItsPlacesWithEachOnesBeat() {
        Warp.Group group = new Warp.Group(41, List.of(new Warp.Mate(41, 0, 0), new Warp.Mate(-9, 1, 0.35),
                new Warp.Mate(Long.MAX_VALUE, 6, 2.1)));
        byte[] told = codec.encode(group);
        assertTrue(told.length <= WarpCodec.MAX_GROUP_BYTES, "within its budget");
        assertEquals(group, codec.decodeGroup(told));
        Warp.Group alone = new Warp.Group(41, List.of());
        assertEquals(alone, codec.decodeGroup(codec.encode(alone)));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeGroup(Arrays.copyOf(told, told.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeGroup(Arrays.copyOf(told, told.length + 1)));
        byte[] version = told.clone();
        version[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeGroup(version));
        assertThrows(IllegalArgumentException.class, () -> new Warp.Mate(1, 7, 0), "seven places, 0 to 6");
        assertThrows(IllegalArgumentException.class, () -> new Warp.Mate(1, 1, Double.NaN));
        List<Warp.Mate> eight = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eight.add(new Warp.Mate(i, Math.min(i, 6), 0));
        }
        assertThrows(IllegalArgumentException.class, () -> new Warp.Group(1, eight));
    }

    @Test
    void aGroupMateCarriesTheSideAGuestBrokeInOn() {
        // ADR-0187 C7: a guest is told apart from a formation place by the side she came in on.
        Warp.Group group = new Warp.Group(41, List.of(new Warp.Mate(41, 0, 0), new Warp.Mate(-9, 1, 0.35, 2),
                new Warp.Mate(7, 2, 0.7)));
        assertEquals(Warp.Mate.FORMATION, group.mates().get(2).side(), "a ship that went with her");
        assertEquals(group, codec.decodeGroup(codec.encode(group)));
        assertThrows(IllegalArgumentException.class, () -> new Warp.Mate(1, 1, 0, 3), "behind, above or below");
        // A version 1 record (no sides) still reads, every mate a formation place.
        byte[] v1 = {1, 0, 0, 0, 0, 0, 0, 0, 41, 1, 0, 0, 0, 0, 0, 0, 0, 41, 0, 0, 0, 0, 0};
        assertEquals(new Warp.Group(41, List.of(new Warp.Mate(41, 0, 0))), codec.decodeGroup(v1));
    }

    @Test
    void aBreachCueIsToldExactlyAndNothingElseIsTaken() {
        Warp.Breach cue = new Warp.Breach(Warp.BreachStage.BREAKING_IN, Warp.BreachRole.CHASER, 41, -9, 1, 100,
                Warp.Breach.STRAIN_PERMILLE, 100);
        byte[] told = codec.encode(cue);
        assertEquals(WarpCodec.BREACH_BYTES, told.length);
        assertEquals(cue, codec.decodeBreach(told));
        Warp.Breach tear = Warp.Breach.tear(Warp.BreachRole.HOST, 41, -9, 0);
        assertEquals(Warp.Breach.TEAR_PERMILLE, tear.shakePermille());
        assertEquals(Warp.Breach.TEAR_SHAKE_TICKS, tear.shakeTicks());
        assertEquals(tear, codec.decodeBreach(codec.encode(tear)));
        Warp.Breach mate = tear.toldTo(Warp.BreachRole.MATE);
        byte[] toMate = codec.encode(mate);
        assertEquals(Warp.BreachRole.MATE.ordinal(), toMate[2], "the role byte follows the version and the stage");
        assertEquals(mate, codec.decodeBreach(toMate));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(Arrays.copyOf(told, told.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(Arrays.copyOf(told, told.length + 1)));
        byte[] version = told.clone();
        version[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(version));
        byte[] stage = told.clone();
        stage[1] = 9;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(stage));
        byte[] side = told.clone();
        side[19] = 3;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(side));
        // The shake is a strength and a length: nothing in the cue can move anyone.
        assertThrows(IllegalArgumentException.class, () -> new Warp.Breach(Warp.BreachStage.TEAR,
                Warp.BreachRole.HOST, 1, 2, 0, 0, 1_001, 10));
        assertThrows(IllegalArgumentException.class, () -> new Warp.Breach(Warp.BreachStage.TEAR,
                Warp.BreachRole.HOST, 1, 2, 0, 0, 500, Warp.Breach.MAX_SHAKE_TICKS + 1));
    }

    /** Version 2: the staging after the shake, the same in every stage; GOT_AWAY is read; a version 1 cue is not. */
    @Test
    void aBreachCueCarriesItsStagingAndGotAwayAndVersionOneIsRefused() {
        Warp.Breach cue = new Warp.Breach(Warp.BreachStage.CLOSING, Warp.BreachRole.MATE, 41, -9, 2, 340, 0, 0)
                .staged(4, 3, 5, 0xFFFF);
        byte[] told = codec.encode(cue);
        assertEquals(WarpCodec.BREACH_V2, told[0], "a stage version 2 knew is still written as version 2");
        assertEquals(1 + 1 + 1 + 8 + 8 + 1 + 2 + 2 + 2 + 1 + 1 + 1 + 2, WarpCodec.BREACH_BYTES);
        assertEquals(WarpCodec.BREACH_BYTES, told.length);
        assertEquals(cue, codec.decodeBreach(told));
        assertEquals(4, told[26], "berth after the shake");
        assertEquals(3, told[27], "her turn");
        assertEquals(5, told[28], "how many");
        Warp.Breach away = new Warp.Breach(Warp.BreachStage.GOT_AWAY, Warp.BreachRole.CHASER, 41, -9, 0, 0, 0, 0)
                .staged(0, 0, 2, 120);
        assertEquals(away, codec.decodeBreach(codec.encode(away)));
        byte[] old = told.clone();
        old[0] = 1;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(old));
        byte[] order = told.clone();
        order[27] = 5;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeBreach(order), "her turn is among them");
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
