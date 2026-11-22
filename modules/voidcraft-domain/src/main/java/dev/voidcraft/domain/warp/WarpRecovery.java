package dev.voidcraft.domain.warp;

import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Objects;
import java.util.Optional;

/**
 * What a restart does with a warp it finds in the journal (Issue #43, ADR-0171 D5). Pure: the saved record and journal,
 * and where the engine holds the hull now, in; a decision out. Every decision is from observation: a move whose intent
 * was durable is never entered again blindly, only when the hull is seen not to have moved, and a hull is never made
 * or unmade here. A hull whose place cannot be proved is quarantined: nothing about her warp acts until an operator
 * releases her.
 */
public final class WarpRecovery {

    private WarpRecovery() {
    }

    /** Where the engine holds the hull now, as the runtime classifies her anchor. */
    public enum Seen {
        /** Not loaded or not found yet: wait. */
        UNKNOWN,
        /** Within reach of the journal's target. */
        AT_TARGET,
        /** In her own corridor slot. */
        IN_SLOT,
        /** In open space, away from both. */
        ELSEWHERE,
        /** The engine has no such ship at all. */
        GONE
    }

    /** What recovery does. */
    public enum Action {
        /** Nothing to recover. */
        NOTHING,
        /** Not observed yet: ask again next tick. */
        WAIT,
        /** Continue the transit from the journal's start tick: she is in her slot. */
        RESUME_TRANSIT,
        /** The corridor move never happened: she is still where she was; the spun-up field is vented. */
        CANCEL_ENGAGE,
        /** The placement never happened: she is still in her slot; place her again, now that it is observed. */
        PLACE_AGAIN,
        /** The move happened: finish it as the runtime's report would have. */
        COMPLETE,
        /** She is in open space somewhere: settle her warp as a drop-out where she is. */
        SETTLE_WHERE_SHE_IS,
        /** Her place cannot be proved, or she is gone: hold her warp and tell the operator. */
        QUARANTINE
    }

    /**
     * A decision.
     *
     * @param action what to do
     * @param cause the drop cause to record, when the warp ends here
     * @param reason a sentence for the log and the operator
     */
    public record Decision(Action action, DropCause cause, String reason) {
        public Decision {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(cause, "cause");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * @param record the saved drive
     * @param journal the saved journal
     * @param seen where the engine holds her now
     * @return what to do
     */
    public static Decision decide(WarpRecord record, Optional<WarpJournal> journal, Seen seen) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(journal, "journal");
        Objects.requireNonNull(seen, "seen");
        WarpJournal.Stage stage = journal.map(WarpJournal::stage).orElse(WarpJournal.Stage.NONE);
        if (!record.state().inWarp() && stage == WarpJournal.Stage.NONE) {
            return new Decision(Action.NOTHING, DropCause.NONE, "no warp in hand");
        }
        if (seen == Seen.UNKNOWN) {
            return new Decision(Action.WAIT, DropCause.NONE, "waiting to see where the engine holds her");
        }
        if (seen == Seen.GONE) {
            return new Decision(Action.QUARANTINE, DropCause.RECOVERY,
                    "the engine has no such ship; her warp is held for the operator");
        }
        return switch (stage) {
            case CORRIDOR_INTENT -> switch (seen) {
                case IN_SLOT, AT_TARGET -> new Decision(Action.RESUME_TRANSIT, DropCause.NONE,
                        "the corridor move happened before the crash; transit continues");
                default -> new Decision(Action.CANCEL_ENGAGE, DropCause.RECOVERY,
                        "the corridor move never happened; she is where she was and the field vented");
            };
            case IN_CORRIDOR -> switch (seen) {
                case IN_SLOT, AT_TARGET -> record.state() == State.DROPPING_OUT || record.state() == State.ARRIVING
                        ? new Decision(Action.PLACE_AGAIN, DropCause.NONE,
                                "she was leaving the corridor and no placement was journalled; it is made now")
                        : new Decision(Action.RESUME_TRANSIT, DropCause.NONE,
                                "she is in her corridor slot; transit continues");
                default -> new Decision(Action.SETTLE_WHERE_SHE_IS, DropCause.RECOVERY,
                        "she was journalled in the corridor but is in open space; her warp ends where she is");
            };
            case PLACE_INTENT -> switch (seen) {
                case AT_TARGET -> new Decision(Action.COMPLETE, DropCause.NONE,
                        "the placement happened before the crash; it is finished");
                case IN_SLOT -> new Decision(Action.PLACE_AGAIN, DropCause.NONE,
                        "she is still in her slot, so the placement never happened; it is made now");
                default -> new Decision(Action.SETTLE_WHERE_SHE_IS, DropCause.RECOVERY,
                        "she is in open space away from her target; her warp ends where she is");
            };
            case NONE -> record.state() == State.ENGAGING
                    ? new Decision(Action.CANCEL_ENGAGE, DropCause.RECOVERY,
                            "she was spinning up and no move was journalled; the field vented")
                    : new Decision(Action.QUARANTINE, DropCause.RECOVERY,
                            "her drive was " + record.state().word() + " with no move journalled");
        };
    }
}
