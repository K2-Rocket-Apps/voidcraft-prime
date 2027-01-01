package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 D20, the owner's chase of 30 December 2026 ("i chase at warp 9 they are warp 2, it said chase over, i get
 * out first then the ship gets out 10 sec later"): over every warp factor 1 to 9 of both ships, Warp, Transwarp and
 * Riptide, start gaps and lane lengths, a chaser faster than her by the chase rule who reaches her in the lane before
 * her lane ends HAS caught her: the tear is made, while both are still in transit, and her bubble stays shut for the
 * break-in after it. One who cannot reach her is never torn in. Whatever the case, a chaser under SLIPSTREAM never
 * passes her and never comes out before her while her chase lives, and every approach told is at least the film's
 * floor.
 *
 * <p>It runs the real {@link WarpChases} book, {@link SlipstreamSolve} and {@link ChasePacer}, in the runtime's order
 * (the drive's step, where a ship at the end of her lane comes out, then the chase), over lanes that keep each ship's
 * transit as {@code WarpMachine} does: a start tick, a start permille and a length, its place floored.
 */
class ChasePropertyTest {

    private static final ShipKey HER = new ShipKey(9);
    private static final long HER_DEPARTS = 100;

    /** One ship's drive in the lane, as {@code WarpRecord} holds it. */
    private static final class Drive {
        final ShipKey key;
        int factor;
        final Warp.Kind kind;
        final long departs;
        boolean transit;
        boolean bubble;
        long start;
        int startPermille;
        long ticks;
        Long out;

        Drive(ShipKey key, int factor, Warp.Kind kind, long departs) {
            this.key = key;
            this.factor = factor;
            this.kind = kind;
            this.departs = departs;
        }

        int reached(long tick) {
            long elapsed = Math.max(0, tick - start);
            long total = Math.max(1, ticks);
            return elapsed >= total ? 1000 : (int) Math.min(1000, startPermille + (1000L - startPermille) * elapsed
                    / total);
        }

        void rebase(int at, long tick, long length) {
            startPermille = at;
            start = tick;
            ticks = length;
        }
    }

    /** The lanes, as the runtime gives them to the book and the pacer. */
    private static final class Lane implements WarpChases.Lanes, ChasePacer.Transits {
        final Map<ShipKey, Drive> drives = new LinkedHashMap<>();
        final long base;
        long now;

        Lane(long base) {
            this.base = base;
        }

        long transitOf(int factor) {
            return Math.max(1, Math.round(base / WarpFactors.speed(factor)));
        }

        @Override
        public ShipKey hostOf(ShipKey chased) {
            return chased;
        }

        @Override
        public Long arrivalOf(ShipKey host) {
            Drive d = drives.get(host);
            return d.transit ? d.start + Math.max(1, d.ticks) : null;
        }

        @Override
        public boolean underWay(ShipKey chaser) {
            Drive d = drives.get(chaser);
            return d.transit || d.out == null && !d.bubble;
        }

        @Override
        public Warp.Kind kindOf(ShipKey host) {
            return drives.get(host).kind;
        }

        @Override
        public int onSide(ShipKey host, BubbleSlots.Side side) {
            return 0;
        }

        @Override
        public double lengthOf(ShipKey ship) {
            return 95.2;
        }

        @Override
        public Optional<SlipstreamSolve.Run> run(ShipKey ship) {
            Drive d = drives.get(ship);
            if (!d.transit) {
                return Optional.empty();
            }
            double rate = (1000.0 - d.startPermille) / Math.max(1, d.ticks);
            return rate > 0 ? Optional.of(new SlipstreamSolve.Run(d.start, d.startPermille, rate)) : Optional.empty();
        }

        @Override
        public boolean sameLane(ShipKey one, ShipKey other) {
            return true;
        }

        @Override
        public boolean inBubble(ShipKey ship) {
            return drives.get(ship).bubble;
        }

        /** As {@code WarpMachine.keep}. */
        @Override
        public void keep(ShipKey ship, int permille, long end) {
            Drive d = drives.get(ship);
            if (!d.transit || end <= now) {
                return;
            }
            int reached = d.reached(now);
            int at = Math.max(reached, Math.min(999, permille));
            if (reached < 1000) {
                d.rebase(at, now, end - now);
            }
        }

        /** As {@code WarpMachine.retime}. */
        @Override
        public void retime(ShipKey ship, long end) {
            Drive d = drives.get(ship);
            if (!d.transit || end <= now || d.start + Math.max(1, d.ticks) == end) {
                return;
            }
            int reached = d.reached(now);
            if (reached < 1000) {
                d.rebase(reached, now, end - now);
            }
        }

        /** As {@code WarpMachine.factor} in transit: what is left of her transit, by the speeds. */
        void factor(ShipKey ship, int factor) {
            Drive d = drives.get(ship);
            if (d.transit && d.factor != factor) {
                long total = Math.max(1, d.ticks);
                long remaining = total - Math.min(total, Math.max(0, now - d.start));
                d.rebase(d.reached(now), now, Math.max(1, Math.round(remaining * WarpFactors.speed(d.factor)
                        / WarpFactors.speed(factor))));
            }
            d.factor = factor;
        }
    }

    /** One chaser of a case. */
    private record Chaser(ShipKey key, int factor, long gap) {
    }

    /** A host's change of factor, so many ticks after her first tear was staged. */
    private record Change(long after, int factor) {
    }

    /** What happened. */
    private static final class Outcome {
        final Map<ShipKey, Long> tornIn = new HashMap<>();
        final Map<ShipKey, Long> staged = new HashMap<>();
        Long herOut;
        long herNaturalOut;
        long lastTear = -1;
        final List<String> wrong = new ArrayList<>();
    }

    private static Outcome fly(long base, Warp.Kind kind, int herFactor, List<Chaser> chasers,
            Optional<Change> change) {
        Lane lane = new Lane(base);
        Drive her = new Drive(HER, herFactor, kind, HER_DEPARTS);
        lane.drives.put(HER, her);
        for (Chaser c : chasers) {
            lane.drives.put(c.key(), new Drive(c.key(), c.factor(), kind, HER_DEPARTS + c.gap()));
        }
        WarpChases chases = new WarpChases();
        ChasePacer pacer = new ChasePacer();
        Outcome o = new Outcome();
        o.herNaturalOut = HER_DEPARTS + lane.transitOf(herFactor);
        Map<ShipKey, Long> joinAt = new HashMap<>();
        Set<ShipKey> levelled = new LinkedHashSet<>();
        Long firstStaged = null;
        long end = HER_DEPARTS + lane.transitOf(1) * 3 + 2_000;
        for (long t = 0; t < end; t++) {
            lane.now = t;
            // P6: the drives.
            for (Drive d : lane.drives.values()) {
                if (!d.transit && d.out == null && !d.bubble && t == d.departs) {
                    d.transit = true;
                    d.rebase(0, t, lane.transitOf(d.factor));
                } else if (d.transit && d.reached(t) >= 1000) {
                    d.transit = false;
                    d.out = t;
                }
            }
            if (her.out != null && o.herOut == null) {
                o.herOut = her.out;
            }
            for (Chaser c : chasers) {
                if (t == HER_DEPARTS + c.gap() - 40) {
                    chases.pursue(c.key(), HER, 1, BubbleSlots.Side.BEHIND, t);
                }
                Drive d = lane.drives.get(c.key());
                Optional<WarpChases.Pursuit> p = chases.of(c.key());
                boolean alive = p.isPresent() && (p.get().join() == Warp.ChaseJoin.PURSUING
                        || p.get().join() == Warp.ChaseJoin.BREAKING_IN);
                if (alive && d.transit && her.transit && d.reached(t) > her.reached(t) + 1) {
                    o.wrong.add(c.key() + " passed her at " + t + ": " + d.reached(t) + " to " + her.reached(t));
                }
                if (alive && d.out != null && d.out == t && her.out == null) {
                    o.wrong.add(c.key() + " came out at " + t + " before her, chase still " + p.get().join());
                }
            }
            if (change.isPresent() && firstStaged != null && t == firstStaged + change.get().after()) {
                lane.factor(HER, change.get().factor());
            }
            // P8: the chase, in the runtime's order.
            levelled.addAll(pacer.keepChasers(chases, lane, t));
            boolean every = t % SlipstreamSolve.RESOLVE_TICKS == 0;
            if (every || !levelled.isEmpty()) {
                for (WarpChases.Pursuit pursuit : chases.all()) {
                    if (pursuit.join() != Warp.ChaseJoin.PURSUING || !(every || levelled.contains(pursuit.chaser()))) {
                        continue;
                    }
                    Drive mine = lane.drives.get(pursuit.chaser());
                    if (mine.out != null) {
                        chases.failed(pursuit.chaser(), Warp.Refusal.NOTHING_ARMED);
                        continue;
                    }
                    if (her.out != null) {
                        chases.failed(pursuit.chaser(), WarpChaseRules.outrunAtEnd(pursuit)
                                .orElse(Warp.Refusal.NO_WARP_READING));
                        continue;
                    }
                    Optional<SlipstreamSolve.Run> yours = lane.run(pursuit.chaser());
                    Optional<SlipstreamSolve.Run> hers = lane.run(HER);
                    if (yours.isEmpty() || hers.isEmpty()) {
                        continue;
                    }
                    chases.solved(pursuit.chaser(), SlipstreamSolve.solve(pacer.natural(HER, hers.get(), t),
                            SlipstreamSolve.chaseFactor(her.factor, kind), pacer.natural(pursuit.chaser(),
                                    yours.get(), t), SlipstreamSolve.chaseFactor(mine.factor, kind), t), t);
                }
                levelled.clear();
            }
            WarpChases.Planned planned = chases.plan(lane, t);
            for (WarpChases.Tear tear : planned.staged()) {
                firstStaged = firstStaged == null ? t : firstStaged;
                for (ShipKey c : tear.chasers()) {
                    o.staged.putIfAbsent(c, t);
                }
                if (tear.tick() - t < ChaseBerths.APPROACH_FLOOR_TICKS) {
                    o.wrong.add("a tear staged at " + t + " told only " + (tear.tick() - t) + " ticks ahead");
                }
            }
            for (WarpChases.Tear tear : planned.locked()) {
                for (ShipKey c : tear.chasers()) {
                    joinAt.put(c, tear.tickOf(c));
                }
            }
            chases.due(t);
            for (Map.Entry<ShipKey, Long> join : List.copyOf(joinAt.entrySet())) {
                if (join.getValue() != t) {
                    continue;
                }
                joinAt.remove(join.getKey());
                Drive mine = lane.drives.get(join.getKey());
                if (!mine.transit || !her.transit) {
                    o.wrong.add(join.getKey() + "'s tear at " + t + " came after " + (her.transit ? "her own"
                            : "HER") + " arrival");
                    continue;
                }
                chases.joined(join.getKey());
                mine.transit = false;
                mine.bubble = true;
                o.tornIn.put(join.getKey(), t);
                o.lastTear = Math.max(o.lastTear, t);
            }
            pacer.holdHosts(chases, lane, t);
            levelled.addAll(pacer.keepChasers(chases, lane, t));
            if (her.out != null && joinAt.isEmpty() && chasers.stream().allMatch(c -> {
                Drive d = lane.drives.get(c.key());
                return d.out != null || d.bubble;
            })) {
                break;
            }
        }
        if (o.lastTear >= 0 && o.herOut != null && o.herOut < o.lastTear + SlipstreamSolve.JOIN_MIN_TICKS) {
            o.wrong.add("her bubble opened at " + o.herOut + ", " + (o.herOut - o.lastTear) + " ticks after the tear");
        }
        return o;
    }

    /** Where she would be caught on her own pace, continuous, or -1 when he is not faster by the chase rule. */
    private static double catchTick(long base, Warp.Kind kind, int herFactor, int yourFactor, long gap) {
        if (SlipstreamSolve.chaseFactor(yourFactor, kind) <= SlipstreamSolve.chaseFactor(herFactor, kind)) {
            return -1;
        }
        double rh = 1000.0 / Math.round(base / WarpFactors.speed(herFactor));
        double rc = 1000.0 / Math.round(base / WarpFactors.speed(yourFactor));
        return HER_DEPARTS + gap + rh * gap / (rc - rh);
    }

    @Test
    void fasterAndInReachOfHerIsACatchOverEveryFactorKindGapAndLane() {
        int caught = 0;
        int lost = 0;
        for (long base : new long[] {150, 436, 1_200}) {
            for (Warp.Kind kind : Warp.Kind.values()) {
                for (int hers = WarpFactors.MIN; hers <= WarpFactors.MAX; hers++) {
                    for (int yours = WarpFactors.MIN; yours <= WarpFactors.MAX; yours++) {
                        for (long gap : new long[] {0, 60, 300, 900}) {
                            String name = "base " + base + " " + kind + " her " + hers + " yours " + yours + " gap "
                                    + gap;
                            ShipKey me = new ShipKey(11);
                            Outcome o = fly(base, kind, hers, List.of(new Chaser(me, yours, gap)), Optional.empty());
                            if (!o.wrong.isEmpty()) {
                                fail(name + ": " + o.wrong);
                            }
                            double at = catchTick(base, kind, hers, yours, gap);
                            long herOut = o.herNaturalOut;
                            if (at >= 0 && at < herOut - 2 * SlipstreamSolve.RESOLVE_TICKS) {
                                assertTrue(o.tornIn.containsKey(me), name + ": caught at " + at + " before her "
                                        + herOut + ", but no tear");
                                assertTrue(o.herOut != null, name + ": she came out");
                                long hold = o.herOut - herOut;
                                assertTrue(hold <= ChaseBerths.APPROACH_FLOOR_TICKS + SlipstreamSolve.JOIN_MIN_TICKS
                                        + WarpChases.WINDOW_TICKS, name + ": her arrival held " + hold);
                                caught++;
                            } else if (at < 0 || at > herOut + 2 * SlipstreamSolve.RESOLVE_TICKS) {
                                assertTrue(o.tornIn.isEmpty(), name + ": out of reach, yet torn in at " + o.tornIn);
                                assertEquals(herOut, o.herOut, name + ": her arrival is hers");
                                lost++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(caught > 300 && lost > 300, "both kinds of case flown: " + caught + " caught, " + lost + " not");
    }

    /** The owner's own: warp 9 after a warp 2 whose trip he started late, and his EMERGENCY warp is the same lane. */
    @Test
    void theOwnersChaseIsCaughtBeforeEitherIsOut() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            ShipKey me = new ShipKey(11);
            Outcome o = fly(436, kind, 2, List.of(new Chaser(me, 9, 600)), Optional.empty());
            assertTrue(o.wrong.isEmpty(), kind + ": " + o.wrong);
            assertTrue(o.tornIn.containsKey(me), kind + ": torn in");
        }
    }

    /** Several chasers in one tear: every one torn in, and her bubble shut till the last is seen through. */
    @Test
    void severalChasersInOneTearAreAllTornIn() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (long base : new long[] {150, 436, 1_200}) {
                List<Chaser> three = List.of(new Chaser(new ShipKey(11), 9, 200), new Chaser(new ShipKey(12), 8, 120),
                        new Chaser(new ShipKey(13), 7, 60));
                Outcome o = fly(base, kind, 2, three, Optional.empty());
                assertTrue(o.wrong.isEmpty(), kind + " " + base + ": " + o.wrong);
                assertEquals(3, o.tornIn.size(), kind + " " + base + ": all three torn in, " + o.tornIn);
            }
        }
    }

    /** She speeds up or slows down in the approach: while he is still the faster, he is still torn in. */
    @Test
    void sheChangesHerFactorInTheApproach() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (int to : new int[] {1, 3, 5, 6}) {
                for (long after : new long[] {1, 30, 90}) {
                    ShipKey me = new ShipKey(11);
                    Outcome o = fly(436, kind, 2, List.of(new Chaser(me, 9, 300)),
                            Optional.of(new Change(after, to)));
                    String name = kind + " to " + to + " after " + after;
                    assertTrue(o.wrong.isEmpty(), name + ": " + o.wrong);
                    assertTrue(o.tornIn.containsKey(me), name + ": still the faster, torn in");
                }
            }
            // As fast as he is by the chase rule: she gets away, and he is never past her.
            ShipKey me = new ShipKey(11);
            int same = kind == Warp.Kind.NORMAL ? 8 : 9;
            Outcome o = fly(436, kind, 2, List.of(new Chaser(me, 9, 300)), Optional.of(new Change(1, same)));
            assertTrue(o.wrong.isEmpty(), kind + " as fast: " + o.wrong);
            assertTrue(o.tornIn.isEmpty(), kind + " as fast: she gets away");
        }
    }
}
