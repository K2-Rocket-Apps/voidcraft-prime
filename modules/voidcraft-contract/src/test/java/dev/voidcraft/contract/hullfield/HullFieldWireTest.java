package dev.voidcraft.contract.hullfield;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0148's five payloads round-trip exactly and refuse what is not theirs. */
class HullFieldWireTest {

    private static HullFieldStateProjection fullState() {
        Map<ShieldRegion, HullFieldStateProjection.Section> sections = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.put(region, new HullFieldStateProjection.Section(SectionState.ACTIVE,
                    HullFieldBand.values()[region.ordinal() % HullFieldBand.values().length]));
        }
        List<HullFieldStateProjection.Emitter> emitters = List.of(
                new HullFieldStateProjection.Emitter(new BlockCell(4097, 129, 4066), ComponentGrade.STANDARD, true,
                        120, 32),
                new HullFieldStateProjection.Emitter(new BlockCell(4095, 129, 4098), ComponentGrade.STANDARD, false,
                        0, 32));
        // ADR-0174: every cap at once — the most fields, one of them at the most cells a field may hold, and the
        // rest sharing what is left of the whole state's cell budget, so the total is exactly that budget.
        List<HullFieldStateProjection.Field> fields = new ArrayList<>();
        int budget = HullFieldStateProjection.MAX_TOTAL_FIELD_CELLS;
        int share = (budget - HullFieldStateProjection.MAX_FIELD_CELLS) / (HullFieldStateProjection.MAX_FIELDS - 1);
        for (int f = 0; f < HullFieldStateProjection.MAX_FIELDS; f++) {
            int count = f == 0 ? HullFieldStateProjection.MAX_FIELD_CELLS
                    : f == HullFieldStateProjection.MAX_FIELDS - 1 ? budget : share;
            budget -= count;
            Map<BlockCell, Integer> cells = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                cells.put(new BlockCell(4077, 130 + i / 10, 4080 + i % 10), i % 14);
            }
            fields.add(new HullFieldStateProjection.Field(f + 1, 0x1234_5678_9abcL + f, BreachFieldPhase.STABLE,
                    HullFieldBand.STRONG, new BlockCell(4097, 129, 4066), new BlockCell(4077, 130, 4080), 33, 26, 12,
                    cells));
        }
        return new HullFieldStateProjection(77L, StealthMode.CAMOUFLAGE, StealthPhase.ACTIVE, 400, 0, true,
                Optional.of(new HullFieldStateProjection.Detail(sections, emitters, fields)));
    }

    @Test
    @DisplayName("a full state at every cap round-trips, under its byte ceiling")
    void stateRoundTrips() {
        HullFieldStateProjection state = fullState();
        byte[] bytes = HullFieldWire.encodeState(state);
        assertTrue(bytes.length <= HullFieldWire.STATE_BYTES, bytes.length + " bytes");
        assertEquals(state, HullFieldWire.decodeState(bytes));
        HullFieldStateProjection withheld = new HullFieldStateProjection(77L, StealthMode.CLOAK, StealthPhase.ACTIVE,
                5, 0, false, Optional.empty());
        assertEquals(withheld, HullFieldWire.decodeState(HullFieldWire.encodeState(withheld)));
        assertTrue(HullFieldWire.encodeState(withheld).length < 32, "an outsider's state says almost nothing");
    }

    @Test
    @DisplayName("events, stealth lists and occupancy round-trip")
    void smallPayloadsRoundTrip() {
        HullFieldEventProjection event = new HullFieldEventProjection(9L,
                HullFieldEventProjection.Kind.POLARIZED_IMPACT, new ModelPoint(4077.5, 130.25, 4080.75), -1, 300,
                HullFieldBand.FAIR, Optional.of(ShieldRegion.PORT));
        assertEquals(event, HullFieldWire.decodeEvent(HullFieldWire.encodeEvent(event)));
        HullFieldEventProjection ripple = new HullFieldEventProjection(9L, HullFieldEventProjection.Kind.CLOAKED_HIT,
                new ModelPoint(1, 2, 3), -1, 0, HullFieldBand.DEPLETED, Optional.empty());
        assertEquals(ripple, HullFieldWire.decodeEvent(HullFieldWire.encodeEvent(ripple)));

        List<StealthListProjection.Entry> entries = new ArrayList<>();
        for (int i = 0; i < StealthListProjection.MAX_ENTRIES; i++) {
            entries.add(new StealthListProjection.Entry(i, StealthMode.CLOAK, StealthPhase.ENGAGING, i, 60));
        }
        StealthListProjection list = new StealthListProjection(entries);
        assertEquals(list, HullFieldWire.decodeStealth(HullFieldWire.encodeStealth(list)));

        OccupancyProjection aboard = new OccupancyProjection(OptionalLong.of(5L), List.of(5L, 6L));
        assertEquals(aboard, HullFieldWire.decodeOccupancy(HullFieldWire.encodeOccupancy(aboard)));
        OccupancyProjection nowhere = new OccupancyProjection(OptionalLong.empty(), List.of());
        assertEquals(nowhere, HullFieldWire.decodeOccupancy(HullFieldWire.encodeOccupancy(nowhere)));
    }

    @Test
    @DisplayName("a console report round-trips without its ship key")
    void reportRoundTrips() {
        ShipKey ship = new ShipKey(3L);
        Map<ShieldRegion, HullFieldReport.Section> sections = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.put(region, new HullFieldReport.Section(SectionState.ACTIVE, 1200, 1500, 4.5f, false, 600, 700));
        }
        HullFieldReport report = new HullFieldReport(ship, true, 3, sections,
                List.of(new HullFieldReport.Emitter(new BlockCell(1, 1, -30), ComponentGrade.STANDARD, true, 210,
                        false, 74, 74, 3500, 1)),
                List.of(new HullFieldReport.Device(new BlockCell(-1, 1, -20), ComponentGrade.STANDARD, true, 0,
                        false, 0, 0)),
                List.of(new HullFieldReport.Field(2, BreachFieldPhase.UNSTABLE, 4, 200, 900, 0,
                        new BlockCell(1, 1, -30), "")),
                new HullFieldReport.Stealth(StealthMode.OFF, StealthPhase.OFF, 0, 0, 1000, 0, 1.2e7, false, ""),
                140, 140, 5400, false, List.of("emitter at cell(1, 1, -30) tripped on heat"));
        assertEquals(report, HullFieldWire.decodeReport(HullFieldWire.encodeReport(report), ship));
        // Plan section 5.8: the Defense console's report carries the transport inhibitors too.
        HullFieldReport withInhibitors = report.withInhibitors(List.of(new HullFieldReport.Inhibitor(
                new BlockCell(2, 1, -4), ComponentGrade.CAPITAL,
                dev.voidcraft.model.transporter.InhibitorMode.LOCKDOWN, true, 3)));
        assertEquals(withInhibitors, HullFieldWire.decodeReport(HullFieldWire.encodeReport(withInhibitors), ship));
    }

    @Test
    @DisplayName("a wrong version, a bad ordinal, a count over its cap, a short or long buffer are all refused")
    void malformedIsRefused() {
        byte[] state = HullFieldWire.encodeState(fullState());
        byte[] wrongVersion = state.clone();
        wrongVersion[0] = (byte) (HullFieldWire.VERSION + 1);
        assertThrows(MalformedHullFieldPayloadException.class, () -> HullFieldWire.decodeState(wrongVersion));
        byte[] badMode = state.clone();
        badMode[1 + 8] = 9;
        assertThrows(MalformedHullFieldPayloadException.class, () -> HullFieldWire.decodeState(badMode));
        assertThrows(MalformedHullFieldPayloadException.class,
                () -> HullFieldWire.decodeState(Arrays.copyOf(state, state.length - 1)));
        byte[] trailing = Arrays.copyOf(state, state.length + 1);
        assertThrows(MalformedHullFieldPayloadException.class, () -> HullFieldWire.decodeState(trailing));
        assertThrows(MalformedHullFieldPayloadException.class,
                () -> HullFieldWire.decodeState(new byte[HullFieldWire.STATE_BYTES + 1]));

        byte[] list = HullFieldWire.encodeStealth(new StealthListProjection(List.of()));
        byte[] tooMany = Arrays.copyOf(list, list.length);
        tooMany[1] = 0x7f;
        tooMany[2] = (byte) 0xff;
        assertThrows(MalformedHullFieldPayloadException.class, () -> HullFieldWire.decodeStealth(tooMany));

        byte[] event = HullFieldWire.encodeEvent(new HullFieldEventProjection(1L,
                HullFieldEventProjection.Kind.FIELD_HIT, new ModelPoint(0, 0, 0), 2, 10, HullFieldBand.LOW,
                Optional.empty()));
        byte[] nan = event.clone();
        // The x coordinate's float: 0x7fc00000 is NaN.
        nan[10] = 0x7f;
        nan[11] = (byte) 0xc0;
        assertThrows(MalformedHullFieldPayloadException.class, () -> HullFieldWire.decodeEvent(nan));
        assertArrayEquals(event, HullFieldWire.encodeEvent(HullFieldWire.decodeEvent(event)));
    }
}
