package dev.voidcraft.contract.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorCatchState;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #162: the tactical readiness wire format round-trips and refuses every malformed shape. */
class TacticalReadinessCodecTest {

    private final TacticalReadinessCodec codec = new TacticalReadinessCodec();

    @Test
    @DisplayName("a full complement round-trips exactly")
    void fullComplementRoundTrips() {
        TacticalReadinessProjection report = TacticalReadinessFixtures.fullComplement();
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("an unarmed hull round-trips as empty lists, not as a missing report")
    void unarmedRoundTrips() {
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed();
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("a mixed hull keeps each row's blocking reason and magazine through the wire")
    void mixedRoundTrips() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1), TacticalReadinessFixtures.chargingSpinal(3)), 0,
                List.of(TacticalReadinessFixtures.torpedoTube(1), TacticalReadinessFixtures.unwiredRack(2)), 0,
                List.of(TacticalReadinessFixtures.pointDefense(
                        1, dev.voidcraft.model.pointdefense.PointDefenseMode.AUTO, true)), 0);
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("every truncation of a valid payload is refused")
    void truncationRefused() {
        byte[] encoded = codec.encode(TacticalReadinessFixtures.fullComplement());
        for (int length = 0; length < encoded.length; length++) {
            byte[] truncated = Arrays.copyOf(encoded, length);
            assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(truncated),
                    "truncated to " + length);
        }
    }

    @Test
    @DisplayName("trailing bytes are refused")
    void trailingBytesRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        byte[] padded = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(padded));
    }

    @Test
    @DisplayName("an unknown version is refused")
    void unknownVersionRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, TacticalReadinessCodec.VERSION + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a row count past the ceiling is refused before anything is allocated")
    void oversizedCountRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        encoded[4] = (byte) (TacticalReadinessProjection.MAXIMUM_WEAPONS + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("an out-of-range enum ordinal is refused")
    void badOrdinalRefused() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1)), 0, List.of(), 0, List.of(), 0);
        byte[] encoded = codec.encode(report);
        // version(4) count(1) omitted(2) slot(2) -> kind at offset 9
        encoded[9] = (byte) 0x7F;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a value the wire can carry but the record cannot hold is refused by the record")
    void recordInvariantRefused() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1)), 0, List.of(), 0, List.of(), 0);
        byte[] encoded = codec.encode(report);
        // blocking(1) at 10, capacitor(2) at 11: 5000 permille is not a capacitor reading
        ByteBuffer.wrap(encoded).putShort(11, (short) 5000);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a flag byte that is neither zero nor one is refused")
    void badFlagRefused() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(), 0, List.of(), 0,
                List.of(TacticalReadinessFixtures.pointDefense(
                        1, dev.voidcraft.model.pointdefense.PointDefenseMode.OFF, false)), 0);
        byte[] encoded = codec.encode(report);
        // version(4) weapons(1+2) launchers(1+2) pd count(1)+omitted(2) slot(2) mode(1) -> operational at 16
        encoded[16] = 2;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    /** version(4) weapons(1+2) launchers(1+2) pd(1+2) target(1) bank count(1): the first bank row. */
    private static final int FIRST_BANK_ROW = 4 + 3 + 3 + 3 + 1 + 1;

    private static TacticalReadinessProjection oneBank() {
        return new TacticalReadinessProjection(List.of(), 0, List.of(), 0, List.of(), 0, true, List.of(
                new BankReadiness(new WeaponBank(BankFamily.LAUNCHER, BankSector.DORSAL), 6, 4, 3, 2,
                        ComponentGrade.CAPITAL, BankHold.RELOADING, 350, 12, 9)));
    }

    @Test
    @DisplayName("version 5: a mount row's class (three bits), sector and bearing ride in one byte at the row's end")
    void placementByteLayout() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(List.of(
                TacticalReadinessFixtures.phaser(4, ComponentGrade.CAPITAL, BankSector.STARBOARD, true)), 0,
                List.of(), 0, List.of(), 0, true, List.of());
        byte[] encoded = codec.encode(report);
        // version(4) count(1) omitted(2) slot(2) kind(1) blocking(1) capacitor(2) shot(2) power(1) alarm(1)
        // heat(2) cooldown(2) -> placement at 21
        int placement = encoded[21] & 0xFF;
        assertEquals(ComponentGrade.CAPITAL.ordinal() | BankSector.STARBOARD.ordinal() << 3 | 1 << 6, placement);
        assertEquals(report, codec.decode(encoded));
        encoded[21] = (byte) (placement | 1 << 7);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded), "unknown bits");
        encoded[21] = (byte) (5 | BankSector.STARBOARD.ordinal() << 3);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded), "no sixth class");
        encoded[21] = (byte) (7 << 3);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded), "no eighth sector");
    }

    @Test
    @DisplayName("version 2: a bank row is nine fixed bytes and every one of them is checked")
    void bankRowLayout() {
        byte[] encoded = codec.encode(oneBank());
        // Version 3 follows the bank rows with the tractor count, the omitted count and how many of those
        // hold a hull: three more bytes; version 6 adds nothing to a report with no tractor section.
        assertEquals(FIRST_BANK_ROW + TacticalReadinessCodec.BANK_ROW_BYTES + 3, encoded.length);
        assertEquals(oneBank(), codec.decode(encoded));
        assertEquals(new WeaponBank(BankFamily.LAUNCHER, BankSector.DORSAL).index(), encoded[FIRST_BANK_ROW]);
        assertEquals(350 / TacticalReadinessProjection.DISPLAY_STEP_PERMILLE, encoded[FIRST_BANK_ROW + 6]);

        byte[] index = encoded.clone();
        index[FIRST_BANK_ROW] = (byte) WeaponBank.COUNT;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(index), "no 25th bank");
        byte[] packed = encoded.clone();
        packed[FIRST_BANK_ROW + 5] = (byte) (packed[FIRST_BANK_ROW + 5] | 1 << 6);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(packed), "unknown bits");
        byte[] hold = encoded.clone();
        hold[FIRST_BANK_ROW + 5] = (byte) (ComponentGrade.CAPITAL.ordinal() | 7 << 3);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(hold), "no eighth hold");
        byte[] ready = encoded.clone();
        ready[FIRST_BANK_ROW + 2] = 7;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(ready), "more ready than mounts");
        byte[] heat = encoded.clone();
        heat[FIRST_BANK_ROW + 6] = (byte) 41;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(heat), "past the heat cap");
        byte[] count = encoded.clone();
        count[FIRST_BANK_ROW - 1] = (byte) (WeaponBank.COUNT + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(count), "past 24 banks");
        byte[] flag = encoded.clone();
        flag[FIRST_BANK_ROW - 2] = 2;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(flag), "target flag");
        byte[] untargeted = encoded.clone();
        untargeted[FIRST_BANK_ROW - 2] = 0;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(untargeted),
                "a bank bearing on a target the seat does not hold");
    }

    /**
     * version(4) weapons(1+2) launchers(1+2) pd(1+2) target(1) banks(1) tractor count(1) omitted(1) omitted
     * holding(1).
     */
    private static final int FIRST_TRACTOR_ROW = 4 + 3 + 3 + 3 + 1 + 1 + 1 + 1 + 1;

    @Test
    void sixOperationsTractorRowsRoundTrip() {
        List<TractorEmitterReadiness> rows = java.util.stream.IntStream.rangeClosed(1, 6)
                .mapToObj(TacticalReadinessFixtures::idleTractor).toList();
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(rows, 0);
        assertEquals(6, codec.decode(codec.encode(report)).tractors().size());
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("version 5: a tractor row is seven packed bytes, and the seat's own token only when it names one")
    void tractorRowLayout() {
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(List.of(
                TacticalReadinessFixtures.pulling(1, FireTargetRelation.DESIGNATED, 0x0102030405060708L),
                TacticalReadinessFixtures.idleTractor(2)), 5, 2);
        byte[] encoded = codec.encode(report);
        assertEquals(report, codec.decode(encoded));
        // Golden: every byte of both rows, as the layout in TacticalReadinessCodec says.
        byte[] expected = {
            // T1: operational(1<<2) | pull(2<<4) | short(2<<6); 600/10 and mode's high bit 0;
            // warning(1) | designated(1<<2) | 300/100<<4; 42 m; no fault, not docked, boresight; no tow length;
            // capital(2); token
            (byte) (1 << 2 | 2 << 4 | 2 << 6), 60, (byte) (1 | 1 << 2 | 3 << 4), 42, 0, 0, 2,
            1, 2, 3, 4, 5, 6, 7, 8,
            // T2: operational; 1000/10; nominal | none; 0 m; NO_LOCK + 1; no tow length; standard(1)
            (byte) (1 << 2), 100, 0, 0, (byte) (TractorFaultCode.NO_LOCK.ordinal() + 1), 0, 1,
        };
        assertEquals(2, encoded[FIRST_TRACTOR_ROW - 3], "the row count");
        assertEquals(5, encoded[FIRST_TRACTOR_ROW - 2], "the omitted count");
        assertEquals(2, encoded[FIRST_TRACTOR_ROW - 1], "how many of the omitted hold a hull");
        assertEquals(FIRST_TRACTOR_ROW + expected.length, encoded.length, "cold rows and no strip: no section");
        assertEquals(java.util.HexFormat.of().formatHex(expected), java.util.HexFormat.of().formatHex(
                Arrays.copyOfRange(encoded, FIRST_TRACTOR_ROW, FIRST_TRACTOR_ROW + expected.length)));
        assertEquals(2 * TacticalReadinessCodec.TRACTOR_ROW_BYTES + Long.BYTES, expected.length);

        byte[] overHolding = encoded.clone();
        overHolding[FIRST_TRACTOR_ROW - 1] = 6;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(overHolding),
                "more omitted emitters holding a hull than are omitted");
    }

    @Test
    @DisplayName("version 5: an unidentified held hull rides with no token, and every packed field is checked")
    void tractorRowRefusals() {
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(List.of(
                TacticalReadinessFixtures.pulling(1, FireTargetRelation.UNIDENTIFIED, 0L)), 0);
        byte[] encoded = codec.encode(report);
        assertEquals(FIRST_TRACTOR_ROW + TacticalReadinessCodec.TRACTOR_ROW_BYTES,
                encoded.length, "no token for a hull the seat holds no contact on");
        assertEquals(report, codec.decode(encoded));

        byte[] stateBits = encoded.clone();
        stateBits[FIRST_TRACTOR_ROW] = (byte) (stateBits[FIRST_TRACTOR_ROW] | 3);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(stateBits),
                "version 5 leaves the state byte's two low bits clear");
        byte[] grade = encoded.clone();
        grade[FIRST_TRACTOR_ROW + 6] = 5;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(grade), "no sixth class");
        byte[] strength = encoded.clone();
        strength[FIRST_TRACTOR_ROW + 1] = 101;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(strength), "past full strength");
        byte[] weak = encoded.clone();
        weak[FIRST_TRACTOR_ROW + 1] = 9;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(weak), "below the minimum");
        byte[] strain = encoded.clone();
        strain[FIRST_TRACTOR_ROW + 2] = (byte) ((strain[FIRST_TRACTOR_ROW + 2] & 0x0F) | 11 << 4);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(strain), "past breaking strain");
        byte[] fault = encoded.clone();
        fault[FIRST_TRACTOR_ROW + 4] = (byte) (TractorFaultCode.values().length + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(fault), "no such fault");
        byte[] unheld = encoded.clone();
        unheld[FIRST_TRACTOR_ROW] = (byte) (unheld[FIRST_TRACTOR_ROW] & 0x0F);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(unheld),
                "a held hull's relation on a beam that holds nothing");
        byte[] count = encoded.clone();
        count[FIRST_TRACTOR_ROW - 2] = (byte) (TacticalReadinessProjection.MAXIMUM_TRACTORS + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(count), "past six rows");
        byte[] omitted = encoded.clone();
        omitted[FIRST_TRACTOR_ROW - 1] = 1;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(omitted),
                "an omitted count on a list that is not full");
        byte[] named = encoded.clone();
        named[FIRST_TRACTOR_ROW + 2] = (byte) ((named[FIRST_TRACTOR_ROW + 2] & ~0x0C)
                | FireTargetRelation.DESIGNATED.ordinal() << 2);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(named),
                "a designated relation whose token is missing");
        byte[] released = encoded.clone();
        // Mode 4 is RELEASE's ordinal plus one: low bits 0, high bit 1.
        released[FIRST_TRACTOR_ROW] = (byte) (released[FIRST_TRACTOR_ROW] & ~0x30);
        released[FIRST_TRACTOR_ROW + 1] = (byte) (released[FIRST_TRACTOR_ROW + 1] | 0x80);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(released),
                "a beam is never reported as releasing");
        byte[] seventh = encoded.clone();
        seventh[FIRST_TRACTOR_ROW] = (byte) (seventh[FIRST_TRACTOR_ROW] | 0x30);
        seventh[FIRST_TRACTOR_ROW + 1] = (byte) (seventh[FIRST_TRACTOR_ROW + 1] | 0x80);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(seventh), "no seventh mode");
        byte[] docked = encoded.clone();
        docked[FIRST_TRACTOR_ROW + 4] = (byte) (docked[FIRST_TRACTOR_ROW + 4] | 1 << 5);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(docked),
                "only a DOCK beam reports its craft docked");
        byte[] unknownBit = encoded.clone();
        unknownBit[FIRST_TRACTOR_ROW + 4] = (byte) (unknownBit[FIRST_TRACTOR_ROW + 4] | 1 << 7);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(unknownBit), "an unknown bit");
    }

    @Test
    @DisplayName("version 5: TOW and DOCK ride with their tow length or distance to go, DOCKED, and the seat's aim")
    void towAndDockRide() {
        TractorEmitterReadiness towing = new TractorEmitterReadiness(1, ComponentGrade.CAPITAL, true, false,
                Optional.of(TractorMode.TOW), 1000, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.UNIDENTIFIED, Optional.empty(), 41, 200, Optional.empty(), true, 40, false);
        TractorEmitterReadiness docked = new TractorEmitterReadiness(2, ComponentGrade.STANDARD, true, false,
                Optional.of(TractorMode.DOCK), 500, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.UNIDENTIFIED, Optional.empty(), 14, 0, Optional.of(TractorFaultCode.DOCK_UNFIT),
                true, 0, true);
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed()
                .withTractors(List.of(towing, docked), 0);
        byte[] encoded = codec.encode(report);
        assertEquals(report, codec.decode(encoded));
        byte[] expected = {
            // T1: capital | operational | TOW (4 + 1 = 5: low bits 1, high bit 1) | fed(1<<6); full strength
            // with the high bit; nominal | unidentified(3<<2) | 200/100<<4; 41 m; no fault | aim(1<<6); 40 m
            (byte) (1 << 2 | 1 << 4 | 1 << 6), (byte) (100 | 0x80), (byte) (3 << 2 | 2 << 4), 41,
            (byte) (1 << 6), 40, 2,
            // T2: standard | operational | DOCK (6: low bits 2, high bit 1) | fed; 50 with the high bit;
            // unidentified; 14 m; DOCK_UNFIT + 1 | docked(1<<5) | aim(1<<6); 0 m to go
            (byte) (1 << 2 | 2 << 4 | 1 << 6), (byte) (50 | 0x80), (byte) (3 << 2), 14,
            (byte) ((TractorFaultCode.DOCK_UNFIT.ordinal() + 1) | 1 << 5 | 1 << 6), 0, 1,
        };
        assertEquals(java.util.HexFormat.of().formatHex(expected), java.util.HexFormat.of().formatHex(
                Arrays.copyOfRange(encoded, FIRST_TRACTOR_ROW, FIRST_TRACTOR_ROW + expected.length)));
        assertTrue(TractorFaultCode.values().length < 32, "a fault code rides in five bits");
    }

    @Test
    @DisplayName("version 6: twelve Operations rows, each with its cycle, and the ship's level and catch list")
    void twelveRowsTheirCyclesAndTheStripRoundTrip() {
        List<TractorEmitterReadiness> rows = new java.util.ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_TRACTORS; slot++) {
            rows.add(TacticalReadinessFixtures.idleTractor(slot).withCycle(new TractorCycleReadiness(
                    TractorEmitterPhase.values()[slot % TractorEmitterPhase.values().length], slot * 8, slot * 20,
                    slot, slot * 80)));
        }
        assertEquals(12, TacticalReadinessProjection.MAXIMUM_TRACTORS);
        List<TractorCatchReadiness> catches = new java.util.ArrayList<>();
        for (int slot = 1; slot <= TractorShipSettings.MAXIMUM_CATCHES; slot++) {
            boolean named = slot % 2 == 0;
            catches.add(new TractorCatchReadiness(slot, TractorMode.DOCK,
                    TractorCatchState.values()[slot % TractorCatchState.values().length],
                    named ? FireTargetRelation.OTHER_CONTACT : FireTargetRelation.UNIDENTIFIED,
                    named ? Optional.of(new ContactToken(1000L + slot)) : Optional.empty(),
                    slot == 3 ? Optional.of(TractorFaultCode.CATCH_LIST_FULL) : Optional.empty()));
        }
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(rows, 3, 1,
                new TractorShipReadiness(TractorAutoLevel.AUTO_CATCH, catches));
        assertEquals(report, codec.decode(codec.encode(report)));
        assertEquals(TractorShipReadiness.NONE, TacticalReadinessProjection.unarmed().tractorShip());
    }

    @Test
    @DisplayName("version 6: the cycle section is six bytes a row after the rows, then the strip, every byte checked")
    void cycleAndStripLayout() {
        TractorEmitterReadiness row = TacticalReadinessFixtures.idleTractor(1).withCycle(new TractorCycleReadiness(
                TractorEmitterPhase.CHARGING, 62, TractorEmitterSample.QUICK | TractorEmitterSample.CALLED, 3, 0x123));
        TractorCatchReadiness listed = new TractorCatchReadiness(1, TractorMode.PULL, TractorCatchState.NO_CONSENT,
                FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(0x0102030405060708L)),
                Optional.of(TractorFaultCode.CATCH_CONSENT));
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(List.of(row), 0, 0,
                new TractorShipReadiness(TractorAutoLevel.MANUAL, List.of(listed)));
        byte[] encoded = codec.encode(report);
        assertEquals(report, codec.decode(encoded));
        int cycle = FIRST_TRACTOR_ROW + TacticalReadinessCodec.TRACTOR_ROW_BYTES;
        byte[] expected = {
            // the cycle: phase, percent, flags, group, heat (short)
            (byte) TractorEmitterPhase.CHARGING.ordinal(), 62, (byte) (1 | 1 << 6), 3, 0x01, 0x23,
            // the strip: level, one catch: mode, state, relation, fault + 1, token
            (byte) TractorAutoLevel.MANUAL.ordinal(), 1, (byte) TractorMode.PULL.ordinal(),
            (byte) TractorCatchState.NO_CONSENT.ordinal(), (byte) FireTargetRelation.OTHER_CONTACT.ordinal(),
            (byte) (TractorFaultCode.CATCH_CONSENT.ordinal() + 1), 1, 2, 3, 4, 5, 6, 7, 8,
            // version 7: no group rows
            0,
            // version 8: no refusal
            0,
        };
        assertEquals(java.util.HexFormat.of().formatHex(expected),
                java.util.HexFormat.of().formatHex(Arrays.copyOfRange(encoded, cycle, encoded.length)));

        byte[] phase = encoded.clone();
        phase[cycle] = (byte) TractorEmitterPhase.values().length;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(phase), "no such phase");
        byte[] percent = encoded.clone();
        percent[cycle + 1] = 101;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(percent), "past 100%");
        byte[] heat = encoded.clone();
        heat[cycle + 4] = 0x7F;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(heat), "past the hottest");
        byte[] level = encoded.clone();
        level[cycle + 6] = 3;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(level), "no such level");
        byte[] count = encoded.clone();
        count[cycle + 7] = (byte) (TractorShipSettings.MAXIMUM_CATCHES + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(count), "past eight catches");
        byte[] release = encoded.clone();
        release[cycle + 8] = (byte) TractorMode.RELEASE.ordinal();
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(release), "a catch holds");
        byte[] unnamed = encoded.clone();
        unnamed[cycle + 10] = (byte) FireTargetRelation.NONE.ordinal();
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(unnamed),
                "a listed ship is known or unidentified, never none");
    }

    @Test
    @DisplayName("version 6: the tractor section is written only when it carries something, and says so in one bit")
    void theSectionIsAnnouncedAndOtherwiseAbsent() {
        int known = FIRST_BANK_ROW - 2;
        TacticalReadinessProjection cold = TacticalReadinessProjection.unarmed().withTractors(List.of(
                TacticalReadinessFixtures.idleTractor(1), TacticalReadinessFixtures.idleTractor(2)), 0);
        byte[] bare = codec.encode(cold);
        assertEquals(FIRST_TRACTOR_ROW + 2 * TacticalReadinessCodec.TRACTOR_ROW_BYTES, bare.length,
                "a Tactical seat's report is version 5's length to the byte");
        assertEquals(0, bare[known] & TacticalReadinessCodec.TRACTOR_SECTION_BIT);
        assertEquals(cold, codec.decode(bare));

        TacticalReadinessProjection warm = TacticalReadinessProjection.unarmed().withTractors(List.of(
                TacticalReadinessFixtures.idleTractor(1).withCycle(new TractorCycleReadiness(TractorEmitterPhase.WARM,
                        40, 0, 0, 0)), TacticalReadinessFixtures.idleTractor(2)), 0);
        byte[] carried = codec.encode(warm);
        assertEquals(bare.length + 2 * TacticalReadinessCodec.TRACTOR_CYCLE_BYTES
                + TacticalReadinessCodec.TRACTOR_STRIP_BYTES, carried.length);
        assertEquals(TacticalReadinessCodec.TRACTOR_SECTION_BIT,
                carried[known] & TacticalReadinessCodec.TRACTOR_SECTION_BIT);
        assertEquals(warm, codec.decode(carried));

        // NONE is the default level with nothing listed: a seat at Manual is told so by the section.
        TacticalReadinessProjection manual = cold.withTractors(cold.tractors(), 0, 0,
                new TractorShipReadiness(TractorAutoLevel.MANUAL, List.of()));
        assertEquals(bare.length + 2 * TacticalReadinessCodec.TRACTOR_CYCLE_BYTES
                + TacticalReadinessCodec.TRACTOR_STRIP_BYTES, codec.encode(manual).length);
        assertEquals(manual, codec.decode(codec.encode(manual)), "a strip alone carries the section");

        byte[] unknown = bare.clone();
        unknown[known] = (byte) (unknown[known] | 4);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(unknown), "an unknown bit");
        byte[] promised = bare.clone();
        promised[known] = (byte) (promised[known] | TacticalReadinessCodec.TRACTOR_SECTION_BIT);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(promised),
                "a section announced and not there");
    }

    @Test
    @DisplayName("version 5 is refused rather than read without its cycle section")
    void versionFiveRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, 5);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("version 4 is refused rather than read with a two-bit class (ADR-0174)")
    void versionFourRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, 4);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("ADR-0174: a strategic mount, bank and tractor round-trip in the three-bit class")
    void strategicRoundTrips() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(List.of(
                TacticalReadinessFixtures.phaser(4, ComponentGrade.STRATEGIC, BankSector.STARBOARD, true)), 0,
                List.of(), 0, List.of(), 0, true, List.of(
                        new BankReadiness(new WeaponBank(BankFamily.LAUNCHER, BankSector.DORSAL), 6, 4, 3, 2,
                                ComponentGrade.SUPERCAPITAL, BankHold.OVERHEATED, 350, 12, 9)));
        assertEquals(report, codec.decode(codec.encode(report)));
        TractorEmitterReadiness strategic = new TractorEmitterReadiness(1, ComponentGrade.STRATEGIC, true, false,
                Optional.of(TractorMode.TOW), 1000, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.UNIDENTIFIED, Optional.empty(), 41, 200, Optional.empty(), true, 40, false);
        TacticalReadinessProjection towing = TacticalReadinessProjection.unarmed()
                .withTractors(List.of(strategic), 0);
        assertEquals(towing, codec.decode(codec.encode(towing)));
    }

    @Test
    @DisplayName("version 3 is refused rather than read without its tow lengths")
    void versionThreeRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, 3);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("version 2 is refused rather than read as a report with no tractor rows")
    void versionTwoRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, 2);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("version 1 is refused rather than read as a report with no banks")
    void versionOneRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("version 7: the strip ends with her groups: number, relation, force and need in kN, sync ticks, token")
    void groupRowsRideAfterTheCatchList() {
        TractorEmitterReadiness row = TacticalReadinessFixtures.idleTractor(1).withCycle(new TractorCycleReadiness(
                TractorEmitterPhase.HOLDING, 0, TractorEmitterSample.LEAD, 7, 640));
        TractorGroupReadiness held = new TractorGroupReadiness(7, FireTargetRelation.DESIGNATED,
                Optional.of(new ContactToken(0x0102030405060708L)), 0x010203, 2500, 8);
        TractorGroupReadiness blind = new TractorGroupReadiness(9, FireTargetRelation.UNIDENTIFIED, Optional.empty(),
                TractorGroupReadiness.MAXIMUM_KILONEWTONS, 0, 0);
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(List.of(row), 0, 0,
                new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP, List.of(), List.of(held, blind)));
        byte[] encoded = codec.encode(report);
        assertEquals(report, codec.decode(encoded));
        int strip = FIRST_TRACTOR_ROW + TacticalReadinessCodec.TRACTOR_ROW_BYTES
                + TacticalReadinessCodec.TRACTOR_CYCLE_BYTES;
        byte[] expected = {
            (byte) TractorAutoLevel.AUTO_GROUP.ordinal(), 0,
            // two groups
            2,
            7, (byte) FireTargetRelation.DESIGNATED.ordinal(), 0, 0x01, 0x02, 0x03, 0, 0, 0x09, (byte) 0xC4, 8,
            1, 2, 3, 4, 5, 6, 7, 8,
            9, (byte) FireTargetRelation.UNIDENTIFIED.ordinal(), 0, (byte) 0x98, (byte) 0x96, (byte) 0x80, 0, 0, 0, 0,
            0,
            // version 8: no refusal
            0,
        };
        assertEquals(java.util.HexFormat.of().formatHex(expected),
                java.util.HexFormat.of().formatHex(Arrays.copyOfRange(encoded, strip, encoded.length)));
        assertEquals(TacticalReadinessCodec.TRACTOR_GROUP_BYTES, 11);

        int first = strip + 3;
        byte[] none = encoded.clone();
        none[first + 1] = (byte) FireTargetRelation.NONE.ordinal();
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(none), "a group holds a hull");
        byte[] zero = encoded.clone();
        zero[first] = 0;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(zero), "group 0 is no group");
        byte[] twice = encoded.clone();
        twice[first + TacticalReadinessCodec.TRACTOR_GROUP_BYTES + 8] = 7;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(twice), "one row a group");
        byte[] past = encoded.clone();
        past[first + 2] = 0x7F;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(past), "past ten GN");
        byte[] many = encoded.clone();
        many[strip + 2] = (byte) (TractorGroupReadiness.MAXIMUM_GROUPS + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(many), "past twelve groups");

        // A ship with groups and nothing else is told them: the strip alone carries the section.
        TacticalReadinessProjection groupsOnly = TacticalReadinessProjection.unarmed().withTractors(
                List.of(TacticalReadinessFixtures.idleTractor(1)), 0, 0,
                new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP, List.of(), List.of(blind)));
        assertEquals(groupsOnly, codec.decode(codec.encode(groupsOnly)));
    }

    @Test
    @DisplayName("version 8: the strip ends with the seat's refusal: reason + 1, then metres and reach when it has one")
    void theSeatsRefusalEndsTheStrip() {
        TractorOrderRefusal far = new TractorOrderRefusal(TractorOrderRefusal.Reason.OUT_OF_RANGE, 155, 96, 201);
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed().withTractors(
                List.of(TacticalReadinessFixtures.idleTractor(1)), 0, 0,
                new TractorShipReadiness(TractorAutoLevel.AUTO_GROUP, List.of(), List.of(), Optional.of(far)));
        byte[] encoded = codec.encode(report);
        assertEquals(report, codec.decode(encoded));
        int strip = FIRST_TRACTOR_ROW + TacticalReadinessCodec.TRACTOR_ROW_BYTES
                + TacticalReadinessCodec.TRACTOR_CYCLE_BYTES;
        byte[] expected = {
            (byte) TractorAutoLevel.AUTO_GROUP.ordinal(), 0, 0,
            (byte) (TractorOrderRefusal.Reason.OUT_OF_RANGE.ordinal() + 1), 0, (byte) 155, 0, 96, (byte) 201,
        };
        assertEquals(java.util.HexFormat.of().formatHex(expected),
                java.util.HexFormat.of().formatHex(Arrays.copyOfRange(encoded, strip, encoded.length)));
        assertEquals(TacticalReadinessCodec.TRACTOR_STRIP_BYTES + TacticalReadinessCodec.TRACTOR_REFUSAL_BYTES,
                encoded.length - strip);

        byte[] unknown = encoded.clone();
        unknown[strip + 3] = (byte) (TractorOrderRefusal.Reason.values().length + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(unknown), "no such reason");
        assertThrows(MalformedTacticalReadinessException.class,
                () -> codec.decode(Arrays.copyOf(encoded, encoded.length - 1)), "the count cut short");

        // A refusal alone carries the section: a cold ship's seat is told why its order died.
        TacticalReadinessProjection cold = TacticalReadinessProjection.unarmed().withTractors(
                List.of(TacticalReadinessFixtures.idleTractor(1)), 0, 0,
                TractorShipReadiness.NONE.withRefusal(Optional.of(new TractorOrderRefusal(
                        TractorOrderRefusal.Reason.OUT_OF_ARC, 0, 0))));
        assertEquals(cold, codec.decode(codec.encode(cold)));
    }

    @Test
    @DisplayName("version 7: kilonewtons are rounded, saturate, and a force that is not finite is none")
    void kilonewtonsOfNewtons() {
        assertEquals(0, TractorGroupReadiness.kilonewtonsOf(Double.NaN));
        assertEquals(0, TractorGroupReadiness.kilonewtonsOf(-5.0));
        assertEquals(3, TractorGroupReadiness.kilonewtonsOf(2_500.0));
        assertEquals(2_900, TractorGroupReadiness.kilonewtonsOf(2_900_400.0));
        assertEquals(TractorGroupReadiness.MAXIMUM_KILONEWTONS, TractorGroupReadiness.kilonewtonsOf(1e30));
        assertThrows(IllegalArgumentException.class, () -> new TractorShipReadiness(TractorAutoLevel.MANUAL,
                List.of(), List.of(new TractorGroupReadiness(1, FireTargetRelation.UNIDENTIFIED, Optional.empty(),
                        0, 0, 0), new TractorGroupReadiness(1, FireTargetRelation.UNIDENTIFIED, Optional.empty(),
                        0, 0, 0))), "one row a group");
    }
}
