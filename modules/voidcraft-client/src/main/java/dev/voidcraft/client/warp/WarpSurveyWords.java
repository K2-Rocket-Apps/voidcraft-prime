package dev.voidcraft.client.warp;

import dev.voidcraft.model.survey.SurveyAheadStatus;
import java.util.Locale;

/** Which words the page of the survey ahead says for what the server tells of her scanners (ADR-0193). */
public final class WarpSurveyWords {

    private static final String PAGE = "voidcraft.warp.survey.";

    private WarpSurveyWords() {
    }

    /**
     * @param status what the server says of her scanners
     * @return whether she carries one that cannot read, which her crew can mend
     */
    public static boolean fault(SurveyAheadStatus status) {
        return switch (status) {
            case UNPOWERED, DAMAGED, DESTROYED -> true;
            case READING, READ_ALL, NO_SCANNER, IDLE -> false;
        };
    }

    /**
     * @param status what the server says of her scanners
     * @return the translation key of what the page says while there is no survey to show
     */
    public static String why(SurveyAheadStatus status) {
        return fault(status) || status == SurveyAheadStatus.NO_SCANNER
                ? PAGE + "why." + status.name().toLowerCase(Locale.ROOT) : PAGE + "none";
    }

    /**
     * @param status what the server says of her scanners
     * @param underway whether she is still on her way to the place surveyed
     * @return the translation key of the line under the place's name; it may name where she came from
     */
    public static String line(SurveyAheadStatus status, boolean underway) {
        if (!underway) {
            return PAGE + "held";
        }
        return status == SurveyAheadStatus.READING || status == SurveyAheadStatus.IDLE ? PAGE + "underway"
                : PAGE + "line." + status.name().toLowerCase(Locale.ROOT);
    }
}
