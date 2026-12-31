package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDraw;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import dev.voidcraft.client.warp.WarpScanLayout;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.contract.warp.WarpScanProjection.Intercept;
import dev.voidcraft.contract.warp.WarpScanProjection.Row;
import dev.voidcraft.contract.warp.WarpScanProjection.Status;
import dev.voidcraft.contract.warp.WarpScanProjection.WakeEnd;
import dev.voidcraft.contract.warp.WarpScanProjection.WakeRow;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import dev.voidcraft.model.warp.WarpScannerClasses;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.joml.Matrix4f;

/**
 * The warp scanner's screen (ADR-0186), opened from the warp panel. Its scope is a grid of space seen from above, north
 * up, drawn in wherever a warp field is forming: the fuller the field, the deeper the dent. Beside it are the fields
 * and wakes her scanner reads, what it reads of the chosen one, and INTERCEPT.
 *
 * <p>Everything shown is the picture the server sent this crew ({@link WarpScanView}). What their scanner cannot
 * read is said to be unread, with the class that would. INTERCEPT sends {@code /warp intercept <handle>},
 * the typed order, and the server decides it.
 */
public final class WarpScannerScreen extends Screen {

    /** The scanner's own light: the lens of its block. */
    private static final int FIELD = 0x5FE0BE;
    private static final int AMBER = 0xFFC24D;
    private static final int RED = 0xFF5A5A;
    private static final int GREEN = 0x7DFF9A;
    private static final int WAKE = 0x8FA8FF;
    private static final int TEXT = 0xFFE4EEF4;
    private static final int DIM = 0xFF93A5B2;
    /** How many of the grid's squares go across the scope, and how many pieces each of its lines is drawn in. */
    private static final int SQUARES = 14;
    private static final int PIECES = 42;

    private final Screen panel;
    private final boolean flies;
    private WarpScanLayout layout = WarpScanLayout.of();
    private int left;
    private int top;
    private int first;
    private int chosen;
    private boolean chosenWake;
    /** Whether the crew chose it themselves, rather than the scope choosing the nearest for them. */
    private boolean picked;

    /**
     * @param panel the screen to return to
     * @param flies whether the console it was opened from may give INTERCEPT
     */
    public WarpScannerScreen(Screen panel, boolean flies) {
        super(Component.translatable("voidcraft.warp.scan.title"));
        this.panel = panel;
        this.flies = flies;
    }

