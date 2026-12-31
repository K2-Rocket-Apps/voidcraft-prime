package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The crashes that are run with every version of the material table, each run once however many ask for it. */
final class TableRuns {

    private static final Map<String, CrashReport> DONE = new ConcurrentHashMap<>();

    private TableRuns() {
    }

    /** Two of the third Endeavour, nose to nose. */
    static CrashReport noseToNose(String table, double speed) {
        return DONE.computeIfAbsent(table + " " + speed, key -> {
            LabHull ship = Crashes.ship("endeavour3");
            return Crashes.keep(CrashLab.run(Approach.noseToNose(ship, ship, speed, LabTables.named(table)))).report();
        });
    }

    /** Two different ships at 60 m/s at an angle chosen by a seed. */
    static CrashReport pair(String table, String pair) {
        return DONE.computeIfAbsent(table + " " + pair, key -> {
            String[] names = pair.split(" ");
            MaterialTable materials = LabTables.named(table);
            return Crashes.keep(CrashLab.run(Approach.seeded(Crashes.ship(names[0]), Crashes.ship(names[1]), 60.0,
                    1049, materials))).report();
        });
    }

    /** Fails a miss with today's weights, and only prints one with another version. */
    static void mark(String table, boolean met, String what, CrashReport report) {
        if (table.equals(LabTables.TODAY)) {
            assertTrue(met, () -> "not " + what + "\n" + report.text());
        } else if (!met) {
            System.out.printf(Locale.ROOT, "MISSED with table %s, reported and not failed: %s%n", table, what);
        }
    }
}
