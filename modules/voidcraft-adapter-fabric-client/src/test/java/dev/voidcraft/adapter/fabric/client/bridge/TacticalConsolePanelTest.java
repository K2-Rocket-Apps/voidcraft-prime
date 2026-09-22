package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockPanel;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: what the Tactical console actually puts on a panel.
 *
 * <p>The console is this issue's second consumer of the lock indicator, and before this test the
 * whole of it — that it draws at all, that it draws the seat's locks with the shared component,
 * that it stays inside its own border — was covered by nothing that runs. A {@code GuiGraphics}
 * cannot be built outside a live client, so the panel draws onto a
 * {@link TacticalConsolePanel.Surface} and this test hands it a recorder.
 */
class TacticalConsolePanelTest {

    private static final int LEFT = 40;
    private static final int TOP = 20;
    private static final AccessibilityConfig CONFIG = AccessibilityConfig.defaults();

    /** Everything the panel drew, in the order it drew it. */
    private static final class Recorder implements TacticalConsolePanel.Surface {

        final List<String> panels = new ArrayList<>();
        final List<Line> lines = new ArrayList<>();
        final List<Row> rows = new ArrayList<>();

        @Override
        public void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal) {
            panels.add(left + "," + top + " " + width + "x" + height + " alert=" + shipAlertOrdinal);
        }

        @Override
        public void text(ConsoleTypography role, Component text, int x, int y, int colorArgb) {
            lines.add(new Line(role, keyOf(text), x, y));
        }

