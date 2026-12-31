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
        QUARANTINE,
        /**
         * ADR-0187: the join's move happened: she is at her place in the bubble she caught. Her record takes the
         * journal's bubble and her transit goes on in his slot as his guest; nothing is moved. Appended.
         */
        JOINED
    }

    /** ADR-0187: what becomes of a guest, from her host's record; the same rule live and after a restart. */
    public enum Fate {
        /** His place is still being observed after a restart: ask again next tick. */
        WAIT,
        /** He is in transit on the warp she joined: she rides on in his bubble. */
        STAY,
        /** He arrived, or is arriving: she comes out at the end of the lane at her place beside him. */
        ARRIVE,
        /** His bubble is gone: she drops out, alone, at {@link GuestFate#permille()}. */
        DROP_OUT
    }

    /**
     * A guest's fate.
     *
     * @param fate what becomes of her
     * @param permille where along the lane she comes out: 1000 to arrive, where he dropped, or where she is
     * @param reason a sentence for the log
     */
    public record GuestFate(Fate fate, int permille, String reason) {
        public GuestFate {
            Objects.requireNonNull(fate, "fate");
            Objects.requireNonNull(reason, "reason");
            if (permille < 0 || permille > 1000) {
                throw new IllegalArgumentException("a fate is on her lane");
            }
        }
    }

    /**
     * ADR-0187: what becomes of a guest, from her host's record. One move for her at most (her own placement, observed
     * as every placement is), none for anyone else. Used live and after a restart, so the two never disagree.
     *
     * <p>She drops out with him where he dropped. She drops out where she is (his last place, by the re-basing that
     * timed her to him) when he is gone, held for an operator, or on another warp, since how the one she joined ended
     * is then not known; she is never held because he is.
     *
     * @param bubble the bubble she rides
     * @param host his record, when the runtime holds one
     * @param ownReached where she is along the lane, permille
     * @return what becomes of her
     */
    public static GuestFate guest(WarpRecord.Bubble bubble, Optional<WarpRecord> host, int ownReached) {
        Objects.requireNonNull(bubble, "bubble");
        Objects.requireNonNull(host, "host");
        int here = Math.max(0, Math.min(1000, ownReached));
        if (host.isEmpty()) {
            return new GuestFate(Fate.DROP_OUT, here, "her host is gone; she drops out where she is");
        }
        WarpRecord his = host.get();
        if (his.request() != bubble.hostRequest()) {
            return new GuestFate(Fate.DROP_OUT, here, "the warp of his she joined is over; she drops out where she is");
        }
        return switch (his.state()) {
            case RECOVERING -> new GuestFate(Fate.WAIT, here, "her host's place is still being observed");
            case TRANSIT -> new GuestFate(Fate.STAY, here, "her host is in transit; she rides on in his bubble");
            case ARRIVING -> new GuestFate(Fate.ARRIVE, 1000, "her host is arriving; she comes out beside him");
            case DROPPING_OUT -> new GuestFate(Fate.DROP_OUT, his.reachedPermille(),
                    "her host dropped out; she drops out with him");
            case QUARANTINED -> new GuestFate(Fate.DROP_OUT, here,
                    "her host is held for an operator; she drops out where she is");
            case COOLDOWN, IDLE -> his.reachedPermille() >= 1000
                    ? new GuestFate(Fate.ARRIVE, 1000, "her host arrived; she comes out beside him")
                    : new GuestFate(Fate.DROP_OUT, his.reachedPermille(),
                            "her host dropped out; she drops out where he did");
            case VALIDATING, CHARGING, READY, ENGAGING -> new GuestFate(Fate.DROP_OUT, here,
                    "her host is not in the lane; she drops out where she is");
        };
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
     * Where a loaded hull is, against her journal: at the move's target, in her slot, or elsewhere. A placement's or a
     * join's target is the far end of the move, so being there is {@link Seen#AT_TARGET}; for the corridor stages the
     * target is her place in her slot, so being there is {@link Seen#IN_SLOT}. A join's two ends are corridor places
     * a slot apart (20 km), so they are never both within {@code metres}.
     *
     * @param journal her journal
     * @param at where the engine holds her anchor
     * @param slotPoint each slot's centre
     * @param metres how near counts as there
     * @return where she is seen
     */
    public static Seen seen(WarpJournal journal, dev.voidcraft.model.space.WorldPoint at,
            java.util.function.IntFunction<dev.voidcraft.model.space.WorldPoint> slotPoint, double metres) {
        Objects.requireNonNull(journal, "journal");
        Objects.requireNonNull(at, "at");
        if (journal.target().isPresent() && distance(at, journal.target().get()) <= metres) {
            return journal.stage() == WarpJournal.Stage.PLACE_INTENT || journal.stage() == WarpJournal.Stage.JOIN_INTENT
                    ? Seen.AT_TARGET : Seen.IN_SLOT;
        }
        if (journal.slot() >= 0 && distance(at, slotPoint.apply(journal.slot())) <= metres) {
            return Seen.IN_SLOT;
        }
        return Seen.ELSEWHERE;
    }

    private static double distance(dev.voidcraft.model.space.WorldPoint a, dev.voidcraft.model.space.WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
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
            case JOIN_INTENT -> switch (seen) {
                case AT_TARGET -> new Decision(Action.JOINED, DropCause.NONE,
                        "the join happened before the crash; she rides on in the bubble she caught");
                case IN_SLOT -> new Decision(Action.RESUME_TRANSIT, DropCause.NONE,
                        "the join never happened; she is in her own slot and her transit continues");
                default -> new Decision(Action.SETTLE_WHERE_SHE_IS, DropCause.RECOVERY,
                        "she was joining a bubble but is in open space; her warp ends where she is");
            };
            case NONE -> record.state() == State.ENGAGING
                    ? new Decision(Action.CANCEL_ENGAGE, DropCause.RECOVERY,
                            "she was spinning up and no move was journalled; the field vented")
                    : new Decision(Action.QUARANTINE, DropCause.RECOVERY,
                            "her drive was " + record.state().word() + " with no move journalled");
        };
    }
}
