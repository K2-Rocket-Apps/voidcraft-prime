package dev.voidcraft.domain.survey;

import dev.voidcraft.domain.navigation.InstrumentReach;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's survey log as her crew read it (ADR-0184 D6): what her instruments have read, nearest first, each by
 * bearing and distance from where she is, with her charting reach and how far ahead she sees a flare. It is what a
 * developer inspection and the ship computer's read both print, so neither can disclose more than the other, and
 * neither prints a coordinate.
 *
 * @param rows the rows, nearest first, at most the limit
 * @param omitted how many rows the limit left out
 * @param reach what her working charting instruments add
 * @param flareHorizonTicks how far ahead her solar system scanners see a flare, 0 with none working
 */
public record SurveyReport(List<Row> rows, int omitted, InstrumentReach reach, long flareHorizonTicks) {

    /**
     * One object in her log.
     *
     * @param object the object
     * @param contentClass what it is
     * @param state how deep her best reading goes
     * @param distanceMetres metres from her, rounded; -1 when she cannot be placed
     * @param bearingDegrees world bearing from her, 0 north and 90 east; -1 when she cannot be placed
     * @param uncertaintyMetres how far the position may be out, 0 when surveyed exactly
     * @param radiusMetres its radius, 0 when not read
     * @param realized whether a structure stands there, when read
     * @param lifeSigns whether anyone is aboard, when read
     * @param anomalyStrengthMilli an anomaly's strength, 0 when not read
     * @param lastTick when it was last read
     */
    public record Row(CelestialKey object, ContentClass contentClass, SurveyState state, long distanceMetres,
            int bearingDegrees, long uncertaintyMetres, long radiusMetres, SurveyFact realized, SurveyFact lifeSigns,
            int anomalyStrengthMilli, long lastTick) {

        /** Checks the parts. */
        public Row {
            Objects.requireNonNull(object, "object");
            Objects.requireNonNull(contentClass, "contentClass");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(realized, "realized");
            Objects.requireNonNull(lifeSigns, "lifeSigns");
        }
    }

    /** Copies the rows. */
    public SurveyReport {
        rows = List.copyOf(rows);
        Objects.requireNonNull(reach, "reach");
    }

    /**
     * @param entries her log
     * @param at where the server holds her, empty when it cannot place her
     * @param reach what her working charting instruments add
     * @param flareHorizonTicks how far ahead she sees a flare
     * @param limit the most rows to give
     * @return the report
     */
    public static SurveyReport of(List<SurveyEntry> entries, Optional<WorldPoint> at, InstrumentReach reach,
            long flareHorizonTicks, int limit) {
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(at, "at");
        if (limit < 0) {
            throw new IllegalArgumentException("limit must not be negative");
        }
        List<Row> all = new ArrayList<>(entries.size());
        for (SurveyEntry entry : entries) {
            all.add(row(entry, at));
        }
        all.sort(Comparator.comparingLong((Row row) -> row.distanceMetres() < 0 ? Long.MAX_VALUE
                : row.distanceMetres()).thenComparing(row -> row.object().toString()));
        int kept = Math.min(limit, all.size());
        return new SurveyReport(all.subList(0, kept), all.size() - kept, reach, flareHorizonTicks);
    }

    private static Row row(SurveyEntry entry, Optional<WorldPoint> at) {
        SurveyReading reading = entry.reading();
        long distance = -1;
        int bearing = -1;
        if (at.isPresent()) {
            double dx = reading.position().x() - at.get().x();
            double dy = reading.position().y() - at.get().y();
            double dz = reading.position().z() - at.get().z();
            distance = Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
            bearing = (int) Math.floorMod(Math.round(Math.toDegrees(Math.atan2(dx, -dz))), 360L);
        }
        return new Row(reading.object(), reading.contentClass(), reading.state(), distance, bearing,
                Math.round(reading.uncertaintyMetres()), reading.radiusMetres(), reading.realized(),
                reading.lifeSigns(), reading.anomalyStrengthMilli(), entry.lastTick());
    }

    /** @return the report as lines, the first a summary */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        int total = rows.size() + omitted;
        lines.add("survey log: " + total + (total == 1 ? " row" : " rows")
                + (omitted > 0 ? " (" + omitted + " nearest-first beyond the limit left out)" : ""));
        lines.add("reach: " + reachText(reach));
        lines.add("flare forecast: " + (flareHorizonTicks <= 0 ? "no solar system scanner working"
                : "flares " + flareHorizonTicks / 1_200 + " min ahead"));
        for (Row row : rows) {
            StringBuilder line = new StringBuilder("  ").append(row.object()).append(' ').append(row.contentClass())
                    .append(' ').append(row.state());
            if (row.distanceMetres() >= 0) {
                line.append(' ').append(distance(row.distanceMetres())).append(" bearing ")
                        .append(String.format(Locale.ROOT, "%03d", row.bearingDegrees()));
            }
            if (row.uncertaintyMetres() > 0) {
                line.append(" +/-").append(distance(row.uncertaintyMetres()));
            }
            if (row.radiusMetres() > 0) {
                line.append(" radius ").append(distance(row.radiusMetres()));
            }
            if (row.realized().known()) {
                line.append(row.realized() == SurveyFact.YES ? ", built" : ", not built");
            }
            if (row.lifeSigns().known()) {
                line.append(row.lifeSigns() == SurveyFact.YES ? ", life signs" : ", no life signs");
            }
            if (row.anomalyStrengthMilli() != 0) {
                line.append(String.format(Locale.ROOT, ", strength %.3f", row.anomalyStrengthMilli() / 1000.0));
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /**
     * @param reach a reach
     * @return it, in words
     */
    public static String reachText(InstrumentReach reach) {
        if (reach.isNone()) {
            return "the plain survey only";
        }
        List<String> parts = new ArrayList<>();
        if (reach.bodySurveyMetres() > 0) {
            parts.add("bodies " + Math.round(reach.bodySurveyMetres() / 1_000) + " km"
                    + (reach.resolve() ? ", resolving" : ""));
        }
        if (reach.wholeSystem()) {
            parts.add("the whole system");
        }
        if (reach.chartLanes() > 0) {
            parts.add("charts " + reach.chartLanes() + (reach.chartLanes() == 1 ? " lane" : " lanes") + " out");
        }
        if (reach.laneStars()) {
            parts.add("the lanes' stars");
        }
        if (reach.surveyLanes() > 0) {
            parts.add("surveys " + reach.surveyLanes() + (reach.surveyLanes() == 1 ? " lane" : " lanes") + " out");
        }
        return String.join("; ", parts);
    }

    private static String distance(long metres) {
        return metres < 1_000 ? metres + " m" : String.format(Locale.ROOT, "%.1f km", metres / 1000.0);
    }
}
