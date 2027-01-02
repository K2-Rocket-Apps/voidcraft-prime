package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Curve;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Pad.Tune;
import dev.voidcraft.client.gamepad.Profile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Everything about the controller, in five tabs, next to a live picture of it. Every change is felt at once. Paged even
 * at the smallest screen. A replacement binding swaps places in its own context, so that no action is ever lost.
 */
public final class Settings extends Screen implements PadPages {
    private static final String[] TABS = {"buttons", "sticks", "camera", "feel", "wheel"};
    private static final String[] SCOPES = {"menus", "foot", "seat", "tactical"};
    private static final int ROW = 21;
    private static final int TOP = 46;
    private static final int FOOT = 24;
    private static final int WIDE = 420;
    private static final double MOST_DEAD = .45;

    /** One row, made where it is to stand. */
    private interface Row {
        AbstractWidget at(int x, int y, int w);
    }

    private final Screen parent;
    private final PadWheel wheel = new PadWheel();
    private Profile profile = Gamepad.profile();
    private int tab;
    private int leaf;
    private int leaves = 1;
    private int scope = 1;
    private int stick;
    private int slots;
    private int picking = -1;
    private Action listening;
    private boolean ready;
    private int listX;
    private int listW;

    public Settings(Screen parent) {
        super(Component.translatable("voidcraft.pad.settings"));
        this.parent = parent;
    }

    private static Component words(String key, Object... with) {
        return Component.translatable("voidcraft.pad.set." + key, with);
    }

    private static Component onOff(boolean on) {
        return on ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
    }

    static Component action(Action action) {
        return Component.translatable("voidcraft.pad.action." + action.name().toLowerCase(Locale.ROOT));
    }

    private Row key(Component name, Supplier<Component> value, int button, Runnable press) {
        return (x, y, w) -> new PadKey(x, y, w, ROW - 2, name, value, button, false, () -> {
            press.run();
            rebuildWidgets();
        });
    }

    private Row key(String name, Supplier<Component> value, Runnable press) {
        return key(words(name), value, -1, press);
    }

    private Row slider(Component name, Supplier<Component> value, DoubleSupplier part, DoubleConsumer set,
            double step) {
        return (x, y, w) -> new PadSlider(x, y, w, ROW - 2, name, value, part, set, step);
    }

    private Row slider(String name, int least, int most, String unit, Supplier<Integer> get,
            java.util.function.IntConsumer set) {
        double span = most - least;
        return slider(words(name), () -> words(unit, get.get()), () -> (get.get() - least) / span,
                part -> set.accept((int) Math.round(least + part * span)), Math.max(.01, 1 / span));
    }

