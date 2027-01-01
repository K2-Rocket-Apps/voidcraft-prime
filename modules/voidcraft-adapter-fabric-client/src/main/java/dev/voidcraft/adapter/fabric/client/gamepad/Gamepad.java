package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.Action.*;

import dev.voidcraft.adapter.fabric.client.mixin.PadKeyAccessor;
import dev.voidcraft.adapter.fabric.client.seat.SeatChaseView;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen;
import dev.voidcraft.client.gamepad.Pad;
import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Profile;
import dev.voidcraft.contract.seat.SeatCommand;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;
import org.lwjgl.system.MemoryStack;

/** Client-thread owner of one physical device. Never owns a ship, connection or server command. */
public final class Gamepad {
    private static final Pad PAD = new Pad();
    private static final Set<KeyMapping> HELD = new HashSet<>();
    private static final Navigation NAV = new Navigation();
    private static final SeatWheel WHEEL_MENU = new SeatWheel();
    private static Profile profile = new Profile();
    private static Sample sample = Sample.IDLE;
    private static Layout layout = Layout.XBOX;
    private static Path path;
    private static boolean active;
    private static boolean crouching;
    private static int device = -1;
    private static Object previousOwner;
    private static SeatCommand.Stick stick = SeatCommand.Stick.CENTRED;

