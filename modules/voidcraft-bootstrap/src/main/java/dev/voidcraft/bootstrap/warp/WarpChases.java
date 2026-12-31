package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.ChaseJoin;
import dev.voidcraft.model.warp.Warp.Refusal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-0187 C4 as the owner ordered it on 2026-12-29, after the Movie ({@code movie.js}: {@code stageInv},
 * {@code sKey}): the slipstream chases in hand. Each chaser names the ship she pursues (the one her crew's warp
 * scanner named by its handle; never shown to them by key) and the side she breaks in on. The runtime solves each
 * pursuit every {@link SlipstreamSolve#RESOLVE_TICKS} from both ships' true runs on the lane ({@link #solved}); this
 * book decides who breaks in together, when, in which turn and at which berth ({@link #plan}).
 *
 * <p>A chase is <em>staged</em> as soon as its catch is solved in the lane: it is told from then (CLOSING), and its
 * tear comes after the approach the films are told ({@link ChaseBerths#approach}): the Movie's 17 s of coming up from
 * far astern and leaning on the wall when the lane has time for them, shorter when it has not, never under the film's
 * last {@link ChaseBerths#APPROACH_FLOOR_TICKS}; and never before the catch, which the chaser waits for holding station
 * beside her ({@link SlipstreamSolve#keep}). Chasers of one host whose catch falls within
 * {@link #WINDOW_TICKS} of the earliest come in that tear, at most {@link ChaseBerths#MOST}; one already under way and
 * not yet solved is waited for, no longer than the window. Those staged stay the tear's, each with her berth
 * ({@link ChaseBerths#of}), her turn, how many come and the longest of them, the same in every stage; one solved
 * later waits for the next. Each tears in on her own tick, the first's plus the Movie's beat for her turn
 * ({@link ChaseBerths#beat}). A catch the lane allows is never lost for want of room after it (ADR-0187 D20): when the
 * last of them would tear in less than {@link SlipstreamSolve#JOIN_MIN_TICKS} before the host arrives, her arrival
 * waits for it ({@link #holds}), at most the floor, the beats and those 10 s. {@link #NOTICE_TICKS} before the first's
 * tick the tear is locked and its joins journalled. A chase told and then outrun for {@link #AWAY_TICKS} on end while
 * both are in warp is let go: she got away.
 *
 * <p>Pure; the server thread's; held in memory, so a restart ends every pursuit and the crews order it again.
 * Bounded by the ships in warp.
 */
final class WarpChases {

    /** How far ahead a tear is locked and its joins journalled: 5 s. */
    static final long NOTICE_TICKS = 100;
    /** How far apart two catches may fall and still come in one tear, and how long one under way is waited for. */
    static final long WINDOW_TICKS = 200;
    /** How long a chase told may be outrun on end before she has got away: the Movie gives 4.5 s, then she goes. */
    static final long AWAY_TICKS = 100;
    /** How far her tear may move before her CLOSING is told again, ticks. */
    static final long RETELL_TICKS = 2;

    /** What the book asks of the lanes the chases fly. */
    interface Lanes {
        /** @return the bubble the chased ship flies in: her group's leader, or herself */
        ShipKey hostOf(ShipKey chased);

        /** @return the tick that host arrives, or null when it is not known: no tear is staged into her */
        Long arrivalOf(ShipKey host);

        /** @return whether a chaser's drive is under way (engaging or in transit), so her solve is coming */
        boolean underWay(ShipKey chaser);

        /** @return the way the host flies, whose bubble, tunnel or stream they break into */
        Warp.Kind kindOf(ShipKey host);

        /** @return how many guests are already in the host's bubble on that side */
        int onSide(ShipKey host, BubbleSlots.Side side);

        /** @return a ship's length as the Movie measures it ({@link ChaseBerths#length}), metres */
        double lengthOf(ShipKey ship);
    }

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
     * One chaser's place in her tear: as told in every stage.
     *
     * @param berth the Movie's berth, 0 to 4
     * @param order her turn, from 0
     * @param together how many came in that tear when it was staged
     * @param longest the longest of them, metres rounded up
     */
    record Seat(int berth, int order, int together, int longest) { }

    /**
     * A tear: the host whose wall gives, the first's tick, and the chasers who come through it in their turns.
     *
     * @param host the bubble's owner
     * @param tick the tick of the first's tear
     * @param kind the way the host flies, which sets the beat
     * @param chasers who come in, in their turns
     * @param seats each one's seat
     */
    record Tear(ShipKey host, long tick, Warp.Kind kind, List<ShipKey> chasers, Map<ShipKey, Seat> seats) {
        Tear {
            Objects.requireNonNull(host, "host");
            Objects.requireNonNull(kind, "kind");
            chasers = List.copyOf(chasers);
            seats = Map.copyOf(seats);
        }

        /** @return her seat */
        Seat seat(ShipKey chaser) {
            return Objects.requireNonNull(seats.get(chaser), "not of this tear");
        }

        /** @return the tick she tears in on: the first's, and the Movie's beat for her turn */
        long tickOf(ShipKey chaser) {
            return tick + ChaseBerths.beat(kind, seat(chaser).order());
        }

        /** @return the last tick of it */
        long last() {
            return chasers.stream().mapToLong(this::tickOf).max().orElse(tick);
        }

        private Tear at(long first) {
            return new Tear(host, first, kind, chasers, seats);
        }

        private Tear without(ShipKey chaser) {
            List<ShipKey> rest = new ArrayList<>(chasers);
            rest.remove(chaser);
            return new Tear(host, tick, kind, rest, seats);
        }
    }

    /**
     * What one plan did.
     *
     * @param staged the tears staged on this tick: their CLOSING is told from now
     * @param locked the tears locked on this tick: their joins are journalled now
     */
    record Planned(List<Tear> staged, List<Tear> locked) {
        Planned {
            staged = List.copyOf(staged);
            locked = List.copyOf(locked);
        }
    }

    private final Map<ShipKey, Pursuit> pursuits = new LinkedHashMap<>();
    private final Map<ShipKey, Tear> staged = new LinkedHashMap<>();
    private final Map<ShipKey, Tear> locked = new LinkedHashMap<>();
    /** The tear each chaser was staged in, as it was staged: her seat and the crews told of it, till she ends. */
    private final Map<ShipKey, Tear> seated = new HashMap<>();
    /** When each chaser's catch was first solved in the lane: her approach begins. */
    private final Map<ShipKey, Long> approach = new HashMap<>();
    /** Each host a tear was made into, and the first tick she may come out on for it. */
    private final Map<ShipKey, Long> made = new HashMap<>();
    /** When each staged tear was staged: CLOSING was first told then, and its film started. */
    private final Map<ShipKey, Long> stagedOn = new HashMap<>();
    /** Since when a chase told has been outrun on end. */
    private final Map<ShipKey, Long> outrun = new HashMap<>();
    /** Each chaser's crews told of her chase, and the tear tick each was told. */
    private final Map<ShipKey, Map<ShipKey, Long>> told = new HashMap<>();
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
        end(chaser, null);
    }

    private void end(ShipKey chaser, Tell instead) {
        Pursuit was = pursuits.remove(chaser);
        Set<ShipKey> crews = Set.copyOf(told.getOrDefault(chaser, Map.of()).keySet());
        Optional<Tear> tear = Optional.ofNullable(seated.get(chaser));
        if (was != null && instead != null && !crews.isEmpty()) {
            ended.add(new Ended(was, instead, tear, crews));
        } else if (was != null && was.join() == ChaseJoin.BREAKING_IN) {
            ended.add(new Ended(was, Tell.BREAK_IN_FAILED, tear, crews));
        } else if (was != null && was.join() == ChaseJoin.PURSUING && !crews.isEmpty()) {
            ended.add(new Ended(was, Tell.CLOSING_CALLED_OFF, tear, crews));
        }
        told.remove(chaser);
        seated.remove(chaser);
        approach.remove(chaser);
        outrun.remove(chaser);
        for (Map<ShipKey, Tear> tears : List.of(staged, locked)) {
            for (Map.Entry<ShipKey, Tear> each : List.copyOf(tears.entrySet())) {
                if (each.getValue().chasers().contains(chaser)) {
                    Tear rest = each.getValue().without(chaser);
                    if (rest.chasers().isEmpty()) {
                        tears.remove(each.getKey());
                    } else {
                        tears.put(each.getKey(), rest);
                    }
                }
            }
        }
        stagedOn.keySet().retainAll(staged.keySet());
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
     * @return whether any crew was told of her chase, in this pursuit
     */
    boolean closingToldOf(ShipKey chaser) {
        return !told.getOrDefault(chaser, Map.of()).isEmpty();
    }

    /** @return every pursuit, in the order they were ordered */
    List<Pursuit> all() {
        return List.copyOf(pursuits.values());
    }

    /**
     * Her pursuit's solve, every {@link SlipstreamSolve#RESOLVE_TICKS}. Kept for her Helm whatever it says; ignored
     * once her tear is locked or she is in, or it failed. One who has caught up keeps that catch while she waits
     * alongside. A chase told that is outrun ({@code NOT_FASTER}, {@code SHE_IS_FASTER} or {@code CATCH_TOO_LATE})
     * on every solve for {@link #AWAY_TICKS} ends: she got away.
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
        if (solve.catchable()) {
            approach.putIfAbsent(chaser, now);
            outrun.remove(chaser);
        } else if (outrunBy(solve.why()) && closingToldOf(chaser)) {
            long since = outrun.computeIfAbsent(chaser, ignored -> now);
            if (now - since >= AWAY_TICKS) {
                Pursuit lost = pursuits.get(chaser);
                end(chaser, Tell.GOT_AWAY);
                pursuits.put(chaser, lost.with(ChaseJoin.FAILED, lost.solved(), lost.tearTick(), solve.why()));
            }
        } else {
            outrun.remove(chaser);
        }
    }

    /** @return whether a refusal says the ship chased is getting away: too fast for her, or too far ahead */
    static boolean outrunBy(Refusal why) {
        return why == Refusal.NOT_FASTER || why == Refusal.SHE_IS_FASTER || why == Refusal.CATCH_TOO_LATE;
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
     * Stages each host's next tear from the pursuits solved catchable, moves a staged tear only later as its catches
     * do, and locks it {@link #NOTICE_TICKS} before its first tick: then its chasers are
     * {@link ChaseJoin#BREAKING_IN}, each on her own tick.
     *
     * @param lanes the lanes
     * @param now the tick
     * @return the tears staged and locked on this tick
     */
    Planned plan(Lanes lanes, long now) {
        List<Tear> stagedNow = stage(lanes, now);
        List<Tear> lockedNow = new ArrayList<>();
        for (Tear tear : List.copyOf(staged.values())) {
            Tear now1 = tear;
            long first = tear.tick();
            for (ShipKey chaser : tear.chasers()) {
                Optional<SlipstreamSolve.Catch> solve = pursuits.get(chaser).solved()
                        .filter(SlipstreamSolve.Catch::catchable);
                if (solve.isEmpty()) {
                    // Outrun for now, or ahead of her: she waits on, out of this tear, told what she was.
                    now1 = now1.without(chaser);
                } else {
                    first = Math.max(first, solve.get().catchTick());
                }
            }
            if (now1.chasers().isEmpty()) {
                staged.remove(tear.host());
                stagedOn.remove(tear.host());
                continue;
            }
            // ADR-0187 D20: she sped up and her lane no longer has the room told: the tear comes sooner, to what fits
            // before she arrives, but never under the film's floor from when it was first told; her arrival waits for
            // the rest (holds).
            Long arrival = lanes.arrivalOf(tear.host());
            if (arrival != null) {
                long fits = arrival - SlipstreamSolve.JOIN_MIN_TICKS
                        - ChaseBerths.beat(tear.kind(), now1.chasers().size() - 1);
                long floor = Math.max(stagedOn.getOrDefault(tear.host(), now) + ChaseBerths.APPROACH_FLOOR_TICKS,
                        now + NOTICE_TICKS + 1);
                if (first > fits && first > floor) {
                    first = Math.max(Math.max(fits, floor), catchesOf(now1));
                }
            }
            now1 = now1.at(first);
            if (now >= now1.tick() - NOTICE_TICKS) {
                staged.remove(tear.host());
                stagedOn.remove(tear.host());
                locked.put(tear.host(), now1);
                for (ShipKey chaser : now1.chasers()) {
                    Pursuit p = pursuits.get(chaser);
                    pursuits.put(chaser, p.with(ChaseJoin.BREAKING_IN, p.solved(), now1.tickOf(chaser), Refusal.NONE));
                }
                lockedNow.add(now1);
            } else {
                staged.put(tear.host(), now1);
            }
        }
        return new Planned(stagedNow, lockedNow);
    }

    /** @return the latest catch of a tear's chasers: no tear comes before it */
    private long catchesOf(Tear tear) {
        long latest = 0;
        for (ShipKey chaser : tear.chasers()) {
            latest = Math.max(latest, pursuits.get(chaser).solved().filter(SlipstreamSolve.Catch::catchable)
                    .map(SlipstreamSolve.Catch::catchTick).orElse(0L));
        }
        return latest;
    }

    private boolean inATear(ShipKey chaser) {
        return staged.values().stream().anyMatch(t -> t.chasers().contains(chaser))
                || locked.values().stream().anyMatch(t -> t.chasers().contains(chaser));
    }

    private List<Tear> stage(Lanes lanes, long now) {
        Map<ShipKey, List<Pursuit>> byHost = new LinkedHashMap<>();
        for (Pursuit p : pursuits.values()) {
            if (p.join() == ChaseJoin.PURSUING && p.solved().filter(SlipstreamSolve.Catch::catchable).isPresent()
                    && !inATear(p.chaser())) {
                byHost.computeIfAbsent(lanes.hostOf(p.chased()), host -> new ArrayList<>()).add(p);
            }
        }
        List<Tear> made = new ArrayList<>();
        for (Map.Entry<ShipKey, List<Pursuit>> entry : byHost.entrySet()) {
            ShipKey host = entry.getKey();
            Long arrival = lanes.arrivalOf(host);
            if (staged.containsKey(host) || locked.containsKey(host) || arrival == null) {
                continue;
            }
            List<Pursuit> waiting = new ArrayList<>(entry.getValue());
            long earliestApproach = waiting.stream().mapToLong(p -> approach.getOrDefault(p.chaser(), now)).min()
                    .orElse(now);
            boolean awaited = pursuits.values().stream().anyMatch(p -> p.join() == ChaseJoin.PURSUING
                    && p.solved().isEmpty() && lanes.underWay(p.chaser()) && !inATear(p.chaser())
                    && lanes.hostOf(p.chased()).equals(host));
            if (awaited && now < earliestApproach + WINDOW_TICKS) {
                continue;
            }
            waiting.sort(Comparator.comparingLong(p -> p.solved().orElseThrow().catchTick()));
            long earliest = waiting.get(0).solved().orElseThrow().catchTick();
            List<Pursuit> group = new ArrayList<>();
            for (Pursuit p : waiting) {
                if (p.solved().orElseThrow().catchTick() <= earliest + WINDOW_TICKS) {
                    group.add(p);
                }
            }
            group.sort(Comparator.comparingLong(Pursuit::since));
            while (group.size() > ChaseBerths.MOST) {
                group.remove(group.size() - 1);
            }
            Warp.Kind kind = lanes.kindOf(host);
            long first = firstOf(group, now, arrival, kind);
            Map<BubbleSlots.Side, Integer> ranks = new HashMap<>();
            double longest = 0;
            for (Pursuit p : group) {
                longest = Math.max(longest, lanes.lengthOf(p.chaser()));
            }
            int metres = (int) Math.min(0xFFFF, Math.ceil(longest - 1e-9));
            Map<ShipKey, Seat> seats = new HashMap<>();
            List<ShipKey> chasers = new ArrayList<>();
            for (Pursuit p : group) {
                int rank = ranks.merge(p.side(), 1, Integer::sum) - 1 + lanes.onSide(host, p.side());
                seats.put(p.chaser(), new Seat(ChaseBerths.of(p.side().ordinal(), rank), chasers.size(),
                        group.size(), metres));
                chasers.add(p.chaser());
            }
            Tear tear = new Tear(host, first, kind, chasers, seats);
            staged.put(host, tear);
            stagedOn.put(host, now);
            for (ShipKey chaser : chasers) {
                seated.put(chaser, tear);
            }
            made.add(tear);
        }
        return made;
    }

    /**
     * @return the first's tick of a group: its latest catch, and no sooner than the approach the films are told from
     *     now, when CLOSING is first told: as long as the lane has time for, never under the film's floor
     */
    private static long firstOf(List<Pursuit> group, long now, long arrival, Warp.Kind kind) {
        long room = arrival - SlipstreamSolve.JOIN_MIN_TICKS - ChaseBerths.beat(kind, group.size() - 1) - now;
        long first = now + Math.max(NOTICE_TICKS, ChaseBerths.approach(room));
        for (Pursuit p : group) {
            first = Math.max(first, p.solved().orElseThrow().catchTick());
        }
        return first;
    }

    /**
     * ADR-0187 D20: the first tick each host may come out of warp on, for the break-ins staged, locked or made into
     * her: the last of a tear's tears and {@link SlipstreamSolve#JOIN_MIN_TICKS} after it, so that a late catch the
     * lane allowed is seen through before her bubble opens.
     *
     * @param now the tick
     * @return each such host's first tick out; a host none needs is absent
     */
    Map<ShipKey, Long> holds(long now) {
        made.values().removeIf(tick -> tick <= now);
        Map<ShipKey, Long> out = new HashMap<>(made);
        for (Map<ShipKey, Tear> tears : List.of(staged, locked)) {
            for (Tear tear : tears.values()) {
                out.merge(tear.host(), tear.last() + SlipstreamSolve.JOIN_MIN_TICKS, Math::max);
            }
        }
        return out;
    }

    /**
     * @param host a bubble's owner
     * @return the chasers staged or locked in a tear into it, or come in through one and still pursuing
     */
    List<ShipKey> chasersInto(ShipKey host) {
        List<ShipKey> out = new ArrayList<>();
        for (Map.Entry<ShipKey, Tear> each : seated.entrySet()) {
            if (each.getValue().host().equals(host) && pursuits.containsKey(each.getKey())) {
                out.add(each.getKey());
            }
        }
        return out;
    }

    /** @return the tears staged and not yet locked: their CLOSING is told, and told again when it moves */
    List<Tear> staged() {
        return List.copyOf(staged.values());
    }

    /**
     * @param chaser a chaser
     * @return the tear she was staged in, as it was staged, until her pursuit ends: her seat, and who came with her
     */
    Optional<Tear> tearOf(ShipKey chaser) {
        return Optional.ofNullable(seated.get(chaser));
    }

    /**
     * @param chaser a chaser
     * @param crew a ship whose crew may be told of her chase
     * @return the tear tick they were last told for her, or null when they were not told
     */
    Long toldAt(ShipKey chaser, ShipKey crew) {
        return told.getOrDefault(chaser, Map.of()).get(crew);
    }

    /**
     * That ship's crew were told of her chase, for this tear tick: they are told its ending too.
     *
     * @param chaser the chaser
     * @param crew the ship whose crew were told
     * @param tick the tear tick they were told
     */
    void toldTo(ShipKey chaser, ShipKey crew, long tick) {
        if (pursuits.containsKey(chaser)) {
            told.computeIfAbsent(chaser, ignored -> new LinkedHashMap<>()).put(crew, tick);
        }
    }

    /**
     * @param told the tear tick a crew was last told, or null
     * @param tick her tear tick now
     * @return whether they are told it (again): never told, or it moved by more than {@link #RETELL_TICKS}
     */
    static boolean tellAgain(Long told, long tick) {
        return told == null || Math.abs(told - tick) > RETELL_TICKS;
    }

    /** What a pursuit that ended still owes the crews it told something. */
    enum Tell {
        /** Its crews were told she was closing and she never broke in: they are told it came to nothing. */
        CLOSING_CALLED_OFF,
        /** Her break-in was locked and she was never moved in: everyone it was told to is told it failed. */
        BREAK_IN_FAILED,
        /** She was outrun while both were in warp: everyone it was told to is told she got away. */
        GOT_AWAY
    }

    /**
     * One pursuit's end, as it stood when it ended.
     *
     * @param pursuit the pursuit as it was when it ended
     * @param tell what is owed
     * @param tear the tear she was staged in, if any: her seat
     * @param toldTo the ships whose crews were told of her chase
     */
    record Ended(Pursuit pursuit, Tell tell, Optional<Tear> tear, Set<ShipKey> toldTo) {
        Ended {
            Objects.requireNonNull(pursuit, "pursuit");
            Objects.requireNonNull(tell, "tell");
            Objects.requireNonNull(tear, "tear");
            toldTo = Set.copyOf(new LinkedHashSet<>(toldTo));
        }
    }

    /**
     * Every way a pursuit ends (cancelled, failed, replaced by another order, outrun, or her warp over) goes through
     * here; one whose crews were told something and given nothing since is kept until it is told.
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
     * @return the locked tears whose last chaser's tick has come, each given once
     */
    List<Tear> due(long now) {
        List<Tear> due = new ArrayList<>();
        for (Tear tear : List.copyOf(locked.values())) {
            if (tear.last() <= now) {
                locked.remove(tear.host());
                made.merge(tear.host(), tear.last() + SlipstreamSolve.JOIN_MIN_TICKS, Math::max);
                due.add(tear);
            }
        }
        return due;
    }
}
