package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The owner's playtest: the console says where the operator is in a transport and the next key, from its view. */
class TransporterWorkflowTest {

    private static final TransporterConsoleView.ShieldPath OPEN = TransporterConsoleView.ShieldPath.NONE;
    private static final TransporterConsoleView.ShieldPath SHUT = new TransporterConsoleView.ShieldPath(0, true, 1,
            false, true);
    private static final List<TransporterConsoleView.Pad> PADS = List.of(
            new TransporterConsoleView.Pad(10, 0, 0, 0, true, 1, true),
            new TransporterConsoleView.Pad(11, 4, 0, 0, true, 0, true));
    private static final TransporterConsoleView.ShipRow OWN = row(TransporterConsoleView.Relation.OWN,
            Optional.empty());

    private static TransporterConsoleView.ShipRow row(TransporterConsoleView.Relation relation,
            Optional<TransportFaultCode> unavailable) {
        return new TransporterConsoleView.ShipRow(relation == TransporterConsoleView.Relation.OWN ? -1 : 180, 0,
                relation == TransporterConsoleView.Relation.OWN ? -1 : 110, -1, 0, relation, false, unavailable);
    }

    private static TransporterConsoleView view(Optional<TransportStage> stage, int countdown, int lock,
            int destination, long target, int targetPads, int marker, TransporterConsoleView.ShieldPath path,
            List<TransporterConsoleView.ShipRow> ships) {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        return new TransporterConsoleView(true, 5, base.grade(), true, false, stage, 0, 0, 0, base.alarm(), 0,
                countdown, lock, 0, destination, PADS, Optional.empty(), 0, target, 0, targetPads, 0, 0,
                List.of(), List.of(), marker, base.scan(), List.of(), List.of(), base.involuntary(), List.of(), false,
                path, Optional.empty(), base.deployment(), base.stations(), List.of(), ships);
    }

    private static String hint(TransporterConsoleView view) {
        TransporterWorkflow.Guide guide = TransporterWorkflow.of(view);
        return guide.step().map(Enum::name).orElse("-") + " " + guide.hint().substring(guide.hint().lastIndexOf('.')
                + 1);
    }

    @Test
    @DisplayName("from nothing held to beaming, each step and its next key")
    void eachStep() {
        Optional<TransportStage> idle = Optional.empty();
        assertEquals("SELECT detect", hint(view(idle, -1, 0, -1, 0, 0, -1, OPEN, List.of(OWN))),
                "no other ship held: her sensors must find one");
        assertEquals("SELECT select_none", hint(view(idle, -1, 0, -1, 0, 0, -1, OPEN, List.of(OWN,
                row(TransporterConsoleView.Relation.FRIENDLY, Optional.of(TransportFaultCode.OUT_OF_RANGE))))));
        assertEquals("SELECT select", hint(view(idle, -1, 0, -1, 0, 0, -1, OPEN, List.of(OWN,
                row(TransporterConsoleView.Relation.FRIENDLY, Optional.empty())))));
        Optional<TransportStage> targeting = Optional.of(TransportStage.TARGETING);
        assertEquals("CHOOSE choose", hint(view(targeting, -1, 0, -1, 2, 0, -1, OPEN, List.of(OWN))),
                "a padless ship with no landing site chosen yet");
        assertEquals("LOCK lock", hint(view(targeting, -1, 0, -1, 2, 2, -1, OPEN, List.of(OWN))), "her pad");
        assertEquals("LOCK lock", hint(view(targeting, -1, 0, -1, 2, 0, 7, OPEN, List.of(OWN))), "a landing site");
        assertEquals("LOCK lock", hint(view(targeting, -1, 0, 1, 0, 0, -1, OPEN, List.of(OWN))), "a pad of hers");
        assertEquals("LOCK lock_window", hint(view(targeting, -1, 0, -1, 2, 2, -1, SHUT, List.of(OWN))),
                "a shut face is named before LOCK");
        Optional<TransportStage> locking = Optional.of(TransportStage.LOCKING);
        assertEquals("LOCK locking", hint(view(locking, -1, 800, -1, 2, 2, -1, OPEN, List.of(OWN))));
        assertEquals("LOCK lock_short", hint(view(locking, -1, 530, -1, 2, 2, -1, OPEN, List.of(OWN))));
        Optional<TransportStage> locked = Optional.of(TransportStage.LOCKED);
        assertEquals("ENERGIZE energize", hint(view(locked, -1, 930, -1, 2, 2, -1, OPEN, List.of(OWN))));
        assertEquals("ENERGIZE window", hint(view(locked, -1, 930, -1, 2, 2, -1, SHUT, List.of(OWN))),
                "the shut face is named before ENERGIZE, not after the countdown");
        TransporterWorkflow.Guide countdown = TransporterWorkflow.of(view(locked, 61, 930, -1, 2, 2, -1, OPEN,
                List.of(OWN)));
        assertEquals("ENERGIZE countdown", hint(view(locked, 61, 930, -1, 2, 2, -1, OPEN, List.of(OWN))));
        assertEquals(List.of(4), countdown.args(), "61 ticks round up to 4 s");
        for (TransportStage beaming : List.of(TransportStage.ENERGIZING, TransportStage.DEMATERIALIZING,
                TransportStage.COMMIT, TransportStage.MATERIALIZING, TransportStage.COMPLETING)) {
            assertEquals("BEAM beam", hint(view(Optional.of(beaming), -1, 930, -1, 2, 2, -1, OPEN, List.of(OWN))));
        }
    }

    @Test
    @DisplayName("offline or on standby there is no step, only why")
    void cannotTransport() {
        assertEquals("- offline", hint(TransporterConsoleView.UNBOUND));
        TransporterConsoleView base = view(Optional.empty(), -1, 0, -1, 0, 0, -1, OPEN, List.of(OWN));
        TransporterConsoleView standby = new TransporterConsoleView(true, 5, base.grade(), true, true, base.stage(),
                0, 0, 0, base.alarm(), 0, -1, 0, 0, -1, PADS, Optional.empty(), 0, 0, 0, 0, 0, 0, List.of(),
                List.of(), -1, base.scan(), List.of(), List.of(), base.involuntary(), List.of(), false, OPEN,
                Optional.empty(), base.deployment(), base.stations(), List.of(), List.of(OWN));
        assertEquals("- standby", hint(standby));
        assertEquals(1, TransporterWorkflow.Step.SELECT.number());
        assertEquals(5, TransporterWorkflow.Step.BEAM.number());
    }
}
