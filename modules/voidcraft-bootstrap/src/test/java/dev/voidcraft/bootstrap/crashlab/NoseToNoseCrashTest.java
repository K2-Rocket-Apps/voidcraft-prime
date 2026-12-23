package dev.voidcraft.bootstrap.crashlab;

import dev.voidcraft.engine.lab.CrashJudge;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.Fault;
import dev.voidcraft.engine.lab.LabTables;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * P2-2 and P2-3, once for each version of the material table. A miss with today's weights fails. A miss with another
 * version is printed and does not fail, but a run in which the ships do not hit each other at all fails with any.
 */
class NoseToNoseCrashTest {

    static Stream<Arguments> depths() {
        return LabTables.NAMES.stream().flatMap(table -> Stream.of(Arguments.of(table, 60.0, 15.0),
                Arguments.of(table, 100.0, 25.0)));
    }

    @ParameterizedTest(name = "table {0}, {1} m/s: at least {2} blocks deep")
    @MethodSource("depths")
    void endeavourThreeIntoEndeavourThree(String table, double speed, double blocks) {
        CrashReport report = TableRuns.noseToNose(table, speed);
        Crashes.crashed(report);
        TableRuns.mark(table, report.meeting().depth() >= blocks, "at least " + blocks + " blocks deep", report);
        TableRuns.mark(table, report.faults().isEmpty(), "nothing the judge refuses", report);
    }

    static Stream<Arguments> pairs() {
        List<String> pairs = List.of("halcyon endeavour3", "capture_corvette endeavour", "resolute endeavour5");
        return LabTables.NAMES.stream().flatMap(table -> pairs.stream().map(pair -> Arguments.of(table, pair)));
    }

    @ParameterizedTest(name = "table {0}, {1}")
    @MethodSource("pairs")
    void theyBreakWhileTheyCloseAndDoNotBounce(String table, String pair) {
        CrashReport report = TableRuns.pair(table, pair);
        Crashes.crashed(report);
        TableRuns.mark(table, !report.has(Fault.Kind.BROKE_TOO_LATE), "blocks break while the ships close", report);
        TableRuns.mark(table, report.meeting().separationShare() <= CrashJudge.SEPARATION,
                "apart no faster than a twentieth of the closing speed", report);
    }
}
