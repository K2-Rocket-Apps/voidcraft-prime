package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/**
 * ADR-0187: the decisions {@link WarpRuntime}'s chase makes, out of the runtime so that each can be run in a test: what
 * a SLIPSTREAM order does ({@link #order}), who of a tear comes into a bubble and where ({@link Room}), each hull's
 * blocks once a warp ({@link BlockCounts}), whether a join held for its tear is still made ({@link #stillJoinable}),
 * whether a guest is taken in and how her group is timed ({@link #boardable}, {@link #timeByHost}), who a formation
 * leader's guests ride with when she breaks away ({@link #rehosted}), and whose crews are told each cue
 * ({@link #breachCrews}, {@link #alarmed}, {@link #endingCrews}). The runtime gathers the facts from the engine and
 * carries out what is decided; nothing here touches either.
 *
 * <p>Pure; the server thread's.
 */
final class WarpChaseRules {

    private WarpChaseRules() {
    }

    // ------------------------------------------------------------------------------------------------- the order

    /** How a ship at rest is first armed for the lane she is to chase in. */
    enum Arm {
        /** She is in warp already, or refused: nothing is armed. */
        NONE,
        /** A forming field's: INTERCEPT's route to its lane's end. */
        INTERCEPT,
        /** A departed wake's: a route to its lane's end. */
        LANE_END
    }

    /**
     * What an order comes to.
     *
     * @param refusal why it is refused, or {@link Refusal#NONE}: then she pursues once she is armed, if she must be
     * @param arm how she is armed first
     */
    record Order(Refusal refusal, Arm arm) {
        Order {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(arm, "arm");
        }
    }