    @Override
    protected void init() {
        layout = WarpScanLayout.of();
        left = (width - WarpScanLayout.WIDTH) / 2;
        top = (height - WarpScanLayout.HEIGHT) / 2;
        for (int i = 0; i < WarpScanLayout.ROWS; i++) {
            addRenderableWidget(new Line(layout.rows().get(i), i));
        }
        addRenderableWidget(new InterceptKey(layout.intercept()));
        Rect back = layout.back();
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.close"), b -> onClose())
                .bounds(left + back.x(), top + back.y(), back.width(), back.height()).accent(FIELD).build());
    }

    private static int size(WarpScanProjection picture) {
        return picture.rows().size() + picture.wakes().size();
    }

    private Optional<Row> field(WarpScanProjection picture) {
        return chosenWake ? Optional.empty()
                : picture.rows().stream().filter(row -> row.handle() == chosen).findFirst();
    }

    private Optional<WakeRow> wake(WarpScanProjection picture) {
        return !chosenWake ? Optional.empty()
                : picture.wakes().stream().filter(row -> row.handle() == chosen).findFirst();
    }

    /**
     * Until the crew choose, the nearest field is chosen, or the nearest wake. Their own choice never moves by itself:
     * once she is gone from the picture INTERCEPT must not be aimed at another ship. No handle is given twice, so she
     * is chosen again if her field comes back.
     */
    private void keepChoice(WarpScanProjection picture) {
        first = WarpScanLayout.scrolled(first, size(picture));
        if (picked || field(picture).isPresent() || wake(picture).isPresent()) {
            return;
        }
        chosenWake = picture.rows().isEmpty() && !picture.wakes().isEmpty();
        chosen = chosenWake ? picture.wakes().get(0).handle()
                : picture.rows().isEmpty() ? 0 : picture.rows().get(0).handle();
    }

    private void choose(boolean wake, int handle) {
        picked = true;
        chosenWake = wake;
        chosen = handle;
    }

    private static double reach(WarpScanProjection picture) {
        return picture.grade().map(WarpScannerClasses::rangeMetres).orElse(0L);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        WarpScanProjection picture = WarpScanView.current();
        keepChoice(picture);
        boolean reads = picture.status() == Status.READING;
        int hue = reads || picture.status() == Status.NO_SCANNER ? FIELD : RED;
        HoloChrome.panel(graphics, left, top, WarpScanLayout.WIDTH, WarpScanLayout.HEIGHT, HoloChrome.argb(0xFF, hue),
                true);
        HoloChrome.glowText(graphics, font, title, left + 10, top + 9, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4)));
        int after = left + 18 + font.width(title);
        picture.grade().ifPresent(grade -> small(graphics, Component.translatable("voidcraft.warp.scan.class",
                grade(grade), kilometres(reach(picture))), after, top + 10,
                left + layout.back().x() - 6 - after, DIM));
        scope(graphics, picture);
        card(graphics, picture);
        answer(graphics, picture);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (size(picture) == 0) {
            Rect at = layout.rows().get(0);
            Component none = reads ? Component.translatable("voidcraft.warp.scan.none", kilometres(reach(picture)))
                    : Component.translatable("voidcraft.warp.scan.status." + word(picture.status()));
            WarpPanelScreen.wrapped(graphics, font, none, left + at.x() + 2, top + at.y() + 3, at.width() - 4, 6,
                    reads ? DIM : TEXT);
        }
    }

    // ---- the scope ----

    private void scope(GuiGraphics graphics, WarpScanProjection picture) {
        Rect at = layout.scope();
        double radius = at.width() / 2.0 - 4;
        double cx = left + at.x() + at.width() / 2.0;
        double cy = top + at.y() + at.height() / 2.0;
        boolean reads = picture.status() == Status.READING;
        double reach = reach(picture);
        double time = AccessibilityHolder.get().motionReduced() ? 0.35 : System.nanoTime() / 1.0e9;
        List<double[]> wells = new ArrayList<>();
        for (Row row : picture.rows()) {
            double[] place = WarpScanLayout.place(row.bearingDegrees(), row.rangeMetres(), reach);
            wells.add(new double[] {place[0], place[1], pull(row)});
        }
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        try {
            HoloDraw.normal();
            BufferBuilder buffer = HoloDraw.begin();
            HoloDraw.glow(buffer, pose, cx, cy, radius + 3, 0xFF04161A, 0xFF010608);
            HoloDraw.end();
            HoloDraw.additive();
            buffer = HoloDraw.begin();
            int hue = reads ? FIELD : picture.status() == Status.NO_SCANNER ? 0x5A6B78 : RED;
            grid(buffer, pose, cx, cy, radius, wells, hue, reads ? 1 : 0.45);
            round(buffer, pose, cx, cy, radius / 2, 0.4, HoloChrome.argb(0x38, hue));
            round(buffer, pose, cx, cy, radius, 0.8, HoloChrome.argb(0xC0, hue));
            round(buffer, pose, cx, cy, radius + 2.5, 0.4, HoloChrome.argb(0x50, hue));
            for (int i = 0; i < 36; i++) {
                double turn = Math.PI * i / 18;
                double in = radius - (i % 9 == 0 ? 6 : i % 3 == 0 ? 4 : 2);
                HoloDraw.line(buffer, pose, cx + Math.cos(turn) * in, cy + Math.sin(turn) * in,
                        cx + Math.cos(turn) * radius, cy + Math.sin(turn) * radius, 0.4, HoloChrome.argb(0x90, hue));
            }
            if (reads) {
                for (WakeRow row : picture.wakes()) {
                    wakeMark(buffer, pose, cx, cy, radius, row, picture);
                }
                for (Row row : picture.rows()) {
                    fieldMark(buffer, pose, cx, cy, radius, reach, row, time);
                }
            } else if (picture.status() != Status.NO_SCANNER) {
                snow(buffer, pose, cx, cy, radius);
            }
            HoloDraw.diamond(buffer, pose, cx, cy, 3.2, HoloChrome.argb(0xFF, 0xFFFFFF));
            HoloDraw.end();
        } finally {
            HoloDraw.restore();
        }
        centred(graphics, Component.translatable("voidcraft.warp.scan.north"), cx, cy - radius + 8, TEXT);
        centred(graphics, Component.translatable("voidcraft.warp.scan.south"), cx, cy + radius - 14, DIM);
        centred(graphics, Component.translatable("voidcraft.warp.scan.east"), cx + radius - 11, cy - 3, DIM);
        centred(graphics, Component.translatable("voidcraft.warp.scan.west"), cx - radius + 11, cy - 3, DIM);
        if (reach > 0) {
            // The middle ring stands at a quarter of the reach, for near fields are given more room.
            centred(graphics, Component.translatable("voidcraft.warp.scan.km", kilometres(reach / 4)),
                    cx + radius * 0.36, cy + radius * 0.36 + 2, DIM);
        }
        if (!reads) {
            centred(graphics, Component.translatable("voidcraft.warp.scan.scope."
                    + (picture.status() == Status.NO_SCANNER ? "none" : "blind")), cx, cy + 9, TEXT);
        }
    }

    /** A circle this large, drawn as one arc, would show its corners. */
    private static void round(BufferBuilder buffer, Matrix4f pose, double x, double y, double radius, double half,
            int argb) {
        for (int i = 0; i < 40; i++) {
            HoloDraw.arc(buffer, pose, x, y, radius, Math.PI * i / 20, Math.PI * (i + 1) / 20, half, argb);
        }
    }

    /** How hard a field draws space in: with its charge, and as one half full to a scanner that cannot read it. */
    private static double pull(Row row) {
        return row.spinningUp() ? 1 : row.chargePermille() == WarpFieldReading.UNKNOWN ? 0.5
                : 0.3 + 0.7 * row.chargePermille() / 1000.0;
    }

    private static void grid(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double radius,
            List<double[]> wells, int hue, double strength) {
        double[] from = new double[2];
        double[] to = new double[2];
        for (int way = 0; way < 2; way++) {
            for (int line = 1; line < SQUARES; line++) {
                double across = -1 + 2.0 * line / SQUARES;
                double half = Math.sqrt(1 - across * across);
                double drawnFrom = put(from, way, across, -half, wells);
                for (int piece = 1; piece <= PIECES; piece++) {
                    double drawnTo = put(to, way, across, half * (2.0 * piece / PIECES - 1), wells);
                    HoloDraw.line(buffer, pose, cx + from[0] * radius, cy + from[1] * radius, cx + to[0] * radius,
                            cy + to[1] * radius, 0.3 + 0.35 * drawnTo, lit(hue, drawnFrom, strength),
                            lit(hue, drawnTo, strength));
                    from[0] = to[0];
                    from[1] = to[1];
                    drawnFrom = drawnTo;
                }
            }
        }
    }

    private static double put(double[] at, int way, double across, double along, List<double[]> wells) {
        at[0] = way == 0 ? across : along;
        at[1] = way == 0 ? along : across;
        return WarpScanLayout.bend(at, wells);
    }

    private static int lit(int hue, double drawn, double strength) {
        return HoloChrome.argb((int) ((0x30 + 0xB0 * drawn) * strength), HoloChrome.hot(hue, 0.5 * drawn));
    }

    private void fieldMark(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double radius, double reach,
            Row row, double time) {
        double[] place = WarpScanLayout.place(row.bearingDegrees(), row.rangeMetres(), reach);
        double x = cx + place[0] * radius;
        double y = cy + place[1] * radius;
        int hue = hue(row);
        // Space falling in: rings that close on her, quicker as she spins up.
        double beat = row.spinningUp() ? 0.9 : 2.4;
        for (int i = 0; i < 2; i++) {
            double fall = (time / beat + i / 2.0) % 1.0;
            double size = 4 + 13 * (1 - fall);
            HoloDraw.circle(buffer, pose, x, y, size, 0.45, HoloChrome.argb((int) (0xA0 * fall * (1 - fall) * 3), hue));
        }
        HoloDraw.glow(buffer, pose, x, y, 9, HoloChrome.argb(0x90, hue), HoloChrome.argb(0, hue));
        HoloDraw.glow(buffer, pose, x, y, 2.6, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.7)),
                HoloChrome.argb(0x90, hue));
        // How far above or below: a stem from where she lies on the grid.
        double stem = -Math.sin(Math.toRadians(row.elevationDegrees())) * 14;
        if (Math.abs(stem) >= 1.5) {
            HoloDraw.line(buffer, pose, x, y, x, y + stem, 0.4, HoloChrome.argb(0xB0, hue));
            HoloDraw.line(buffer, pose, x - 2.5, y + stem, x + 2.5, y + stem, 0.4, HoloChrome.argb(0xE0, hue));
        }
        if (row.chargePermille() != WarpFieldReading.UNKNOWN) {
            HoloDraw.arc(buffer, pose, x, y, 6, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * Math.max(0.001,
                    row.chargePermille() / 1000.0), 0.7, HoloChrome.argb(0xF0, hue));
        }
        if (!chosenWake && row.handle() == chosen) {
            corners(buffer, pose, x, y, 9);
        }
    }

    /** A wake is a ring left open: its gap and arrow point out where a ship went, in where one came out. */
    private void wakeMark(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double radius, WakeRow row,
            WarpScanProjection picture) {
        double[] place = WarpScanLayout.place(row.bearingDegrees(), row.rangeMetres(), reach(picture));
        double x = cx + place[0] * radius;
        double y = cy + place[1] * radius;
        int argb = HoloChrome.argb((int) (0xE0 * left(row, picture)), WAKE);
        HoloDraw.arc(buffer, pose, x, y, 4.5, -Math.PI / 2 + 0.6, Math.PI * 1.5 - 0.6, 0.5, argb);
        double tip = row.end() == WakeEnd.DEPARTED ? y - 8.5 : y - 1;
        double tail = row.end() == WakeEnd.DEPARTED ? y - 1 : y - 8.5;
        double barb = tip + (tail - tip) * 0.4;
        HoloDraw.line(buffer, pose, x, tail, x, tip, 0.5, argb);
        HoloDraw.line(buffer, pose, x, tip, x - 2.4, barb, 0.5, argb);
        HoloDraw.line(buffer, pose, x, tip, x + 2.4, barb, 0.5, argb);
        if (chosenWake && row.handle() == chosen) {
            corners(buffer, pose, x, y, 10);
        }
    }

    /** How much of a wake is left to read, from 1 when fresh to a faint last trace. */
    private static double left(WakeRow row, WarpScanProjection picture) {
        long life = picture.grade().map(grade -> WarpScannerClasses.wakeLifeTicks(grade, row.kind())).orElse(0L);
        return life <= 0 ? 0.3 : Math.max(0.3, 1 - row.ageTicks() / (double) life);
    }

    private static void corners(BufferBuilder buffer, Matrix4f pose, double x, double y, double out) {
        int argb = 0xFFFFFFFF;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                HoloDraw.line(buffer, pose, x + sx * out, y + sy * out, x + sx * (out - 4), y + sy * out, 0.5, argb);
                HoloDraw.line(buffer, pose, x + sx * out, y + sy * out, x + sx * out, y + sy * (out - 4), 0.5, argb);
            }
        }
    }

    /** What a blind scanner sees, as its block shows it: red snow. It stands still, so nothing here flickers. */
    private static void snow(BufferBuilder buffer, Matrix4f pose, double cx, double cy, double radius) {
        double step = 4;
        for (double y = -radius; y < radius; y += step) {
            for (double x = -radius; x < radius; x += step) {
                int seed = (int) ((x + 200) / step) * 374761393 + (int) ((y + 200) / step) * 668265263;
                seed = (seed ^ seed >>> 13) * 1274126177;
                if (((seed ^ seed >>> 16) & 7) < 2 && Math.hypot(x, y) < radius - 4) {
                    HoloDraw.quad(buffer, pose, cx + x, cy + y, cx + x + 2, cy + y + 2, HoloChrome.argb(0x48, RED));
                }
            }
        }
    }

    // ---- what is read of the chosen one ----

    private void card(GuiGraphics graphics, WarpScanProjection picture) {
        Rect at = layout.card();
        Optional<Row> field = field(picture);
        Optional<WakeRow> wake = wake(picture);
        int hue = field.map(WarpScannerScreen::hue).orElse(wake.isPresent() ? WAKE : 0x5A6B78);
        List<Component> lines = new ArrayList<>();
        Component heading;
        if (field.isPresent()) {
            Row row = field.get();
            heading = Component.translatable("voidcraft.warp.scan.field", row.handle(), state(row));
            lines.add(place(row.bearingDegrees(), row.elevationDegrees(), row.rangeMetres()));
            lines.add(row.chargePermille() == WarpFieldReading.UNKNOWN ? unread("charge", ComponentGrade.STANDARD)
                    : row.topFactor() > 0 ? Component.translatable("voidcraft.warp.scan.charge.factor",
                            row.chargePermille() / 10, row.setFactor(), row.topFactor())
                    : Component.translatable("voidcraft.warp.scan.charge", row.chargePermille() / 10));
            lines.add(row.toName().isEmpty() ? unread("lane", ComponentGrade.CAPITAL)
                    : Component.translatable("voidcraft.warp.scan.lane", row.fromName(), row.toName()));
            lines.add(row.kind().isEmpty() || row.coilClass().isEmpty() ? unread("drive", ComponentGrade.CAPITAL)
                    : Component.translatable("voidcraft.warp.scan.drive", drive(row.kind().get()), row.coils(),
                            grade(row.coilClass().get())));
            lines.add(row.etaTicks() == WarpFieldReading.UNKNOWN ? unread("eta", ComponentGrade.STRATEGIC)
                    : Component.translatable("voidcraft.warp.scan.eta", WarpVisuals.time(row.etaTicks())));
        } else if (wake.isPresent()) {
            WakeRow row = wake.get();
            boolean went = row.end() == WakeEnd.DEPARTED;
            heading = Component.translatable("voidcraft.warp.scan.wake", row.handle());
            lines.add(place(row.bearingDegrees(), row.elevationDegrees(), row.rangeMetres()));
            lines.add(Component.translatable(went ? "voidcraft.warp.scan.wake.went" : "voidcraft.warp.scan.wake.came",
                    row.otherName()));
            lines.add(Component.translatable("voidcraft.warp.scan.wake.age", WarpVisuals.time(row.ageTicks()),
                    drive(row.kind())));
        } else {
            if (!picked || size(picture) == 0) {
                return;
            }
            heading = Component.translatable("voidcraft.warp.scan.gone");
            lines.add(Component.translatable("voidcraft.warp.scan.gone.next"));
        }
        HoloChrome.card(graphics, font, left + at.x(), top + at.y(), at.width(), at.height(), null, hue);
        int x = left + at.x() + 8;
        int y = top + at.y() + 5;
        int room = at.width() - 14;
        graphics.drawString(font, ConsoleChrome.fit(font, heading, room), x, y,
                HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.35)), false);
        for (int i = 0; i < lines.size(); i++) {
            small(graphics, lines.get(i), x, y + 12 + i * 9, room, TEXT);
        }
    }

    private static Component unread(String what, ComponentGrade needs) {
        return Component.translatable("voidcraft.warp.scan.unread." + what, grade(needs));
    }

    private static Component place(int bearing, int elevation, int range) {
        return Component.translatable(elevation == 0 ? "voidcraft.warp.scan.place.level"
                : elevation > 0 ? "voidcraft.warp.scan.place.above" : "voidcraft.warp.scan.place.below",
                bearing(bearing), kilometres(range), Math.abs(elevation));
    }

    /** What came of the last INTERCEPT, for the minute the server shows it. */
    private void answer(GuiGraphics graphics, WarpScanProjection picture) {
        if (picture.intercept().isEmpty()) {
            return;
        }
        Intercept told = picture.intercept().get();
        boolean set = told.refusal() == Warp.Refusal.NONE;
        Rect at = layout.answer();
        List<Component> said = said(told);
        int x = left + at.x() + 2;
        int y = top + at.y() + 3;
        int room = at.width() - 4;
        // Only a lead that is sure is green: with a stop on the way, or a ship to slow first, none is.
        int lines = WarpPanelScreen.wrapped(graphics, font, said.get(0), x, y, room, 2, HoloChrome.argb(0xFF,
                !set ? RED : told.leadSure() ? GREEN : AMBER));
        for (int i = 1; i < said.size(); i++) {
            lines += WarpPanelScreen.wrapped(graphics, font, said.get(i), x, y + 9 * lines, room,
                    4 - lines - (said.size() - 1 - i), TEXT);
        }
    }

    /**
     * What came of an INTERCEPT, in the words its four lines have room for: what is sure of the race, and what is next.
     * How long a stop on the way takes is up to her crew, so a route with one is given the soonest it could be flown,
     * beside her own time, and no lead; that it comes in after her is still sure when her time is. So is a ship that
     * moves too fast for a bubble to form: how long her crew take to slow her is up to them too.
     */
    static List<Component> said(Intercept told) {
        if (told.refusal() != Warp.Refusal.NONE) {
            return List.of(Component.literal(sentence(told.refusal().text())),
                    Component.literal(sentence(told.refusal().fix())));
        }
        if (told.stops() == 0 && !told.slowFirst()) {
            return List.of(margin(told), Component.translatable("voidcraft.warp.scan.answer.next"));
        }
        String stops = "voidcraft.warp.scan.answer.stops";
        String her = "voidcraft.warp.scan.answer.her";
        boolean after = told.exact() && told.marginTicks() < 0;
        return List.of(Component.translatable(switch (told.stops()) {
            case 0 -> "voidcraft.warp.scan.answer.soonest";
            case 1 -> stops + ".one";
            default -> stops;
        }, told.toName(), WarpVisuals.time(told.yourArrivalTicks()), told.stops()),
                Component.translatable(after ? her + ".first" : told.exact() ? her : her + ".bound",
                        WarpVisuals.time(after ? -told.marginTicks() : told.herArrivalTicks())),
                Component.translatable("voidcraft.warp.scan.answer.next." + (told.slowFirst() ? "slow" : "short")));
    }

    /** Her time is the earliest she could make unless it was read exactly, so a lead is at least so long. */
    private static Component margin(Intercept told) {
        String key = told.marginTicks() >= 0 ? "voidcraft.warp.scan.answer.before" : "voidcraft.warp.scan.answer.after";
        return Component.translatable(told.exact() ? key : key + ".bound", told.toName(),
                WarpVisuals.time(Math.abs(told.marginTicks())));
    }

    private static String sentence(String words) {
        return words.isEmpty() ? words : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
    }

    // ---- words and colours ----

    private static int hue(Row row) {
        return row.spinningUp() ? RED : row.band().isEmpty() ? FIELD
                : row.band().get() == Warp.State.READY ? GREEN : AMBER;
    }

    private static Component state(Row row) {
        return Component.translatable("voidcraft.warp.scan.state." + (row.spinningUp() ? "leaving"
                : row.band().isEmpty() ? "forming" : row.band().get() == Warp.State.READY ? "ready" : "charging"));
    }

    private static Component drive(Warp.Kind kind) {
        return Component.translatable("voidcraft.warp.scan.kind." + word(kind));
    }

    private static Component grade(ComponentGrade grade) {
        return Component.translatable("voidcraft.component_class." + word(grade));
    }

    private static String word(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static String bearing(int degrees) {
        return String.format(Locale.ROOT, "%03d", degrees);
    }

    private static String kilometres(double metres) {
        double km = metres / 1000;
        return String.format(Locale.ROOT, km >= 10 || km == Math.rint(km) ? "%.0f" : "%.1f", km);
    }

    private void small(GuiGraphics graphics, Component text, int x, int y, int wide, int argb) {
        WarpPanelScreen.small(graphics, font, text, x, y, wide, argb);
    }

    private void centred(GuiGraphics graphics, Component text, double x, double y, int argb) {
        small(graphics, text, (int) Math.round(x - font.width(text) * 0.4), (int) Math.round(y), 120, argb);
    }

    // ---- choosing ----

    /** One field or wake in the list. Which it is moves with the list, so it is asked for each time. */
    private final class Line extends AbstractButton {
        private final int place;

        private Line(Rect at, int place) {
            super(left + at.x(), top + at.y(), at.width(), at.height(), Component.empty());
            this.place = place;
        }

        @Override
        public void onPress() {
            WarpScanProjection picture = WarpScanView.current();
            int index = first + place;
            if (index < picture.rows().size()) {
                choose(false, picture.rows().get(index).handle());
            } else if (index < size(picture)) {
                choose(true, picture.wakes().get(index - picture.rows().size()).handle());
            }
        }

        @Override
        public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            visible = first + place < size(WarpScanView.current());
            super.render(graphics, mouseX, mouseY, partialTick);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            WarpScanProjection picture = WarpScanView.current();
            int index = first + place;
            boolean isField = index < picture.rows().size();
            int hue;
            Component name;
            Component says;
            boolean set;
            if (isField) {
                Row row = picture.rows().get(index);
                hue = hue(row);
                set = !chosenWake && row.handle() == chosen;
                name = Component.translatable("voidcraft.warp.scan.row", row.handle(), bearing(row.bearingDegrees()),
                        kilometres(row.rangeMetres()));
                says = row.chargePermille() == WarpFieldReading.UNKNOWN || row.spinningUp() ? state(row)
                        : Component.translatable("voidcraft.warp.scan.row.charge", state(row),
                                row.chargePermille() / 10);
            } else {
                WakeRow row = picture.wakes().get(index - picture.rows().size());
                hue = WAKE;
                set = chosenWake && row.handle() == chosen;
                name = Component.translatable("voidcraft.warp.scan.row.wake", row.handle(),
                        bearing(row.bearingDegrees()), kilometres(row.rangeMetres()));
                says = Component.literal((row.end() == WakeEnd.DEPARTED ? "→ " : "← ") + row.otherName());
            }
            setMessage(Component.empty().append(name).append(", ").append(says));
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), true,
                    set || isHoveredOrFocused(), hue);
            int half = getWidth() * 11 / 20;
            small(graphics, name, getX() + 7, getY() + 4, half - 9, TEXT);
            int wide = Math.min(getWidth() - half - 6, (int) Math.ceil(font.width(says) * 0.8));
            small(graphics, says, getX() + getWidth() - 5 - wide, getY() + 4, wide + 1,
                    HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.35)));
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** INTERCEPT, named with the place she is bound for. As every console key, Space and Enter do not press it. */
    private final class InterceptKey extends AbstractButton {
        private String told = "";

        private InterceptKey(Rect at) {
            super(left + at.x(), top + at.y(), at.width(), at.height(),
                    Component.translatable("voidcraft.warp.scan.intercept"));
        }

        @Override
        public void onPress() {
            field(WarpScanView.current()).ifPresent(row -> {
                if (minecraft != null && minecraft.player != null) {
                    minecraft.player.connection.sendCommand("warp intercept " + row.handle());
                }
            });
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            return false;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            Optional<Row> row = field(WarpScanView.current());
            String standing = !flies ? "seat" : row.isEmpty() ? "nothing" : row.get().toName().isEmpty() ? "unread"
                    : "ready";
            active = standing.equals("ready");
            if (!standing.equals(told)) {
                told = standing;
                setTooltip(Tooltip.create(Component.translatable("voidcraft.warp.scan.intercept." + standing)));
            }
            setMessage(active ? Component.translatable("voidcraft.warp.scan.intercept.at", row.get().toName())
                    : Component.translatable("voidcraft.warp.scan.intercept"));
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), getMessage(), active,
                    active && isHoveredOrFocused(), GREEN);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** A press on the scope chooses the nearest mark to it. */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Rect at = layout.scope();
        double radius = at.width() / 2.0 - 4;
        double x = (mouseX - left - at.x() - at.width() / 2.0) / radius;
        double y = (mouseY - top - at.y() - at.height() / 2.0) / radius;
        if (button != 0 || x * x + y * y > 1) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        WarpScanProjection picture = WarpScanView.current();
        double reach = reach(picture);
        double best = 10 / radius;
        int handle = 0;
        boolean wake = false;
        for (Row row : picture.rows()) {
            double[] place = WarpScanLayout.place(row.bearingDegrees(), row.rangeMetres(), reach);
            double off = Math.hypot(place[0] - x, place[1] - y);
            if (off < best) {
                best = off;
                handle = row.handle();
            }
        }
        for (WakeRow row : picture.wakes()) {
            double[] place = WarpScanLayout.place(row.bearingDegrees(), row.rangeMetres(), reach);
            double off = Math.hypot(place[0] - x, place[1] - y);
            if (off < best) {
                best = off;
                handle = row.handle();
                wake = true;
            }
        }
        if (handle != 0) {
            choose(wake, handle);
            show(picture);
            if (minecraft != null) {
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            }
        }
        return true;
    }

    /** Scrolls the list to the chosen one. */
    private void show(WarpScanProjection picture) {
        int index = 0;
        if (chosenWake) {
            index = picture.rows().size() + picture.wakes().indexOf(wake(picture).orElseThrow());
        } else {
            index = picture.rows().indexOf(field(picture).orElseThrow());
        }
        first = WarpScanLayout.scrolled(Math.min(index, Math.max(first, index - WarpScanLayout.ROWS + 1)),
                size(picture));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        first = WarpScanLayout.scrolled(first - (int) Math.signum(delta), size(WarpScanView.current()));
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
