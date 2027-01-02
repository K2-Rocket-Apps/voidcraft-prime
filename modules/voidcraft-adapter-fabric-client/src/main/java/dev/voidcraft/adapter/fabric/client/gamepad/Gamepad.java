package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.Action.*;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.mixin.PadKeyAccessor;
import dev.voidcraft.adapter.fabric.client.seat.SeatChaseView;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen;
import dev.voidcraft.client.gamepad.Look;
import dev.voidcraft.client.gamepad.MouseTakeover;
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
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;
import org.lwjgl.system.MemoryStack;

/**
 * Client-thread owner of one physical device. Never owns a ship, connection or server command.
 *
 * <p>The pad is read in every drawn frame. What moves by hand, the view and the menus' cursor, moves in every frame;
 * what the game does in its ticks, such as jumping, firing and flying, is decided once a tick from all that was pressed
 * since the last one.
 */
public final class Gamepad {
    private static final Pad PAD = new Pad();
    private static final Set<KeyMapping> HELD = new HashSet<>();
    private static final Navigation NAV = new Navigation();
    private static final SeatWheel WHEEL_MENU = new SeatWheel();
    private static final CommandWheel COMMANDS_MENU = new CommandWheel();
    private static final Look LOOK = new Look();
    private static final MouseTakeover MOUSE = new MouseTakeover();
    /** What the axes of a device are before its player's own settings. */
    private static final double[] REST = new double[6];
    /** The first character of the buttons' pictures in the font, a row of 17 for each layout. */
    static final int GLYPHS = 0xE900;
    static final int GLYPH_ROW = 17;
    /** Degrees the game's view turns for one of the mouse's units. */
    private static final double MOUSE_UNIT = 0.15;
    private static final double SCOPED = 0.2;
    private static final int HOLD_TICKS = 8;
    private static final ResourceLocation ON_TOP = new ResourceLocation("voidcraft", "gamepad_on_top");
    private static final int REPEAT_TICKS = 3;
    private static final double STILL_RUNNING = 0.5;
    private static Profile profile = new Profile();
    private static Sample sample = Sample.IDLE;
    private static Layout layout = Layout.XBOX;
    private static Path path;
    private static boolean active;
    private static boolean crouching;
    private static boolean running;
    private static int dropping;
    private static int slotHeld;
    private static KeyMapping wanted;
    private static double[] axes = REST;
    private static Sample live = Sample.IDLE;
    private static long lastFrame;
    private static int device = -1;
    private static Object previousOwner;
    private static SeatCommand.Stick stick = SeatCommand.Stick.CENTRED;

