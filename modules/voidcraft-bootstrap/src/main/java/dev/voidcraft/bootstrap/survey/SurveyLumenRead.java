package dev.voidcraft.bootstrap.survey;

import dev.voidcraft.domain.survey.SurveyReport;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * The ship computer's read of her own survey log (ADR-0184 D6): the same {@link SurveyReport} the developer
 * inspection prints, nearest first, by bearing and distance, never coordinates, and only her own ship's log, which
 * holds only what her own instruments read.
 */
public final class SurveyLumenRead {

    /** The most rows the computer is given. */
    public static final int MAX_ROWS = 24;

    private static volatile BiFunction<ShipKey, Integer, Optional<SurveyReport>> installed =
            (ship, limit) -> Optional.empty();

    private SurveyLumenRead() {
    }

    /** @param reports a ship's report with at most so many rows, empty while scanning in space is off */
    public static void install(BiFunction<ShipKey, Integer, Optional<SurveyReport>> reports) {
        installed = Objects.requireNonNull(reports, "reports");
    }

    /** Forgets it at shutdown. */
    public static void clear() {
        installed = (ship, limit) -> Optional.empty();
    }

    /**
     * @param ship the computer's own ship
     * @param limit the most rows, 1 to {@link #MAX_ROWS}
     * @return her report, empty while scanning in space is off or not composed
     */
    public static Optional<SurveyReport> report(ShipKey ship, int limit) {
        return installed.apply(Objects.requireNonNull(ship, "ship"), Math.max(1, Math.min(MAX_ROWS, limit)));
    }
}
