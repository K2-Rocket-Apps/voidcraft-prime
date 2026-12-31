package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashJudge;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.Fault;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * P2-1, P2-3, P2-4 and P2-7: two different ships hit each other at 60 m/s at an angle chosen by a seed. A few small
 * pairs run on every build. All 406 pairs run with {@code ./gradlew crashLabTest}, and
 * {@code -Pcrashlab.shard=2/8} runs the second eighth of them.
 */
class ShipPairCrashTest {

    private static final double SPEED = 60.0;
    private static final long SEED = 1049;

    private static final Map<String, CrashReport> DONE = new ConcurrentHashMap<>();

    /** The pairs that run on every build. */
    static Stream<String> sample() {
        return Stream.of("escape_pod shuttle", "shuttle halcyon", "tow_tug survey_skiff", "halcyon endeavour3",
                "fleet_corvette target_drone", "capture_corvette endeavour", "shield_gunboat tender",
                "resolute endeavour5");
    }

    /** Every pair of two different ships, or this process's share of them. */
    static Stream<String> all() {
        List<String> names = LabShips.names();
        List<String> pairs = new ArrayList<>();
        for (int one = 0; one < names.size(); one++) {
            for (int other = one + 1; other < names.size(); other++) {
                pairs.add(names.get(one) + " " + names.get(other));
            }
        }
        assertEquals(406, pairs.size());
        String[] shard = System.getProperty("voidcraft.crashlab.shard", "1/1").split("/");
        int part = Integer.parseInt(shard[0]) - 1;
        int parts = Integer.parseInt(shard[1]);
        return IntStream.range(0, pairs.size()).filter(index -> index % parts == part).mapToObj(pairs::get);
    }

    private static CrashReport crash(String pair, long seed) {
        return DONE.computeIfAbsent(pair + " " + seed, key -> {
            String[] names = pair.split(" ");
            return Crashes.keep(CrashLab.runBothWays(Approach.seeded(Crashes.ship(names[0]), Crashes.ship(names[1]),
                    SPEED, seed, Crashes.TODAY))).report();
        });
    }

    private static void has(CrashReport report, Fault.Kind... none) {
        Crashes.crashed(report);
        for (Fault.Kind kind : none) {
            assertTrue(!report.has(kind), report::text);
        }
    }

    @ParameterizedTest
    @MethodSource("sample")
    void theyBreakEachOtherAndTheirOrderChangesNothing(String pair) {
        has(crash(pair, SEED), Fault.Kind.ORDER, Fault.Kind.NOT_A_NUMBER, Fault.Kind.CELLS_AND_WEIGHT);
    }

    @ParameterizedTest
    @MethodSource("sample")
    void theyBreakWhileTheyCloseAndDoNotBounce(String pair) {
        CrashReport report = crash(pair, SEED);
        has(report, Fault.Kind.BOUNCED, Fault.Kind.BROKE_TOO_LATE);
        assertTrue(report.meeting().separationShare() <= CrashJudge.SEPARATION, report::text);
    }

    @ParameterizedTest
    @MethodSource("sample")
    void noTwoBlocksAreInOnePlace(String pair) {
        CrashReport report = crash(pair, SEED);
        has(report, Fault.Kind.OVERLAP);
        assertEquals(0, report.marked(), () -> "overlap no motion caused, in a crash that has none\n" + report.text());
    }

    @ParameterizedTest
    @MethodSource("sample")
    void theDamageSlowedThemAndTheSumsClose(String pair) {
        CrashReport report = crash(pair, SEED);
        has(report, Fault.Kind.UNPAID_DAMAGE, Fault.Kind.ENERGY, Fault.Kind.MOMENTUM);
        assertTrue(report.unpaidShare() <= CrashJudge.UNPAID, report::text);
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @MethodSource("all")
    void everyPair(String pair) {
        String[] names = pair.split(" ");
        CrashRun run = CrashLab.runBothWays(Approach.seeded(Crashes.ship(names[0]), Crashes.ship(names[1]), SPEED, SEED,
                Crashes.TODAY));
        System.out.println(pair + ": " + run.pieces());
        Crashes.accepted(run);
        assertEquals(0, run.report().marked(), run.report()::text);
    }

    static Stream<Long> manySeeds() {
        return IntStream.rangeClosed(1, 200).mapToObj(Long::valueOf);
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @MethodSource("manySeeds")
    void oneSmallPairAtManyAngles(long seed) {
        CrashReport report = crash("halcyon shuttle", seed);
        Crashes.crashed(report);
        assertEquals("[]", report.faults().toString(), report::text);
    }
}
