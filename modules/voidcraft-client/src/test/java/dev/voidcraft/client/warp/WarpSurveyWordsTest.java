package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** The page of the survey ahead says why nothing is read, and calls only a scanner in trouble a fault. */
class WarpSurveyWordsTest {

    private static JsonObject lang() throws IOException {
        try (Reader in = new InputStreamReader(Objects.requireNonNull(WarpSurveyWordsTest.class
                .getResourceAsStream("/assets/voidcraft/lang/en_us.json")), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(in).getAsJsonObject();
        }
    }

    @ParameterizedTest
    @EnumSource(SurveyAheadStatus.class)
    void everyStatusHasWordsThatFit(SurveyAheadStatus status) throws IOException {
        JsonObject lang = lang();
        assertTrue(lang.has(WarpSurveyWords.why(status)), WarpSurveyWords.why(status));
        assertTrue(lang.get(WarpSurveyWords.why(status)).getAsString().length() <= 215);
        assertTrue(lang.has(WarpSurveyWords.line(status, true, false)), WarpSurveyWords.line(status, true, false));
        assertTrue(lang.get(WarpSurveyWords.line(status, true, false)).getAsString().length() <= 44, "one short line");
    }

    @Test
    @DisplayName("each reason is its own, so a crew knows whether to fit, power, repair or rebuild one")
    void theReasonsDiffer() throws IOException {
        JsonObject lang = lang();
        Set<String> said = new HashSet<>();
        for (SurveyAheadStatus status : new SurveyAheadStatus[] {SurveyAheadStatus.NO_SCANNER,
            SurveyAheadStatus.UNPOWERED, SurveyAheadStatus.DAMAGED, SurveyAheadStatus.DESTROYED,
            SurveyAheadStatus.IDLE}) {
            assertTrue(said.add(lang.get(WarpSurveyWords.why(status)).getAsString()), status + " says another's words");
        }
    }

    @Test
    void onlyAScannerInTroubleIsAFault() {
        assertTrue(WarpSurveyWords.fault(SurveyAheadStatus.UNPOWERED));
        assertTrue(WarpSurveyWords.fault(SurveyAheadStatus.DAMAGED));
        assertTrue(WarpSurveyWords.fault(SurveyAheadStatus.DESTROYED));
        assertFalse(WarpSurveyWords.fault(SurveyAheadStatus.NO_SCANNER));
        assertFalse(WarpSurveyWords.fault(SurveyAheadStatus.READING));
        assertFalse(WarpSurveyWords.fault(SurveyAheadStatus.READ_ALL));
        assertFalse(WarpSurveyWords.fault(SurveyAheadStatus.IDLE));
    }

    @Test
    @DisplayName("a survey kept after the warp says so, whatever was wrong before")
    void aKeptSurveyIsKept() {
        for (SurveyAheadStatus status : SurveyAheadStatus.values()) {
            assertEquals("voidcraft.warp.survey.held", WarpSurveyWords.line(status, false, false));
        }
    }

    @ParameterizedTest
    @CsvSource({"READING,underway", "IDLE,underway", "READ_ALL,line.read_all", "NO_SCANNER,line.no_scanner",
        "UNPOWERED,line.unpowered", "DAMAGED,line.damaged", "DESTROYED,line.destroyed"})
    void eachStateOfASurveyUnderwaySaysItsOwn(SurveyAheadStatus status, String key) {
        assertEquals("voidcraft.warp.survey." + key, WarpSurveyWords.line(status, true, false));
        assertEquals("voidcraft.warp.survey.line.read_all", WarpSurveyWords.line(status, true, true),
                "with all of it read, nothing was stopped");
    }

    @Test
    @DisplayName("on a new lane with her scanners down, the last lane's survey does not hide why nothing is read")
    void theLastLanesSurveyStandsAside() {
        for (SurveyAheadStatus status : SurveyAheadStatus.values()) {
            assertTrue(WarpSurveyWords.shows(status, true), status + ": this lane's own is always shown");
            assertEquals(status == SurveyAheadStatus.IDLE || status.working(), WarpSurveyWords.shows(status, false),
                    status + " with a survey kept from another lane");
        }
    }
}
