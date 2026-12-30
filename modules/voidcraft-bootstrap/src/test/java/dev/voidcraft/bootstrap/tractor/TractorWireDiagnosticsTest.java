package dev.voidcraft.bootstrap.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What an operator reads in the server log of the emitters' states and the group events, as they are sent. */
class TractorWireDiagnosticsTest {

    private static final BlockCell E1 = new BlockCell(3, 65, -7);

    private final List<String> lines = new ArrayList<>();
    private final TractorWireDiagnostics diagnostics = new TractorWireDiagnostics(true, lines::add);

    private static TractorEmitterSample at(TractorEmitterPhase phase, int ticks, int elapsed) {
        return new TractorEmitterSample(E1, 1, phase, ticks, elapsed, TractorMode.HOLD, 0, 0, 0, 40);
    }

    @Test
    void eachChangeOfPhaseIsOneLineInOrderAndARefreshIsNone() {
        diagnostics.states(12L, List.of(at(TractorEmitterPhase.BOOTING, 36, 0)));
        diagnostics.states(12L, List.of(at(TractorEmitterPhase.BOOTING, 36, 20)));
        diagnostics.states(12L, List.of(at(TractorEmitterPhase.CHARGING, 24, 0)));
        diagnostics.states(12L, List.of(at(TractorEmitterPhase.LATCHING, 28, 0)));
        assertEquals(3, lines.size(), String.join("\n", lines));
        assertTrue(lines.get(0).startsWith("tractor emitter ship=12 cell=3,65,-7 COLD->BOOTING ticks=36"),
                lines.get(0));
        assertTrue(lines.get(1).contains("BOOTING->CHARGING ticks=24"), lines.get(1));
        assertTrue(lines.get(2).contains("CHARGING->LATCHING"), lines.get(2));
    }

    @Test
    void eachGroupEventIsOneLine() {
        diagnostics.cue(new TractorGroupCue(TractorGroupEventKind.RELEASE, 12L, 30L, 1, 900L, Optional.of(E1),
                List.of(), List.of(), TractorMode.RELEASE, 0, 40, 0, Optional.of(TractorFaultCode.PUSHED_CLEAR)));
        assertEquals(List.of("tractor cue RELEASE ship=12 target=30 lead=3,65,-7 mode=RELEASE strain=0/20 heat=40"
                + " ticks=0 reason=PUSHED_CLEAR tick=900"), lines);
    }
}
