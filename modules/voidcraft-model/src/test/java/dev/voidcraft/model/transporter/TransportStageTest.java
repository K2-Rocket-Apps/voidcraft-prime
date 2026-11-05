package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The operation stage table of {@link TransportStage} (ADR-0152 D2, plan section 4.4). */
class TransportStageTest {

    @Test
    @DisplayName("the only legal transitions are the ADR-0152 table, and every other pair is refused")
    void transitionTableIsExact() {
        Set<String> legal = Set.of(
                "TARGETING>LOCKING", "TARGETING>CANCELLED",
                "LOCKING>LOCKED", "LOCKING>CANCELLED",
                "LOCKED>LOCKING", "LOCKED>ENERGIZING", "LOCKED>CANCELLED",
                "ENERGIZING>DEMATERIALIZING", "ENERGIZING>CANCELLED",
                "DEMATERIALIZING>COMMIT", "DEMATERIALIZING>CANCELLED",
                "COMMIT>MATERIALIZING", "MATERIALIZING>COMPLETING", "COMPLETING>COMPLETED");
        int checked = 0;
        for (TransportStage from : TransportStage.values()) {
            for (TransportStage to : TransportStage.values()) {
                assertEquals(legal.contains(from + ">" + to), from.canAdvanceTo(to), from + " -> " + to);
                checked++;
            }
        }
        assertEquals(TransportStage.values().length * TransportStage.values().length, checked);
    }

    @Test
    @DisplayName("no stage at or after the commit can be cancelled")
    void cancelOnlyBeforeCommit() {
        for (TransportStage stage : TransportStage.values()) {
            assertEquals(stage.isBeforeCommit(), stage.canAdvanceTo(TransportStage.CANCELLED), stage.name());
        }
        assertEquals(EnumSet.of(TransportStage.TARGETING, TransportStage.LOCKING, TransportStage.LOCKED,
                TransportStage.ENERGIZING, TransportStage.DEMATERIALIZING),
                EnumSet.copyOf(java.util.Arrays.stream(TransportStage.values())
                        .filter(TransportStage::isBeforeCommit).toList()));
    }

    @Test
    @DisplayName("terminal stages lead nowhere")
    void terminalStagesAreFinal() {
        for (TransportStage terminal : new TransportStage[] {TransportStage.CANCELLED, TransportStage.COMPLETED}) {
            assertTrue(terminal.isTerminal());
            for (TransportStage to : TransportStage.values()) {
                assertFalse(terminal.canAdvanceTo(to));
            }
        }
    }
}
