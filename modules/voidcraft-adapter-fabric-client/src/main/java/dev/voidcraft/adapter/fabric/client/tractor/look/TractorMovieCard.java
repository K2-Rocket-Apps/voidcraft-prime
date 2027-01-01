package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * What the films have over their picture, at the films' own places: the bars of the wide picture, the title, the
 * captions on the lower bar, the beam's readout, the charge and the alarm. It is laid out in the window's real pixels,
 * and a letter's dots are whole ones, so that words are sharp at every GUI scale.
 */
final class TractorMovieCard {

    /** The films' picture, wide to high. */
    static final double WIDE = 2.39;
    /** The width the films' own numbers are for. */
    /** How far above the window's foot the game's chat ends, in the GUI's pixels. */
    private static final int CHAT_FOOT = 40;
    private static final double PAGE = 1280.0;
    /** The films' letters are drawn from this many of their pixels to one dot of the game's. */
    private static final double DOT = 9.6;
    /** How many emitters fit beside the picture. */
    private static final int ROWS = 5;
    private static final int GLOW_ROWS = 10;
    private static final int GLOW_COLUMNS = 24;
    private static final int WHITE = 0xFFFFFF;
    private static final int PALE = 0xCFE0FF;
    private static final int GREY = 0x9FB0D0;
    private static final int BLUE = 0x6BA8FF;
    private static final int AMBER = 0xFF9E40;
    private static final int RED = 0xFF4D38;
    private static final int GLASS = 0x080C16;

    /** What it is drawn with, in the window's pixels; a recorder in tests. */
    interface Slate {

        void rect(double x0, double y0, double x1, double y1, int rgb, double strength);

        /** One colour from corner to corner, so strong at the upper left, upper right, lower left and lower right. */
        void shade(double x0, double y0, double x1, double y1, int rgb, double ul, double ur, double ll, double lr);

        /** @return how wide words are, in dots */
        double width(Component text);

        /** Words from this corner on, a dot of theirs so many pixels wide. */
        void text(Component text, double x, double y, int size, int rgb, double strength);
    }

    /** One emitter's row: T1 is 1, and its heat is of 1000. */
    record Emitter(int number, int heat) {
    }

    /**
     * @param mode what the beams do
     * @param metres how long they are
     * @param emitters what is known of the emitters, which is nothing of another crew's
     * @param strain 0 to 1
     * @param twentieths the same as the console says it, when that is known
     * @param lost whether it has just been torn
     */
    record Read(Component mode, double metres, List<Emitter> emitters, double strain, OptionalInt twentieths,
            boolean lost) {
    }

    /** What charges, how far it is, 0 to 1, and how many seconds are left. */
    record Charge(Component what, double done, double left) {
    }

    /**
     * @param title the movie's name
     * @param titled how strongly it shows, 0 to 1
     * @param caption what the shot is of
     * @param captioned how strongly that shows
     * @param read the beam's readout, when there is a beam
     * @param charge what charges, when something does
     * @param alarm whether the link was just lost
     * @param angle the view that was just picked
     * @param angled how strongly that shows
     * @param hint the keys
     * @param hinted how strongly they show
     */
    record View(Component title, double titled, TractorCaptions.Line caption, double captioned, @Nullable Read read,
            @Nullable Charge charge, boolean alarm, Component angle, double angled, Component hint, double hinted) {
    }

    private TractorMovieCard() {
    }

