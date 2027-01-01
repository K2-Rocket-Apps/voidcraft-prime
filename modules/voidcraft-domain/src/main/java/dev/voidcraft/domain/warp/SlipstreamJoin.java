package dev.voidcraft.domain.warp;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * ADR-0187: a chaser's join, from her own corridor slot into her place in the bubble she caught, as the journal and
 * her record carry it. The runtime journals {@link #intent} and waits for it on disk, moves her by one fenced native
 * call, and then saves {@link #joined} with {@link #boarded}. After a crash anywhere between, {@link #recover} finishes
 * from where the engine is seen to hold her ({@link WarpRecovery#seen}, {@link WarpRecovery#decide}) and never moves
 * her: the move is made at most once.
 *
 * <p>Pure.
 */
public final class SlipstreamJoin {

    private SlipstreamJoin() {
    }

    /**
     * @param own her journal in her own slot, in transit
     * @param bubble the bubble the move puts her in
     * @param place her place in the host's slot
     * @return the entry naming the move, durable before it: her own slot, the place, the bubble, one move more
     * @throws IllegalStateException when she is not in her own slot, which is the only place a join starts from
     */
    public static WarpJournal intent(WarpJournal own, WarpRecord.Bubble bubble, WorldPoint place) {
        Objects.requireNonNull(own, "own");
        if (own.stage() != WarpJournal.Stage.IN_CORRIDOR) {
            throw new IllegalStateException("a join starts in her own corridor slot, not at " + own.stage());
        }
        return new WarpJournal(own.ship(), own.request(), WarpJournal.Stage.JOIN_INTENT, own.slot(),
                Optional.of(Objects.requireNonNull(place, "place")), own.moveGeneration() + 1,
                Optional.of(Objects.requireNonNull(bubble, "bubble")));
    }

    /**
     * @param intent the join's entry
     * @param hostSlot the host's corridor slot
     * @return the entry once the move has been made: in the host's slot at her place, as a formation ship is
     */
    public static WarpJournal joined(WarpJournal intent, int hostSlot) {
        return new WarpJournal(intent.ship(), intent.request(), WarpJournal.Stage.IN_CORRIDOR, hostSlot,
                intent.target(), intent.moveGeneration());
    }

    /**
     * @param intent the join's entry
     * @param ownSlotPoint her own slot's centre
     * @return the entry when the move was never made: in her own slot, as before
     */
    public static WarpJournal stayed(WarpJournal intent, WorldPoint ownSlotPoint) {
        return new WarpJournal(intent.ship(), intent.request(), WarpJournal.Stage.IN_CORRIDOR, intent.slot(),
                Optional.of(Objects.requireNonNull(ownSlotPoint, "ownSlotPoint")),
                Math.max(0, intent.moveGeneration() - 1));
    }

    /**
     * A guest in her host's bubble is where he is on his lane, and comes out when he does. Her leg is rebased at his
     * place on this tick and her transit restarts now, ending on {@code endTick}. A guest held for her group's
     * break-in may have passed him by a few permille in that time; inside his bubble she is at his place.
     *
     * @param guest her drive, in transit
     * @param bubble the bubble she is in
     * @param atPermille his place on the lane on this tick
     * @param endTick the tick her transit is to end on: his end and her beat after it
     * @param tick the server tick
     * @return her drive as a guest
     * @throws IllegalStateException when she is not in transit
     */
    public static WarpRecord boarded(WarpRecord guest, WarpRecord.Bubble bubble, int atPermille, long endTick,
            long tick) {
        Objects.requireNonNull(guest, "guest");
        if (guest.state() != dev.voidcraft.model.warp.Warp.State.TRANSIT || guest.leg().isEmpty()) {
            throw new IllegalStateException("only a ship in transit boards a bubble, not one " + guest.state());
        }
        int at = Math.max(0, Math.min(999, atPermille));
        WarpLeg leg = guest.leg().get();
        WarpRecord.Builder b = guest.edit();
        b.leg = Optional.of(new WarpLeg(leg.lane(), leg.from(), leg.to(), leg.routeDigest(), leg.distanceMetres(), at,
                leg.fromName(), leg.toName()));
        b.transitStart = tick;
        b.transitTicks = Math.max(1, endTick - tick);
        b.reached = at;
        b.bubble = Optional.of(Objects.requireNonNull(bubble, "bubble"));
        return b.build();
    }

    /**
     * @param guest her drive
     * @param bubble the bubble she is in
     * @return her drive holding it, its timing unchanged: she is rebased when she is taken into her host's group
     */
    public static WarpRecord adopted(WarpRecord guest, WarpRecord.Bubble bubble) {
        WarpRecord.Builder b = guest.edit();
        b.bubble = Optional.of(Objects.requireNonNull(bubble, "bubble"));
        return b.build();
    }

    /**
     * ADR-0187 D1: a guest whose host left the bubble to break into another's, and who now leads the ships left in it:
     * no guest of anyone, on her own transit as it was timed.
     *
     * @param guest her drive
     * @return her drive holding no bubble, its timing unchanged
     */
    public static WarpRecord unboarded(WarpRecord guest) {
        WarpRecord.Builder b = guest.edit();
        b.bubble = Optional.empty();
        return b.build();
    }

    /**
     * Her record and journal once recovery has acted on a join.
     *
     * @param record her drive
     * @param journal her journal
     */
    public record Recovered(WarpRecord record, WarpJournal journal) {
        public Recovered {
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(journal, "journal");
        }
    }

    /**
     * @param record her drive as saved
     * @param journal her journal as saved
     * @param action what recovery decided from where she is seen
     * @param slotPoint each slot's centre
     * @param hostSlot the slot her join's target lies in
     * @return for a join in hand that recovery finished without a move: {@link WarpRecovery.Action#JOINED}, she is
     *     the bubble's guest in the host's slot, and her transit is rebased when she is taken into his group;
     *     {@link WarpRecovery.Action#RESUME_TRANSIT}, she is in her own slot and nothing else changed. Empty for every
     *     other case, which ends as any warp does
     */
    public static Optional<Recovered> recover(WarpRecord record, WarpJournal journal, WarpRecovery.Action action,
            IntFunction<WorldPoint> slotPoint, int hostSlot) {
        if (journal.stage() != WarpJournal.Stage.JOIN_INTENT) {
            return Optional.empty();
        }
        return switch (action) {
            case JOINED -> Optional.of(new Recovered(adopted(record, journal.joining().orElseThrow()),
                    joined(journal, hostSlot)));
            case RESUME_TRANSIT -> Optional.of(new Recovered(record, stayed(journal,
                    slotPoint.apply(journal.slot()))));
            default -> Optional.empty();
        };
    }

    /**
     * ADR-0187 C5: how a guest's ride ends, from her host's record by {@link WarpRecovery#guest}, the one rule used
     * live and after a restart. While he rides on, while he is still being observed, and when he arrives (her own
     * transit, timed to his end plus her beat, then carries her out beside him), nothing is done here. Otherwise she
     * drops out alone, by her own placement: where he dropped, or where she is.
     *
     * @param machine the warp machine
     * @param guest her drive
     * @param host his record, when the runtime holds one
     * @param tick the server tick
     * @return her drop-out, or empty when nothing ends now (or she is no guest in transit)
     */
    public static Optional<WarpMachine.Step> ending(WarpMachine machine, WarpRecord guest, Optional<WarpRecord> host,
            long tick) {
        Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(guest, "guest");
        Objects.requireNonNull(host, "host");
        if (guest.state() != State.TRANSIT || guest.bubble().isEmpty()) {
            return Optional.empty();
        }
        WarpRecovery.GuestFate fate = WarpRecovery.guest(guest.bubble().get(), host,
                WarpMachine.reachedAt(guest, tick));
        if (fate.fate() != WarpRecovery.Fate.DROP_OUT) {
            return Optional.empty();
        }
        return Optional.of(machine.hostDropped(guest, fate.permille(), tick));
    }
}