    private Gamepad() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(Gamepad::poll);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Feedback.close());
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) ->
                ScreenEvents.afterRender(screen).register((shown, graphics, x, y, delta) -> {
                    if (active && client.screen == shown) {
                        NAV.draw(shown, graphics, client.font);
                    }
                }));
        HudRenderCallback.EVENT.register((graphics, delta) -> {
            Minecraft client = Minecraft.getInstance();
            if (active && client.screen == null && !client.options.hideGui && client.player != null) {
                WHEEL_MENU.draw(graphics, client);
            }
        });
    }

    static Layout deviceLayout() {
        return layout == null ? Layout.XBOX : layout;
    }

    static Profile profile() {
        return profile;
    }

    static void save(Profile next) {
        profile = next;
        try {
            profile.save(path);
        } catch (IOException failed) {
            org.slf4j.LoggerFactory.getLogger("voidcraft/controller").warn("Cannot save controller profile", failed);
        }
    }

    public static String hint(Action action, String keyboard) {
        return profile.hint(active ? layout : null, action, keyboard);
    }

    public static Component binding(Action action, KeyMapping key) {
        return active ? Component.literal(hint(action, "")) : key.getTranslatedKeyMessage();
    }

    /** A translated keyboard hint with a controller variant that follows the current bindings. */
    public static Component prompt(String key, Action... actions) {
        if (!active) {
            return Component.translatable(key);
        }
        Object[] labels = new Object[actions.length];
        for (int i = 0; i < actions.length; ++i) {
            labels[i] = hint(actions[i], "");
        }
        return Component.translatable(key + ".pad", labels);
    }

    public static dev.voidcraft.client.gamepad.Focus focus(Screen screen) {
        return active ? NAV.target(screen) : null;
    }

    public static boolean active() {
        return active;
    }

    public static boolean pressed(Action action) {
        return active && PAD.pressed(profile.button(action));
    }

    public static boolean held(Action action) {
        return active && sample.down(profile.button(action));
    }

    public static SeatCommand.Stick stick() {
        return stick;
    }

    public static void suspendFlight() {
        PAD.suspendFlight();
        stick = SeatCommand.Stick.CENTRED;
    }

    public static boolean setupTablet() {
        return active && !profile.tabletReady;
    }

    public static void finishTabletSetup(boolean cruise) {
        profile.cruise = cruise;
        profile.tabletReady = true;
        save(profile);
    }

    public static boolean looking() {
        return active && profile.look;
    }

    public static boolean stopping() {
        return held(STOP) && !WHEEL_MENU.open() && !WHEEL_MENU.cancelled();
    }

    public static boolean manual() {
        return !stick.equals(SeatCommand.Stick.CENTRED) || stopping();
    }

    public static SeatWheel wheel() {
        return WHEEL_MENU;
    }

    public static void keyboard() {
        PAD.keyboard();
        release();
    }

    private static void release() {
        active = false;
        sample = Sample.IDLE;
        stick = SeatCommand.Stick.CENTRED;
        crouching = false;
        HELD.forEach(key -> ((PadKeyAccessor) key).voidcraft$down(false));
        HELD.clear();
        WHEEL_MENU.reset();
        NAV.reset();
    }

    private static void poll(Minecraft client) {
        if (path == null) {
            path = FabricLoader.getInstance().getConfigDir().resolve("voidcraft-controller")
                    .resolve(client.getUser().getProfileId() + ".properties");
            profile = Profile.load(path);
        }
        if (!client.isWindowActive() || client.getOverlay() != null) {
            dispatch(client, -1, Sample.IDLE);
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLFWGamepadState state = GLFWGamepadState.calloc(stack);
            int id = device;
            if (id < 0 || !GLFW.glfwGetGamepadState(id, state)) {
                id = -1;
                for (int slot = 0; slot <= GLFW.GLFW_JOYSTICK_LAST; slot++) {
                    if (GLFW.glfwJoystickIsGamepad(slot) && GLFW.glfwGetGamepadState(slot, state)) {
                        id = slot;
                        break;
                    }
                }
            }
            if (id < 0) {
                dispatch(client, -1, Sample.IDLE);
                return;
            }
            if (id != device) {
                layout = Layout.detect(GLFW.glfwGetJoystickName(id), GLFW.glfwGetGamepadName(id));
            }
            int mask = 0;
            for (int i = 0; i <= GLFW.GLFW_GAMEPAD_BUTTON_LAST; i++) {
                mask |= state.buttons(i) == GLFW.GLFW_PRESS ? 1 << i : 0;
            }
            boolean navigating = client.screen != null || WHEEL_MENU.open()
                    || SeatClientState.seated() && (mask & 1 << profile.button(WHEEL)) != 0;
            dispatch(client, id, profile.sample(mask, new double[] {state.axes(0), state.axes(1), state.axes(2),
                    state.axes(3), (state.axes(4) + 1) / 2, (state.axes(5) + 1) / 2}, navigating));
        }
    }

    static void dispatch(Minecraft client, int id, Sample input) {
        Screen screen = client.screen;
        boolean seated = SeatClientState.seated();
        Object owner = WarpInputGate.holds() ? WarpInputGate.class : screen != null ? screen
                : seated ? client.player.getVehicle() : client.player;
        if (owner != previousOwner) {
            release();
            previousOwner = owner;
        }
        device = id;
        boolean ready = PAD.update(id, input, owner);
        if (!ready) {
            if (active) {
                release();
            }
            Feedback.stop();
            return;
        }
        active = true;
        sample = input;
        stick = SeatCommand.Stick.CENTRED;
        if (WarpInputGate.holds()) {
            for (KeyMapping key : client.options.keyMappings) {
                switch (key.getName()) {
                    case "key.voidcraft.warp_camera" -> click(key, BACK);
                    case "key.voidcraft.warp_camera.previous" -> click(key, PREVIOUS);
                    case "key.voidcraft.warp_camera.next" -> click(key, NEXT);
                    default -> { }
                }
            }
        } else if (screen != null) {
            NAV.tick(client, screen, input);
        } else if (client.player != null) {
            if (seated) {
                seat(client, input);
            } else {
                walk(client, input);
            }
        }
        Feedback.tick(client, device, layout, profile.strength);
    }

    private static void seat(Minecraft client, Sample input) {
        if (WHEEL_MENU.tick(input)) {
            suspendFlight();
            return;
        }
        if (pressed(MENU)) {
            client.pauseGame(false);
            return;
        } else if (pressed(DRIVE)) {
            client.setScreen(new WarpPanelScreen(null, WarpPanelScreen.From.HELM));
            return;
        } else if (pressed(COMMANDS)) {
            suspendFlight();
            WHEEL_MENU.commands();
            return;
        } else if (held(STOP)) {
            PAD.clear();
        } else {
            stick = PAD.flight(input, profile);
            if (profile.look) {
                if (SeatChaseView.on()) {
                    SeatChaseView.orbit(input.rx() * 7, input.ry() * 6);
                } else {
                    client.player.turn(input.rx() * 48, input.ry() * 38);
                }
            }
        }
        click(client.options.keyAttack, FIRE);
        click(client.options.keyUse, TORPEDO);
    }

    private static void walk(Minecraft client, Sample input) {
        var o = client.options;
        if (pressed(PAUSE)) {
            client.pauseGame(false);
            return;
        }
        if (pressed(WRIST) || pressed(GUIDE)) {
            client.setScreen(new FieldGuide());
            return;
        }
        client.player.turn(input.rx() * 55, input.ry() * 42);
        if (profile.toggle && pressed(CROUCH)) {
            crouching = !crouching;
        }
        hold(o.keyShift, profile.toggle ? crouching : held(CROUCH));
        hold(o.keyJump, held(JUMP));
        hold(o.keySprint, held(SPRINT));
        hold(o.keyAttack, held(ATTACK));
        hold(o.keyUse, held(USE));
        click(o.keyAttack, ATTACK);
        click(o.keyUse, USE);
        click(o.keyDrop, DROP);
        click(o.keySwapOffhand, SWAP);
        click(o.keyInventory, INVENTORY);
        click(o.keyPickItem, PICK);
        click(o.keyTogglePerspective, CAMERA);
        click(o.keyChat, CHAT);
        if (pressed(SLOT_LEFT) || pressed(SLOT_RIGHT)) {
            client.player.getInventory().swapPaint(pressed(SLOT_LEFT) ? 1 : -1);
        }
    }

    public static void move(net.minecraft.client.player.Input movement, boolean slow, float factor) {
        if (!active || WarpInputGate.holds() || Minecraft.getInstance().screen != null || SeatClientState.seated()) {
            return;
        }
        double scale = (slow ? factor : 1) / Math.max(1, Math.hypot(sample.lx(), sample.ly()));
        movement.leftImpulse = (float) (-sample.lx() * scale);
        movement.forwardImpulse = (float) (-sample.ly() * scale);
        movement.up = sample.ly() < 0;
        movement.down = sample.ly() > 0;
        movement.left = sample.lx() < 0;
        movement.right = sample.lx() > 0;
    }

    private static void hold(KeyMapping key, boolean pressed) {
        if (pressed) {
            HELD.add(key);
            ((PadKeyAccessor) key).voidcraft$down(true);
        } else if (HELD.remove(key)) {
            ((PadKeyAccessor) key).voidcraft$down(false);
        }
    }

    private static void click(KeyMapping key, Action action) {
        if (pressed(action)) {
            tap(key);
        }
    }

    /** Feed a single press to the same registered mapping consumed by the keyboard path. */
    public static void tap(KeyMapping key) {
        if (active && !WarpInputGate.blocks(key)) {
            // A pad action names one mapping even when keyboard keys are shared or unbound.
            var mapping = (PadKeyAccessor) key;
            mapping.voidcraft$clicks(mapping.voidcraft$clicks() + 1);
        }
    }
}
