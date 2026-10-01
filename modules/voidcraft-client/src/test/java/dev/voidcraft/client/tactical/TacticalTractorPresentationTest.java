package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #276 (tractor T4): the Tractor page says what each emitter is doing and what it holds — only as
 * this seat knows the held hull — offers each key exactly when it could do something, and says in its
 * tooltip what an engage will aim at.
 */
class TacticalTractorPresentationTest {

    private static final TargetStatus DESIGNATED = target(Optional.of(new ContactToken(7L)));
    private static final TargetStatus NOTHING = target(Optional.empty());

    private static TargetStatus target(Optional<ContactToken> token) {
        return new TargetStatus(TargetStatus.Source.PICTURE, token, token.isPresent(), Optional.empty(),
                Optional.empty(), 0, 3, OptionalDouble.empty(), Optional.empty(), OptionalDouble.empty(), 0,
                Optional.empty(), OptionalDouble.empty());
    }

    private static TractorEmitterReadiness idle(int slot, int strength) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.empty(), strength,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0, 0,
                Optional.empty());
    }

    private static TractorEmitterReadiness holding(int slot, TractorMode mode, FireTargetRelation relation,
            int strainPermille) {
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.of(mode), 600,
                PowerFeed.SHORT, ThermalAlarmLevel.WARNING, relation,
                named ? Optional.of(new ContactToken(relation == FireTargetRelation.DESIGNATED ? 7L : 9L))
                        : Optional.empty(), 42, strainPermille, Optional.empty());
    }

    private static Optional<TacticalReadinessProjection> report(int omitted, TractorEmitterReadiness... rows) {
        return Optional.of(TacticalReadinessProjection.unarmed().withTractors(List.of(rows), omitted));
    }

    @Test
    @DisplayName("before a report the page waits; a hull with no emitter says so; neither is engaged")
    void emptyPages() {
        TacticalTractorView waiting = TacticalTractorPresentation.viewOf(Optional.empty(), NOTHING);
        assertEquals("voidcraft.tactical.tractor.no_report", waiting.emittersEmpty().key());
        assertTrue(waiting.emitters().isEmpty());
        assertFalse(waiting.engaged());
        TacticalTractorView none = TacticalTractorPresentation.viewOf(report(0), NOTHING);
        assertEquals("voidcraft.tactical.tractor.none", none.emittersEmpty().key());
        assertFalse(none.engaged());
    }

    @Test
    @DisplayName("the aim line and the engage keys' tooltips say what the server will aim a press at: the row's aim"
            + " bit, never the target read-out's guess")
    void aimFollowsTheServersChoice() {
        TacticalTractorView designated = TacticalTractorPresentation.viewOf(report(0, aiming(1, true)), DESIGNATED);
        assertEquals("voidcraft.tactical.tractor.aim.designated", designated.aim().text().key());
        assertEquals(List.of(7L), designated.aim().text().args());
        TacticalTractorView.Command hold = designated.emitters().get(0).key(TacticalTractorView.KeyKind.HOLD);
        assertTrue(hold.enabled());
        assertEquals("voidcraft.tactical.tractor.key.at_designation",
                ((ConsoleText) hold.tooltip().args().get(1)).key());

        // The read-out shows a held target, but the server will not aim at it (its contact is no longer
        // plotted for this seat, say): the page says boresight, as the press will do.
        TacticalTractorView disagrees = TacticalTractorPresentation.viewOf(report(0, aiming(1, false)), DESIGNATED);
        assertEquals("voidcraft.tactical.tractor.aim.boresight", disagrees.aim().text().key());
        assertEquals("voidcraft.tactical.tractor.key.at_boresight", ((ConsoleText) disagrees.emitters().get(0)
                .key(TacticalTractorView.KeyKind.PULL).tooltip().args().get(1)).key());

        // And the other way: the server will aim at the seat's designation though the read-out has no token.
        TacticalTractorView unseen = TacticalTractorPresentation.viewOf(report(0, aiming(1, true)), NOTHING);
        assertEquals("voidcraft.tactical.tractor.aim.designation", unseen.aim().text().key());
        assertEquals("voidcraft.tactical.tractor.key.at_designation", ((ConsoleText) unseen.emitters().get(0)
                .key(TacticalTractorView.KeyKind.PUSH).tooltip().args().get(1)).key());
    }

    private static TractorEmitterReadiness aiming(int slot, boolean atDesignation) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.empty(), 1000,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0, 0,
                Optional.empty(), atDesignation, 0, false);
    }

    @Test
    @DisplayName("a held hull is named only as this seat knows it: its own token, or UNKNOWN (no contact)")
    void theHeldHullIsTheSeatsOwn() {
        TacticalTractorView view = TacticalTractorPresentation.viewOf(report(0,
                holding(1, TractorMode.PULL, FireTargetRelation.DESIGNATED, 300),
                holding(2, TractorMode.HOLD, FireTargetRelation.UNIDENTIFIED, 900)), DESIGNATED);
        assertTrue(view.engaged(), "a held beam is the selector's cue");
        TacticalTractorView.EmitterRow pulling = view.emitters().get(0);
        assertEquals("voidcraft.tactical.tractor.state.pull", pulling.state().text().key());
        assertEquals(ConsoleState.SELECTED, pulling.state().state());
        assertEquals("voidcraft.tactical.tractor.held.designated", pulling.held().text().key());
        assertEquals(List.of(7L), pulling.held().text().args());
        assertEquals(List.of(42), pulling.range().text().args());
        assertEquals(List.of(30), pulling.strain().text().args());
        assertEquals(ConsoleState.NORMAL, pulling.strain().state());
        TacticalTractorView.EmitterRow unknown = view.emitters().get(1);
        assertEquals("voidcraft.tactical.tractor.held.unidentified", unknown.held().text().key());
        assertEquals(ConsoleState.WARNING, unknown.held().state());
        assertEquals(ConsoleState.CRITICAL, unknown.strain().state(), "near breaking strain reads critical");
        assertEquals("voidcraft.tactical.tractor.held.other", TacticalTractorPresentation.heldOf(
                holding(1, TractorMode.PUSH, FireTargetRelation.OTHER_CONTACT, 0)).text().key());

        TacticalTractorView.Command pull = pulling.key(TacticalTractorView.KeyKind.PULL);
        assertTrue(pull.enabled());
        assertEquals("voidcraft.tactical.tractor.key.linked", ((ConsoleText) pull.tooltip().args().get(1)).key(),
                "a held beam's mode key changes what it does, not what it holds");
        assertTrue(pulling.key(TacticalTractorView.KeyKind.RELEASE).enabled());
    }

    @Test
    @DisplayName("keys are live exactly when they could act, and a greyed key says why")
    void keysAreLiveExactlyWhenTheyCouldAct() {
        TacticalTractorView.EmitterRow idle = TacticalTractorPresentation.viewOf(report(0, idle(1, 1000)), NOTHING)
                .emitters().get(0);
        assertFalse(idle.key(TacticalTractorView.KeyKind.RELEASE).enabled(), "nothing to release");
        assertEquals("voidcraft.tactical.tractor.key.release.nothing",
                idle.key(TacticalTractorView.KeyKind.RELEASE).tooltip().key());
        assertFalse(idle.key(TacticalTractorView.KeyKind.STRONGER).enabled(), "already at full strength");
        assertTrue(idle.key(TacticalTractorView.KeyKind.WEAKER).enabled());
        assertEquals(List.of(100, 90), idle.key(TacticalTractorView.KeyKind.WEAKER).tooltip().args());
        TacticalTractorView.EmitterRow weakest = TacticalTractorPresentation.viewOf(report(0, idle(1, 100)), NOTHING)
                .emitters().get(0);
        assertFalse(weakest.key(TacticalTractorView.KeyKind.WEAKER).enabled(), "already at the lowest strength");

        TractorEmitterReadiness offline = new TractorEmitterReadiness(1, ComponentGrade.STANDARD, false, false,
                Optional.empty(), 500, PowerFeed.UNFED, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE,
                Optional.empty(), 0, 0, Optional.of(TractorFaultCode.EMITTER_DESTROYED));
        TacticalTractorView.EmitterRow down = TacticalTractorPresentation.viewOf(report(0, offline), NOTHING)
                .emitters().get(0);
        assertEquals("voidcraft.tactical.tractor.state.offline", down.state().text().key());
        for (TacticalTractorView.KeyKind kind : List.of(TacticalTractorView.KeyKind.HOLD,
                TacticalTractorView.KeyKind.PULL, TacticalTractorView.KeyKind.PUSH)) {
            assertFalse(down.key(kind).enabled(), kind + " on an offline emitter");
            assertEquals("voidcraft.tactical.tractor.key.offline", down.key(kind).tooltip().key());
        }
        assertEquals(ConsoleState.CRITICAL, down.last().state());

        TractorEmitterReadiness hot = new TractorEmitterReadiness(1, ComponentGrade.STANDARD, true, false,
                Optional.empty(), 500, PowerFeed.IDLE, ThermalAlarmLevel.CRITICAL, FireTargetRelation.NONE,
                Optional.empty(), 0, 0, Optional.of(TractorFaultCode.EMITTER_OVERHEATED));
        TacticalTractorView.EmitterRow tripped = TacticalTractorPresentation.viewOf(report(0, hot), NOTHING)
                .emitters().get(0);
        assertEquals("voidcraft.tactical.tractor.state.overheated", tripped.state().text().key());
        assertFalse(tripped.key(TacticalTractorView.KeyKind.HOLD).enabled());
        assertEquals("voidcraft.tactical.tractor.key.overheated",
                tripped.key(TacticalTractorView.KeyKind.HOLD).tooltip().key());
    }

    @Test
    @DisplayName("a TOW row reads its tether, a DOCK row its distance to go or DOCKED, and Tow and Dock engage as Hold"
            + " does (ADR-0081)")
    void towAndDockRows() {
        TacticalTractorView.EmitterRow towing = TacticalTractorPresentation.viewOf(report(0,
                tow(1, TractorMode.TOW, 40, false)), NOTHING).emitters().get(0);
        assertEquals("voidcraft.tactical.tractor.state.tow", towing.state().text().key());
        assertEquals(List.of(40), towing.state().text().args());
        assertEquals(ConsoleState.SELECTED, towing.state().state());
        TacticalTractorView.EmitterRow docking = TacticalTractorPresentation.viewOf(report(0,
                tow(1, TractorMode.DOCK, 7, false)), NOTHING).emitters().get(0);
        assertEquals("voidcraft.tactical.tractor.state.dock", docking.state().text().key());
        assertEquals(List.of(7), docking.state().text().args());
        TacticalTractorView.EmitterRow docked = TacticalTractorPresentation.viewOf(report(0,
                tow(1, TractorMode.DOCK, 0, true)), NOTHING).emitters().get(0);
        assertEquals("voidcraft.tactical.tractor.state.docked", docked.state().text().key());

        // An idle emitter with a 30 m setting: Tow says so, and Dock and Tow aim as Hold would.
        TacticalTractorView.EmitterRow idle = TacticalTractorPresentation.viewOf(report(0,
                withSetting(1, 30)), NOTHING).emitters().get(0);
        TacticalTractorView.Command tow = idle.key(TacticalTractorView.KeyKind.TOW);
        assertTrue(tow.enabled());
        ConsoleText does = (ConsoleText) tow.tooltip().args().get(0);
        assertEquals("voidcraft.tactical.tractor.does.tow", does.key());
        assertEquals(List.of(30), does.args());
        assertEquals("voidcraft.tactical.tractor.key.at_boresight", ((ConsoleText) tow.tooltip().args().get(1)).key());
        assertTrue(idle.key(TacticalTractorView.KeyKind.DOCK).enabled());
        assertEquals("voidcraft.tactical.tractor.does.dock",
                ((ConsoleText) idle.key(TacticalTractorView.KeyKind.DOCK).tooltip().args().get(0)).key());
        // With no setting, a tow keeps the length the beam has.
        assertEquals("voidcraft.tactical.tractor.does.tow.latched", ((ConsoleText) TacticalTractorPresentation
                .viewOf(report(0, idle(1, 1000)), NOTHING).emitters().get(0).key(TacticalTractorView.KeyKind.TOW)
                .tooltip().args().get(0)).key());
    }

    @Test
    @DisplayName("the tow length keys step five metres within the class's standoff and range, and say so at a limit")
    void towLengthKeys() {
        TacticalTractorView.EmitterRow thirty = TacticalTractorPresentation.viewOf(report(0, withSetting(1, 30)),
                NOTHING).emitters().get(0);
        assertEquals(List.of(30, 25), thirty.key(TacticalTractorView.KeyKind.SHORTER).tooltip().args());
        assertEquals(List.of(30, 35), thirty.key(TacticalTractorView.KeyKind.LONGER).tooltip().args());
        // No setting: the server steps from the 12 m standoff, the shortest a tow may be.
        TacticalTractorView.EmitterRow unset = TacticalTractorPresentation.viewOf(report(0, idle(1, 1000)),
                NOTHING).emitters().get(0);
        assertFalse(unset.key(TacticalTractorView.KeyKind.SHORTER).enabled());
        assertEquals("voidcraft.tactical.tractor.key.shorter.lowest",
                unset.key(TacticalTractorView.KeyKind.SHORTER).tooltip().key());
        assertEquals(List.of(12, 17), unset.key(TacticalTractorView.KeyKind.LONGER).tooltip().args());
        // A standard emitter reaches 96 m.
        TacticalTractorView.EmitterRow longest = TacticalTractorPresentation.viewOf(report(0, withSetting(1, 96)),
                NOTHING).emitters().get(0);
        assertFalse(longest.key(TacticalTractorView.KeyKind.LONGER).enabled());
        assertEquals(List.of(96), longest.key(TacticalTractorView.KeyKind.LONGER).tooltip().args());
    }

    private static TractorEmitterReadiness tow(int slot, TractorMode mode, int metres, boolean docked) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.of(mode), 1000,
                PowerFeed.FED, ThermalAlarmLevel.NOMINAL, FireTargetRelation.UNIDENTIFIED, Optional.empty(), 38, 100,
                Optional.empty(), false, metres, docked);
    }

    private static TractorEmitterReadiness withSetting(int slot, int metres) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.empty(), 1000,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0, 0,
                Optional.empty(), false, metres, false);
    }

    @Test
    @DisplayName("the last line names the reason: a refusal warns, a break is critical, a crew's own release is not")
    void theLastLineNamesTheReason() {
        assertEquals(ConsoleState.WARNING, TacticalTractorPresentation.lastOf(withFault(TractorFaultCode.NO_LOCK))
                .state());
        assertEquals(ConsoleState.CRITICAL, TacticalTractorPresentation.lastOf(
                withFault(TractorFaultCode.OVERSTRAINED)).state());
        assertEquals(ConsoleState.NORMAL, TacticalTractorPresentation.lastOf(
                withFault(TractorFaultCode.RELEASED_BY_CREW)).state());
        ConsoleText own = TacticalTractorPresentation.lastOf(withFault(TractorFaultCode.OWN_HULL_OCCLUDED)).text();
        assertEquals("voidcraft.tactical.tractor.fault.own_hull_occluded", ((ConsoleText) own.args().get(0)).key());
        assertEquals("voidcraft.tactical.tractor.last.none", TacticalTractorPresentation.lastOf(idle(1, 500))
                .text().key());
    }

    @Test
    @DisplayName("an engaging emitter reads ENGAGING and can be released; omitted emitters are counted")
    void engagingAndOmitted() {
        TractorEmitterReadiness reaching = new TractorEmitterReadiness(1, ComponentGrade.STANDARD, true, true,
                Optional.empty(), 500, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE,
                Optional.empty(), 0, 0, Optional.empty());
        TacticalTractorView view = TacticalTractorPresentation.viewOf(report(3, reaching, idle(2, 500)), NOTHING);
        assertEquals("voidcraft.tactical.tractor.state.engaging", view.emitters().get(0).state().text().key());
        assertTrue(view.emitters().get(0).key(TacticalTractorView.KeyKind.RELEASE).enabled());
        assertFalse(view.engaged(), "reaching is not holding: no cue yet");
        assertEquals(3, view.omitted());
        assertEquals(0, view.omittedHolding());

        TacticalTractorView beyond = TacticalTractorPresentation.viewOf(Optional.of(TacticalReadinessProjection
                .unarmed().withTractors(List.of(idle(1, 500), idle(2, 500)), 3, 1)), NOTHING);
        assertTrue(beyond.engaged(), "a beam held by an emitter past T2 still puts the cue on the selector");
        assertEquals(1, beyond.omittedHolding());
    }

    @Test
    @DisplayName("every key the page can build has an English string")
    void everyKeyHasAString() throws IOException {
        JsonObject lang = lang();
        List<ConsoleText> texts = new ArrayList<>();
        List<TractorEmitterReadiness> rows = new ArrayList<>();
        for (TractorMode mode : List.of(TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH)) {
            for (FireTargetRelation relation : List.of(FireTargetRelation.DESIGNATED,
                    FireTargetRelation.OTHER_CONTACT, FireTargetRelation.UNIDENTIFIED)) {
                rows.add(holding(1, mode, relation, 500));
            }
        }
        rows.add(tow(1, TractorMode.TOW, 40, false));
        rows.add(tow(1, TractorMode.DOCK, 7, false));
        rows.add(tow(1, TractorMode.DOCK, 0, true));
        rows.add(withSetting(1, 96));
        rows.add(withSetting(1, 12));
        rows.add(aiming(1, true));
        for (TractorFaultCode fault : TractorFaultCode.values()) {
            rows.add(withFault(fault));
        }
        for (PowerFeed power : PowerFeed.values()) {
            for (ThermalAlarmLevel alarm : ThermalAlarmLevel.values()) {
                rows.add(new TractorEmitterReadiness(1, ComponentGrade.CAPITAL, true, false, Optional.empty(), 100,
                        power, alarm, FireTargetRelation.NONE, Optional.empty(), 0, 0, Optional.empty()));
            }
        }
        for (TargetStatus seat : List.of(DESIGNATED, NOTHING)) {
            for (TractorEmitterReadiness row : rows) {
                TacticalTractorView view = TacticalTractorPresentation.viewOf(report(1, row, idle(2, 1000)), seat);
                texts.add(view.aim().text());
                texts.add(view.emittersEmpty());
                texts.addAll(view.target());
                for (TacticalTractorView.EmitterRow emitter : view.emitters()) {
                    texts.addAll(List.of(emitter.glyph(), emitter.name(), emitter.state().text(),
                            emitter.held().text(), emitter.range().text(), emitter.strain().text(),
                            emitter.strength().text(), emitter.power().text(), emitter.heat().text(),
                            emitter.last().text()));
                    emitter.keys().forEach(key -> texts.add(key.tooltip()));
                }
            }
        }
        texts.add(TacticalTractorPresentation.viewOf(Optional.empty(), NOTHING).emittersEmpty());
        List<String> missing = new ArrayList<>();
        for (ConsoleText text : texts) {
            collectMissing(text, lang, missing);
        }
        for (String literal : List.of("target", "aim.label", "title", "more")) {
            if (!lang.has("voidcraft.tactical.tractor." + literal)) {
                missing.add("voidcraft.tactical.tractor." + literal);
            }
        }
        assertTrue(missing.isEmpty(), "keys with no English string: " + missing);
    }

    private static TractorEmitterReadiness withFault(TractorFaultCode fault) {
        return new TractorEmitterReadiness(1, ComponentGrade.STANDARD, true, false, Optional.empty(), 500,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0, 0,
                Optional.of(fault));
    }

    private static void collectMissing(ConsoleText text, JsonObject lang, List<String> missing) {
        if (!lang.has(text.key()) && !missing.contains(text.key())) {
            missing.add(text.key());
        }
        for (Object arg : text.args()) {
            if (arg instanceof ConsoleText nested) {
                collectMissing(nested, lang, missing);
            }
        }
    }

    private static JsonObject lang() throws IOException {
        try (InputStream stream = TacticalTractorPresentationTest.class
                .getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }
}
