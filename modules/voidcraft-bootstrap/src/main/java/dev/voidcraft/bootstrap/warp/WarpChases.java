package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.ChaseJoin;
import dev.voidcraft.model.warp.Warp.Refusal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * ADR-0187 C4: the slipstream chases in hand. Each chaser names the ship she pursues (the one her crew's warp scanner
 * named by its handle; never shown to them by key) and the side she breaks in on. The runtime solves each pursuit
 * every {@link SlipstreamSolve#RESOLVE_TICKS} from both ships' true runs on the lane ({@link #solved}); this book
 * decides when each group of chasers breaks in ({@link #plan}) and says when the tear is due ({@link #due}).
 *
 * <p>Chasers of one host whose catch falls within {@link #WINDOW_TICKS} of the earliest break in together, on the
 * latest catch of them, as long as that is still {@link SlipstreamSolve#JOIN_MIN_TICKS} before the host arrives; one
 * that does not fit is left for the next break-in. A chaser who has caught up and is waiting for her group keeps the
 * catch she made, though she has drawn level and gone by. The tear is told {@link #NOTICE_TICKS} ahead, so every crew
 * sees the wall give from its first strain (the breach film runs from 4.3 s before the tear), and once told it is
 * locked: no later solve moves it. Chasers of a ship that flies in a group break into its leader's bubble.
 *
 * <p>Pure; the server thread's; held in memory, so a restart ends every pursuit and the crews order it again.
 * Bounded by the ships in warp.
 */
final class WarpChases {

    /** How far ahead a tear is told: 5 s. */
    static final long NOTICE_TICKS = 100;
    /** How far apart two catches may fall and still break in together: 10 s. */
    static final long WINDOW_TICKS = 200;

    /**
     * One chaser's pursuit.
     *
     * @param chaser the chaser
     * @param chased the ship she pursues
     * @param handle the handle her crew named her by
     * @param side the side she breaks in on
     * @param since when it was ordered
     * @param join where it stands
     * @param solved its last solve, while there is one
     * @param tearTick the tick the wall gives, once told; 0 before
     * @param why why it failed, or {@link Refusal#NONE}
     */
    record Pursuit(ShipKey chaser, ShipKey chased, int handle, BubbleSlots.Side side, long since, ChaseJoin join,
            Optional<SlipstreamSolve.Catch> solved, long tearTick, Refusal why) {
        Pursuit {
            Objects.requireNonNull(chaser, "chaser");
            Objects.requireNonNull(chased, "chased");
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(join, "join");
            Objects.requireNonNull(solved, "solved");
            Objects.requireNonNull(why, "why");
        }

        private Pursuit with(ChaseJoin next, Optional<SlipstreamSolve.Catch> catchNow, long tear, Refusal reason) {
            return new Pursuit(chaser, chased, handle, side, since, next, catchNow, tear, reason);
        }
    }

    /**
     * A break-in: the host whose wall gives, on which tick, and the chasers who come through it.
     *
     * @param host the bubble's owner
     * @param tick the tick of the tear
     * @param chasers who break in, in the order they were ordered
     */
    record Tear(ShipKey host, long tick, List<ShipKey> chasers) {
        Tear {
            Objects.requireNonNull(host, "host");
            chasers = List.copyOf(chasers);
        }
    }

    private final Map<ShipKey, Pursuit> pursuits = new LinkedHashMap<>();
    private final Map<ShipKey, Tear> locked = new LinkedHashMap<>();
    /** The chasers whose chased crew were told they come (C7's CLOSING), once a pursuit. */
    private final java.util.Set<ShipKey> closingTold = new java.util.HashSet<>();
    /** Pursuits that ended owing the crews they told something, oldest first, until {@link #ended} gives them. */
    private final List<Ended> ended = new ArrayList<>();

    /**
     * A chaser's crew ordered SLIPSTREAM: she pursues this ship, breaking in on this side. A pursuit she had is
     * replaced.
     *
     * @param chaser the chaser
     * @param chased the ship she pursues
     * @param handle the handle her crew named her by
     * @param side the side she breaks in on
     * @param tick when
     */
    void pursue(ShipKey chaser, ShipKey chased, int handle, BubbleSlots.Side side, long tick) {
        if (chaser.equals(chased)) {
            throw new IllegalArgumentException("a ship does not chase herself");
        }
        cancel(chaser);
        pursuits.put(chaser, new Pursuit(chaser, chased, handle, side, tick, ChaseJoin.PURSUING, Optional.empty(), 0,
                Refusal.NONE));
    }

    /**
     * Her crew cancelled it, or her warp ended: the pursuit is forgotten, and she is taken out of a tear not yet made.
     *
     * @param chaser the chaser
     */
    void cancel(ShipKey chaser) {
        Pursuit was = pursuits.remove(chaser);
        if (was != null && was.join() == ChaseJoin.BREAKING_IN) {
            ended.add(new Ended(was, Tell.BREAK_IN_FAILED));
        } else if (was != null && was.join() == ChaseJoin.PURSUING && closingTold.contains(chaser)) {
            ended.add(new Ended(was, Tell.CLOSING_CALLED_OFF));
        }
        closingTold.remove(chaser);
        for (Map.Entry<ShipKey, Tear> tear : List.copyOf(locked.entrySet())) {
            if (tear.getValue().chasers().contains(chaser)) {
                List<ShipKey> rest = new ArrayList<>(tear.getValue().chasers());
                rest.remove(chaser);
                if (rest.isEmpty()) {
                    locked.remove(tear.getKey());
                } else {
                    locked.put(tear.getKey(), new Tear(tear.getKey(), tear.getValue().tick(), rest));
                }
            }
        }
    }

    /**
     * @param chaser a ship
     * @return her pursuit, while she has one
     */
    Optional<Pursuit> of(ShipKey chaser) {
        return Optional.ofNullable(pursuits.get(chaser));
    }

    /**
     * @param chaser a ship
     * @return whether the crew she chases were told she is closing, in this pursuit
     */
    boolean closingToldOf(ShipKey chaser) {
        return closingTold.contains(chaser);
    }

    /** @return every pursuit, in the order they were ordered */
    List<Pursuit> all() {
        return List.copyOf(pursuits.values());
    }

    /**
     * Her pursuit's solve, every {@link SlipstreamSolve#RESOLVE_TICKS}. Kept for her Helm whatever it says; ignored
     * once her tear is told or she is in, or it failed. One who has caught up keeps that catch while she waits
     * alongside.
     *
     * @param chaser the chaser
     * @param solve the solve from both ships' true runs
     * @param now the tick it was made on
     */
    void solved(ShipKey chaser, SlipstreamSolve.Catch solve, long now) {
        Pursuit pursuit = pursuits.get(chaser);
        if (pursuit == null || pursuit.join() != ChaseJoin.PURSUING) {
            return;
        }
        Optional<SlipstreamSolve.Catch> was = pursuit.solved();
        if (!solve.catchable() && solve.why() == Refusal.AHEAD_OF_HER && was.isPresent() && was.get().catchable()
                && was.get().catchTick() <= now) {
            return;
        }
        pursuits.put(chaser, pursuit.with(ChaseJoin.PURSUING, Optional.of(solve), 0, Refusal.NONE));
    }

    /**
     * It came to nothing: said on her Helm until she orders another or cancels it.
     *
     * @param chaser the chaser
     * @param why why
     */
    void failed(ShipKey chaser, Refusal why) {
        Pursuit pursuit = pursuits.get(chaser);
        if (pursuit != null) {
            cancel(chaser);
            pursuits.put(chaser, pursuit.with(ChaseJoin.FAILED, pursuit.solved(), pursuit.tearTick(), why));
        }
    }

    /**
     * She is in the bubble.
     *
     * @param chaser the chaser
     */
    void joined(ShipKey chaser) {
        Pursuit pursuit = pursuits.get(chaser);
        if (pursuit != null) {
            pursuits.put(chaser, pursuit.with(ChaseJoin.IN_BUBBLE, pursuit.solved(), pursuit.tearTick(), Refusal.NONE));
        }
    }

    /**
     * Plans each host's next break-in from the pursuits solved catchable, and tells it once it is
     * {@link #NOTICE_TICKS} away: then it is locked and its chasers are {@link ChaseJoin#BREAKING_IN}.
     *
     * @param hostOf the bubble each chased ship flies in: her group's leader, or herself
     * @param arrivalOf the tick each host arrives, or null when it is not known (no break-in is planned into her)
     * @param now the tick
     * @return the break-ins told on this tick, to be announced
     */
    List<Tear> plan(UnaryOperator<ShipKey> hostOf, Function<ShipKey, Long> arrivalOf, long now) {
        return plan(hostOf, arrivalOf, chaser -> false, now);
    }

    /**
     * As {@link #plan(UnaryOperator, Function, long)}, waiting for a chaser of the same host whose drive is already
     * under way but who is not solved yet: she comes into the same tear, as long as it is no later than
     * {@link #WINDOW_TICKS} after the earliest catch. Seen live (2026-12-29): two chasers went together, the second
     * 8 ticks behind the first on her formation beat; the first caught the Kestrel at once, and her tear was locked
     * before the second had left, who then broke in alone 101 ticks later.
     *
     * @param hostOf the bubble each chased ship flies in: her group's leader, or herself
     * @param arrivalOf the tick each host arrives, or null when it is not known (no break-in is planned into her)
     * @param underWay whether a chaser's drive is under way (engaging or in transit), so her solve is coming
     * @param now the tick
     * @return the break-ins told on this tick, to be announced
     */
    List<Tear> plan(UnaryOperator<ShipKey> hostOf, Function<ShipKey, Long> arrivalOf,
            java.util.function.Predicate<ShipKey> underWay, long now) {
        Map<ShipKey, List<Pursuit>> byHost = new LinkedHashMap<>();
        for (Pursuit p : pursuits.values()) {
            if (p.join() == ChaseJoin.PURSUING && p.solved().filter(SlipstreamSolve.Catch::catchable).isPresent()) {
                byHost.computeIfAbsent(hostOf.apply(p.chased()), host -> new ArrayList<>()).add(p);
            }
        }
        List<Tear> told = new ArrayList<>();
        for (Map.Entry<ShipKey, List<Pursuit>> entry : byHost.entrySet()) {
            ShipKey host = entry.getKey();
            Long arrival = arrivalOf.apply(host);
            if (locked.containsKey(host) || arrival == null) {
                continue;
            }
            List<Pursuit> waiting = new ArrayList<>(entry.getValue());
            waiting.sort(Comparator.comparingLong(p -> p.solved().orElseThrow().catchTick()));
            long earliest = waiting.get(0).solved().orElseThrow().catchTick();
            long latest = arrival - SlipstreamSolve.JOIN_MIN_TICKS;
            List<Pursuit> group = new ArrayList<>();
            for (Pursuit p : waiting) {
                long caught = p.solved().orElseThrow().catchTick();
                if (caught <= earliest + WINDOW_TICKS && caught <= latest) {
                    group.add(p);
                }
            }
            if (group.isEmpty()) {
                continue;
            }
            long tear = group.get(group.size() - 1).solved().orElseThrow().catchTick();
            if (now < tear - NOTICE_TICKS) {
                continue;
            }
            boolean awaited = pursuits.values().stream().anyMatch(p -> p.join() == ChaseJoin.PURSUING
                    && p.solved().isEmpty() && underWay.test(p.chaser()) && hostOf.apply(p.chased()).equals(host));
            if (awaited && now < Math.min(earliest + WINDOW_TICKS, latest) - NOTICE_TICKS) {
                continue;
            }
            long tick = Math.max(tear, now + NOTICE_TICKS);
            group.sort(Comparator.comparingLong(Pursuit::since));
            List<ShipKey> chasers = group.stream().map(Pursuit::chaser).toList();
            Tear made = new Tear(host, tick, chasers);
            locked.put(host, made);
            for (Pursuit p : group) {
                pursuits.put(p.chaser(), p.with(ChaseJoin.BREAKING_IN, p.solved(), tick, Refusal.NONE));
            }
            told.add(made);
        }
        return told;
    }

    /**
     * ADR-0187 C7: the pursuits whose catch is solved and whose chased crew have not yet been told she comes. Each is
     * given again until {@link #toldClosing} says it was sent: a pass on which their scanner does not read tells them
     * nothing, and they are told on the first that does.
     *
     * @return those pursuits
     */
    List<Pursuit> closing() {
        List<Pursuit> out = new ArrayList<>();
        for (Pursuit p : pursuits.values()) {
            if (p.join() == ChaseJoin.PURSUING && p.solved().filter(SlipstreamSolve.Catch::catchable).isPresent()
                    && !closingTold.contains(p.chaser())) {
                out.add(p);
            }
        }
        return out;
    }

    /** What a pursuit that ended still owes the crews it told something. */
    enum Tell {
        /** Her chased crew were told CLOSING and she never broke in: they are told it came to nothing. */
        CLOSING_CALLED_OFF,
        /** Her break-in was told and she was never moved in: everyone it was told to is told it failed. */
        BREAK_IN_FAILED
    }

    /**
     * One pursuit's end, as it stood when it ended.
     *
     * @param pursuit the pursuit as it was when it ended
     * @param tell what is owed
     */
    record Ended(Pursuit pursuit, Tell tell) {
        Ended {
            Objects.requireNonNull(pursuit, "pursuit");
            Objects.requireNonNull(tell, "tell");
        }
    }

    /**
     * Her chased crew have been sent CLOSING: it is not given again this pursuit.
     *
     * @param chaser the chaser
     */
    void toldClosing(ShipKey chaser) {
        if (pursuits.containsKey(chaser)) {
            closingTold.add(chaser);
        }
    }

    /**
     * Every way a pursuit ends (cancelled, failed, replaced by another order, or her warp over) goes through
     * {@link #cancel}; one whose crews were told something and given nothing since is kept here until it is told.
     *
     * @return the pursuits that ended owing their crews an ending, each given once, oldest first
     */
    List<Ended> ended() {
        List<Ended> out = List.copyOf(ended);
        ended.clear();
        return out;
    }

    /**
     * @param now the tick
     * @return the told break-ins whose tick has come, each given once
     */
    List<Tear> due(long now) {
        List<Tear> due = new ArrayList<>();
        for (Tear tear : List.copyOf(locked.values())) {
            if (tear.tick() <= now) {
                locked.remove(tear.host());
                due.add(tear);
            }
        }
        return due;
    }

    /**
     * @param host a bubble's owner
     * @return the break-in told into her and not yet made
     */
    Optional<Tear> told(ShipKey host) {
        return Optional.ofNullable(locked.get(host));
    }
}
