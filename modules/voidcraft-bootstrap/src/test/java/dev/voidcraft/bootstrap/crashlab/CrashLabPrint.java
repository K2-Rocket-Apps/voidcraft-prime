package dev.voidcraft.bootstrap.crashlab;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.LabFeet;
import dev.voidcraft.engine.lab.LabFloat;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabKeel;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.MeetingReport;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;

/**
 * P2-12: prints what follows from the block table and the hulls alone, and beside it P2-2 and P2-3 for each version of
 * the table. Run it with {@code ./gradlew crashLabPrint}. {@code -Pcrashlab.tables=today,B} picks the versions and
 * {@code -Pcrashlab.ships=halcyon,strake} the ships.
 */
public final class CrashLabPrint {

    private CrashLabPrint() {
    }

    public static void main(String[] args) {
        List<String> tables = list(args, 0, LabTables.NAMES);
        List<String> ships = list(args, 1, LabShips.names());
        for (String table : tables) {
            System.out.println(ships(LabTables.named(table), ships));
        }
        System.out.println(crashes(tables));
    }

    private static List<String> list(String[] args, int index, List<String> all) {
        return args.length <= index || args[index].isEmpty() ? all : List.of(args[index].split(","));
    }

    /** One line for each ship, without the stone plate, for one version of the table. */
    static String ships(MaterialTable table, List<String> names) {
        StringBuilder text = new StringBuilder("Ships with table " + table.label() + ", without the stone plate\n");
        text.append(String.format("%-19s %9s %10s %-13s %7s %7s %7s %-8s %6s %6s %6s %9s %9s %9s  %s%n", "ship",
                "blocks", "tonnes", "floats sealed", "draught", "keel", "level", "carries", "feet 2", "feet 4",
                "feet10", "snaps m/s", "soil 1m/s", "lift in g", "tips afloat"));
        for (String name : names) {
            LabHull ship = Crashes.ship(name);
            LabKeel keel = LabKeel.onRock(ship, table);
            LabFloat water = LabFloat.sealed(ship, table);
            OptionalDouble soil = keel.depthInSoil(table, 1.0);
            text.append(String.format(Locale.ROOT, "%-19s %,9d %,10.0f %-13s %7s %7.2f %7.2f %-8s %6d %6d %6d %9s %9s"
                    + " %9.1f  %s%n", name, ship.count(), keel.kilograms() / 1e3, water.floats() ? "yes" : "no, sinks",
                    water.floats() ? String.format(Locale.ROOT, "%.1f", water.draught()) : "-", keel.share(),
                    keel.level() / (keel.kilograms() * LabKeel.GRAVITY), keel.carriesHer() ? "yes" : "no",
                    LabFeet.needed(keel.kilograms(), 2),
                    LabFeet.needed(keel.kilograms(), 4), LabFeet.needed(keel.kilograms(), 10), snaps(ship, table),
                    soil.isPresent() ? String.format(Locale.ROOT, "%.1f", soil.getAsDouble()) : "no end",
                    Crashes.lift(name) / (keel.kilograms() * LabKeel.GRAVITY), afloat(water)));
        }
        return text.toString();
    }

    /**
     * The speed at which her own motion is as much work as it takes to tear the weakest plane across her that leaves a
     * quarter of her on both sides. No slower hit can snap her, whatever she hits.
     */
    private static String snaps(LabHull ship, MaterialTable table) {
        EngineBody body = new EngineBody(new BodyStart(new BodyId(1), BodyKind.HULL, ship.with(table), BodyMotion.still(
                WorldPoint.ORIGIN, Rotation.IDENTITY), List.of(), List.of()), table);
        double work = body.weakestPlane() * RegionConfig.STANDARD.snapWork();
        return Double.isInfinite(work) ? "never" : String.format(Locale.ROOT, "%.1f",
                Math.sqrt(2 * work / body.mass().kilograms()));
    }

    private static String afloat(LabFloat water) {
        if (!water.floats()) {
            return "she sinks";
        }
        return water.tips() ? "yes" : String.format(Locale.ROOT, "no, leans %.1f degrees", water.lean());
    }

    /** P2-2 and P2-3 side by side for some versions of the table. */
    static String crashes(List<String> tables) {
        StringBuilder text = new StringBuilder("Two of Endeavour 3 nose to nose. Marks: 15.0 blocks at 60 m/s, 25.0 at"
                + " 100 m/s, apart no faster than 5% of the closing speed\n");
        text.append(String.format("%-8s %6s %8s %10s %10s %14s%n", "table", "m/s", "blocks", "apart m/s", "apart %",
                "thrown blocks"));
        for (String table : tables) {
            for (double speed : new double[] {60.0, 100.0}) {
                CrashReport report = TableRuns.noseToNose(table, speed);
                MeetingReport meeting = report.meeting();
                text.append(String.format(Locale.ROOT, "%-8s %6.0f %8.1f %10.2f %10.1f %13.1f%%%s%n", table, speed,
                        meeting.depth(), meeting.separationSpeed(), 100 * meeting.separationShare(),
                        100 * report.debrisShare(), report.faults().isEmpty() ? "" : "  REFUSED "
                                + report.faults().get(0)));
            }
        }
        return text.toString();
    }
}