    private Gamepad() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(Gamepad::poll);
        PadShaders.register();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Feedback.close());
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) ->
                ScreenEvents.afterRender(screen).register((shown, graphics, x, y, delta) -> {
                    if (active && client.screen == shown) {
                        NAV.draw(shown, graphics, client.font);
                    }
                }));
        // After every other display, whenever that was registered: a seat's readouts would cross the wheel's words.
        HudRenderCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, ON_TOP);
        HudRenderCallback.EVENT.register(ON_TOP, (graphics, delta) -> {
            Minecraft client = Minecraft.getInstance();
            if (active && client.screen == null && client.player != null) {
                if (COMMANDS_MENU.open()) {
                    COMMANDS_MENU.draw(graphics, client, profile.slots);
                } else if (!client.options.hideGui || WHEEL_MENU.open()) {
                    WHEEL_MENU.draw(graphics, client);
                }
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

    /** The layout whose caps are shown: the player's own choice, or the device's. */
    static Layout shownLayout() {
        return profile.layout == null ? deviceLayout() : profile.layout;
    }

    /** What the pad reports before any of the player's settings, for the page that tunes them. */
    static double[] axes() {
        return axes;
    }

    /** The pad as it is in this frame, whatever it is used for. */
    static Sample live() {
        return live;
    }

    /** A button's picture, as a character of the game's own font, or the keyboard's words while the pad is idle. */
    public static String hint(Action action, String keyboard) {
        return active ? cap(action) : keyboard;
    }

    /** A button's picture whether or not the pad is in use. */
    static String cap(Action action) {
        return String.valueOf((char) (GLYPHS + shownLayout().ordinal() * GLYPH_ROW + profile.physical(action)));
    }

    /** @return whether this character is a button's picture, which only the game's own font holds */
    public static boolean picture(char c) {
        return c >= GLYPHS && c < GLYPHS + Layout.values().length * GLYPH_ROW;
    }

    /** Draws such a character for a screen with a lettering of its own, round its middle. */
    public static void picture(GuiGraphics graphics, char c, double x, double y, double size, double alpha) {
        int at = c - GLYPHS;
        PadArt.button(graphics, Layout.values()[at / GLYPH_ROW], at % GLYPH_ROW, x, y, size, alpha);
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

    /** Whether the game takes input now: its window is in front, or a filmed controller plays, which needs no focus. */
    public static boolean listening(Minecraft client) {
        return client.isWindowActive() || PadFilm.ON && device == PadFilm.DEVICE;
    }

    public static SeatWheel wheel() {
        return WHEEL_MENU;
    }

    /** The player has gone back to the keyboard and mouse. */
    public static void keyboard() {
        if (active) {
            NAV.handOver(Minecraft.getInstance());
        }
        PAD.keyboard();
        release();
    }

    /**
     * The mouse reports that it was moved.
     *
     * @return true while the pad keeps the pointer: a nudged desk or a menu that opens is not a hand on the mouse
     */
    public static boolean keepsPointer(double x, double y) {
        if (!active) {
            return false;
        }
        if (MOUSE.moved(x, y, System.nanoTime())) {
            keyboard();
            return false;
        }
        return true;
    }

    /** The pad is not in use any more, however that came: the mouse, another window, or the plug pulled out. */
    private static void release() {
        active = false;
        letGo();
        if (Minecraft.getInstance() != null) {
            NAV.handOver(Minecraft.getInstance());
        }
    }

    /** Lets go of everything the pad holds down in the game. */
    private static void letGo() {
        FighterPilot.pad(0, 0, 0, 0, 0, 0, 0);
        sample = Sample.IDLE;
        stick = SeatCommand.Stick.CENTRED;
        crouching = false;
        running = false;
        dropping = 0;
        wanted = null;
        LOOK.reset();
        COMMANDS_MENU.reset();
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
        Sample input = read(client);
        dispatch(client, device, input);
    }

    /** Reads the device. Sets {@link #device} to what is there, or to -1. */
    private static Sample read(Minecraft client) {
        PadFilm.Held filmed = PadFilm.now(client);
        if (filmed != null) {
            device = PadFilm.DEVICE;
            return taken(client, filmed.buttons(), filmed.axes());
        }
        if (!client.isWindowActive() || client.getOverlay() != null) {
            device = -1;
            axes = REST;
            return Sample.IDLE;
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
                device = -1;
                axes = REST;
                return Sample.IDLE;
            }
            if (id != device) {
                layout = Layout.detect(GLFW.glfwGetJoystickName(id), GLFW.glfwGetGamepadName(id));
                device = id;
            }
            int mask = 0;
            for (int i = 0; i <= GLFW.GLFW_GAMEPAD_BUTTON_LAST; i++) {
                mask |= state.buttons(i) == GLFW.GLFW_PRESS ? 1 << i : 0;
            }
            return taken(client, mask, new double[] {state.axes(0), state.axes(1), state.axes(2), state.axes(3),
                (state.axes(4) + 1) / 2, (state.axes(5) + 1) / 2});
        }
    }

    private static Sample taken(Minecraft client, int mask, double[] raw) {
        axes = raw;
        boolean navigating = client.screen != null || WHEEL_MENU.open() || COMMANDS_MENU.open()
                || SeatClientState.seated() && (mask & 1 << profile.button(WHEEL)) != 0;
        live = profile.sample(mask, axes, navigating);
        return live;
    }

    private static Object owner(Minecraft client) {
        return WarpInputGate.holds() ? WarpInputGate.class : client.screen != null ? client.screen
                : SeatClientState.ridesSeat() && client.player != null ? client.player.getVehicle() : client.player;
    }

    /** Called before every drawn frame, where the game turns the view for the mouse. */
    public static void frame() {
        Minecraft client = Minecraft.getInstance();
        long now = System.nanoTime();
        double seconds = lastFrame == 0 ? 0 : (now - lastFrame) / 1e9;
        lastFrame = now;
        int before = device;
        Sample input = path == null ? Sample.IDLE : read(client);
        if (device == before) {
            frame(client, input, seconds);
            PadFilm.frame(client);
        }
    }

    static void frame(Minecraft client, Sample input, double seconds) {
        if (!active || device < 0 || owner(client) != previousOwner) {
            // Whoever owns the controls next gets them in the coming tick.
            return;
        }
        Sample counts = PAD.frame(input);
        if (FighterPilot.active() && client.screen == null && !WarpInputGate.holds()) {
            FighterPilot.pad(counts.lx(), counts.ly(), counts.rx(), counts.ry(), counts.lt(), counts.rt(),
                    counts.buttons());
            return;
        }
        if (WarpInputGate.holds()) {
            return;
        }
        if (client.screen != null) {
            NAV.frame(client, client.screen, counts, seconds);
        } else if (client.player == null) {
            return;
        } else if (SeatClientState.seated()) {
            if (WHEEL_MENU.open()) {
                WHEEL_MENU.point(counts);
            } else if (profile.look && !counts.down(profile.button(STOP))) {
                turn(client, counts, seconds, true);
            }
        } else if (COMMANDS_MENU.open()) {
            COMMANDS_MENU.frame(counts);
        } else {
            turn(client, counts, seconds, false);
        }
    }

    private static void turn(Minecraft client, Sample input, double seconds, boolean seated) {
        double[] degrees = LOOK.turn(input.rx(), input.ry(), seconds, profile);
        if (degrees[0] == 0 && degrees[1] == 0) {
            return;
        }
        if (seated && SeatChaseView.on()) {
            SeatChaseView.orbit(degrees[0], degrees[1]);
            return;
        }
        double scale = (client.player.isScoping() ? SCOPED : 1) / MOUSE_UNIT;
        client.player.turn(degrees[0] * scale, degrees[1] * scale);
    }

    static void dispatch(Minecraft client, int id, Sample input) {
        Screen screen = client.screen;
        boolean seated = SeatClientState.ridesSeat();
        Object owner = owner(client);
        if (owner != previousOwner) {
            letGo();
            MOUSE.ignore(System.nanoTime());
            previousOwner = owner;
        }
        device = id;
        // A walker who closes a menu goes on walking; a pilot who sits down must push the stick anew.
        boolean ready = PAD.update(id, input, owner, screen == null && !seated && owner == client.player);
        if (!ready) {
            if (active) {
                release();
            }
            Feedback.stop();
            return;
        }
        if (!active) {
            MOUSE.ignore(System.nanoTime());
        }
        active = true;
        sample = PAD.current();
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
            NAV.tick(client, screen, sample);
        } else if (client.player != null) {
            if (FighterPilot.active()) {
                COMMANDS_MENU.reset();
            } else if (seated) {
                seat(client, sample);
            } else {
                walk(client, sample);
            }
        }
        Feedback.tick(client, device, layout, profile.strength);
    }

    /** Does what a place on a wheel holds, and goes on holding what has to be held. */
    static void command(String name) {
        wanted = PadCommands.run(Minecraft.getInstance(), name);
        if (wanted != null) {
            hold(wanted, true);
        }
    }

    /** Push to talk and its like stay down until the next button, which does nothing else. */
    private static boolean letsGo() {
        if (wanted == null) {
            return false;
        }
        boolean goes = PAD.pressedAny();
        hold(wanted, !goes);
        wanted = goes ? null : wanted;
        return goes;
    }

    private static void seat(Minecraft client, Sample input) {
        if (letsGo()) {
            return;
        }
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
        }
        click(client.options.keyAttack, FIRE);
        click(client.options.keyUse, TORPEDO);
    }

    private static void walk(Minecraft client, Sample input) {
        var o = client.options;
        if (letsGo()) {
            return;
        }
        if (pressed(PAUSE)) {
            client.pauseGame(false);
            return;
        }
        if (pressed(WRIST)) {
            client.setScreen(new FieldGuide());
            return;
        }
        boolean choosing = COMMANDS_MENU.open() || pressed(GUIDE);
        String command = COMMANDS_MENU.tick(profile.slots);
        if (command != null) {
            LOOK.reset();
            command(command);
        }
        if (profile.toggle && !choosing && pressed(CROUCH)) {
            crouching = !crouching;
        }
        // A click of the stick runs until the stick is let go, so that no thumb has to keep it pressed.
        running = (running || pressed(SPRINT) && !choosing) && input.ly() < -STILL_RUNNING;
        hold(o.keySprint, running || held(SPRINT) && !choosing);
        hold(o.keyShift, profile.toggle ? crouching : held(CROUCH) && !choosing);
        hold(o.keyJump, held(JUMP) && !choosing);
        hold(o.keyAttack, held(ATTACK) && !choosing);
        hold(o.keyUse, held(USE) && !choosing);
        if (choosing) {
            return;
        }
        click(o.keyAttack, ATTACK);
        click(o.keyUse, USE);
        click(o.keySwapOffhand, SWAP);
        click(o.keyInventory, INVENTORY);
        click(o.keyPickItem, PICK);
        click(o.keyTogglePerspective, CAMERA);
        click(o.keyChat, CHAT);
        drop(client);
        slots(client);
    }

    /** A tap drops one, a hold the whole stack. */
    private static void drop(Minecraft client) {
        boolean down = held(DROP);
        if (pressed(DROP)) {
            dropping = 1;
        } else if (dropping > 0 && down) {
            dropping++;
        }
        if (dropping > HOLD_TICKS) {
            dropping = 0;
            PadCommands.dropStack(client);
        } else if (dropping > 0 && !down) {
            dropping = 0;
            tap(client.options.keyDrop);
        }
    }

    /** A bumper moves one slot on, and goes on while it is held. */
    private static void slots(Minecraft client) {
        int way = held(SLOT_LEFT) || pressed(SLOT_LEFT) ? 1 : held(SLOT_RIGHT) || pressed(SLOT_RIGHT) ? -1 : 0;
        slotHeld = way == 0 ? 0 : pressed(SLOT_LEFT) || pressed(SLOT_RIGHT) ? 1 : slotHeld + 1;
        if (slotHeld == 1 || slotHeld > HOLD_TICKS && (slotHeld - HOLD_TICKS) % REPEAT_TICKS == 0) {
            client.player.getInventory().swapPaint(way);
        }
    }

    public static void move(net.minecraft.client.player.Input movement, boolean slow, float factor) {
        if (!active || WarpInputGate.holds() || Minecraft.getInstance().screen != null || SeatClientState.ridesSeat()) {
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
