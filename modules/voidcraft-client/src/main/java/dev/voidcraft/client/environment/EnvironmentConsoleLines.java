package dev.voidcraft.client.environment;

import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.environment.ThermalBand;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The environment lines the Engineering and Captain's consoles print from the server's words
 * ({@link EnvironmentReadout#words}). Text, so they read with colour off; the severity only tints.
 */
public final class EnvironmentConsoleLines {

    /**
     * One translatable line.
     *
     * @param key the translation key
     * @param args its arguments, already formatted
     * @param severity 0 nominal, 1 caution, 2 warning, 3 critical
     */
    public record Line(String key, List<Object> args, int severity) {
        public Line {
            args = List.copyOf(args);
        }
    }

    private EnvironmentConsoleLines() {
    }

    /**
     * The lines for a readout.
     *
     * @param words the server's words, or a shorter or all-zero array for no sample
     * @return the lines, empty when there is no sample
     */
    public static List<Line> of(int[] words) {
        if (words == null || words.length < EnvironmentReadout.WORDS
                || words[EnvironmentReadout.WORD_PRESENT] == 0) {
            return List.of();
        }
        ThermalBand[] bands = ThermalBand.values();
        ThermalBand band = bands[Math.max(0, Math.min(bands.length - 1, words[EnvironmentReadout.WORD_HULL_BAND]))];
        int severity = switch (band) {
            case NOMINAL, WARM -> 0;
            case WARNING -> 1;
            case STRAIN -> 2;
            case DAMAGE -> 3;
        };
        List<Line> lines = new ArrayList<>(3);
        lines.add(new Line("voidcraft.environment.console.outside", List.of(
                String.format(Locale.ROOT, "%.1f", words[EnvironmentReadout.WORD_SOLAR_CENTI] / 100.0),
                Integer.toString(words[EnvironmentReadout.WORD_EXTERNAL_RATE]),
                Integer.toString(words[EnvironmentReadout.WORD_CREW_RATE])), severity));
        lines.add(new Line("voidcraft.environment.console.hull", List.of(
                Integer.toString(words[EnvironmentReadout.WORD_HULL_CELSIUS]),
                band.name(),
                Integer.toString(words[EnvironmentReadout.WORD_INTERIOR_CELSIUS]),
                Integer.toString((words[EnvironmentReadout.WORD_THERMAL_BLOCK] + 5) / 10),
                Integer.toString((words[EnvironmentReadout.WORD_RADIATION_BLOCK] + 5) / 10)), severity));
        // Issue #1055: what arrived and who took it: the shield faces, the polarized hull, the lit armour.
        int arriving = words[EnvironmentReadout.WORD_ARRIVING];
        if (arriving > 0) {
            int shield = words[EnvironmentReadout.WORD_SHIELD_SHARE];
            int field = words[EnvironmentReadout.WORD_FIELD_SHARE];
            int plating = Math.max(0, 1_000 - shield - field);
            int face = words[EnvironmentReadout.WORD_SUNWARD_FACE];
            String side = face > 0 && face <= dev.voidcraft.model.shield.ShieldRegion.values().length
                    ? dev.voidcraft.model.shield.ShieldRegion.values()[face - 1].name() : "-";
            lines.add(new Line("voidcraft.environment.console.load", List.of(
                    Integer.toString(arriving), side,
                    Integer.toString((shield + 5) / 10), Integer.toString((field + 5) / 10),
                    Integer.toString((plating + 5) / 10),
                    Integer.toString((words[EnvironmentReadout.WORD_HULL_STOP] + 5) / 10)),
                    plating > 500 ? Math.max(1, severity) : severity));
        }
        // Only said when some room is warmer than the ship's interior as a whole.
        int hottest = words[EnvironmentReadout.WORD_HOTTEST_CELSIUS];
        if (hottest > words[EnvironmentReadout.WORD_INTERIOR_CELSIUS]) {
            lines.add(new Line("voidcraft.environment.console.rooms", List.of(Integer.toString(hottest)), severity));
        }
        int sheltered = words[EnvironmentReadout.WORD_SHELTER_PERMILLE];
        if (sheltered > 0) {
            lines.add(new Line("voidcraft.environment.console.shelter",
                    List.of(Integer.toString((sheltered + 5) / 10)), 0));
        }
        int flare = words[EnvironmentReadout.WORD_FLARE];
        if (flare > 0) {
            lines.add(new Line(flare == 2 ? "voidcraft.environment.console.flare_active"
                    : "voidcraft.environment.console.flare_warning",
                    List.of(Integer.toString(words[EnvironmentReadout.WORD_FLARE_SECONDS])), flare == 2 ? 2 : 1));
        }
        int shadowed = words[EnvironmentReadout.WORD_SHADOW_PERMILLE];
        if (shadowed > 0) {
            lines.add(new Line("voidcraft.environment.console.shadow",
                    List.of(Integer.toString((shadowed + 5) / 10)), 0));
        }
        return List.copyOf(lines);
    }
}
