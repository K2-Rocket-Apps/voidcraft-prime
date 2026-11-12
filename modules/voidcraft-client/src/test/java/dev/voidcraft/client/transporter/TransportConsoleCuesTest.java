package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TransportConsoleCuesTest {

    private static TransporterConsoleView view(Optional<TransportStage> stage, int source, int destination) {
        return view(stage, source, destination, Optional.empty());
    }

    private static TransporterConsoleView view(Optional<TransportStage> stage, int source, int destination,
            Optional<TransportFaultCode> fault) {
        List<TransporterConsoleView.Pad> pads = List.of(new TransporterConsoleView.Pad(10, 0, 0, 0, true, 1, true),
                new TransporterConsoleView.Pad(11, 4, 0, 0, true, 0, true));
        return new TransporterConsoleView(true, 3, ComponentGrade.STANDARD, true, false, stage, -1, 500, 0,
                ThermalAlarmLevel.NOMINAL, 0, -1, 0, source, destination, pads, fault, 0, 0, -1, 0, 4, 0,
                List.of(), List.of(), -1);
    }

    @Test
    void aSelectionALockAndACancelBeforeEnergizeEachHaveTheirCue() {
        TransporterConsoleView idle = view(Optional.empty(), -1, -1);
        TransporterConsoleView chosen = view(Optional.of(TransportStage.LOCKING), 0, 1);
        TransporterConsoleView locked = view(Optional.of(TransportStage.LOCKED), 0, 1);
        TransporterConsoleView cancelled = view(Optional.of(TransportStage.CANCELLED), 0, 1);
        assertEquals(List.of(CombatCue.TRANSPORTER_TARGET_SELECT),
                TransportConsoleCues.between(Optional.of(idle), chosen));
        assertEquals(List.of(CombatCue.TRANSPORTER_LOCK_ACQUIRED),
                TransportConsoleCues.between(Optional.of(chosen), locked));
        assertEquals(List.of(), TransportConsoleCues.between(Optional.of(locked), locked), "no change, no cue");
        assertEquals(List.of(CombatCue.TRANSPORTER_ABORT),
                TransportConsoleCues.between(Optional.of(locked), cancelled));
    }

    @Test
    void anEnergizedCancelAndTheFirstViewAreLeftToTheirOwnSounds() {
        TransporterConsoleView energizing = view(Optional.of(TransportStage.ENERGIZING), 0, 1);
        TransporterConsoleView cancelled = view(Optional.of(TransportStage.CANCELLED), 0, 1);
        assertEquals(List.of(), TransportConsoleCues.between(Optional.of(energizing), cancelled),
                "the cycle's ABORT plays at the pads");
        assertEquals(List.of(), TransportConsoleCues.between(Optional.empty(), energizing));
        assertEquals(List.of(), TransportConsoleCues.between(Optional.of(TransporterConsoleView.UNBOUND),
                energizing));
    }

    @Test
    void anInhibitorsRefusalIsHeardOnceByTheOperator() {
        TransporterConsoleView idle = view(Optional.empty(), 0, 1);
        TransporterConsoleView refused = view(Optional.empty(), 0, 1,
                Optional.of(TransportFaultCode.INHIBITED_DESTINATION));
        assertEquals(List.of(CombatCue.TRANSPORTER_INHIBITOR_BLOCKED),
                TransportConsoleCues.between(Optional.of(idle), refused));
        assertEquals(List.of(), TransportConsoleCues.between(Optional.of(refused), refused), "once, not every view");
        assertEquals(List.of(), TransportConsoleCues.between(Optional.of(idle), view(Optional.empty(), 0, 1,
                Optional.of(TransportFaultCode.OUT_OF_RANGE))), "another refusal has no inhibitor cue");
    }
}
