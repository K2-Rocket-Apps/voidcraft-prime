package dev.voidcraft.model.survey;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import java.util.Objects;

/**
 * One chart her instruments raised ahead of her while she was in warp (master plan R10, Q13 "charts only"): which
 * place, to what level, which sensor found it, and when. A row of her survey log like any find; it says nothing of
 * what is live there, only what the charts hold.
 *
 * @param destination the place
 * @param level the level it rose to
 * @param instrument which kind of instrument found it
 * @param instrumentClass its class
 * @param tick when, on the server tick
 * @param lane the lane she was flying
 * @param toward the system at its end
 */
public record ChartFind(CelestialKey destination, ChartLevel level, SurveyInstrument instrument,
        ComponentGrade instrumentClass, long tick, CelestialKey lane, CelestialKey toward) {

    public ChartFind {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(instrument, "instrument");
        Objects.requireNonNull(instrumentClass, "instrumentClass");
        Objects.requireNonNull(lane, "lane");
        Objects.requireNonNull(toward, "toward");
        if (level == ChartLevel.UNCHARTED) {
            throw new IllegalArgumentException("a find raises a chart");
        }
        if (tick < 0) {
            throw new IllegalArgumentException("tick must not be negative");
        }
    }
}
