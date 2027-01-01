package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.bridge.EnglishWords;
import dev.voidcraft.adapter.fabric.client.bridge.VanillaFontWidths;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCard.Charge;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCard.Emitter;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCard.Read;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCard.View;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

/** The words over the tractor movie, at the shapes windows have. */
class TractorMovieCardTest {

    static final int[][] WINDOWS = {{1920, 1080}, {1280, 720}, {854, 480}, {2560, 1380}, {3440, 1440},
        {1024, 768}, {2560, 1080}};
    private static final VanillaFontWidths FONT = VanillaFontWidths.load();

    record Word(String text, double x, double y, double right, double bottom, int size, double strength) {
        boolean over(Word other) {
            return x < other.right && other.x < right && y < other.bottom && other.y < bottom;
        }
    }

    record Shape(double x0, double y0, double x1, double y1, int rgb, double strength) {
    }

    /** Takes down what is drawn. */
    static final class Recorder implements TractorMovieCard.Slate {
        final List<Word> words = new ArrayList<>();
        final List<Shape> shapes = new ArrayList<>();
        final List<double[]> shades = new ArrayList<>();

        @Override
        public void rect(double x0, double y0, double x1, double y1, int rgb, double strength) {
            shapes.add(new Shape(x0, y0, x1, y1, rgb, strength));
        }

        @Override
        public void shade(double x0, double y0, double x1, double y1, int rgb, double ul, double ur, double ll,
                double lr) {
            shades.add(new double[] {x0, y0, x1, y1, ul, ur, ll, lr});
        }

        double light(double x, double y) {
            for (double[] at : shades) {
                if (x >= at[0] && x <= at[2] && y >= at[1] && y <= at[3]) {
                    return (at[4] + at[5] + at[6] + at[7]) / 4.0;
                }
            }
            return 0.0;
        }

        @Override
        public double width(Component text) {
            return FONT.width(EnglishWords.of(text));
        }

        @Override
        public void text(Component text, double x, double y, int size, int rgb, double strength) {
            words.add(new Word(EnglishWords.of(text), x, y, x + width(text) * size, y + 8 * size, size, strength));
        }

        Word word(String text) {
            return words.stream().filter(word -> word.text().equals(text)).findFirst().orElseThrow(
                    () -> new AssertionError("no '" + text + "' in " + words));
        }

        boolean says(String text) {
            return words.stream().anyMatch(word -> word.text().contains(text));
        }
    }

    private static Read read(int emitters) {
        List<Emitter> list = new ArrayList<>();
        for (int i = 0; i < emitters; i++) {
            list.add(new Emitter(i + 1, 610 + 100 * i));
        }
        return new Read(TractorCaptions.mode(dev.voidcraft.model.tractor.TractorMode.HOLD), 47.2, list, 0.7,
                OptionalInt.of(14), false);
    }

    private static View view(Shot shot, double title, Read read, Charge charge, boolean alarm) {
        TractorCaptions.Line line = TractorCaptions.of(shot, 12, 105.0);
        return new View(TractorCaptions.title(null, TractorMode.TOW), title, line, 1.0, read, charge, alarm,
                Component.translatable("voidcraft.tractor_movie.view.second_emitter"), 1.0,
                Component.translatable("voidcraft.tractor_movie.hint", "0", "-", "="), 1.0);
    }

    private static Recorder drawn(int[] window, View view, double t, boolean calm) {
        Recorder ink = new Recorder();
        TractorMovieCard.draw(ink, window[0], window[1], view, t, calm);
        return ink;
    }

    @Test
    void noWordLiesOverAnotherOrOutsideTheWindow() {
        Charge charge = new Charge(TractorCaptions.charging(OptionalInt.of(2)), 0.4, 0.8);
        for (int[] window : WINDOWS) {
            for (Shot shot : Shot.values()) {
                for (int emitters = 0; emitters <= 12; emitters += 3) {
                    Recorder ink = drawn(window, view(shot, 0.0, read(emitters), charge, true), 1.0, false);
                    inside(ink, window, shot.toString());
                }
                inside(drawn(window, view(shot, 1.0, read(2), charge, false), 1.0, false), window, "title");
            }
        }
    }

    private static void inside(Recorder ink, int[] window, String what) {
        for (int i = 0; i < ink.words.size(); i++) {
            Word word = ink.words.get(i);
            String where = word + " in " + what + " at " + window[0] + "x" + window[1];
            assertTrue(word.x() >= 0 && word.y() >= 0 && word.right() <= window[0] && word.bottom() <= window[1],
                    "cut off: " + where);
            for (int j = 0; j < i; j++) {
                Word other = ink.words.get(j);
                assertFalse(word.over(other), other + " under " + where);
                // On one line with no room between them two words read as one.
                assertTrue(word.y() != other.y() || Math.max(word.x() - other.right(), other.x() - word.right())
                        >= 4 * word.size(), other + " runs into " + where);
            }
        }
    }

