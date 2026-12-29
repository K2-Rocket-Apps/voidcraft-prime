package dev.voidcraft.domain.warp;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's warp drive, as the state machine holds it (ADR-0171 D3). Immutable: every transition makes a new record,
 * and the record is what the save file and the journal hold, so a restart resumes from exactly what was committed.
 *
 * <p>The energy ledger is three counters. {@code charge} is the field now held. {@code served} is every watt-tick the
 * allocator ever served the coils for this request, so a replayed tick can be detected as double counting. {@code
 * spent} is the field the drive spent at ENGAGE, once: it is set when ENGAGING begins and never again for the same
 * request. Heat is millionths of the coils' limit: 1,000,000 is the limit, more is overheating.
 *
 * @param ship the ship
 * @param state where the drive is
 * @param request this warp's number, zero when none was ever armed; a new arm takes the next
 * @param sinceTick the tick the state began
 * @param leg the leg in hand, empty when idle
 * @param chargeWattTicks the field now held
 * @param servedWattTicks every watt-tick served into this request's field
 * @param spentWattTicks the field spent at ENGAGE, zero before it
 * @param heatMicro the coils' heat, millionths of their limit
 * @param confirmed whether the crew confirmed
 * @param transitStartTick the tick transit began, zero before
 * @param transitTicks how long transit lasts, zero before
 * @param reachedPermille how far along the leg's lane (from its {@code from}) the drive got, 0 to 1000
 * @param dropCause why the transit ended early
 * @param refusal what last held or stood down the drive
 * @param lowPowerTicks consecutive ticks the sustain load went short in transit
 * @param interrupted the leg she dropped out of, with {@code startPermille} set to where she dropped, kept for RESUME
 *     and RETURN until another warp begins
 * @param emergency whether this warp attempt runs under the emergency override (ADR-0171 Amendment 5). Scoped to the
 *     attempt: it is set only with a leg in hand and is cleared whenever the attempt ends (stood down, aborted,
 *     vented in spin-up, or placed at its lane point), so it never reaches another route or an ordinary warp
 * @param kind the way her crew chose to go to warp, kept from one warp to the next
 * @param factor the warp factor her crew chose (ADR-0185), 1 to 9, or 0 for her top; kept from one warp to the next.
 *     What she flies is it held to her top ({@link WarpMachine#effectiveFactor})
 * @param coreAtArm the class of the drive core this attempt was armed with (ADR-0185); empty for Warp, for an
 *     emergency warp that fell back to Warp, and for every attempt saved before cores existed (schema 3), which is
 *     why a transit with it empty is never dropped for a core it never had
 * @param bubble ADR-0187: the bubble she broke into and rides as a guest, while her warp lasts; empty for every ship
 *     that did not (a ship that went to warp with others is in their group, not a guest), and for every record saved
 *     before the chase (schema 4). It goes with her warp: a record whose warp is over holds none
 */
public record WarpRecord(ShipKey ship, State state, long request, long sinceTick, Optional<WarpLeg> leg,
        long chargeWattTicks, long servedWattTicks, long spentWattTicks, long heatMicro, boolean confirmed,
        long transitStartTick, long transitTicks, int reachedPermille, DropCause dropCause, Refusal refusal,
        int lowPowerTicks, Optional<WarpLeg> interrupted, boolean emergency, Kind kind, int factor,
        Optional<ComponentGrade> coreAtArm, Optional<Bubble> bubble) {

    /**
     * ADR-0187: the bubble a chaser broke into, as her record keeps it.
     *
     * @param host the ship whose bubble it is: the leader of the group she broke into
     * @param hostRequest the number of his warp she joined, so a later warp of his is never taken for it
     * @param side the side she broke in on
     * @param rank how many guests were on that side before her
     * @param right her place in his group's frame, metres to his right ({@link BubbleSlots}); saved, so neither a
     *     rebuilt hull nor a changed group moves her
     * @param up metres up
     * @param back metres back
     */
    public record Bubble(ShipKey host, long hostRequest, BubbleSlots.Side side, int rank, double right, double up,
            double back) {
        public Bubble {
            Objects.requireNonNull(host, "host");
            Objects.requireNonNull(side, "side");
            if (hostRequest < 1 || rank < 0 || !Double.isFinite(right) || !Double.isFinite(up)
                    || !Double.isFinite(back)) {
                throw new IllegalArgumentException("invalid warp bubble place");
            }
        }
    }

    /** The coils' heat limit, millionths. */
    public static final long HEAT_LIMIT = 1_000_000L;
    /** The most heat recorded (twice the limit). */
    public static final long HEAT_CEILING = 2 * HEAT_LIMIT;

    public WarpRecord {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(leg, "leg");
        Objects.requireNonNull(dropCause, "dropCause");
        Objects.requireNonNull(refusal, "refusal");
        Objects.requireNonNull(interrupted, "interrupted");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(coreAtArm, "coreAtArm");
        Objects.requireNonNull(bubble, "bubble");
        if (factor != 0 && (factor < WarpFactors.MIN || factor > WarpFactors.MAX)) {
            throw new IllegalArgumentException("a warp factor is 0 (her top) or 1 to 9, not " + factor);
        }
        if (request < 0 || sinceTick < 0 || chargeWattTicks < 0 || servedWattTicks < 0 || spentWattTicks < 0
                || heatMicro < 0 || heatMicro > HEAT_CEILING || transitStartTick < 0 || transitTicks < 0
                || reachedPermille < 0 || reachedPermille > 1000 || lowPowerTicks < 0) {
            throw new IllegalArgumentException("invalid warp record for " + ship);
        }
        if (state.busy() && state != State.RECOVERING && state != State.QUARANTINED && leg.isEmpty()) {
            throw new IllegalArgumentException(state + " needs a leg");
        }
        if (chargeWattTicks > servedWattTicks) {
            throw new IllegalArgumentException("the field cannot hold more than was served into it");
        }
        if (emergency && (leg.isEmpty() || state == State.IDLE || state == State.COOLDOWN)) {
            throw new IllegalArgumentException("an emergency override belongs to a warp attempt in hand");
        }
        if (bubble.isPresent() && (leg.isEmpty() || !holdsBubble(state))) {
            throw new IllegalArgumentException("a guest's bubble belongs to a warp in transit");
        }
        if (bubble.isPresent() && bubble.get().host().equals(ship)) {
            throw new IllegalArgumentException("a ship is never her own guest");
        }
    }

    /**
     * @param state a drive's state
     * @return whether a guest in it still rides a bubble: in the lane, leaving it, or being recovered
     */
    static boolean holdsBubble(State state) {
        return state == State.TRANSIT || state == State.DROPPING_OUT || state == State.ARRIVING
                || state == State.RECOVERING || state == State.QUARANTINED;
    }

    /** A record as it was before ADR-0187 (schema 4): no ship a guest. */
    public WarpRecord(ShipKey ship, State state, long request, long sinceTick, Optional<WarpLeg> leg,
            long chargeWattTicks, long servedWattTicks, long spentWattTicks, long heatMicro, boolean confirmed,
            long transitStartTick, long transitTicks, int reachedPermille, DropCause dropCause, Refusal refusal,
            int lowPowerTicks, Optional<WarpLeg> interrupted, boolean emergency, Kind kind, int factor,
            Optional<ComponentGrade> coreAtArm) {
        this(ship, state, request, sinceTick, leg, chargeWattTicks, servedWattTicks, spentWattTicks, heatMicro,
                confirmed, transitStartTick, transitTicks, reachedPermille, dropCause, refusal, lowPowerTicks,
                interrupted, emergency, kind, factor, coreAtArm, Optional.empty());
    }

    /** A record as it was before ADR-0185 (schema 3): her top factor, and no core captured. */
    public WarpRecord(ShipKey ship, State state, long request, long sinceTick, Optional<WarpLeg> leg,
            long chargeWattTicks, long servedWattTicks, long spentWattTicks, long heatMicro, boolean confirmed,
            long transitStartTick, long transitTicks, int reachedPermille, DropCause dropCause, Refusal refusal,
            int lowPowerTicks, Optional<WarpLeg> interrupted, boolean emergency, Kind kind) {
        this(ship, state, request, sinceTick, leg, chargeWattTicks, servedWattTicks, spentWattTicks, heatMicro,
                confirmed, transitStartTick, transitTicks, reachedPermille, dropCause, refusal, lowPowerTicks,
                interrupted, emergency, kind, 0, Optional.empty());
    }

    /** A record of an ordinary warp, as every record was before ADR-0171 Amendment 5. */
    public WarpRecord(ShipKey ship, State state, long request, long sinceTick, Optional<WarpLeg> leg,
            long chargeWattTicks, long servedWattTicks, long spentWattTicks, long heatMicro, boolean confirmed,
            long transitStartTick, long transitTicks, int reachedPermille, DropCause dropCause, Refusal refusal,
            int lowPowerTicks, Optional<WarpLeg> interrupted) {
        this(ship, state, request, sinceTick, leg, chargeWattTicks, servedWattTicks, spentWattTicks, heatMicro,
                confirmed, transitStartTick, transitTicks, reachedPermille, dropCause, refusal, lowPowerTicks,
                interrupted, false, Kind.NORMAL);
    }

    /**
     * @return the way this attempt goes: the crew's choice, except that an emergency warp whose chosen drive had no
     *     working core goes by Warp (ADR-0185; before it, every emergency warp did, and a saved one still does)
     */
    public Kind way() {
        return emergency && coreAtArm.isEmpty() ? Kind.NORMAL : kind;
    }

    /**
     * @param ship a ship
     * @return her drive, never armed
     */
    public static WarpRecord idle(ShipKey ship) {
        return new WarpRecord(ship, State.IDLE, 0, 0, Optional.empty(), 0, 0, 0, 0, false, 0, 0, 0, DropCause.NONE,
                Refusal.NONE, 0, Optional.empty(), false, Kind.NORMAL, 0, Optional.empty(), Optional.empty());
    }

    /** @return a builder starting from this record */
    public Builder edit() {
        return new Builder(this);
    }

    /** A mutable copy the machine edits and builds once per transition. */
    public static final class Builder {
        private final ShipKey ship;
        State state;
        long request;
        long sinceTick;
        Optional<WarpLeg> leg;
        long charge;
        long served;
        long spent;
        long heat;
        boolean confirmed;
        long transitStart;
        long transitTicks;
        int reached;
        DropCause dropCause;
        Refusal refusal;
        int lowPower;
        Optional<WarpLeg> interrupted;
        boolean emergency;
        Kind kind;
        int factor;
        Optional<ComponentGrade> coreAtArm;
        Optional<Bubble> bubble;

        private Builder(WarpRecord r) {
            ship = r.ship;
            state = r.state;
            request = r.request;
            sinceTick = r.sinceTick;
            leg = r.leg;
            charge = r.chargeWattTicks;
            served = r.servedWattTicks;
            spent = r.spentWattTicks;
            heat = r.heatMicro;
            confirmed = r.confirmed;
            transitStart = r.transitStartTick;
            transitTicks = r.transitTicks;
            reached = r.reachedPermille;
            dropCause = r.dropCause;
            refusal = r.refusal;
            lowPower = r.lowPowerTicks;
            interrupted = r.interrupted;
            emergency = r.emergency;
            kind = r.kind;
            factor = r.factor;
            coreAtArm = r.coreAtArm;
            bubble = r.bubble;
        }

        Builder to(State next, long tick) {
            if (next != state) {
                state = next;
                sinceTick = tick;
            }
            return this;
        }

        public WarpRecord build() {
            return new WarpRecord(ship, state, request, sinceTick, leg, charge, served, spent,
                    Math.min(HEAT_CEILING, Math.max(0, heat)), confirmed, transitStart, transitTicks, reached,
                    dropCause, refusal, lowPower, interrupted, emergency, kind, factor, coreAtArm,
                    holdsBubble(state) ? bubble : Optional.empty());
        }
    }
}
