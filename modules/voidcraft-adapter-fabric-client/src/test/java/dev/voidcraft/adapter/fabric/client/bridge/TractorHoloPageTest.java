package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorHoloPage.Hit;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Tractor console's words are whole, apart and on the screen, whatever the ship has to say. */
class TractorHoloPageTest {

    private static InkRecorder draw(HoloLayout window, TractorConsoleView view, boolean calm) {
        InkRecorder ink = new InkRecorder(window.unit());
        TractorHoloPage.draw(ink, window, view, 12.34, 0.0, calm, -1, -1);
        return ink;
    }

    @Test
    @DisplayName("no word is cut but a ship's own name, none lies over another, and none leaves the window")
    void wordsAreWhole() {
        for (int[] size : TractorConsoleLayoutTest.WINDOWS) {
            HoloLayout window = TractorConsoleLayoutTest.window(size);
            for (TractorConsoleView view : List.of(TractorConsoleSamples.towLine(), TractorConsoleSamples.widest(),
                    TractorConsoleSamples.quiet())) {
                InkRecorder ink = draw(window, view, false);
                List<String> cut = ink.cut.stream()
                        .filter(word -> !word.startsWith("WWW") && !word.startsWith("A very long name")).toList();
                assertEquals(List.of(), cut, "cut short in " + window);
                for (int a = 0; a < ink.words.size(); a++) {
                    InkRecorder.Word word = ink.words.get(a);
                    assertTrue(word.x() >= 0 && word.y() >= 0 && word.x() + word.w() <= window.width()
                            && word.y() + word.h() <= window.height(), word + " leaves " + window);
                    for (int b = a + 1; b < ink.words.size(); b++) {
                        assertFalse(word.overlaps(ink.words.get(b)), word + " over " + ink.words.get(b) + " in "
                                + window);
                    }
                }
                assertEquals(0, ink.openClips(), "a clip is left open");
            }
        }
    }

