package dev.voidcraft.client.transporter;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The cues a Transporter Operations console plays its seat as the server's view of the installation changes (ADR-0152
 * Amendment 5): a selection changed, a lock was made, an operation that never energized was cancelled. Opening the
 * console plays {@link CombatCue#TRANSPORTER_CONSOLE_ACTIVATE}; an energized operation's sounds come from its cycle
 * events at the pads, not from here, so nothing is played twice. A new refusal by an inhibitor plays
 * {@link CombatCue#TRANSPORTER_INHIBITOR_BLOCKED}, for the operator only (plan section 15.1).
 */
public final class TransportConsoleCues {

    private static final Set<TransportStage> BEFORE_ENERGIZE = EnumSet.of(TransportStage.TARGETING,
            TransportStage.LOCKING, TransportStage.LOCKED);

    private TransportConsoleCues() {
    }

    private static boolean inhibited(TransportFaultCode fault) {
        return fault == TransportFaultCode.INHIBITED_DESTINATION || fault == TransportFaultCode.INHIBITED_SOURCE;
    }

    /**
     * @param before the last view drawn, empty before the first
     * @param after the view now
     * @return the cues to play, in order
     */
    public static List<CombatCue> between(Optional<TransporterConsoleView> before, TransporterConsoleView after) {
        List<CombatCue> cues = new ArrayList<>();
        if (before.isEmpty() || !before.get().bound() || !after.bound() || before.get().core() != after.core()) {
            return cues;
        }
        TransporterConsoleView was = before.get();
        if (was.source() != after.source() || was.destination() != after.destination()
                || was.target() != after.target() || was.targetPad() != after.targetPad()) {
            cues.add(CombatCue.TRANSPORTER_TARGET_SELECT);
        }
        Optional<TransportStage> from = was.stage();
        Optional<TransportStage> to = after.stage();
        if (to.equals(Optional.of(TransportStage.LOCKED)) && !from.equals(to)) {
            cues.add(CombatCue.TRANSPORTER_LOCK_ACQUIRED);
        }
        if (to.equals(Optional.of(TransportStage.CANCELLED)) && from.isPresent()
                && BEFORE_ENERGIZE.contains(from.get())) {
            cues.add(CombatCue.TRANSPORTER_ABORT);
        }
        if (after.lastFault().filter(TransportConsoleCues::inhibited).isPresent()
                && !after.lastFault().equals(was.lastFault())) {
            cues.add(CombatCue.TRANSPORTER_INHIBITOR_BLOCKED);
        }
        return cues;
    }
}
