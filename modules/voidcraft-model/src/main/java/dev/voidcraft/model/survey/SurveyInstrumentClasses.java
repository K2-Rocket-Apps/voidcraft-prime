package dev.voidcraft.model.survey;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import java.util.Objects;

/**
 * The class tables of ADR-0184's five sensors, as plain data every module may read: the domain builds its component
 * rows from them, and the Fabric adapter its tooltips, so the two cannot drift apart.
 */
public final class SurveyInstrumentClasses {

    private static final long MINUTE = 60L * 20L;
    private static final List<ComponentGrade> ORDER = List.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD,
            ComponentGrade.CAPITAL, ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC);

    /** The four survey instruments, by block. */
    public enum Kind {
        /** Plan 8.6: reach from the body. */
        PLANET_SCANNER("planet_scanner", 80, new long[] {100_000, 200_000, 400_000, 800_000, 1_600_000},
                new long[5], new long[5]),
        /** Plan 8.7: the far planet scanner's reach within her own system. */
        DEEP_PLANET_SCANNER("deep_planet_scanner", 150,
                new long[] {1_000_000, 3_000_000, 3_000_000, 3_000_000, 3_000_000}, new long[5], new long[5]),
        /** Plan 8.8: how far ahead a flare is forecast; it reads the existing schedule, nothing random. */
        STELLAR_SCANNER("stellar_scanner", 100, new long[] {1, 1, 1, 1, 1}, new long[5],
                new long[] {5 * MINUTE, 10 * MINUTE, 15 * MINUTE, 30 * MINUTE, 60 * MINUTE}),
        /** Plan 8.9: objects, then anomalies within the secondary reach. */
        SPACE_SENSOR("space_sensor", 80, new long[] {5_000, 10_000, 20_000, 50_000, 100_000},
                new long[] {500, 1_000, 2_000, 5_000, 10_000}, new long[5]);

        private final String blockPath;
        private final int standardWatts;
        private final long[] range;
        private final long[] secondary;
        private final long[] flare;

        Kind(String blockPath, int standardWatts, long[] range, long[] secondary, long[] flare) {
            this.blockPath = blockPath;
            this.standardWatts = standardWatts;
            this.range = range;
            this.secondary = secondary;
            this.flare = flare;
        }

        /** @return the standard block's path in the {@code voidcraft} namespace */
        public String blockPath() {
            return blockPath;
        }

        /**
         * @param grade a class
         * @return its tuning: range, secondary reach, and the standard draw costed in that class
         */
        public SurveyInstrumentTuning tuning(ComponentGrade grade) {
            int i = index(grade);
            // Heat 20 a pass against cooling of 1 a tick: one pass a second closes the duty cycle exactly.
            return new SurveyInstrumentTuning(range[i], secondary[i], standardWatts, 20, 1, 60, 300).costedIn(grade);
        }

        /**
         * @param grade a class
         * @return how far ahead it forecasts a flare, in ticks; 0 for every instrument but the solar system scanner
         */
        public long flareWarningTicks(ComponentGrade grade) {
            return flare[index(grade)];
        }
    }

    /** The long-range array's block path. */
    public static final String LONG_RANGE_ARRAY_BLOCK = "long_range_array";

    private static final int[] LONG_RANGE_REACH = {50_000, 200_000, 1_000_000, 3_000_000, 6_000_000};

    private SurveyInstrumentClasses() {
    }

    /**
     * @param grade a class
     * @return how far the long-range array hears a ship of standard emission, in metres
     */
    public static int longRangeReachMetres(ComponentGrade grade) {
        return LONG_RANGE_REACH[index(grade)];
    }

    private static int index(ComponentGrade grade) {
        int i = ORDER.indexOf(Objects.requireNonNull(grade, "grade"));
        if (i < 0) {
            throw new IllegalArgumentException("no class " + grade);
        }
        return i;
    }
}