    /**
     * @param w the window's width, real pixels
     * @param h its height
     * @param t the clock, seconds
     * @param calm whether nothing may flash
     */
    static void draw(Slate ink, int w, int h, View view, double t, boolean calm) {
        double s = Math.min(w / PAGE, h * WIDE / PAGE * 1.35);
        double bar = Math.max(0.0, Math.round((h - w / WIDE) / 2.0));
        if (view.alarm()) {
            glow(ink, w, h, bar, calm ? 0.25 : 0.25 + 0.2 * Math.sin(t * 15.0));
        }
        if (bar > 0.0) {
            ink.rect(0, 0, w, bar, 0x000000, 1.0);
            ink.rect(0, h - bar, w, h, 0x000000, 1.0);
        }
        double middle = w / 2.0;
        if (view.titled() > 0.0) {
            double y = h * 0.2 + bar * 0.4;
            centred(ink, Component.literal("V O I D C R A F T"), middle, y, 15 * s, PALE, view.titled(), w);
            centred(ink, view.title(), middle, y + 70 * s, 64 * s, WHITE, view.titled(), w);
            centred(ink, view.title().equals(TractorCaptions.say("title.under")) ? Component.empty()
                    : TractorCaptions.say("title.under"), middle, y + 104 * s, 17 * s, PALE, 0.8 * view.titled(),
                    w);
        }
        caption(ink, w, h, s, bar, view);
        if (view.hinted() > 0.0) {
            centred(ink, view.hint(), middle, bar >= 28 * s ? bar * 0.5 + 4 * s : 14 * s, 12 * s, GREY,
                    view.hinted(), w);
        }
        double top = Math.max(bar, bar >= 28 * s ? 0.0 : 20 * s);
        if (view.angled() > 0.0) {
            double wide = dots(12 * s) * ink.width(view.angle());
            ink.rect(16 * s, top + 16 * s, 40 * s + wide, top + 46 * s, GLASS, 0.6 * view.angled());
            put(ink, view.angle(), 28 * s, top + 36 * s, dots(12 * s), WHITE, view.angled());
        }
        if (view.titled() > 0.0) {
            return;
        }
        if (view.read() != null) {
            read(ink, w - 294 * s, top + 18 * s, s, view.read(), t, calm);
        }
        if (view.alarm()) {
            centred(ink, TractorCaptions.say("lost"), middle, top + 40 * s, 15 * s, flash(t, 4.0, calm) ? 0xFFB0A0
                    : WHITE, 1.0, w * 0.5);
        }
        if (view.charge() != null) {
            charge(ink, middle, top + (view.alarm() ? 78 : 26) * s, s, view.charge());
        }
    }

    /**
     * @param gui how many of the window's pixels one of the GUI's is
     * @return how far the chat goes up, in the GUI's pixels, to end above the caption and not over it
     */
    static int chatUp(int w, int h, double gui) {
        double s = Math.min(w / PAGE, h * WIDE / PAGE * 1.35);
        double bar = Math.max(0.0, Math.round((h - w / WIDE) / 2.0));
        return Math.max(0, (int) Math.ceil((bar >= 60 * s ? bar : 68 * s) / gui) - CHAT_FOOT);
    }

    private static void caption(Slate ink, int w, int h, double s, double bar, View view) {
        double k = view.captioned();
        if (k <= 0.0) {
            return;
        }
        boolean one = ink.width(view.caption().second()) == 0.0;
        double y = bar >= 60 * s ? h - bar + Math.min(bar * 0.42, 34 * s) : h - 34 * s;
        if (bar < 60 * s && ink.width(view.caption().first()) > 0.0) {
            // There is no bar, or not enough of one, to stand on.
            for (int i = 0; i < 10; i++) {
                double from = y + (i * 7 - 32) * s;
                ink.rect(0, from, w, Math.min(h, from + 7 * s), 0x000000, 0.09 * Math.min(i + 1, 5) * k);
            }
        }
        centred(ink, view.caption().first(), w / 2.0, one ? y + 8 * s : y - 4 * s, 21 * s, WHITE, k, w);
        centred(ink, view.caption().second(), w / 2.0, y + 22 * s, 17 * s, 0xCDD7EB, 0.86 * k, w);
    }