    @Test
    @DisplayName("the page shows the group, its numbers and each emitter's state")
    void saysWhatItKnows() {
        InkRecorder ink = draw(TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3}),
                TractorConsoleSamples.towLine(), false);
        List<String> words = ink.words.stream().map(InkRecorder.Word::text).toList();
        for (String word : List.of("Strake", "2.9 / 2.5 MN", "14 / 20", "SYNC 0.4 s", "T2 came in", "BOOTING 62%",
                "CHARGING 0.8 s", "WARM 3.4 s", "TRIPPED · cooling", "NO POWER", "OFFLINE", "AUTO GROUP", "TOW",
                "RELEASE ALL", "STAY ARMED", "AUTO RE-LATCH", "ARM", "DISARM")) {
            assertTrue(words.contains(word), word + " is missing from " + words);
        }
    }

    @Test
    @DisplayName("the ship's newest alert is in the bar, between the title and the level keys, in every window")
    void alert() {
        for (int[] size : TractorConsoleLayoutTest.WINDOWS) {
            HoloLayout window = TractorConsoleLayoutTest.window(size);
            for (String said : List.of("REACTOR OUT",
                    "THE FORWARD STARBOARD SHIELD GENERATOR IS OFFLINE AND BURNING")) {
                InkRecorder ink = draw(window, TractorConsoleSamples.towLine(), false);
                int before = ink.words.size();
                TractorHoloPage.alert(ink, window, Component.literal(said), 0xFF4040);
                assertEquals(before + 1, ink.words.size(), window.toString());
                InkRecorder.Word word = ink.words.get(before);
                assertTrue(said.startsWith(word.text().substring(0, 4)), word.text());
                assertTrue(word.y() + word.h() <= window.bar().bottom(), word + " leaves the bar of " + window);
                for (InkRecorder.Word other : ink.words.subList(0, before)) {
                    assertFalse(word.overlaps(other), word + " over " + other + " in " + window);
                }
                for (Level level : Level.values()) {
                    assertTrue(word.x() + word.w() <= TractorConsoleLayout.of(window).level(level).x());
                }
            }
        }
    }

    @Test
    @DisplayName("with no signal it says so and shows no numbers")
    void noSignal() {
        TractorConsoleView view = TractorConsoleView.NO_SIGNAL;
        InkRecorder ink = draw(TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3}), view, false);
        assertTrue(ink.words.stream().anyMatch(word -> word.text().equals("NO SIGNAL")));
        assertFalse(ink.words.stream().anyMatch(word -> word.text().contains("kN")));
    }

    @Test
    @DisplayName("with motion reduced the page holds still")
    void calm() {
        HoloLayout window = TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3});
        List<List<String>> frames = Stream.of(1.0, 1.37, 9.9).map(t -> {
            InkRecorder ink = new InkRecorder(3);
            TractorHoloPage.draw(ink, window, TractorConsoleSamples.towLine(), t, t, true, -1, -1);
            return ink.shapes;
        }).toList();
        assertEquals(frames.get(0), frames.get(1));
        assertEquals(frames.get(0), frames.get(2));
    }

    @Test
    @DisplayName("a click lands on what is drawn there, and a key that does nothing now takes none")
    void clicks() {
        for (int[] size : TractorConsoleLayoutTest.WINDOWS) {
            HoloLayout window = TractorConsoleLayoutTest.window(size);
            TractorConsoleLayout at = TractorConsoleLayout.of(window);
            TractorConsoleView view = TractorConsoleSamples.towLine();
            for (Key key : Key.values()) {
                assertEquals(Optional.of(new Hit.Pressed(key)), hit(window, view, at.key(key)));
                assertEquals(Optional.empty(), hit(window, TractorConsoleSamples.quiet(), at.key(key)));
            }
            for (Level level : Level.values()) {
                assertEquals(Optional.of(new Hit.Set(level)), hit(window, view, at.level(level)));
                assertEquals(Optional.empty(), hit(window, TractorConsoleView.NO_SIGNAL, at.level(level)));
            }
            for (int i = 0; i < 10; i++) {
                assertEquals(Optional.of(new Hit.Emitter(i)), hit(window, view, at.tile(i)));
            }
            assertEquals(Optional.empty(), hit(window, view, at.tile(at.tilesShown() - 1)), "no emitter is there");
            assertEquals(Optional.of(new Hit.Held(1)), hit(window, view, at.row(1)));
            assertEquals(Optional.empty(), hit(window, view, at.row(2)), "no group is there");
            assertEquals(Optional.empty(), hit(window, view, at.pager()), "there is one page");
        }
    }

    @Test
    @DisplayName("on a later page and past the first groups, a click still means the one drawn there")
    void clicksFurtherDown() {
        HoloLayout window = TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3});
        TractorConsoleLayout at = TractorConsoleLayout.of(window);
        TractorConsoleView view = TractorConsoleSamples.widest();
        assertEquals(Optional.of(new Hit.Emitter(12)), hit(window, view, at.tile(0)));
        assertEquals(Optional.of(new Hit.Held(2)), hit(window, view, at.row(0)));
        assertEquals(Optional.of(new Hit.Held(4)), hit(window, view, at.row(2)));
        assertEquals(Optional.of(new Hit.Page()), hit(window, view, at.pager()));
    }

    @Test
    @DisplayName("a ship on the map is picked where she is drawn, 180 m to port and 260 m ahead")
    void clicksOnTheMap() {
        HoloLayout window = TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3});
        HoloLayout.Box field = TractorMap.field(TractorConsoleLayout.of(window).map());
        double scale = (field.h() / 2.0 - 4.0) / 500.0;
        double x = field.x() + field.w() / 2.0;
        double y = field.y() + field.h() / 2.0;
        TractorConsoleView view = TractorConsoleSamples.towLine();
        assertEquals(Optional.of(new Hit.Ship(0)), TractorHoloPage.at(window, view, x - 180 * scale,
                y - 260 * scale));
        assertEquals(Optional.empty(), TractorHoloPage.at(window, view, x + 180 * scale, y + 260 * scale));
    }

    /** Every reason an order can be refused for, as the console says it, the numbers at their longest. */
    private static List<Component> refusals() {
        List<Component> all = new ArrayList<>();
        for (TractorOrderRefusal.Reason reason : TractorOrderRefusal.Reason.values()) {
            all.add(Component.translatable("voidcraft.tactical.tractor.order."
                    + reason.name().toLowerCase(Locale.ROOT), 88_888, 8_888));
        }
        all.add(Component.translatable("voidcraft.tactical.tractor.order.out_of_range.unmeasured"));
        return all;
    }

    @Test
    @DisplayName("why an order was refused is on the page whole, in every window, whether or not a ship is held")
    void refusalsAreWhole() {
        for (int[] size : TractorConsoleLayoutTest.WINDOWS) {
            HoloLayout window = TractorConsoleLayoutTest.window(size);
            HoloLayout.Box card = TractorConsoleLayout.of(window).card();
            for (TractorConsoleView base : List.of(TractorConsoleSamples.idle(), TractorConsoleSamples.towLine(),
                    TractorConsoleSamples.widest())) {
                for (Component refusal : refusals()) {
                    InkRecorder ink = draw(window, TractorConsoleSamples.aimed(base, "#88", 0,
                            Optional.of(refusal)), false);
                    String said = EnglishWords.of(refusal);
                    List<InkRecorder.Word> found = ink.words.stream().filter(w -> w.text().equals(said)).toList();
                    assertEquals(1, found.size(), said + " in " + window);
                    InkRecorder.Word word = found.get(0);
                    assertTrue(word.x() >= card.x() && word.x() + word.w() <= card.right() && word.y() >= card.y()
                            && word.y() + word.h() <= card.bottom(), word + " leaves the card of " + window);
                    for (InkRecorder.Word other : ink.words) {
                        assertTrue(other == word || !word.overlaps(other), word + " over " + other + " in " + window);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a refusal is never written beside another ship that is held")
    void refusalIsNotAnotherShips() {
        HoloLayout window = TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3});
        for (Component refusal : refusals()) {
            TractorConsoleView view = TractorConsoleSamples.aimed(TractorConsoleSamples.otherHeld(), "#88", 2,
                    Optional.of(refusal));
            assertTrue(draw(window, view, false).words.stream().noneMatch(
                    w -> w.text().equals(EnglishWords.of(refusal))), EnglishWords.of(refusal));
        }
    }

    @Test
    @DisplayName("with no ship held the card says who is picked and how many emitters reach her")
    void saysWhoIsPicked() {
        for (int[] size : TractorConsoleLayoutTest.WINDOWS) {
            HoloLayout window = TractorConsoleLayoutTest.window(size);
            for (int reaching : new int[] {-1, 0, 1, 10}) {
                InkRecorder ink = draw(window, TractorConsoleSamples.aimed(TractorConsoleSamples.idle(), "#2",
                        reaching, Optional.empty()), false);
                List<String> words = ink.words.stream().map(InkRecorder.Word::text).toList();
                assertTrue(words.contains("#2"), words.toString());
                assertFalse(words.contains("Pick a target on the map"), "she is picked already");
                assertEquals(reaching == 0, words.contains("NO EMITTER REACHES HER"), words.toString());
                assertEquals(reaching > 0, words.contains(reaching + " OF 10 REACH HER"), words.toString());
                assertEquals(List.of(), ink.cut, "cut short in " + window);
                for (int a = 0; a < ink.words.size(); a++) {
                    for (int b = a + 1; b < ink.words.size(); b++) {
                        assertFalse(ink.words.get(a).overlaps(ink.words.get(b)), ink.words.get(a) + " over "
                                + ink.words.get(b) + " in " + window);
                    }
                }
            }
        }
        List<String> none = draw(TractorConsoleLayoutTest.window(new int[] {1920, 1080, 3}),
                TractorConsoleSamples.idle(), false).words.stream().map(InkRecorder.Word::text).toList();
        assertTrue(none.contains("Pick a target on the map"), none.toString());
    }

    private static Optional<Hit> hit(HoloLayout window, TractorConsoleView view, HoloLayout.Box box) {
        return TractorHoloPage.at(window, view, box.x() + box.w() / 2.0, box.y() + box.h() / 2.0);
    }
}
