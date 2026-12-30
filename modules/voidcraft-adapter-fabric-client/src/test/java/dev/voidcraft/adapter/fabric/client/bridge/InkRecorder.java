package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.HoloWordSizes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/** Writes down what a page draws, its words measured in the game's own font. */
final class InkRecorder implements HoloInk {

    private static final VanillaFontWidths FONT = VanillaFontWidths.load();

    record Word(String text, double x, double y, double w, double h) {
        boolean overlaps(Word o) {
            return x < o.x + o.w - 0.01 && o.x < x + w - 0.01 && y < o.y + o.h - 0.01 && o.y < y + h - 0.01;
        }
    }

    final List<Word> words = new ArrayList<>();
    final List<String> cut = new ArrayList<>();
    /** Every shape, without its colour. */
    final List<String> shapes = new ArrayList<>();
    double left = Double.MAX_VALUE;
    double top = Double.MAX_VALUE;
    double right = -Double.MAX_VALUE;
    double bottom = -Double.MAX_VALUE;
    private final HoloWordSizes sizes;
    private int clips;

    InkRecorder(double unit) {
        sizes = HoloWordSizes.of(unit);
    }

    int openClips() {
        return clips;
    }

    private void shape(String name, double... numbers) {
        StringBuilder out = new StringBuilder(name);
        for (double number : numbers) {
            if (!Double.isFinite(number)) {
                throw new AssertionError(name + " is given " + number);
            }
            out.append(String.format(Locale.ROOT, " %.2f", number));
        }
        shapes.add(out.toString());
    }

    private void reach(double x, double y, double r) {
        left = Math.min(left, x - r);
        top = Math.min(top, y - r);
        right = Math.max(right, x + r);
        bottom = Math.max(bottom, y + r);
    }

    private double scale(Size size) {
        return switch (size) {
            case CAPTION -> sizes.caption();
            case KEY -> sizes.key();
            case TEXT -> 1.0;
            case TITLE -> sizes.title();
        };
    }

    @Override
    public void normal() {
    }

    @Override
    public void additive() {
    }

    @Override
    public void line(double ax, double ay, double bx, double by, int rgb, double strength, double width) {
        shape("line", ax, ay, bx, by);
        reach(ax, ay, 0);
        reach(bx, by, 0);
    }

    @Override
    public void hair(double ax, double ay, double bx, double by, int rgb, double strength) {
        shape("hair", ax, ay, bx, by);
        reach(ax, ay, 0);
        reach(bx, by, 0);
    }

    @Override
    public void arc(double x, double y, double r, double from, double to, int rgb, double strength, double width) {
        shape("arc", x, y, r, from, to);
        reach(x, y, r);
    }

    @Override
    public void bloom(double x, double y, double r, int rgb, double strength) {
        shape("bloom", x, y, r);
    }

    @Override
    public void polygon(double[] xy, int rgb, double strength) {
        shape("polygon", xy);
        for (int i = 0; i < xy.length; i += 2) {
            reach(xy[i], xy[i + 1], 0);
        }
    }

    @Override
    public void clip(double x, double y, double w, double h) {
        clips++;
    }

    @Override
    public void unclip() {
        clips--;
    }

    @Override
    public double width(Component text, Size size) {
        return FONT.width(EnglishWords.of(text)) * scale(size);
    }

    @Override
    public double height(Size size) {
        return 8.0 * scale(size);
    }

    @Override
    public Component fit(Component text, double width, Size size) {
        String whole = EnglishWords.of(text);
        if (FONT.width(whole) * scale(size) <= width) {
            return text;
        }
        cut.add(whole);
        String shorter = whole;
        while (!shorter.isEmpty() && FONT.width(shorter + "...") * scale(size) > width) {
            shorter = shorter.substring(0, shorter.length() - 1);
        }
        return Component.literal(shorter + "...");
    }

    @Override
    public void text(Component text, double x, double y, int rgb, Align align, Size size) {
        double w = width(text, size);
        if (w > 0.0) {
            words.add(new Word(EnglishWords.of(text),
                    align == Align.LEFT ? x : align == Align.CENTRE ? x - w / 2.0 : x - w, y, w, height(size)));
        }
    }
}