    private static void read(Slate ink, double x, double y, double s, Read read, double t, boolean calm) {
        List<Emitter> shown = new ArrayList<>(read.emitters());
        if (shown.size() > ROWS) {
            shown.sort(Comparator.comparingInt(Emitter::heat).reversed());
            shown = new ArrayList<>(shown.subList(0, ROWS));
            shown.sort(Comparator.comparingInt(Emitter::number));
        }
        double wide = 276 * s;
        double left = x + 14 * s;
        double right = x + wide - 14 * s;
        double foot = y + (48 + 28 * shown.size()) * s;
        ink.rect(x, y, x + wide, foot + 20 * s, GLASS, 0.58);
        frame(ink, x, y, x + wide, foot + 20 * s, s);
        int small = dots(12 * s);
        put(ink, TractorCaptions.say("tractor"), left, y + 21 * s, small, 0x9FB6E8, 1.0);
        Component now = read.lost() ? TractorCaptions.say("link_lost") : Component.empty().append(read.mode())
                .append("  \u00b7  ").append(TractorCaptions.say("metres", (int) Math.round(read.metres())));
        ending(ink, now, right, y + 21 * s, small, read.lost() && flash(t, 4.0, calm) ? RED : WHITE);
        for (int i = 0; i < shown.size(); i++) {
            Emitter emitter = shown.get(i);
            double row = y + (46 + 28 * i) * s;
            int heat = emitter.heat();
            int rgb = heat >= 800 ? RED : heat >= 600 ? AMBER : GREY;
            put(ink, TractorCaptions.say("emitter", emitter.number()), left, row, small, 0xC9D6F2, 1.0);
            ending(ink, TractorCaptions.say(heat >= 800 ? "heat.damage" : heat >= 600 ? "heat.warning" : "heat", heat),
                    right, row, small, rgb);
            level(ink, left, row + 6 * s, right, 4 * s, heat / 1000.0, rgb);
        }
        put(ink, TractorCaptions.say("strain"), left, foot, small, 0xC9D6F2, 1.0);
        if (read.twentieths().isPresent()) {
            ending(ink, TractorCaptions.say("strain.of", read.twentieths().getAsInt()), right, foot, small, GREY);
        }
        level(ink, left, foot + 6 * s, right, 5 * s, read.strain(),
                read.strain() > 0.7 ? RED : read.strain() > 0.35 ? AMBER : BLUE);
    }

    private static void charge(Slate ink, double middle, double y, double s, Charge charge) {
        double half = 150 * s;
        ink.rect(middle - half - 12 * s, y - 22 * s, middle + half + 12 * s, y + 16 * s, GLASS, 0.6);
        int small = dots(12 * s);
        put(ink, charge.what(), middle - half, y - 6 * s, small, PALE, 1.0);
        ending(ink, TractorCaptions.say("seconds", String.format(java.util.Locale.ROOT, "%.1f", charge.left())),
                middle + half, y - 6 * s, small, WHITE);
        level(ink, middle - half, y + 2 * s, middle + half, 5 * s, charge.done(), 0x73B8FF);
    }

    /** The red light of the alarm: none in the middle, from there on more, as the films' round one. */
    private static void glow(Slate ink, int w, int h, double bar, double strength) {
        double high = (h - 2.0 * bar) / GLOW_ROWS;
        double wide = w / (double) GLOW_COLUMNS;
        double[][] k = new double[GLOW_ROWS + 1][GLOW_COLUMNS + 1];
        for (int row = 0; row <= GLOW_ROWS; row++) {
            for (int column = 0; column <= GLOW_COLUMNS; column++) {
                double r = Math.hypot(column * wide - w / 2.0, bar + row * high - h / 2.0) / h;
                k[row][column] = strength * Math.max(0.0, Math.min(1.0, (r - 0.35) / 0.55));
            }
        }
        for (int row = 0; row < GLOW_ROWS; row++) {
            for (int column = 0; column < GLOW_COLUMNS; column++) {
                if (Math.max(Math.max(k[row][column], k[row][column + 1]),
                        Math.max(k[row + 1][column], k[row + 1][column + 1])) > 0.0) {
                    ink.shade(column * wide, bar + row * high, (column + 1) * wide, bar + (row + 1) * high, 0xFF281E,
                            k[row][column], k[row][column + 1], k[row + 1][column], k[row + 1][column + 1]);
                }
            }
        }
    }