    @Test
    void thePictureIsAsWideAsTheFilmsAndItsCaptionStandsOnTheLowerBar() {
        Recorder ink = drawn(new int[] {1920, 1080}, view(Shot.HOLD, 0.0, null, null, false), 1.0, false);
        double bar = (1080 - 1920 / 2.39) / 2.0;
        assertEquals(new Shape(0, 0, 1920, Math.round(bar), 0x000000, 1.0), ink.shapes.get(0));
        assertEquals(new Shape(0, 1080 - Math.round(bar), 1920, 1080, 0x000000, 1.0), ink.shapes.get(1));
        Word caption = ink.word("Holding.");
        assertTrue(caption.y() > 1080 - bar, "on the bar: " + caption);
        assertEquals(960.0, (caption.x() + caption.right()) / 2.0, 1.0);
        Word keys = ink.words.stream().filter(word -> word.text().contains("change view")).findFirst().orElseThrow();
        assertTrue(keys.bottom() < bar, "the keys are on the upper one: " + keys);
        assertEquals(3, caption.size(), "about as large as the film's 21 pixels in 1280");
    }

    /** The chat's last line ended 40 of the window's own pixels above its foot, over the start of the caption. */
    @Test
    void theChatStandsAboveTheCaptionAndNoHigherThanItMust() {
        for (int[] window : WINDOWS) {
            double caption = Double.POSITIVE_INFINITY;
            for (Shot shot : Shot.values()) {
                caption = Math.min(caption, drawn(window, view(shot, 0.0, null, null, false), 1.0, false).words.stream()
                        .mapToDouble(Word::y).filter(y -> y > window[1] / 2.0).min().orElse(window[1]));
            }
            for (int gui = 1; gui <= 4; gui++) {
                int up = TractorMovieCard.chatUp(window[0], window[1], gui);
                double foot = window[1] - (40 + up) * gui;
                String where = window[0] + "x" + window[1] + " at " + gui + ": up " + up;
                assertTrue(foot <= caption, where + " ends at " + foot + " over " + caption);
                assertTrue(up == 0 || foot > caption - 0.06 * window[1] - gui, where + " is too high");
            }
        }
    }

    @Test
    void aWiderWindowThanTheFilmHasNoBars() {
        Recorder ink = drawn(new int[] {3440, 1080}, view(Shot.HOLD, 0.0, null, null, false), 1.0, false);
        assertTrue(ink.shapes.stream().noneMatch(shape -> shape.strength() == 1.0), ink.shapes.toString());
        assertTrue(ink.says("Holding."));
    }

    @Test
    void theReadoutWaitsForTheTitleAsInTheFilm() {
        int[] window = {1920, 1080};
        assertFalse(drawn(window, view(Shot.HOLD, 0.6, read(1), null, false), 1.0, false).says("Emitter 1"));
        Recorder ink = drawn(window, view(Shot.HOLD, 0.0, read(1), null, false), 1.0, false);
        assertTrue(ink.says("Emitter 1") && ink.says("610") && ink.says("warning") && ink.says("14 / 20")
                && ink.says("47 m"), ink.words.toString());
        assertTrue(drawn(window, view(Shot.HOLD, 0.0, read(3), null, false), 1.0, false).says("damage"));
    }

    @Test
    void itShowsTheHottestWhenThereAreTooManyToShow() {
        Recorder ink = drawn(new int[] {1920, 1080}, view(Shot.HOLD, 0.0, read(12), null, false), 1.0, false);
        assertTrue(ink.says("Emitter 12"));
        assertFalse(ink.words.stream().anyMatch(word -> word.text().equals("Emitter 1")));
    }

    @Test
    void theAlarmFlashesUnlessTheViewerAskedForLessMotion() {
        int[] window = {1920, 1080};
        View alarm = view(Shot.ALARM, 0.0, null, null, true);
        assertTrue(Math.abs(drawn(window, alarm, 0.05, false).light(1910, 540)
                - drawn(window, alarm, 0.15, false).light(1910, 540)) > 0.01);
        assertEquals(drawn(window, alarm, 0.05, true).light(1910, 540),
                drawn(window, alarm, 0.15, true).light(1910, 540));
        assertTrue(drawn(window, alarm, 0.05, true).says("TRACTOR LINK LOST"));
    }

    @Test
    void theAlarmsLightLeavesTheMiddleOfThePictureClear() {
        Recorder ink = drawn(new int[] {1920, 1080}, view(Shot.ALARM, 0.0, null, null, true), 0.0, true);
        assertEquals(0.0, ink.light(960, 540));
        assertTrue(ink.light(1910, 540) > ink.light(1500, 540) && ink.light(1910, 540) > 0.15);
        assertTrue(drawn(new int[] {1920, 1080}, view(Shot.HOLD, 0.0, null, null, false), 0.0, true).shades.isEmpty());
    }

    @Test
    void aLongerLineInAnotherLanguageIsSmallerAndNotCutOff() {
        View view = new View(Component.empty(), 0.0, new TractorCaptions.Line(Component.literal("m".repeat(100)),
                Component.literal("m".repeat(140))), 1.0, null, null, false, Component.empty(), 0.0, Component.empty(),
                0.0);
        inside(drawn(new int[] {1920, 1080}, view, 0.0, true), new int[] {1920, 1080}, "long words");
    }

    @Test
    void whatChargesIsShownBelowTheAlarmAndNotOverIt() {
        Recorder ink = drawn(new int[] {1920, 1080}, view(Shot.ALARM, 0.0, null,
                new Charge(TractorCaptions.charging(OptionalInt.empty()), 0.4, 0.8), true), 0.0, true);
        Word alarm = ink.word("TRACTOR LINK LOST");
        assertTrue(ink.shapes.stream().filter(shape -> shape.strength() == 0.6).filter(shape ->
                shape.x0() < 960 && shape.x1() > 960).allMatch(shape -> shape.y0() > alarm.bottom()));
        assertTrue(ink.says("CHARGING") && ink.says("0.8 s"));
    }
}
