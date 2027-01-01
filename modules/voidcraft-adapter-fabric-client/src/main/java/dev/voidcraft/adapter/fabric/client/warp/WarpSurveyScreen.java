package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDraw;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import dev.voidcraft.client.warp.WarpPalette;
import dev.voidcraft.client.warp.WarpSurveyLayout;
import dev.voidcraft.client.warp.WarpSurveyWords;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.contract.warp.WarpSurveyProjection;
import dev.voidcraft.contract.warp.WarpSurveyProjection.Find;
import dev.voidcraft.contract.warp.WarpSurveyProjection.Progress;
import dev.voidcraft.contract.warp.WarpSurveyProjection.Toward;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * What her planet and solar system scanners read ahead of her in warp (ADR-0193), opened from the warp panel. The
 * round view looks down the lane: the warp's rings run past, the star she is bound for grows as she nears it, and each
 * place her instruments find lights up round it. Beside it is how far each instrument has read, and the finds.
 *
 * <p>Everything told is the picture the server sent this crew ({@link WarpSurveyView}). No distance or bearing is in
 * it, so where a place is drawn round its star is only a picture, and the page says no number for it.
 */
public final class WarpSurveyScreen extends Screen {

    private static final int LANE = 0x6FB4FF;
    private static final int STAR = 0xFFD9A0;
    private static final int HELD = 0x7C8FA0;
    private static final int FAULT = 0xFF5A48;
    /** One light for each kind of instrument, in {@code SurveyInstrument} order of the picture. */
    private static final int PLANETS = 0x5FE0BE;
    private static final int FAR_PLANETS = 0xB58CFF;
    private static final int SYSTEMS = 0xFFC24D;
    private static final int TEXT = 0xFFE4EEF4;
    private static final int DIM = 0xFF93A5B2;
    private static final int RINGS = 9;
    private static final int STREAKS = 46;
    /** How long a new find rings, ticks. */
    private static final long NEW_TICKS = 160;

    private final Screen panel;
    private WarpSurveyLayout layout = WarpSurveyLayout.of();
    private int left;
    private int top;
    private int first;
    private CelestialKey chosen;

    /** @param panel the screen to return to */
    public WarpSurveyScreen(Screen panel) {
        super(Component.translatable("voidcraft.warp.survey.title"));
        this.panel = panel;
    }

    /** @return what the key to this page says: how far her best instrument has read, while any reads */
    static Component keyName() {
        Optional<Toward> survey = WarpSurveyView.survey().filter(Toward::underway);
        int best = survey.stream().flatMap(toward -> toward.instruments().stream()).mapToInt(Progress::donePermille)
                .max().orElse(-1);
        return best < 0 ? Component.translatable("voidcraft.warp.panel.survey")
                : Component.translatable("voidcraft.warp.panel.survey.at", best / 10);
    }