    @Override
    protected void init() {
        int across = Math.min(width - 16, 520);
        int left = width / 2 - across / 2;
        int each = across / TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            int to = i;
            addRenderableWidget(new PadKey(left + i * each, 23, each - 3, 17, words("tab." + TABS[i]),
                    () -> CommonComponents.EMPTY, -1, i == tab, () -> open(to)));
        }
        boolean wide = width >= WIDE;
        listW = wide ? Math.min(across * 52 / 100, 280) : across;
        listX = wide ? left + across - listW : left;
        List<Row> rows = rows();
        int room = Math.max(1, (height - FOOT - TOP) / ROW);
        boolean paged = rows.size() > room;
        int fits = paged ? Math.max(1, room - 1) : room;
        leaves = Math.max(1, (rows.size() + fits - 1) / fits);
        leaf = Math.min(leaf, leaves - 1);
        for (int i = 0; i < fits && leaf * fits + i < rows.size(); i++) {
            addRenderableWidget(rows.get(leaf * fits + i).at(listX, TOP + i * ROW, listW));
        }
        if (paged) {
            addRenderableWidget(new PadKey(listX, TOP + fits * ROW, listW, ROW - 2, words("more"),
                    () -> words("page", leaf + 1, leaves), -1, false, () -> leaf(1)));
        }
    }

    private List<Row> rows() {
        return switch (TABS[tab]) {
            case "buttons" -> buttons();
            case "sticks" -> sticks();
            case "camera" -> List.of(
                    slider("look_x", 30, 500, "speed", () -> profile.lookX, v -> profile.lookX = v),
                    slider("look_y", 30, 500, "speed", () -> profile.lookY, v -> profile.lookY = v),
                    slider("smoothing", 0, 100, "percent", () -> profile.smoothing, v -> profile.smoothing = v),
                    key("boost", () -> onOff(profile.boost), () -> profile.boost = !profile.boost),
                    key("invert", () -> onOff(profile.invertLook), () -> profile.invertLook = !profile.invertLook),
                    key("seat_right", () -> words(profile.look ? "seat_right.look" : "seat_right.fly"),
                            () -> profile.look = !profile.look));
            case "feel" -> feel();
            default -> picking < 0 ? slots() : commands();
        };
    }

    private List<Row> buttons() {
        List<Row> rows = new ArrayList<>();
        rows.add(key("scope", () -> words("scope." + SCOPES[scope]), () -> {
            scope = (scope + 1) % SCOPES.length;
            leaf = 0;
        }));
        for (Action action : Action.values()) {
            if (action.scope == scope) {
                rows.add(key(action(action), () -> Component.literal(Gamepad.cap(action)), profile.physical(action),
                        () -> {
                            listening = action;
                            ready = false;
                        }));
            }
        }
        return rows;
    }

    private List<Row> sticks() {
        Tune tune = profile.tunes[stick];
        return List.of(
                key("axis", () -> words("axis." + stick), () -> stick = (stick + 1) % Profile.AXES.length),
                slider(words("inner"), () -> percent(tune().inner()), () -> tune().inner() / MOST_DEAD,
                        part -> tune(part * MOST_DEAD, tune().outer(), tune().gain()), 1 / 45.0),
                slider(words("outer"), () -> percent(tune().outer()), () -> tune().outer() / MOST_DEAD,
                        part -> tune(tune().inner(), part * MOST_DEAD, tune().gain()), 1 / 45.0),
                slider(words("gain"), () -> percent(tune().gain()), () -> (tune().gain() - .1) / 2.9,
                        part -> tune(tune().inner(), tune().outer(), .1 + part * 2.9), 1 / 58.0),
                key("curve", () -> words("curve." + tune.curve().name().toLowerCase(Locale.ROOT)),
                        () -> profile.tunes[stick] = new Tune(tune().inner(), tune().outer(), tune().gain(),
                                tune().invert(), Curve.values()[(tune().curve().ordinal() + 1)
                                        % Curve.values().length])),
                key("flip", () -> onOff(tune().invert()), () -> profile.tunes[stick] = new Tune(tune().inner(),
                        tune().outer(), tune().gain(), !tune().invert(), tune().curve())),
                key("source", () -> words("axis." + profile.sources[stick]), () -> profile.axis(stick,
                        stick < 4 ? (profile.sources[stick] + 1) % 4 : 9 - profile.sources[stick])),
                key("reset_axis", () -> CommonComponents.EMPTY,
                        () -> profile.tunes[stick] = new Profile().tunes[stick]));
    }

    private List<Row> feel() {
        return List.of(
                key("layout", () -> words(profile.layout == null ? "layout.auto"
                        : "layout." + profile.layout.name().toLowerCase(Locale.ROOT)), () ->
                        profile.layout = profile.layout == null ? Layout.XBOX : profile.layout == Layout.SWITCH
                                ? null : Layout.values()[profile.layout.ordinal() + 1]),
                slider("rumble", 0, 100, "percent", () -> profile.strength, v -> profile.strength = v),
                slider("cursor", 25, 300, "percent", () -> profile.cursor, v -> profile.cursor = v),
                key("throttle", () -> words(profile.cruise ? "throttle.cruise" : "throttle.hold"),
                        () -> profile.cruise = !profile.cruise),
                key("sneak", () -> words(profile.toggle ? "sneak.toggle" : "sneak.hold"),
                        () -> profile.toggle = !profile.toggle),
                key("sticks", () -> words(profile.sources[0] == 2 ? "sticks.left" : "sticks.right"), () -> {
                    int to = profile.sources[0] == 2 ? 0 : 2;
                    profile.axis(0, to);
                    profile.axis(1, to + 1);
                }),
                key("reset", () -> CommonComponents.EMPTY, () -> {
                    boolean met = profile.tabletReady;
                    profile = new Profile();
                    profile.tabletReady = met;
                    Gamepad.save(profile);
                }));
    }

    private List<Row> slots() {
        List<Row> rows = new ArrayList<>();
        int pages = profile.slots.length / PadWheel.KEYS;
        rows.add(key("wheel_page", () -> words("page", slots + 1, pages), () -> slots = (slots + 1) % pages));
        for (int i = 0; i < PadWheel.KEYS; i++) {
            int slot = slots * PadWheel.KEYS + i;
            rows.add(key(words("place." + i), () -> PadCommands.name(profile.slots[slot]), -1, () -> {
                picking = slot;
                leaf = 0;
            }));
        }
        return rows;
    }

    private List<Row> commands() {
        List<Row> rows = new ArrayList<>();
        for (String command : PadCommands.all(minecraft)) {
            rows.add(key(PadCommands.name(command), () -> CommonComponents.EMPTY, -1, () -> {
                profile.slots[picking] = command;
                picking = -1;
                leaf = 0;
            }));
        }
        return rows;
    }

    private Tune tune() {
        return profile.tunes[stick];
    }

    private void tune(double inner, double outer, double gain) {
        profile.tunes[stick] = new Tune(Math.round(inner * 100) / 100.0, Math.round(outer * 100) / 100.0,
                Math.max(.1, Math.min(3, Math.round(gain * 20) / 20.0)), tune().invert(), tune().curve());
    }

    private static Component percent(double value) {
        return words("percent", Math.round(value * 100));
    }

    private void open(int to) {
        tab = to;
        leaf = 0;
        picking = -1;
        rebuildWidgets();
    }

    @Override
    public void tab(int by) {
        open(Math.floorMod(tab + by, TABS.length));
    }

    @Override
    public void leaf(int by) {
        if (TABS[tab].equals("wheel") && picking < 0) {
            slots = Math.floorMod(slots + by, profile.slots.length / PadWheel.KEYS);
        }
        leaf = Math.floorMod(leaf + by, leaves);
        rebuildWidgets();
    }

    boolean listening() {
        return listening != null;
    }

    boolean capture(Sample sample) {
        if (listening == null) {
            return false;
        }
        if (sample.buttons() == 0) {
            ready = true;
        } else if (ready) {
            profile.bind(listening, Integer.numberOfTrailingZeros(sample.buttons()));
            listening = null;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE && (listening != null || picking >= 0)) {
            listening = null;
            picking = -1;
            leaf = 0;
            rebuildWidgets();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        Gamepad.save(profile);
        minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float dt) {
        renderBackground(g);
        PadArt.panel(g, 4, 3, width - 8, height - 23, .94, .9);
        PadArt.words(g, font, getTitle(), width / 2.0, 13, width - 20, 1, PadArt.ACCENT);
        super.render(g, x, y, dt);
        if (width >= WIDE) {
            picture(g);
        }
        if (listening != null) {
            double w = Math.min(width - 20, 260);
            g.pose().pushPose();
            g.pose().translate(0, 0, 200);
            PadArt.panel(g, width / 2.0 - w / 2, height / 2.0 - 24, w, 48, 1, .6);
            PadArt.words(g, font, words("press", action(listening)), width / 2.0, height / 2.0, w - 16, 1,
                    PadArt.GOLD);
            g.pose().popPose();
        }
    }

    private void picture(GuiGraphics g) {
        double left = Math.max(8, width / 2.0 - Math.min(width - 16, 520) / 2.0);
        double w = listX - left - 12;
        double tall = height - FOOT - TOP;
        double x = left + w / 2;
        double y = TOP + tall / 2;
        if (TABS[tab].equals("wheel")) {
            List<PadWheel.Key> keys = new ArrayList<>();
            int at = picking < 0 ? slots : picking / PadWheel.KEYS;
            int lit = picking < 0 ? pointed() - 1 : picking % PadWheel.KEYS;
            for (int i = 0; i < PadWheel.KEYS; i++) {
                keys.add(PadCommands.key(profile.slots[at * PadWheel.KEYS + i]));
            }
            wheel.paint(g, font, keys, lit, words("tab.wheel"), at, profile.slots.length / PadWheel.KEYS, 0, x, y,
                    Math.min(w, tall) / 2);
            return;
        }
        if (TABS[tab].equals("sticks") && stick < 4) {
            double size = Math.min(w / 2 - 8, tall * .62);
            double[] raw = Gamepad.axes();
            for (int i = 0; i < 2; i++) {
                int a = profile.sources[i * 2];
                int b = profile.sources[i * 2 + 1];
                Sample out = Gamepad.live();
                double sx = left + i * (size + 12) + (w - 2 * size - 12) / 2;
                PadArt.stick(g, sx, y - size / 2, size, new double[] {raw[a], raw[b]}, i == 0 ? out.lx() : out.rx(),
                        i == 0 ? out.ly() : out.ry(), profile.tunes[i * 2 + stick % 2]);
                PadArt.words(g, font, words(i == 0 ? "left_stick" : "right_stick"), sx + size / 2, y + size / 2 + 9,
                        size, .8, stick / 2 == i ? PadArt.GOLD : PadArt.SOFT);
            }
            return;
        }
        double size = Math.min(w, tall / .72);
        int hot = -1;
        for (var child : children()) {
            if (child instanceof PadKey row && row.isHovered()) {
                hot = row.button;
            }
        }
        if (listening != null) {
            hot = -1;
        }
        PadArt.body(g, x - size / 2, y - size * .36, size, Gamepad.shownLayout(), Gamepad.live(), hot);
    }

    /** Which row of the list is pointed at, counted from 0, or -1. */
    private int pointed() {
        int at = 0;
        for (var child : children()) {
            if (child instanceof PadKey row && row.getY() >= TOP) {
                if (row.isHovered()) {
                    return at;
                }
                at++;
            }
        }
        return -1;
    }
}