    /**
     * What an order is decided on.
     *
     * @param enabled whether warp and the chase are switched on
     * @param recovering whether her warp is being observed after a restart
     * @param self she who gives it
     * @param chased the ship the handle names in her crew's own picture, when it names one
     * @param chasedBusy whether that ship's drive is busy
     * @param field whether the handle is a forming field's, not a wake's
     * @param laneRead whether that field's lane is read
     * @param inBubble whether she is a guest in a bubble already
     * @param joining whether her move into a bubble is held for its tear or under way
     * @param state her drive's state
     */
    record OrderFacts(boolean enabled, boolean recovering, ShipKey self, Optional<ShipKey> chased, boolean chasedBusy,
            boolean field, boolean laneRead, boolean inBubble, boolean joining, State state) {
        OrderFacts {
            Objects.requireNonNull(self, "self");
            Objects.requireNonNull(chased, "chased");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * ADR-0187 D2: SLIPSTREAM, refused by name in the order the runtime has always checked them.
     *
     * @param f what it is decided on
     * @return what it comes to
     */
    static Order order(OrderFacts f) {
        if (!f.enabled()) {
            return refused(Refusal.DISABLED);
        }
        if (f.recovering()) {
            return refused(Refusal.UNAVAILABLE);
        }
        if (f.chased().isEmpty() || f.chased().get().equals(f.self()) || !f.chasedBusy()) {
            return refused(Refusal.NO_WARP_READING);
        }
        if (f.field() && !f.laneRead()) {
            return refused(Refusal.LANE_NOT_READ);
        }
        if (f.inBubble()) {
            return refused(Refusal.BUSY);
        }
        if (f.joining()) {
            // Her join is journalled and would still be made on its tear, with a new pursuit marked in a bubble she
            // never chased. She leaves a bubble by aborting her warp, as cancel says.
            return refused(Refusal.TOO_LATE);
        }
        if (f.state() == State.IDLE) {
            return new Order(Refusal.NONE, f.field() ? Arm.INTERCEPT : Arm.LANE_END);
        }
        return f.state().busy() ? new Order(Refusal.NONE, Arm.NONE) : refused(Refusal.COOLDOWN);
    }

    private static Order refused(Refusal why) {
        return new Order(why, Arm.NONE);
    }

    // -------------------------------------------------------------------------------------------------- the room

    /**
     * What one hull brings into a bubble.
     *
     * @param players the players she carries
     * @param things every other thing she carries
     * @param blocks her occupied blocks
     */
    record Load(int players, int things, long blocks) {
        Load {
            if (players < 0 || things < 0 || blocks < 0) {
                throw new IllegalArgumentException("a load is never negative");
            }
        }
    }

    /**
     * One chaser of a tear.
     *
     * @param ship the chaser
     * @param side the side she breaks in on
     * @param radius half her bounding box's diagonal, metres
     * @param load what she brings
     * @param ready whether both ships are still where a join can be made: both in transit and in the corridor, both
     *     known, his slot held, she not already moving, a guest or being observed, nor he
     * @param framed whether her pose is known, so her move can be made
     */
    record Comer(ShipKey ship, BubbleSlots.Side side, double radius, Load load, boolean ready, boolean framed) {
        Comer {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(load, "load");
        }
    }

    /**
     * What a chaser of a tear was given.
     *
     * @param ship the chaser
     * @param refused why she does not come in, when she does not
     * @param slot her place off the bubble, when she does
     */
    record Admission(ShipKey ship, Optional<Refusal> refused, Optional<BubbleSlots.Slot> slot) {
        Admission {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(refused, "refused");
            Objects.requireNonNull(slot, "slot");
        }
    }

    /**
     * ADR-0187 D4: one bubble as a tear finds it, and every chaser of that tear let in one after another in the order
     * they ordered it. One let in counts against the next and takes her place, so two of one tear never take one
     * place; one refused takes nothing. The ships counted are every ship of the bubble (its formation and its guests)
     * and every one already on her way into it; the players, things and blocks are summed over all their hulls.
     */
    static final class Room {
        private final int maxShips;
        private final BubbleSlots.Box box;
        private final List<BubbleSlots.Placed> guests;
        private int ships;
        private long players;
        private long things;
        private long blocks;

        /**
         * @param maxShips the most ships one bubble holds, its own among them
         * @param box the space the bubble's own hulls take, which guests are placed off
         * @param aboard every ship in it or on her way into it, by what she carries
         * @param guests the places its guests and those on their way in already take
         */
        Room(int maxShips, BubbleSlots.Box box, List<Load> aboard, List<BubbleSlots.Placed> guests) {
            this.maxShips = maxShips;
            this.box = Objects.requireNonNull(box, "box");
            this.guests = new ArrayList<>(guests);
            for (Load load : aboard) {
                add(load);
            }
        }

        private void add(Load load) {
            ships++;
            players += load.players();
            things += load.things();
            blocks += load.blocks();
        }

        /**
         * @param comer the next chaser of the tear
         * @return whether she comes in, and where
         */
        Admission admit(Comer comer) {
            Objects.requireNonNull(comer, "comer");
            if (!comer.ready()) {
                return new Admission(comer.ship(), Optional.of(Refusal.NO_WARP_READING), Optional.empty());
            }
            Load load = comer.load();
            if (ships + 1 > maxShips || players + load.players() > WarpRuntime.MAX_PLAYERS
                    || things + load.things() > WarpRuntime.MAX_ENTITIES
                    || blocks + load.blocks() > WarpRuntime.CHASE_MAX_BLOCKS) {
                return new Admission(comer.ship(), Optional.of(Refusal.BUBBLE_FULL), Optional.empty());
            }
            if (!comer.framed()) {
                return new Admission(comer.ship(), Optional.of(Refusal.UNAVAILABLE), Optional.empty());
            }
            BubbleSlots.Slot slot = BubbleSlots.place(comer.side(), box, guests, comer.radius());
            add(load);
            guests.add(new BubbleSlots.Placed(comer.side(), slot.right(), comer.radius()));
            return new Admission(comer.ship(), Optional.empty(), Optional.of(slot));
        }
    }

    /**
     * ADR-0187 D4: each hull's occupied blocks, counted once a warp: a hull built on or broken between two warps is
     * counted again for the next. A hull whose extent holds no more than {@link #COUNT_ABOVE_CELLS} cells is never
     * counted block by block. Bounded by the ships that chased or were chased in their current warp; a ship's count
     * is forgotten when her warp ends.
     */
    static final class BlockCounts {
        /** A hull this small is never counted block by block: her extent holds no more. */
        static final int COUNT_ABOVE_CELLS = 4_096;

        private record Counted(long request, long blocks) { }

        private final Map<ShipKey, Counted> counted = new HashMap<>();

        /**
         * @param ship a hull
         * @param request her warp's request
         * @param cells the cells of her block extent
         * @param occupied counts her occupied blocks, when they can be counted
         * @return her blocks for this warp
         */
        long of(ShipKey ship, long request, long cells, Supplier<OptionalInt> occupied) {
            if (cells <= COUNT_ABOVE_CELLS) {
                return cells;
            }
            Counted was = counted.get(ship);
            if (was != null && was.request() == request) {
                return was.blocks();
            }
            long blocks = occupied.get().orElse((int) Math.min(Integer.MAX_VALUE, cells));
            counted.put(ship, new Counted(request, blocks));
            return blocks;
        }

        /** @param ship a hull whose warp ended */
        void forget(ShipKey ship) {
            counted.remove(ship);
        }
    }

    // --------------------------------------------------------------------------------------------------- the tear

    /**
     * ADR-0187 D4: at the tear, whether the join held for it can still be made: he is in transit on the warp she
     * caught and not being observed, and she is in transit.
     *
     * @param his the host's drive
     * @param bubble the bubble her join is for
     * @param mine hers
     * @param hostRecovering whether his warp is being observed after a restart
     * @return whether it is made
     */
    static boolean stillJoinable(WarpRecord his, WarpRecord.Bubble bubble, WarpRecord mine, boolean hostRecovering) {
        return his.state() == State.TRANSIT && his.request() == bubble.hostRequest() && mine.state() == State.TRANSIT
                && !hostRecovering;
    }

    /**
     * Why a join held for its tear cannot be made, in the words of what really happened: the host left the warp she
     * caught, he is being recovered, or her own warp ended. Read in that order, his before hers.
     *
     * @param his the host's drive
     * @param bubble the bubble her join is for
     * @param mine hers
     * @param hostRecovering whether his warp is being observed after a restart
     * @return the refusal her crew read; empty when it can be made
     */
    static Optional<Refusal> whyNotJoinable(WarpRecord his, WarpRecord.Bubble bubble, WarpRecord mine,
            boolean hostRecovering) {
        if (stillJoinable(his, bubble, mine, hostRecovering)) {
            return Optional.empty();
        }
        if (hostRecovering) {
            return Optional.of(Refusal.HOST_RECOVERING);
        }
        if (his.state() != State.TRANSIT || his.request() != bubble.hostRequest()) {
            return Optional.of(Refusal.HOST_LEFT_WARP);
        }
        return Optional.of(Refusal.OWN_WARP_ENDED);
    }

    /**
     * ADR-0187 D13: who is told that a guest's lead is over: her own crew, whose Helm answers again, and nobody else.
     *
     * @param guest the ship that joined
     * @return the crews told, by role
     */
    static Map<Warp.BreachRole, List<ShipKey>> freedCrews(ShipKey guest) {
        return Map.of(Warp.BreachRole.CHASER, List.of(guest));
    }

    /**
     * @param his the host's drive
     * @param mine the guest's
     * @param bubble the bubble she was moved into
     * @return whether she is taken into his group now: both in transit, he on the warp she joined and in his lane
     */
    static boolean boardable(WarpRecord his, WarpRecord mine, WarpRecord.Bubble bubble) {
        return his.state() == State.TRANSIT && mine.state() == State.TRANSIT && his.request() == bubble.hostRequest()
                && his.leg().isPresent();
    }

    /**
     * A guest has boarded: the group is timed by its host, its end and its turbulence his, when he leads it from
     * place 0 or nothing times it yet. A host who leads only because the formation's first ship broke away keeps the
     * end and timing the formation already had, so no follower's warp is moved by the guest's coming.
     *
     * @param group the group she boarded
     * @param host its host
     * @param his his drive in transit
     * @param hisEnd the tick his transit ends
     */
    static void timeByHost(WarpGroups.Group group, ShipKey host, WarpRecord his, long hisEnd) {
        int place = group.place(host);
        if (place == 0 || group.endFor(host).isEmpty()) {
            group.ends(hisEnd - WarpGroups.dropBeatTicks(group.way(), Math.max(0, place)));
        }
        if (place == 0 || group.timing().isEmpty()) {
            group.timing(his);
        }
    }

    /**
     * ADR-0187 D1 as amended: a ship that leaves the bubble she hosts by breaking into another's (a formation leader
     * who gave SLIPSTREAM) leaves the rest of her group as any leader who drops out does: in their places, each on
     * her own warp and end, the first of them in formation order leading. Her guests ride with that new leader from
     * here, at their places unchanged; one who is the new leader herself is no guest. Every other ship is untouched.
     *
     * @param leaving the ship who left
     * @param left the group she left, after she left it; empty when nobody was left in it
     * @param bubbleOf each ship's bubble, as her record holds it
     * @param requestOf each ship's warp request
     * @return each of her guests' bubble from now: the new leader's, or none
     */
    static Map<ShipKey, Optional<WarpRecord.Bubble>> rehosted(ShipKey leaving, Optional<WarpGroups.Group> left,
            Function<ShipKey, Optional<WarpRecord.Bubble>> bubbleOf, ToLongFunction<ShipKey> requestOf) {
        Map<ShipKey, Optional<WarpRecord.Bubble>> out = new LinkedHashMap<>();
        if (left.isEmpty() || left.get().members().isEmpty()) {
            return out;
        }
        ShipKey leader = left.get().leader();
        for (ShipKey member : left.get().members()) {
            Optional<WarpRecord.Bubble> bubble = bubbleOf.apply(member).filter(b -> b.host().equals(leaving));
            if (bubble.isEmpty()) {
                continue;
            }
            WarpRecord.Bubble was = bubble.get();
            out.put(member, member.equals(leader) ? Optional.empty()
                    : Optional.of(new WarpRecord.Bubble(leader, requestOf.applyAsLong(leader), was.side(), was.rank(),
                            was.right(), was.up(), was.back())));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------- the berths

    /**
     * A hull as the bubble's lane frame sees it: the middle of her box (metres to the slot point's right, up and
     * forward, as {@link ChaseBerths} takes them) and its size on those axes.
     *
     * @param centre the middle of her box
     * @param size her box's size on each axis
     */
    record Hull(double[] centre, double[] size) {
        Hull {
            centre = centre.clone();
            size = size.clone();
        }
    }

    /**
     * Her box in the lane frame, from where her anchor stands and how her own axes lie in it.
     *
     * @param anchor where her anchor stands: right, up, forward of the slot point
     * @param axes her model x, y and z axes, each as a lane-frame unit vector
     * @param min her block extent's least corner, model coordinates
     * @param max its far corner (exclusive), model coordinates
     * @param modelAnchor the model point her anchor is
     * @return her box
     */
    static Hull hullOf(double[] anchor, double[][] axes, double[] min, double[] max, double[] modelAnchor) {
        double[] centre = anchor.clone();
        double[] size = new double[3];
        for (int i = 0; i < 3; i++) {
            double mid = (min[i] + max[i]) / 2 - modelAnchor[i];
            double span = max[i] - min[i];
            for (int j = 0; j < 3; j++) {
                centre[j] += axes[i][j] * mid;
                size[j] += Math.abs(axes[i][j]) * span;
            }
        }
        return new Hull(centre, size);
    }

    /** Her model axes as a hull in the corridor lies: bow (model +z) down the lane, model +x to her left. */
    static final double[][] LANE_AXES = {{-1, 0, 0}, {0, 1, 0}, {0, 0, 1}};

    /**
     * ADR-0187 as the owner ordered it on 2026-12-29: where a guest flies in the bubble, the Movie's berth
     * ({@link ChaseBerths#rest}) off the host's box, moved out by {@link ChaseBerths#clear} until her box is
     * {@link ChaseBerths#ROOM} clear of every hull there (the formation, the guests, those on their way in), in place
     * of the 400 m off the bubble she had before.
     *
     * @param kind the host's way, whose berths they are
     * @param berth her berth
     * @param together how many come in her tear
     * @param longest the longest of them, metres
     * @param host the host's box
     * @param guest her box with her anchor at the slot point, lying down the lane
     * @param others every hull already there or on its way in, the host among them
     * @return her anchor's place: to the right, up and back of the slot point, as the group's offsets are
     */
    static double[] berthPlace(Warp.Kind kind, int berth, int together, int longest, Hull host, Hull guest,
            List<Hull> others) {
        double[] rest = ChaseBerths.rest(kind, berth, host.size(), longest, together);
        double[] at = {host.centre()[0] + rest[0], host.centre()[1] + rest[1], host.centre()[2] + rest[2]};
        List<double[][]> boxes = new java.util.ArrayList<>();
        for (Hull other : others) {
            boxes.add(new double[][] {other.centre(), other.size()});
        }
        double[] cleared = ChaseBerths.clear(at, guest.size(), boxes);
        return new double[] {cleared[0] - guest.centre()[0], cleared[1] - guest.centre()[1],
            -(cleared[2] - guest.centre()[2])};
    }

    // --------------------------------------------------------------------------------------------------- the cues

    /**
     * ADR-0187 D7 as the owner ordered it on 2026-12-29: whose crews are told one stage of one chaser's break-in, by
     * the role they are told as: every chaser of her tear (hers first) as the CHASER, the host's, and every other
     * ship already in his bubble (formation mates and earlier guests), in place order.
     *
     * @param chasers the ships of her tear, she first
     * @param host the bubble's owner
     * @param members his group, in place order; empty when he flies alone
     * @return the ships whose crews are told, by role
     */
    static Map<Warp.BreachRole, List<ShipKey>> breachCrews(List<ShipKey> chasers, ShipKey host,
            List<ShipKey> members) {
        Map<Warp.BreachRole, List<ShipKey>> crews = new EnumMap<>(Warp.BreachRole.class);
        crews.put(Warp.BreachRole.CHASER, List.copyOf(chasers));
        crews.put(Warp.BreachRole.HOST, List.of(host));
        List<ShipKey> mates = new java.util.ArrayList<>();
        for (ShipKey member : members) {
            if (!member.equals(host) && !chasers.contains(member)) {
                mates.add(member);
            }
        }
        crews.put(Warp.BreachRole.MATE, List.copyOf(mates));
        return crews;
    }

    /**
     * ADR-0187 D7 and D13: the ships raised to red alert by a stage: only the host, the ship whose bubble it is, and
     * only at the {@link Warp.BreachStage#TEAR}, when the wall is really breached (the owner's live test of 30 Dec:
     * raised at the notice, it said so five seconds early, and aboard the chaser it warned her crew of themselves).
     * None when her stealth hides her from all his crew: the alarm would give her away.
     *
     * @param stage the stage
     * @param chaser the ship breaking in
     * @param host the bubble's owner
     * @param hiddenFromAllOfHis whether her stealth hides her from everyone aboard him
     * @return those ships
     */
    static List<ShipKey> alarmed(Warp.BreachStage stage, ShipKey chaser, ShipKey host, boolean hiddenFromAllOfHis) {
        Objects.requireNonNull(chaser, "chaser");
        if (stage != Warp.BreachStage.TEAR || hiddenFromAllOfHis) {
            return List.of();
        }
        return List.of(host);
    }

    /**
     * ADR-0187 D7: who is told a pursuit's ending ({@link Warp.BreachStage#FAILED}, or
     * {@link Warp.BreachStage#GOT_AWAY}): everyone it was told to, and nobody else, each as they were told it: the
     * crews of the chasers of her tear as the CHASER, the host's as the HOST, every other as a MATE.
     *
     * @param ended the ending
     * @param host the bubble she was to break into
     * @return the ships whose crews are told, by role
     */
    static Map<Warp.BreachRole, List<ShipKey>> endingCrews(WarpChases.Ended ended, ShipKey host) {
        java.util.Set<ShipKey> chasers = new java.util.HashSet<>(ended.tear().map(WarpChases.Tear::chasers)
                .orElse(List.of()));
        chasers.add(ended.pursuit().chaser());
        Map<Warp.BreachRole, List<ShipKey>> crews = new EnumMap<>(Warp.BreachRole.class);
        for (ShipKey ship : ended.toldTo()) {
            Warp.BreachRole role = chasers.contains(ship) ? Warp.BreachRole.CHASER
                    : ship.equals(host) ? Warp.BreachRole.HOST : Warp.BreachRole.MATE;
            crews.computeIfAbsent(role, ignored -> new java.util.ArrayList<>()).add(ship);
        }
        crews.replaceAll((role, ships) -> ships.stream().sorted(java.util.Comparator.comparingLong(ShipKey::value))
                .toList());
        return crews;
    }

    /**
     * Whether two ships may not go to warp as one group (ADR-0187 as the owner amended it, 2026-12-29: a chase is
     * not a group warp). A chaser goes in no group at all, by any path that makes one: she flies her own bubble, as in
     * the Movie ("every ship is in her own bubble"), until she tears into her quarry's. Her pursuit keeps her apart
     * while it stands, failed or not. A restart forgets every pursuit, so two ships both restored in the middle of a
     * warp are kept apart until their warps are over.
     *
     * @param one a ship
     * @param other another
     * @param pursues the ship each pursues, or is being armed to pursue; empty for none
     * @param restored whether a ship was restored by a restart in the middle of the warp she is in
     * @return whether they may not go as one
     */
    static boolean apart(ShipKey one, ShipKey other, java.util.function.Function<ShipKey, Optional<ShipKey>> pursues,
            java.util.function.Predicate<ShipKey> restored) {
        if (one.equals(other)) {
            return false;
        }
        return pursues.apply(one).isPresent() || pursues.apply(other).isPresent()
                || restored.test(one) && restored.test(other);
    }

    /**
     * Whether her drive's warp is over: it went from busy (armed, charging or in warp) to rest. A pursuit belongs to
     * the warp SLIPSTREAM armed her for, and ends with it however it ends: arrived, dropped out, aborted or vented.
     * Seen live (2026-12-29): a chaser who rode the Kestrel's bubble to Alpha Centauri still held her pursuit there.
     *
     * @param before her drive's state before this step, empty when she had no record
     * @param now its state after
     * @return whether her warp ended on this step
     */
    static boolean warpOver(Optional<State> before, State now) {
        return before.filter(State::busy).isPresent() && !now.busy();
    }

    /**
     * ADR-0187: why a pursuit came to nothing when her warp, or the warp she chased, ended before she broke in: her
     * last solve's reason when it said she was outrun (she arrives too soon, or is as fast). Told to her crew then, so
     * that a chase never ends untold (a live test of 2026-12-30: the Endeavour overtook the Kestrel on
     * CATCH_TOO_LATE, came out first, and her crew heard nothing).
     *
     * @param pursuit a pursuit
     * @return that reason; empty when it is not pursuing, was never solved, or could catch her
     */
    static Optional<Refusal> outrunAtEnd(WarpChases.Pursuit pursuit) {
        if (pursuit.join() != Warp.ChaseJoin.PURSUING) {
            return Optional.empty();
        }
        return pursuit.solved().filter(solve -> !solve.catchable()).map(solve -> solve.why())
                .filter(WarpChases::outrunBy);
    }
}