    @Override
    protected void init() {
        layout = WarpSurveyLayout.of();
        left = (width - WarpSurveyLayout.WIDTH) / 2;
        top = (height - WarpSurveyLayout.HEIGHT) / 2;
        for (int i = 0; i < WarpSurveyLayout.ROWS; i++) {
            addRenderableWidget(new Line(layout.finds().get(i), i));
        }
        Rect back = layout.back();
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.close"), b -> onClose())
                .bounds(left + back.x(), top + back.y(), back.width(), back.height()).accent(LANE).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        WarpSurveyProjection picture = WarpSurveyView.current();
        first = WarpSurveyLayout.scrolled(first, picture.finds().size());
        Optional<Toward> survey = shown(picture);
        boolean underway = survey.map(Toward::underway).orElse(false);
        boolean fault = WarpSurveyWords.fault(picture.status()) && (underway || survey.isEmpty());
        int hue = fault ? FAULT : underway || survey.isEmpty() ? LANE : HELD;
        HoloChrome.panel(graphics, left, top, WarpSurveyLayout.WIDTH, WarpSurveyLayout.HEIGHT,
                HoloChrome.argb(0xFF, hue), true);
        HoloChrome.glowText(graphics, font, title, left + 10, top + 9, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4)));
        view(graphics, picture, underway, hue);
        heading(graphics, picture, underway, hue);
        survey.ifPresent(toward -> instruments(graphics, toward));
        finds(graphics, picture);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    /** The survey the page is about: none while a kept one would hide why nothing is read on this lane. */
    private static Optional<Toward> shown(WarpSurveyProjection picture) {
        return picture.survey().filter(toward -> WarpSurveyWords.shows(picture.status(), toward.underway()));
    }

    // ---- the view down the lane ----

    private void view(GuiGraphics graphics, WarpSurveyProjection picture, boolean underway, int hue) {
        Rect at = layout.view();
        double radius = at.width() / 2.0 - 4;
        double cx = left + at.x() + at.width() / 2.0;
        double cy = top + at.y() + at.height() / 2.0;
        boolean still = AccessibilityHolder.get().motionReduced();
        double time = still ? 0.35 : System.nanoTime() / 1.0e9;
        double near = underway ? WarpClient.visuals().current().progressPermille() / 1000.0 : 0;
        Optional<Toward> survey = shown(picture);
        List<Find> bodies = new ArrayList<>();
        List<Find> stars = new ArrayList<>();
        survey.ifPresent(toward -> sort(picture.finds(), toward.toward().key(), bodies, stars));
        double[] chosenAt = null;
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        try {
            HoloDraw.normal();
            BufferBuilder buffer = HoloDraw.begin();
            HoloDraw.glow(buffer, pose, cx, cy, radius + 3, 0xFF071326, 0xFF01040A);
            HoloDraw.end();
            HoloDraw.additive();
            buffer = HoloDraw.begin();
            lane(buffer, pose, cx, cy, radius, underway ? time : 0.35, hue, underway ? 1 : 0.35);
            if (survey.isPresent()) {
                double size = 7 + 9 * near;
                int light = underway ? STAR : HoloChrome.hot(HELD, 0.3);
                HoloDraw.glow(buffer, pose, cx, cy, size * 3.4, HoloChrome.argb(0x58, light),
                        HoloChrome.argb(0, light));
                HoloDraw.glow(buffer, pose, cx, cy, size * 1.4, HoloChrome.argb(0xC0, light),
                        HoloChrome.argb(0, light));
                HoloDraw.glow(buffer, pose, cx, cy, size * 0.62, 0xFFFFFFFF, HoloChrome.argb(0xC0, light));
                for (int i = 0; i < bodies.size(); i++) {
                    Find find = bodies.get(i);
                    if (i < WarpSurveyLayout.ORBITS) {
                        orbit(buffer, pose, cx, cy, WarpSurveyLayout.orbitOut(i) * radius, hue(find));
                    }
                    double[] spot = WarpSurveyLayout.body(find.destination().key(), i, still ? 0 : time);
                    double[] here = {cx + spot[0] * radius, cy + spot[1] * radius};
                    mark(buffer, pose, here, find, time, still);
                    chosenAt = isChosen(find) ? here : chosenAt;
                }
                for (Find find : stars) {
                    double[] spot = WarpSurveyLayout.star(find.destination().key());
                    double[] here = {cx + spot[0] * radius, cy + spot[1] * radius};
                    spark(buffer, pose, here, find, time, still);
                    chosenAt = isChosen(find) ? here : chosenAt;
                }
                rims(buffer, pose, cx, cy, radius, survey.get(), time, still);
            }
            if (chosenAt != null) {
                corners(buffer, pose, chosenAt[0], chosenAt[1], 8);
            }
            HoloDraw.end();
        } finally {
            HoloDraw.restore();
        }
        if (survey.isEmpty()) {
            return;
        }
        centred(graphics, Component.literal(survey.get().toward().name()), cx, cy + 0.62 * radius, TEXT);
        if (chosenAt != null) {
            Component name = Component.literal(chosenName(picture));
            // On the side of the mark that has the room, and never off the view.
            double half = font.width(name) * 0.4;
            double x = Math.max(cx - radius * 0.8 + half, Math.min(cx + radius * 0.8 - half, chosenAt[0]));
            centred(graphics, name, x, chosenAt[1] > cy ? chosenAt[1] + 11 : chosenAt[1] - 17, 0xFFFFFFFF);
        }
    }

    /** This survey's finds, oldest first so that a place keeps its orbit as others are found. */
    private static void sort(List<Find> finds, CelestialKey system, List<Find> bodies, List<Find> stars) {
        for (int i = finds.size() - 1; i >= 0; i--) {
            Find find = finds.get(i);
            CelestialKey key = find.destination().key();
            List<Find> to = WarpSurveyLayout.within(system, key) ? bodies : stars;
            // One mark for a place, however many instruments found something of it; the star itself is the middle.
            if (find.current() && !key.equals(system)
                    && to.stream().noneMatch(other -> other.destination().key().equals(key))) {
                to.add(newest(finds, key));
            }
        }
    }

    private static Find newest(List<Find> finds, CelestialKey key) {
        return finds.stream().filter(find -> find.destination().key().equals(key)).findFirst().orElseThrow();
    }

    /** The warp's rings run out past her from the lane's end, and its light in streaks between them. */
    private static void lane(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double radius, double time,
            int hue, double strength) {
        for (int i = 0; i < RINGS; i++) {
            double way = (i / (double) RINGS + time * 0.16) % 1;
            double out = 0.1 + 0.9 * way * way;
            round(buffer, pose, cx, cy, out * radius, 0.25 + 0.7 * way,
                    HoloChrome.argb((int) (0x58 * strength * Math.sin(way * Math.PI)), hue));
        }
        for (int i = 0; i < STREAKS; i++) {
            double turn = WarpPalette.hash(i, 71) * Math.PI * 2;
            double way = (WarpPalette.hash(i, 72) + time * (0.25 + 0.35 * WarpPalette.hash(i, 73))) % 1;
            double from = 0.1 + 0.88 * way * way;
            double to = Math.min(0.99, from + 0.03 + 0.16 * way);
            int argb = HoloChrome.argb((int) (0x90 * strength * Math.sin(way * Math.PI)), HoloChrome.hot(hue, 0.4));
            HoloDraw.line(buffer, pose, cx + Math.cos(turn) * from * radius, cy + Math.sin(turn) * from * radius,
                    cx + Math.cos(turn) * to * radius, cy + Math.sin(turn) * to * radius, 0.3 + 0.4 * way,
                    HoloChrome.argb(0, hue), argb);
        }
        round(buffer, pose, cx, cy, radius + 2.5, 0.4, HoloChrome.argb(0x50, hue));
    }

    private static void orbit(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double out, int hue) {
        int argb = HoloChrome.argb(0x48, hue);
        for (int i = 0; i < 48; i++) {
            double a = Math.PI * i / 24;
            double b = Math.PI * (i + 1) / 24;
            HoloDraw.line(buffer, pose, cx + Math.cos(a) * out, cy + Math.sin(a) * out * WarpSurveyLayout.FLAT,
                    cx + Math.cos(b) * out, cy + Math.sin(b) * out * WarpSurveyLayout.FLAT, 0.3, argb);
        }
    }

    /** A place of the system: a ring when it is only charted, filled when surveyed, with a halo when resolved. */
    private static void mark(BufferBuilder buffer, Matrix4f pose, double[] at, Find find, double time, boolean still) {
        int hue = hue(find);
        ring(buffer, pose, at, find, time, still, hue);
        if (find.level() == ChartLevel.CHARTED) {
            HoloDraw.circle(buffer, pose, at[0], at[1], 3, 0.6, HoloChrome.argb(0xF0, hue));
            return;
        }
        HoloDraw.glow(buffer, pose, at[0], at[1], 7, HoloChrome.argb(0x80, hue), HoloChrome.argb(0, hue));
        HoloDraw.glow(buffer, pose, at[0], at[1], 3.2, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.6)),
                HoloChrome.argb(0xE0, hue));
        if (find.level() == ChartLevel.RESOLVED) {
            HoloDraw.circle(buffer, pose, at[0], at[1], 5.4, 0.45, HoloChrome.argb(0xE0, hue));
        }
    }

    /** Another system: a four pointed star. */
    private static void spark(BufferBuilder buffer, Matrix4f pose, double[] at, Find find, double time, boolean still) {
        int hue = hue(find);
        ring(buffer, pose, at, find, time, still, hue);
        double reach = find.level() == ChartLevel.CHARTED ? 4 : 6.5;
        int hot = HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.7));
        int out = HoloChrome.argb(0, hue);
        for (int i = 0; i < 4; i++) {
            double turn = Math.PI * i / 2;
            HoloDraw.line(buffer, pose, at[0], at[1], at[0] + Math.cos(turn) * reach, at[1] + Math.sin(turn) * reach,
                    0.6, hot, out);
        }
        HoloDraw.glow(buffer, pose, at[0], at[1], 3, hot, out);
    }

    /** What was found just now rings a few times. */
    private static void ring(BufferBuilder buffer, Matrix4f pose, double[] at, Find find, double time, boolean still,
            int hue) {
        long age = WarpSurveyView.ageTicks(find, System.nanoTime());
        if (still || age >= NEW_TICKS) {
            return;
        }
        double wave = time / 1.2 % 1;
        HoloDraw.circle(buffer, pose, at[0], at[1], 4 + 14 * wave, 0.6,
                HoloChrome.argb((int) (0xD0 * (1 - wave) * (1 - age / (double) NEW_TICKS)), hue));
    }

    /** Round the rim, one arc for each instrument, as far as it has read; the end that reads glows. */
    private static void rims(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double radius, Toward survey,
            double time, boolean still) {
        for (int i = 0; i < survey.instruments().size(); i++) {
            Progress progress = survey.instruments().get(i);
            int hue = hue(progress);
            double out = radius - i * 3.6;
            round(buffer, pose, cx, cy, out, 0.35, HoloChrome.argb(0x34, hue));
            double turn = Math.PI * 2 * progress.donePermille() / 1000.0;
            int parts = (int) Math.ceil(turn / 0.16);
            for (int part = 0; part < parts; part++) {
                HoloDraw.arc(buffer, pose, cx, cy, out, -Math.PI / 2 + turn * part / parts,
                        -Math.PI / 2 + turn * (part + 1) / parts, 1.1,
                        HoloChrome.argb(progress.reading() ? 0xF0 : 0x80, hue));
            }
            if (progress.reading() && progress.donePermille() < 1000) {
                double beat = still ? 1 : 0.7 + 0.3 * Math.sin(time * 5 + i);
                double x = cx + Math.cos(turn - Math.PI / 2) * out;
                double y = cy + Math.sin(turn - Math.PI / 2) * out;
                HoloDraw.glow(buffer, pose, x, y, 6, HoloChrome.argb((int) (0xF0 * beat), HoloChrome.hot(hue, 0.5)),
                        HoloChrome.argb(0, hue));
            }
        }
    }

    /** A circle this large, drawn as one arc, would show its corners. */
    private static void round(BufferBuilder buffer, Matrix4f pose, double x, double y, double radius, double half,
            int argb) {
        for (int i = 0; i < 40; i++) {
            HoloDraw.arc(buffer, pose, x, y, radius, Math.PI * i / 20, Math.PI * (i + 1) / 20, half, argb);
        }
    }

    private static void corners(BufferBuilder buffer, Matrix4f pose, double x, double y, double out) {
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                HoloDraw.line(buffer, pose, x + sx * out, y + sy * out, x + sx * (out - 4), y + sy * out, 0.5,
                        0xFFFFFFFF);
                HoloDraw.line(buffer, pose, x + sx * out, y + sy * out, x + sx * out, y + sy * (out - 4), 0.5,
                        0xFFFFFFFF);
            }
        }
    }

    // ---- what is told of it ----

    private void heading(GuiGraphics graphics, WarpSurveyProjection picture, boolean underway, int hue) {
        Optional<Toward> survey = shown(picture);
        Rect at = layout.heading();
        int x = left + at.x() + 2;
        int y = top + at.y();
        if (survey.isEmpty()) {
            WarpPanelScreen.wrapped(graphics, font, Component.translatable(WarpSurveyWords.why(picture.status())),
                    x, y + 2, at.width() - 4, 9, TEXT);
            return;
        }
        Toward toward = survey.get();
        graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(toward.toward().name()), at.width() - 4),
                x, y, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4)), false);
        small(graphics, Component.translatable(WarpSurveyWords.line(picture.status(), underway,
                !toward.instruments().isEmpty() && toward.instruments().stream()
                        .allMatch(each -> each.donePermille() >= 1000)), toward.from().name()),
                x, y + 11, at.width() - 4, underway ? TEXT : DIM);
    }

    private void instruments(GuiGraphics graphics, Toward survey) {
        for (int i = 0; i < Math.min(survey.instruments().size(), layout.instruments().size()); i++) {
            Progress progress = survey.instruments().get(i);
            Rect at = layout.instruments().get(i);
            int hue = hue(progress);
            int x = left + at.x();
            int y = top + at.y();
            HoloChrome.card(graphics, font, x, y, at.width(), at.height(), null, progress.reading() ? hue : HELD);
            Component says = progress.donePermille() >= 1000 ? Component.translatable("voidcraft.warp.survey.done")
                    : progress.reading() || !survey.underway()
                    ? Component.translatable("voidcraft.console.permille_percent", progress.donePermille() / 10)
                    : Component.translatable("voidcraft.warp.survey.stopped", progress.donePermille() / 10);
            int wide = (int) Math.ceil(font.width(says) * 0.8);
            small(graphics, Component.translatable("voidcraft.warp.survey.instrument." + word(progress.instrument()),
                    grade(progress.grade().name())), x + 8, y + 4, at.width() - wide - 20, TEXT);
            small(graphics, says, x + at.width() - 6 - wide, y + 4, wide + 1, progress.reading()
                    ? HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.35)) : DIM);
            int room = at.width() - 14;
            HoloChrome.bar(graphics, x + 8, y + 14, room, 3, room * progress.donePermille() / 1000,
                    HoloChrome.argb(0xFF, progress.reading() ? hue : HELD));
        }
    }

    private void finds(GuiGraphics graphics, WarpSurveyProjection picture) {
        Rect head = layout.finds().get(0);
        int x = left + head.x() + 2;
        int all = picture.finds().size() + picture.omittedFinds();
        if (all == 0) {
            if (shown(picture).isPresent()) {
                small(graphics, Component.translatable("voidcraft.warp.survey.nothing"), x, top + head.y() + 3,
                        head.width() - 4, DIM);
            }
            return;
        }
        small(graphics, Component.translatable("voidcraft.warp.survey.found", all), x, top + head.y() - 10,
                head.width() - 4, DIM);
        Rect foot = layout.foot();
        picture.finds().stream().filter(this::isChosen).findFirst().ifPresentOrElse(find -> WarpPanelScreen.wrapped(
                graphics, font, Component.translatable("voidcraft.warp.survey.by", find.destination().name(),
                        Component.translatable("voidcraft.warp.survey.level.tells." + word(find.level())),
                        Component.translatable("voidcraft.warp.survey.instrument." + word(find.instrument()),
                                grade(find.grade().name()))), left + foot.x() + 2, top + foot.y() + 1,
                        foot.width() - 4, 2, TEXT),
                () -> WarpPanelScreen.wrapped(graphics, font, Component.translatable("voidcraft.warp.survey.kept"),
                        left + foot.x() + 2, top + foot.y() + 1, foot.width() - 4, 2, DIM));
    }

    private boolean isChosen(Find find) {
        return find.destination().key().equals(chosen);
    }

    private String chosenName(WarpSurveyProjection picture) {
        return picture.finds().stream().filter(this::isChosen).findFirst().map(find -> find.destination().name())
                .orElse("");
    }

    private static int hue(Progress progress) {
        return hue(progress.instrument().name());
    }

    private static int hue(Find find) {
        return hue(find.instrument().name());
    }

    private static int hue(String instrument) {
        return switch (instrument) {
            case "PLANET_SCANNER" -> PLANETS;
            case "DEEP_PLANET_SCANNER" -> FAR_PLANETS;
            default -> SYSTEMS;
        };
    }

    private static Component grade(String grade) {
        return Component.translatable("voidcraft.component_class." + grade.toLowerCase(Locale.ROOT));
    }

    private static String word(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private void small(GuiGraphics graphics, Component text, int x, int y, int wide, int argb) {
        WarpPanelScreen.small(graphics, font, text, x, y, wide, argb);
    }

    private void centred(GuiGraphics graphics, Component text, double x, double y, int argb) {
        small(graphics, text, (int) Math.round(x - font.width(text) * 0.4), (int) Math.round(y), 160, argb);
    }

    /** One find in the list: its name, what is known of it now and how long ago it was found. */
    private final class Line extends AbstractButton {
        private final int place;

        private Line(Rect at, int place) {
            super(left + at.x(), top + at.y(), at.width(), at.height(), Component.empty());
            this.place = place;
        }

        private Optional<Find> find() {
            List<Find> finds = WarpSurveyView.finds();
            return first + place < finds.size() ? Optional.of(finds.get(first + place)) : Optional.empty();
        }

        @Override
        public void onPress() {
            find().ifPresent(find -> chosen = isChosen(find) ? null : find.destination().key());
        }

        @Override
        public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            visible = find().isPresent();
            super.render(graphics, mouseX, mouseY, partialTick);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            Find find = find().orElseThrow();
            int hue = find.current() ? hue(find) : HELD;
            Component name = Component.literal(find.destination().name());
            Component says = Component.translatable("voidcraft.warp.survey.row",
                    Component.translatable("voidcraft.warp.survey.level." + word(find.level())),
                    WarpVisuals.time(WarpSurveyView.ageTicks(find, System.nanoTime())));
            setMessage(Component.empty().append(name).append(", ").append(says));
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), true,
                    isChosen(find) || isHoveredOrFocused(), hue);
            int wide = Math.min(getWidth() * 3 / 5, (int) Math.ceil(font.width(says) * 0.8));
            small(graphics, name, getX() + 7, getY() + 4, getWidth() - wide - 16, find.current() ? TEXT : DIM);
            small(graphics, says, getX() + getWidth() - 5 - wide, getY() + 4, wide + 1,
                    HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.35)));
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        first = WarpSurveyLayout.scrolled(first - (int) Math.signum(delta), WarpSurveyView.finds().size());
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(panel);
        }
    }

    /** The Warp camera's key works from here too, as it does from the panel. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (WarpCamera.isToggle(keyCode, scanCode)) {
            WarpCamera.toggle();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
