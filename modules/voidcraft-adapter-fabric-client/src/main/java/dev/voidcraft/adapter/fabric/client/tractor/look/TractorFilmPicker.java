package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.brigadier.tree.CommandNode;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCard.Slate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The tractor movie's key with no beam to watch: the three films, for a player whose server lets them start one. The
 * command tree the server sent says who that is.
 */
final class TractorFilmPicker extends Screen {

    /** What can be started. */
    enum Film {
        TOWLINE, PUSHOFF, BRINGIN;

        String word() {
            return name().toLowerCase(Locale.ROOT);
        }

        String command() {
            return STARTS + word() + WATCH;
        }
    }

    private static final String SCENARIO = "voidcraftdev scenario ";
    private static final String STARTS = SCENARIO + "tractor ";
    private static final String WATCH = " watch";
    private static final int WHITE = 0xFFFFFF;
    private static final int PALE = 0xCFE0FF;
    private static final int GREY = 0x9FB0D0;
    private static final int BLUE = 0x6BA8FF;
    private static final int HULL = 0x8A93A6;

    private final List<Film> films;
    private final long opened = Util.getMillis();

    private TractorFilmPicker(List<Film> films) {
        super(TractorCaptions.say("picker"));
        this.films = films;
    }

    /** Opens it for a player who may start a film. @return whether it did */
    static boolean open() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.screen != null) {
            return false;
        }
        List<Film> films = offered(client.player.connection.getCommands().getRoot());
        if (films.isEmpty()) {
            return false;
        }
        client.setScreen(new TractorFilmPicker(films));
        return true;
    }

    /** The film this player started last, for the movie's title: it is the title of that film's own ships only. */
    static final class Started {

        /** How long after it was started a beam is still taken for it, seconds: no film runs longer. */
        private static final double LASTS = 240.0;
        private Film film;
        private double at;
        private long source;
        private boolean bound;

        /** This player has sent a command. */
        void command(String command, double now) {
            Optional<Film> next = started(command);
            if (next.isPresent() || command.startsWith(SCENARIO)) {
                film = next.orElse(null);
                at = now;
                bound = false;
            }
        }

        void forget() {
            film = null;
        }

        /**
         * @param ship the ship whose beam the movie opens on
         * @param age how long that beam has held, seconds
         * @return the film it belongs to, nothing when it is some other beam
         */
        @Nullable Film of(long ship, double age, double now) {
            if (film == null || now - at > LASTS || (bound ? ship != source : age > now - at)) {
                return null;
            }
            bound = true;
            source = ship;
            return film;
        }
    }


    /** @return the film a command starts */
    static Optional<Film> started(String command) {
        String plain = command.endsWith(WATCH) ? command.substring(0, command.length() - WATCH.length()) : command;
        return Arrays.stream(Film.values()).filter(film -> plain.equals(STARTS + film.word())
                || plain.equals(SCENARIO + film.word())).findFirst();
    }

    /** @return the films whose command is in a tree */
    static List<Film> offered(CommandNode<?> root) {
        List<Film> films = new ArrayList<>();
        for (Film film : Film.values()) {
            CommandNode<?> node = root;
            for (String word : film.command().split(" ")) {
                node = node == null ? null : node.getChild(word);
            }
            if (node != null) {
                films.add(film);
            }
        }
        return films;
    }

    /** @return the film a number key is for, from 1 */
    static Optional<Film> numbered(int number, List<Film> films) {
        return number >= 1 && number <= films.size() ? Optional.of(films.get(number - 1)) : Optional.empty();
    }

    /** @return left, top, right and bottom of one film's card, pixels */
    static double[] card(int w, int h, int count, int index) {
        double wide = Math.min(w * 0.29, h * 0.52);
        double gap = wide * 0.07;
        double high = wide * 0.8;
        double left = (w - count * wide - (count - 1) * gap) / 2.0 + index * (wide + gap);
        double top = h * 0.56 - high / 2.0;
        return new double[] {Math.round(left), Math.round(top), Math.round(left + wide), Math.round(top + high)};
    }

    /** @return the place of the card there, or -1 */
    static int at(int w, int h, int count, double x, double y) {
        for (int i = 0; i < count; i++) {
            double[] card = card(w, h, count, i);
            if (x >= card[0] && x < card[2] && y >= card[1] && y < card[3]) {
                return i;
            }
        }
        return -1;
    }

    /** How far along its little beam a film's pulse is, 0 at the emitter: out for a push, in for a reel. */
    static double pulse(Film film, double t) {
        double along = t * 0.6 - Math.floor(t * 0.6);
        return switch (film) {
            case PUSHOFF -> along;
            case BRINGIN -> 1.0 - along;
            case TOWLINE -> 0.5 + 0.5 * Math.sin(t * 1.4);
        };
    }

    /**
     * @param films what is offered
     * @param under the film the mouse is on
     * @param t the clock, seconds
     */
    static void draw(Slate ink, int w, int h, List<Film> films, @Nullable Film under, double t, boolean calm) {
        double bar = Math.max(0.0, Math.round((h - w / TractorMovieCard.WIDE) / 2.0));
        ink.rect(0, 0, w, h, 0x02040A, 0.78);
        ink.rect(0, 0, w, bar, 0x000000, 1.0);
        ink.rect(0, h - bar, w, h, 0x000000, 1.0);
        double[] first = card(w, h, films.size(), 0);
        double s = (first[2] - first[0]) / 420.0;
        double middle = w / 2.0;
        TractorMovieCard.centred(ink, Component.literal("V O I D C R A F T"), middle, first[1] - 96 * s, 15 * s, PALE,
                1.0, w);
        TractorMovieCard.centred(ink, TractorCaptions.say("picker"), middle, first[1] - 36 * s, 46 * s, WHITE, 1.0, w);
        TractorMovieCard.centred(ink, TractorCaptions.say("picker.hint"), middle, first[3] + 40 * s, 12 * s, GREY, 1.0,
                w);
        for (int i = 0; i < films.size(); i++) {
            card(ink, card(w, h, films.size(), i), films.get(i), i + 1, films.get(i) == under, calm ? 0.8 : t, s);
        }
    }

    private static void card(Slate ink, double[] at, Film film, int number, boolean hot, double t, double s) {
        double wide = at[2] - at[0];
        double middle = (at[0] + at[2]) / 2.0;
        ink.rect(at[0], at[1], at[2], at[3], hot ? 0x12213A : 0x080C16, 0.92);
        TractorMovieCard.frame(ink, at[0], at[1], at[2], at[3], hot ? 3 * s : s);
        beam(ink, at[0] + wide * 0.1, at[1] + 34 * s, wide * 0.8, 96 * s, film, t, hot);
        TractorMovieCard.centred(ink, Component.literal(Integer.toString(number)), at[0] + 22 * s, at[1] + 28 * s,
                14 * s, hot ? WHITE : GREY, 1.0, wide);
        String key = "picker." + film.word();
        TractorMovieCard.centred(ink, TractorCaptions.say(key), middle, at[1] + 206 * s, 28 * s, WHITE, 1.0, wide);
        TractorMovieCard.centred(ink, TractorCaptions.say(key + ".one"), middle, at[1] + 254 * s, 13 * s, PALE, 1.0,
                wide);
        TractorMovieCard.centred(ink, TractorCaptions.say(key + ".two"), middle, at[1] + 284 * s, 13 * s, PALE, 1.0,
                wide);
    }

    /** The big ship, the small one and what goes on between them. */
    private static void beam(Slate ink, double x, double y, double wide, double high, Film film, double t,
            boolean hot) {
        double middle = y + high / 2.0;
        double near = x + wide * 0.26;
        double far = x + wide * 0.86;
        double run = pulse(film, t);
        double away = film == Film.PUSHOFF ? wide * 0.06 * run : film == Film.BRINGIN ? wide * 0.06 * run : 0.0;
        ink.rect(x, middle - high * 0.3, near - wide * 0.02, middle + high * 0.3, HULL, 0.9);
        ink.rect(x + wide * 0.05, middle - high * 0.44, x + wide * 0.13, middle - high * 0.3, HULL, 0.9);
        ink.rect(near - wide * 0.02, middle - high * 0.1, near, middle + high * 0.1, WHITE, 1.0);
        double power = hot ? 0.95 : 0.7;
        double end = far + away;
        for (int side = -1; side <= 1; side += 2) {
            double edge = middle + side * high * 0.16;
            ink.shade(near, Math.min(middle, edge), end, Math.max(middle, edge), BLUE, side < 0 ? 0.05 : power,
                    side < 0 ? 0.0 : power * 0.6, side < 0 ? power : 0.05, side < 0 ? power * 0.6 : 0.0);
        }
        double at = near + (end - near) * run;
        double half = wide * 0.012;
        ink.rect(Math.max(near, at - half), middle - high * 0.12, Math.min(end, at + half), middle + high * 0.12, WHITE,
                0.8);
        ink.rect(end, middle - high * 0.17, end + wide * 0.13, middle + high * 0.17, HULL, 0.9);
        ink.rect(end + wide * 0.03, middle - high * 0.26, end + wide * 0.08, middle - high * 0.17, HULL, 0.9);
    }

    private double scale() {
        return minecraft.getWindow().getGuiScale();
    }

    private int under(double mouseX, double mouseY) {
        return at(minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight(), films.size(), mouseX * scale(),
                mouseY * scale());
    }

    private void start(Film film) {
        onClose();
        if (minecraft.player != null) {
            minecraft.player.connection.sendCommand(film.command());
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int under = under(mouseX, mouseY);
        draw(TractorMovieCard.slate(graphics, font, scale()), minecraft.getWindow().getWidth(),
                minecraft.getWindow().getHeight(), films, under < 0 ? null : films.get(under),
                (Util.getMillis() - opened) / 1000.0, AccessibilityHolder.get().motionReduced());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int under = under(mouseX, mouseY);
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && under >= 0) {
            start(films.get(under));
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        Optional<Film> film = numbered(keyCode - GLFW.GLFW_KEY_0, films);
        if (film.isPresent()) {
            start(film.get());
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