    static void frame(Slate ink, double x0, double y0, double x1, double y1, double s) {
        double line = Math.max(1.0, Math.round(s));
        ink.rect(x0, y0, x1, y0 + line, 0x78A0FF, 0.28);
        ink.rect(x0, y1 - line, x1, y1, 0x78A0FF, 0.28);
        ink.rect(x0, y0 + line, x0 + line, y1 - line, 0x78A0FF, 0.28);
        ink.rect(x1 - line, y0 + line, x1, y1 - line, 0x78A0FF, 0.28);
    }

    private static void level(Slate ink, double x0, double y, double x1, double high, double full, int rgb) {
        ink.rect(x0, y, x1, y + high, WHITE, 0.1);
        ink.rect(x0, y, x0 + (x1 - x0) * Math.max(0.0, Math.min(1.0, full)), y + high, rgb, 1.0);
    }

    private static boolean flash(double t, double rate, boolean calm) {
        return calm || Math.floorMod((long) Math.floor(t * rate), 2L) == 1;
    }

    /** @return how many pixels a dot of a letter is, for words the films have that high */
    static int dots(double pixels) {
        return (int) Math.max(1, Math.round(pixels / DOT));
    }

    /** Words round a middle, standing on a line, smaller when they would not fit. */
    static void centred(Slate ink, Component text, double middle, double line, double pixels, int rgb,
            double strength, double room) {
        double width = ink.width(text);
        if (width == 0.0) {
            return;
        }
        int size = dots(pixels);
        while (size > 1 && width * size > room * 0.94) {
            size--;
        }
        put(ink, text, middle - width * size / 2.0, line, size, rgb, strength);
    }

    private static void ending(Slate ink, Component text, double right, double line, int size, int rgb) {
        put(ink, text, right - ink.width(text) * size, line, size, rgb, 1.0);
    }

    private static void put(Slate ink, Component text, double x, double line, int size, int rgb, double strength) {
        ink.text(text, Math.round(x), Math.round(line - 7.0 * size), size, rgb, strength);
    }

    /** The game's own screen as a slate, laid out in the window's pixels. */
    static Slate slate(GuiGraphics graphics, Font font, double scale) {
        float unit = (float) (1.0 / scale);
        return new Slate() {
            @Override
            public void rect(double x0, double y0, double x1, double y1, int rgb, double strength) {
                graphics.pose().pushPose();
                graphics.pose().scale(unit, unit, 1.0f);
                graphics.fill((int) Math.round(x0), (int) Math.round(y0), (int) Math.round(x1), (int) Math.round(y1),
                        argb(rgb, strength));
                graphics.pose().popPose();
            }

            @Override
            public void shade(double x0, double y0, double x1, double y1, int rgb, double ul, double ur, double ll,
                    double lr) {
                Matrix4f pose = graphics.pose().last().pose();
                VertexConsumer to = graphics.bufferSource().getBuffer(RenderType.gui());
                vertex(to, pose, x0 * unit, y0 * unit, rgb, ul);
                vertex(to, pose, x0 * unit, y1 * unit, rgb, ll);
                vertex(to, pose, x1 * unit, y1 * unit, rgb, lr);
                vertex(to, pose, x1 * unit, y0 * unit, rgb, ur);
            }

            @Override
            public double width(Component text) {
                return font.width(text);
            }

            @Override
            public void text(Component text, double x, double y, int size, int rgb, double strength) {
                if (strength < 0.02) {
                    // The game draws words that are all but gone at full strength.
                    return;
                }
                graphics.pose().pushPose();
                graphics.pose().scale(unit, unit, 1.0f);
                graphics.pose().translate(x, y, 0.0);
                graphics.pose().scale(size, size, 1.0f);
                graphics.drawString(font, text, 0, 0, argb(rgb, strength), false);
                graphics.pose().popPose();
            }
        };
    }

    private static void vertex(VertexConsumer to, Matrix4f pose, double x, double y, int rgb, double strength) {
        to.vertex(pose, (float) x, (float) y, 0.0f).color(argb(rgb, strength)).endVertex();
    }

    private static int argb(int rgb, double strength) {
        return (int) Math.round(255.0 * Math.max(0.0, Math.min(1.0, strength))) << 24 | rgb;
    }
}