        @Override
        public int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config) {
            rows.add(new Row(x, y, track.readout().contact()));
            return LockIndicatorLayout.rowHeight(track.readout());
        }

        boolean drew(String key) {
            return lines.stream().anyMatch(line -> line.key().equals(key));
        }

        Line line(String key) {
            return lines.stream().filter(candidate -> candidate.key().equals(key)).findFirst()
                    .orElseThrow(() -> new AssertionError("nothing drew " + key + ", only " + lines));
        }

        /** The lowest pixel anything reached, so the panel can be held to its own border. */
        int lowestPixel() {
            int lowest = 0;
            for (Line line : lines) {
                lowest = Math.max(lowest, line.y() + ConsoleSpacing.ROW_HEIGHT);
            }
            for (Row row : rows) {
                lowest = Math.max(lowest, row.y() + LockIndicatorLayout.ROW_HEIGHT);
            }
            return lowest;
        }

        private static String keyOf(Component text) {
            return text.getContents() instanceof TranslatableContents translatable
                    ? translatable.getKey()
                    : text.getString();
        }
    }

    private record Line(ConsoleTypography role, String key, int x, int y) {
    }

    private record Row(int x, int y, ContactToken contact) {
    }

    private static LockTracker trackerOf(LockRow... published) {
        LockTracker tracker = new LockTracker(LockCueSink.NONE);
        tracker.accept(List.of(published), 0L);
        return tracker;
    }

    private static LockRow clean(long contact) {
        return new LockRow(new ContactToken(contact), LockState.LOCKED, LockCause.SUSTAINED,
                800, 1000, InterferenceBand.NONE);
    }

    private static LockRow jammed(long contact) {
        return new LockRow(new ContactToken(contact), LockState.DEGRADED, LockCause.INTERFERENCE,
                300, 1000, InterferenceBand.SEVERE);
    }

    private static Recorder render(LockTracker locks, boolean present, Optional<InterferenceBand> band) {
        Recorder recorder = new Recorder();
        TacticalConsolePanel.render(recorder, LEFT, TOP,
                Component.translatable("screen.voidcraft.tactical_console.title"),
                present, 0, locks, 0L, band, CONFIG);
        return recorder;
    }

    @Test
    @DisplayName("a seat's locks are drawn, in the published order, by the shared lock indicator")
    void theSeatsLocksAreDrawn() {
        Recorder recorder = render(trackerOf(clean(1L), clean(2L), clean(3L)), true, Optional.empty());

        assertEquals(1, recorder.panels.size(), "the panel's own chrome is drawn exactly once");
        assertEquals(3, recorder.rows.size(), "every published lock has a row");
        assertEquals(List.of(1L, 2L, 3L),
                recorder.rows.stream().map(row -> row.contact().value()).toList(),
                "rows keep the order the server published them in");
        assertTrue(recorder.drew(LockPanel.HEADING_KEY), "the section heading is drawn");
        assertFalse(recorder.drew(LockPanel.EMPTY_KEY), "a seat holding locks is not an empty panel");
        assertFalse(recorder.drew(LockPanel.OVERFLOW_KEY), "three locks fit, so nothing is hidden");
    }

    @Test
    @DisplayName("rows stack by the height the indicator used, so two locks never overlap")
    void rowsStackByTheHeightTheIndicatorReturned() {
        Recorder recorder = render(trackerOf(jammed(1L), clean(2L)), true, Optional.empty());

        int firstRowTop = recorder.rows.get(0).y();
        int jammedRowHeight = LockIndicatorLayout.ROW_HEIGHT + 2 * LockIndicatorLayout.DETAIL_HEIGHT;
        assertEquals(firstRowTop + jammedRowHeight, recorder.rows.get(1).y(),
                "the second row starts below the first row's real height, reason and band lines included");
    }

    @Test
    @DisplayName("a seat holding no locks is told so, and no row is drawn")
    void anEmptySeatSaysSo() {
        Recorder recorder = render(new LockTracker(LockCueSink.NONE), true, Optional.empty());

        assertTrue(recorder.rows.isEmpty());
        assertTrue(recorder.drew(LockPanel.EMPTY_KEY));
        assertFalse(recorder.drew(LockPanel.OVERFLOW_KEY), "holding nothing is not hiding something");
    }

    @Test
    @DisplayName("a console bound to no ship reads as no signal and draws no lock section at all")
    void anUnboundConsoleReadsAsNoSignal() {
        Recorder recorder = render(trackerOf(clean(1L)), false, Optional.of(InterferenceBand.SEVERE));

        assertTrue(recorder.drew(TacticalConsolePanel.NO_SIGNAL_KEY));
        assertTrue(recorder.rows.isEmpty(), "a console with no ship shows no locks, whatever the tracker holds");
        assertFalse(recorder.drew(LockPanel.HEADING_KEY));
        assertFalse(recorder.drew(TacticalConsolePanel.INTERFERENCE_KEY));
    }

    @Test
    @DisplayName("the suite's interference band keeps the bottom line, so the rows above it never move")
    void theBandKeepsTheBottomLine() {
        Recorder withBand = render(trackerOf(clean(1L)), true, Optional.of(InterferenceBand.LIGHT));
        Recorder without = render(trackerOf(clean(1L)), true, Optional.empty());

        assertTrue(withBand.drew(TacticalConsolePanel.INTERFERENCE_KEY));
        assertFalse(without.drew(TacticalConsolePanel.INTERFERENCE_KEY));
        assertEquals(TOP + TacticalConsolePanel.HEIGHT - ConsoleSpacing.PANEL_PADDING - ConsoleSpacing.ROW_HEIGHT,
                withBand.line(TacticalConsolePanel.INTERFERENCE_KEY).y(),
                "the band sits on the panel's own bottom line");
        assertEquals(without.rows.get(0).y(), withBand.rows.get(0).y(),
                "a jammer starting must not move the lock rows");
    }

    @Test
    @DisplayName("a full seat draws what fits, reports the rest, and stays inside its own border")
    void afullSeatStaysInsideItsBorder() {
        LockRow[] published = new LockRow[16];
        for (int index = 0; index < published.length; index++) {
            published[index] = jammed(index + 1);
        }

        Recorder recorder = render(trackerOf(published), true, Optional.of(InterferenceBand.SEVERE));

        assertTrue(recorder.rows.size() < 16, "sixteen of the tallest rows cannot fit a 196px panel");
        assertTrue(recorder.rows.size() >= 2, "and a panel this size fits more than one, drew " + recorder.rows.size());
        assertTrue(recorder.drew(LockPanel.OVERFLOW_KEY), "what did not fit is reported rather than dropped");
        assertTrue(recorder.lowestPixel() <= TOP + TacticalConsolePanel.HEIGHT - ConsoleSpacing.PANEL_PADDING,
                "nothing may be drawn past the panel's padding, lowest=" + recorder.lowestPixel());
    }

    @Test
    @DisplayName("the panel's own chrome carries the ship's alert, and an unbound console carries none")
    void theBorderFollowsTheShipsAlert() {
        Recorder bound = new Recorder();
        TacticalConsolePanel.render(bound, LEFT, TOP, Component.translatable("t"), true, 3,
                new LockTracker(LockCueSink.NONE), 0L, Optional.empty(), CONFIG);
        Recorder unbound = new Recorder();
        TacticalConsolePanel.render(unbound, LEFT, TOP, Component.translatable("t"), false, 3,
                new LockTracker(LockCueSink.NONE), 0L, Optional.empty(), CONFIG);

        assertTrue(bound.panels.get(0).endsWith("alert=3"), bound.panels.get(0));
        assertTrue(unbound.panels.get(0).endsWith("alert=0"),
                "a console with no ship has no ship's alert to show: " + unbound.panels.get(0));
        assertEquals(TacticalConsolePanel.WIDTH + "x" + TacticalConsolePanel.HEIGHT,
                bound.panels.get(0).split(" ")[1]);
    }
}
