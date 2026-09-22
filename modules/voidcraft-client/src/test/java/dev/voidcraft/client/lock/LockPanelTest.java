package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: what a bounded console panel does with more locks than it has room for. The corner
 * HUD needs none of this; the Tactical console is a fixed rectangle and a seat may hold sixteen
 * locks of three different row heights.
 */
class LockPanelTest {

    /** A clean held lock: one line, no reason, no interference. */
    private static Readout clean() {
        return readout(LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.NONE);
    }

    /** A jammed, degraded lock: a reason line and an interference line below the row. */
    private static Readout tallest() {
        return readout(LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000, InterferenceBand.SEVERE);
    }

    private static Readout readout(
            LockState state, LockCause cause, int quality, int progress, InterferenceBand jam) {
        return LockIndicatorPresentation.readoutOf(
                new LockRow(new ContactToken(7L), state, cause, quality, progress, jam), Optional.empty());
    }

    private static List<Readout> repeated(Readout readout, int count) {
        return new ArrayList<>(Collections.nCopies(count, readout));
    }

    @Test
    @DisplayName("a seat holding no locks plans nothing, and says so rather than reading as an overflow")
    void noLocksIsNotAnOverflow() {
        LockPanel.Plan plan = LockPanel.plan(List.of(), 400);
        assertTrue(plan.noLocks());
        assertFalse(plan.overflowed());
        assertEquals(0, plan.shown());
        assertEquals(0, plan.hidden());
        assertEquals(0, plan.usedHeight());
    }

    @Test
    @DisplayName("everything that fits is drawn, and nothing is reported hidden")
    void everythingFitsWhenThereIsRoom() {
        List<Readout> rows = repeated(clean(), 4);
        int needed = 4 * LockIndicatorLayout.rowHeight(clean());

        LockPanel.Plan plan = LockPanel.plan(rows, needed);

        assertEquals(4, plan.shown());
        assertEquals(0, plan.hidden());
        assertFalse(plan.overflowed());
        assertEquals(needed, plan.usedHeight());
    }

    @Test
    @DisplayName("a row is never half-drawn: one pixel short of a row's height leaves that row out")
    void aRowIsNeverClipped() {
        List<Readout> rows = repeated(clean(), 4);
        int rowHeight = LockIndicatorLayout.rowHeight(clean());

        LockPanel.Plan plan = LockPanel.plan(rows, 4 * rowHeight - 1);

        assertTrue(plan.overflowed());
        assertEquals(4, plan.shown() + plan.hidden());
        assertTrue(plan.usedHeight() <= 4 * rowHeight - 1,
                "a plan may never use more height than it was given, used=" + plan.usedHeight());
    }

    @Test
    @DisplayName("the overflow line gets its own room before the rows are fitted")
    void theOverflowLineIsReservedFirst() {
        List<Readout> rows = repeated(clean(), 3);
        int rowHeight = LockIndicatorLayout.rowHeight(clean());

        // Room for exactly two rows and the line that has to report the third.
        LockPanel.Plan plan = LockPanel.plan(rows, 2 * rowHeight + LockPanel.OVERFLOW_HEIGHT);

        assertEquals(2, plan.shown());
        assertEquals(1, plan.hidden());
        assertEquals(2 * rowHeight + LockPanel.OVERFLOW_HEIGHT, plan.usedHeight());
    }

    @Test
    @DisplayName("rows keep their published order: filling stops at the first row that does not fit")
    void fillingStopsRatherThanSkippingAhead() {
        // A tall jammed lock first, then two clean ones that would each have fitted in its place.
        List<Readout> rows = List.of(tallest(), clean(), clean());
        int shortOfTheTallRow = LockIndicatorLayout.rowHeight(tallest()) - 1 + LockPanel.OVERFLOW_HEIGHT;

        LockPanel.Plan plan = LockPanel.plan(rows, shortOfTheTallRow);

        assertEquals(0, plan.shown(), "the first row did not fit, so no later row may take its place");
        assertEquals(3, plan.hidden());
    }

    @Test
    @DisplayName("a panel too short even for the overflow line shows nothing and hides everything")
    void aPanelTooShortForTheLineShowsNothing() {
        LockPanel.Plan plan = LockPanel.plan(repeated(clean(), 2), LockPanel.OVERFLOW_HEIGHT - 1);

        assertEquals(0, plan.shown());
        assertEquals(2, plan.hidden());
        assertEquals(0, plan.usedHeight());
    }

    @Test
    @DisplayName("a full sixteen-lock seat, every row its tallest, still reports every lock it cannot show")
    void theBoundedWorstCaseIsStillAccountedFor() {
        List<Readout> rows = repeated(tallest(), 16);

        LockPanel.Plan plan = LockPanel.plan(rows, 160);

        assertEquals(16, plan.shown() + plan.hidden());
        assertTrue(plan.overflowed());
        assertTrue(plan.usedHeight() <= 160);
    }

    @Test
    @DisplayName("a plan can never be built with negative counts")
    void negativeCountsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new LockPanel.Plan(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new LockPanel.Plan(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new LockPanel.Plan(0, 0, -1));
    }

    @Test
    @DisplayName("every line the panel itself can draw has a string, so none renders as its own key")
    void thePanelsOwnKeysHaveStrings() throws IOException {
        try (InputStream stream = LockPanelTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                JsonObject lang = JsonParser.parseReader(reader).getAsJsonObject();
                for (String key : List.of(LockPanel.HEADING_KEY, LockPanel.EMPTY_KEY, LockPanel.OVERFLOW_KEY)) {
                    assertTrue(lang.has(key), "en_us.json is missing " + key);
                }
                assertTrue(lang.get(LockPanel.OVERFLOW_KEY).getAsString().contains("%s"),
                        "the overflow line has to place the count it reports");
            }
        }
    }

    @Test
    @DisplayName("a null list, or a null row in it, is a programming error rather than an empty panel")
    void nullsAreRejected() {
        assertThrows(NullPointerException.class, () -> LockPanel.plan(null, 100));
        List<Readout> withNull = new ArrayList<>();
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> LockPanel.plan(withNull, 100));
    }
}
