package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Curve;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Pad.Tune;
import dev.voidcraft.client.gamepad.Profile;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Paged even at minimum GUI size. A replacement binding swaps positions in its own context. */
public final class Settings extends Screen {
    private final Screen parent;
    private Profile profile = Gamepad.profile();
    private int page;
    private int axis;
    private Action listening;
    private boolean ready;

    public Settings(Screen parent) {
        super(Component.literal("Voidcraft  /  Controller"));
        this.parent = parent;
    }

    private void button(int col, int row, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            rebuildWidgets();
        }).bounds(width / 2 - 148 + col * 150, 35 + row * 23, 146, 20).build());
    }

    @Override
    protected void init() {
        int pages = 2 + (Action.values().length + 7) / 8;
        button(0, 0, "< Previous page", () -> page = Math.floorMod(page - 1, pages));
        button(1, 0, "Next page >", () -> page = (page + 1) % pages);
        if (page == 0) {
            button(0, 1, "Layout   " + (profile.layout == null ? "Auto" : profile.layout), () ->
                    profile.layout = profile.layout == null ? Layout.XBOX : profile.layout == Layout.SWITCH
                            ? null : Layout.values()[profile.layout.ordinal() + 1]);
            button(1, 1, "Throttle   " + (profile.cruise ? "Cruise" : "Hold"), () -> profile.cruise = !profile.cruise);
            button(0, 2, "Right   " + (profile.look ? "Look" : "Roll / strafe"), () -> profile.look = !profile.look);
            button(1, 2, "Sneak   " + (profile.toggle ? "Toggle" : "Hold"), () -> profile.toggle = !profile.toggle);
            addRenderableWidget(new AbstractSliderButton(width / 2 - 148, 104, 296, 20,
                    strength(), profile.strength / 100.0) {
                @Override
                public boolean keyPressed(int key, int scan, int mods) {
                    if (Gamepad.active() && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
                        value = Math.max(0, Math.min(1, value + (key == GLFW.GLFW_KEY_LEFT ? -.025 : .025)));
                        applyValue();
                        updateMessage();
                        return true;
                    }
                    return super.keyPressed(key, scan, mods);
                }

                @Override
                protected void updateMessage() {
                    setMessage(strength());
                }

                @Override
                protected void applyValue() {
                    profile.strength = (int) Math.round(value * 100);
                }
            });
            button(0, 4, "Left-handed sticks", () -> {
                profile.axis(0, 2);
                profile.axis(1, 3);
            });
            button(1, 4, "Standard sticks", () -> {
                profile.axis(0, 0);
                profile.axis(1, 1);
            });
        } else if (page == 1) {
            Tune t = profile.tunes[axis];
            button(0, 1, "Tune   " + Profile.AXES[axis], () -> axis = (axis + 1) % 6);
            button(1, 1, "Source   " + Profile.AXES[profile.sources[axis]], () -> profile.axis(axis,
                    axis < 4 ? (profile.sources[axis] + 1) % 4 : 9 - profile.sources[axis]));
            button(0, 2, "Inner   " + percent(t.inner()), () ->
                    set(Profile.stepDeadzone(t.inner()), t.outer(), t.gain()));
            button(1, 2, "Outer   " + percent(t.outer()), () ->
                    set(t.inner(), Profile.stepDeadzone(t.outer()), t.gain()));
            button(0, 3, "Gain   " + percent(t.gain()), () -> set(t.inner(), t.outer(),
                    t.gain() >= 2.99 ? .1 : Math.round(t.gain() * 10 + 1) / 10.0));
            button(1, 3, "Invert   " + (t.invert() ? "On" : "Off"), () -> profile.tunes[axis] =
                    new Tune(t.inner(), t.outer(), t.gain(), !t.invert(), t.curve()));
            button(0, 4, "Curve   " + t.curve(), () -> profile.tunes[axis] = new Tune(t.inner(), t.outer(),
                    t.gain(), t.invert(), Curve.values()[(t.curve().ordinal() + 1) % 3]));
            button(1, 4, "Reset axis", () -> profile.tunes[axis] = new Profile().tunes[axis]);
        } else {
            for (int i = 0; i < 8 && (page - 2) * 8 + i < Action.values().length; i++) {
                Action action = Action.values()[(page - 2) * 8 + i];
                String name = new String[] {"UI", "Foot", "Seat", "Tac"}[action.scope] + " "
                        + action.name().toLowerCase(Locale.ROOT).replace("tactical_", "").replace('_', ' ');
                String key = profile.hint(Gamepad.deviceLayout(), action, "");
                button(i % 2, 1 + i / 2, name + "   [" + key + "]", () -> {
                    listening = action;
                    ready = false;
                });
            }
        }
        button(0, 5, "Reset defaults", () -> {
            profile = new Profile();
            Gamepad.save(profile);
        });
        button(1, 5, "Save and return", this::onClose);
    }

    private static String percent(double value) {
        return Math.round(value * 100) + "%";
    }

    private Component strength() {
        return Component.literal("Rumble    " + (profile.strength == 0 ? "Off" : profile.strength + "%"));
    }

    private void set(double inner, double outer, double gain) {
        Tune t = profile.tunes[axis];
        profile.tunes[axis] = new Tune(inner, outer, gain, t.invert(), t.curve());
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
    public void onClose() {
        Gamepad.save(profile);
        minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float dt) {
        renderBackground(g);
        String heading = listening == null ? "CONTROLLER    /    " + (page == 0 ? "GENERAL"
                : page == 1 ? "AXES" : "BINDINGS  " + (page - 1)) : "Press a button for " + listening;
        g.drawCenteredString(font, heading, width / 2, 15, 0xff8af6fa);
        super.render(g, x, y, dt);
    }
}
