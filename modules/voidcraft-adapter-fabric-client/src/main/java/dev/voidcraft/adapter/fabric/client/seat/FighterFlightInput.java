package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.adapter.fabric.client.gamepad.SeatWheel.Choice;
import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.seat.SeatRegistrations;
import dev.voidcraft.adapter.fabric.seat.CommandSeatBlock;
import dev.voidcraft.client.seat.ComparisonSteering;
import dev.voidcraft.client.seat.ExperimentalSteering;
import dev.voidcraft.client.seat.FighterAssists;
import dev.voidcraft.client.seat.FighterHandoff;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import dev.voidcraft.model.helm.PilotControlStyle;
import org.joml.Quaterniond;
import dev.voidcraft.client.seat.FighterMouse;
import dev.voidcraft.client.seat.FighterPreferences;
import dev.voidcraft.client.seat.FighterBindings;
import dev.voidcraft.contract.seat.SeatCommand;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.lwjgl.glfw.GLFW;
import org.slf4j.LoggerFactory;

/** Fighter input is a bounded request through the existing seat channel, never a physics controller. */
public final class FighterFlightInput {
    public static final String PREFIX = "key.voidcraft.fighter.";
    private static final String CATEGORY = "key.categories.voidcraft.fighter";
    private static final FighterMouse MOUSE = new FighterMouse();
    private static final ComparisonSteering STEERING = new ComparisonSteering();
    private static final ExperimentalSteering EXPERIMENTAL = new ExperimentalSteering();
    private static final FighterHandoff HANDOFF = new FighterHandoff();
    private static final String[] FLIGHT_KEYS = {"forward", "back", "left", "right", "up", "down",
        "roll_left", "roll_right", "brake", "mouse_clutch", "pitch_up", "pitch_down", "yaw_left", "yaw_right"};
    private static boolean mouseMoved;
    private static PilotControlStyle style = PilotControlStyle.DIRECT_MOUSELOOK;
    private static boolean comparison;
    private static FighterAssists assists = new FighterAssists(style, false, FighterPreferences.DEFAULT);
    private static boolean cursorReleased;
    private static final Map<String, KeyMapping> KEYS = new LinkedHashMap<>();
    private static final Map<String, Boolean> PREVIOUS = new LinkedHashMap<>();
    private static final java.util.Set<Integer> SCANCODES_DOWN = new java.util.HashSet<>();
    private static final java.util.Set<String> PRESSED = new java.util.HashSet<>();
    private static FighterPreferences preferences = FighterPreferences.DEFAULT;
    private static UUID seat;
    private static boolean fighter;
    private static boolean looking;
    private static boolean released;
    private static boolean hadControl;
    private static boolean needsNeutral = true;
    private static boolean capitalTransition;
    private static SeatCommand.FlightStick last;
    private static long lastSent;

    private FighterFlightInput() {
    }

    /** Minecraft runs several catch-up ticks before rendering; they share one mouse sample. */
    public static void beginFrame() {
        if (!takesKeys(Minecraft.getInstance())) {
            resetSteering();
        }
        MOUSE.beginFrame(System.nanoTime());
    }

    static void register() {
        key("forward", GLFW.GLFW_KEY_W);
        key("back", GLFW.GLFW_KEY_S);
        key("left", GLFW.GLFW_KEY_A);
        key("right", GLFW.GLFW_KEY_D);
        key("up", GLFW.GLFW_KEY_SPACE);
        key("down", GLFW.GLFW_KEY_C);
        key("roll_left", GLFW.GLFW_KEY_Q);
        key("roll_right", GLFW.GLFW_KEY_E);
        key("pitch_up", GLFW.GLFW_KEY_UP);
        key("pitch_down", GLFW.GLFW_KEY_DOWN);
        key("yaw_left", GLFW.GLFW_KEY_LEFT);
        key("yaw_right", GLFW.GLFW_KEY_RIGHT);
        key("recenter", GLFW.GLFW_KEY_HOME);
        key("mouse_clutch", GLFW.GLFW_KEY_GRAVE_ACCENT);
        key("brake", GLFW.GLFW_KEY_LEFT_CONTROL);
        key("stand", GLFW.GLFW_KEY_BACKSLASH);
        key("free_look", GLFW.GLFW_KEY_LEFT_ALT);
        key("mode", GLFW.GLFW_KEY_F10);
        key("stabilization", GLFW.GLFW_KEY_Z);
        key("damping", GLFW.GLFW_KEY_X);
        key("sensitivity_down", GLFW.GLFW_KEY_LEFT_BRACKET);
        key("sensitivity_up", GLFW.GLFW_KEY_RIGHT_BRACKET);
        key("zoom_in", GLFW.GLFW_KEY_PAGE_UP);
        key("zoom_out", GLFW.GLFW_KEY_PAGE_DOWN);
        key("throttle_down", GLFW.GLFW_KEY_F);
        key("throttle_up", GLFW.GLFW_KEY_R);
        preferences = FighterPreferences.load(configPath());
        // Flight mappings poll physical keys. Vanilla must keep its normal event route when keys overlap.
        KeyMapping.resetMapping();
    }

    private static void key(String name, int code) {
        KEYS.put(name, KeyBindingHelper.registerKeyBinding(
                new KeyMapping(PREFIX + name, InputConstants.Type.KEYSYM, code, CATEGORY)));
    }

    /** Called on every seat tick, including menus and dismounts. */
    static void context(Minecraft client) {
        UUID next = SeatClientState.seated() ? client.player.getVehicle().getUUID() : null;
        PilotControlStyle nextStyle = SeatClientState.chair().map(position -> client.level.getBlockState(position))
                .filter(state -> state.hasProperty(CommandSeatBlock.FLIGHT_STYLE))
                .map(state -> PilotControlStyle.fromId(state.getValue(CommandSeatBlock.FLIGHT_STYLE)))
                .orElse(PilotControlStyle.DIRECT_MOUSELOOK);
        boolean nextComparison = SeatClientState.chair().map(position -> client.level.getBlockState(position))
                .filter(state -> state.hasProperty(CommandSeatBlock.FLIGHT_COMPARISON))
                .map(state -> state.getValue(CommandSeatBlock.FLIGHT_COMPARISON)).orElse(false);
        if (!java.util.Objects.equals(next, seat) || nextStyle != style || nextComparison != comparison) {
            if (seat != null && next == null && fighter && client.player != null && !client.player.isPassenger()) {
                // Riding sends sneak in vehicle-input packets without updating LocalPlayer.wasShiftKeyDown.
                // Our synthetic exit key can therefore leave the server sneaking after dismount while the
                // normal unmounted key is already false. Synchronize the real vanilla key once at this boundary.
                var action = client.options.keyShift.isDown() ? ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY
                        : ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY;
                client.player.connection.send(new ServerboundPlayerCommandPacket(client.player, action));
            }
            style = nextStyle;
            comparison = nextComparison;
            assists = new FighterAssists(style, comparison, preferences);
            SeatChaseView.reset();
            seat = next;
            clear();
            released = false;
            fighter = next != null && SeatClientState.chair().map(position ->
                    client.level.getBlockState(position).is(SeatRegistrations.CONN_SEAT_BLOCK)).orElse(false);
            if (next != null) {
                migrateBindings(client);
                announce(client);
            }
        }
        SeatChaseView.fighter(fighter);
        cursor(client);
        boolean available = next != null && takesKeys(client);
        if (!available) {
            PRESSED.clear();
            if (!client.isWindowActive()) {
                SCANCODES_DOWN.clear();
            }
            KEYS.keySet().forEach(name -> PREVIOUS.put(name, down(name)));
            if (looking) {
                recenter(client);
            }
            looking = false;
            resetSteering();
            needsNeutral = true;
            return;
        }
        if (pressed("mode") || Gamepad.wheel().chose(Choice.PILOT_MODE)) {
            fighter = !fighter;
            clear();
            // The destination profile emits its own neutral, including that profile's assist semantics.
            capitalTransition = !fighter;
            recenter(client);
            announce(client);
        }
        SeatChaseView.fighter(fighter);
        if (!fighter) {
            resetSteering();
            return;
        }
        boolean freeLook = down("free_look") || Gamepad.looking();
        if (freeLook != looking) {
            resetSteering();
            if (!freeLook) {
                recenter(client);
            }
            looking = freeLook;
        }
        cursor(client);
        if (pressed("recenter") || Gamepad.wheel().chose(Choice.RECENTER)) {
            resetSteering();
        }
        boolean changed = false;
        if (pressed("stabilization") || Gamepad.wheel().chose(Choice.STABILIZATION)) {
            preferences = assists.toggleStabilization(preferences);
            changed = true;
        }
        if (pressed("damping") || Gamepad.wheel().chose(Choice.DAMPING)) {
            preferences = assists.toggleDamping(preferences);
            changed = true;
        }
        int sensitivity = (pressed("sensitivity_up") ? 1 : 0) - (pressed("sensitivity_down") ? 1 : 0);
        if (sensitivity != 0) {
            preferences = new FighterPreferences(preferences.sensitivity() + sensitivity * 0.1,
                    preferences.stabilization(), preferences.velocityDamping());
            changed = true;
        }
        if (changed) {
            try {
                preferences.save(configPath());
            } catch (IOException failed) {
                LoggerFactory.getLogger("voidcraft/flight").warn("could not save fighter preferences", failed);
            }
            announce(client);
        }
        if (pressed("zoom_in") || Gamepad.wheel().chose(Choice.ZOOM_IN)) {
            SeatChaseView.zoom(0.9);
        }
        if (pressed("zoom_out") || Gamepad.wheel().chose(Choice.ZOOM_OUT)) {
            SeatChaseView.zoom(1.0 / 0.9);
        }
    }

    /** True only for this chair's selected fighter profile. */
    public static boolean active() {
        return fighter && SeatClientState.seated();
    }

    /** A dedicated exit action also drives vanilla sneak as the server's channel-independent failsafe. */
    public static boolean exitHeld() {
        Minecraft client = Minecraft.getInstance();
        return active() && takesKeys(client) && down("stand");
    }

    /** The way out must name the actual binding, even when the plant is dead. */
    public static Component exitKey() {
        return active() ? binding("stand") : Minecraft.getInstance().options.keyShift.getTranslatedKeyMessage();
    }

    /** Persistent feedback names the player's current bindings and local assist requests. */
    public static Component hint() {
        return Component.translatable(active() ? "message.voidcraft.fighter.hint"
                : "message.voidcraft.fighter.capital_hint", binding("mode"), binding("free_look"), binding("brake"),
                binding("stabilization"), stabilization() ? "ON" : "OFF", binding("damping"),
                damping() ? "ON" : "OFF", exitKey());
    }

    private static Component binding(String name) {
        KeyMapping mapping = KEYS.get(name);
        return mapping == null ? Component.literal("?") : mapping.getTranslatedKeyMessage();
    }

    /** Sends at most once a tick; a four-tick heartbeat keeps the server's ten-tick deadman alive. */
    static void tick(Minecraft client) {
        if (!active()) {
            return;
        }
        boolean control = !released && SeatHelmWords.tokenHeld().orElse(0) == 1;
        if (!control) {
            Gamepad.suspendFlight();
            resetSteering();
            needsNeutral = true;
            last = null;
            if (hadControl) {
                client.player.displayClientMessage(Component.translatable("message.voidcraft.fighter.control_lost"),
                        true);
                recenter(client);
            }
            hadControl = false;
            return;
        }
        hadControl = true;
        boolean flying = takesKeys(client);
        if (flying && needsNeutral && neutralKeys()) {
            needsNeutral = false;
        }
        if (needsNeutral) {
            Gamepad.suspendFlight();
        }
        flying &= !needsNeutral;
        boolean automatic = SeatHelmWords.word(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE).orElse(0) != 0;
        boolean manual = HANDOFF.manual(automatic, flying ? flightKeys() : 0, flying && !looking && mouseMoved);
        mouseMoved = false;
        if (!manual) {
            Gamepad.suspendFlight();
            // Even a centred FlightStick cancels autopilot. Do not send neutral or generated correction here.
            resetSteering();
            last = null;
            return;
        }
        FighterMouse.Axes mouse = MOUSE.consume(preferences.sensitivity());
        int roll = axis("roll_right", "roll_left");
        ComparisonSteering.Axes rotation = new ComparisonSteering.Axes(0, 0, flying ? roll : 0);
        int left = axis("left", "right");
        int up = axis("up", "down");
        if (flying && !looking) {
            if (style.id() >= 7) {
                var axes = EXPERIMENTAL.sample(style, mouse, orientation(client), axis("yaw_left", "yaw_right"),
                        roll, stabilization(), down("mouse_clutch"));
                rotation = new ComparisonSteering.Axes(axes.pitch(), axes.yaw(), axes.roll());
                left = Math.max(-127, Math.min(127, left + axes.left()));
                up = Math.max(-127, Math.min(127, up + axes.up()));
            } else {
                rotation = STEERING.sample(style, mouse, orientation(client), axis("pitch_down", "pitch_up"),
                        axis("yaw_left", "yaw_right"), roll, stabilization());
            }
        }
        SeatCommand.Stick stick = flying ? new SeatCommand.Stick(left, up,
                axis("forward", "back"), rotation.pitch(), rotation.yaw(), rotation.roll()) : SeatCommand.Stick.CENTRED;
        if (flying && Gamepad.active()) {
            stick = Gamepad.stick();
        }
        SeatCommand.FlightStick command = new SeatCommand.FlightStick(stick, stabilization(),
                damping(), flying && (down("brake") || Gamepad.stopping()));
        long now = SeatClientState.tick();
        boolean held = !stick.equals(SeatCommand.Stick.CENTRED) || command.brake();
        if (!command.equals(last) || held && now - lastSent >= 4) {
            SeatNetworking.send(command);
            last = command;
            lastSent = now;
        }
        if (flying && !looking) {
            recenter(client);
        }
    }

    /** Intercepts only the local player's mouse turn; Minecraft already applied its mouse options. */
    public static boolean mouseTurn(Entity entity, double yawDelta, double pitchDelta) {
        Minecraft client = Minecraft.getInstance();
        if (entity != client.player || !active() || !takesKeys(client)) {
            return false;
        }
        if (down("free_look") || Gamepad.looking()) {
            resetSteering();
            if (SeatChaseView.on()) {
                SeatChaseView.orbit(yawDelta * 0.15, pitchDelta * 0.15);
                return true;
            }
            return false;
        }
        if (looking) {
            resetSteering();
            recenter(client);
            return true;
        }
        if (!released && !needsNeutral && SeatHelmWords.tokenHeld().orElse(0) == 1) {
            mouseMoved |= style != PilotControlStyle.KEYBOARD_HELM && Double.isFinite(yawDelta)
                    && Double.isFinite(pitchDelta) && (yawDelta != 0 || pitchDelta != 0);
            MOUSE.add(yawDelta, pitchDelta);
            if (style.id() >= 7) {
                EXPERIMENTAL.mouse(style, yawDelta, pitchDelta, preferences.sensitivity(), orientation(client),
                        down("mouse_clutch"));
            } else {
                STEERING.mouse(style, yawDelta, pitchDelta, preferences.sensitivity(), orientation(client));
            }
        }
        return true;
    }

    static int throttleSteps() {
        return active() ? (pressed("throttle_up") ? 100 : 0) - (pressed("throttle_down") ? 100 : 0) : 0;
    }

    /** A capital transition first restores its hover intent, without replaying held fighter keys. */
    static boolean takeCapitalTransition() {
        boolean changed = capitalTransition;
        capitalTransition = false;
        return changed;
    }

    static void release() {
        released = true;
        clear();
    }

    static void retake() {
        released = false;
        clear();
    }

    static void disconnect() {
        seat = null;
        fighter = false;
        released = false;
        SCANCODES_DOWN.clear();
        clear();
    }

    /** Typed and voice orders share this boundary, before the request is placed on the connection. */
    public static void computerOrder(String tool) {
        if (active() && FighterHandoff.replacesFlight(tool)) {
            HANDOFF.computerOrder(flightKeys());
            resetSteering();
            last = null;
            needsNeutral = true;
        }
    }

    /** Menus may open and close within one tick; discard retained targets at the actual boundary. */
    public static void screenChanged() {
        if (active()) {
            resetSteering();
            PRESSED.clear();
            needsNeutral = true;
        }
    }

    private static void resetSteering() {
        MOUSE.reset();
        STEERING.reset();
        EXPERIMENTAL.reset();
        mouseMoved = false;
    }

    private static boolean stabilization() {
        return assists.stabilization();
    }

    private static boolean damping() {
        return assists.damping();
    }

    /** Display the actual chair setting without replacing the system-page number keys. */
    public static Component styleHint() {
        if (style.id() >= 7) {
            return Component.literal((style.id() - 6) + ": " + style.label() + "  ")
                    .append(Component.translatable("message.voidcraft.fighter.style." + style.id(),
                            binding("mouse_clutch"), binding("yaw_left"), binding("yaw_right"),
                            binding("stabilization"), binding("recenter")));
        }
        return Component.literal(style.id() + ": " + style.label() + "  ")
                .append(Component.translatable("message.voidcraft.fighter.recenter", binding("recenter")));
    }

    public static PilotControlStyle style() {
        return style;
    }

    public static java.util.Optional<org.joml.Vector3d> aimDirection() {
        if (style == PilotControlStyle.FLICK_STEPS || style == PilotControlStyle.COURSE_CAST) {
            return EXPERIMENTAL.aimDirection();
        }
        return style == PilotControlStyle.AIM_FOLLOW ? STEERING.aimDirection() : java.util.Optional.empty();
    }

    public static double stickHorizontal() {
        return style == PilotControlStyle.SPRING_STICK ? EXPERIMENTAL.horizontal() : STEERING.horizontal();
    }

    public static double stickVertical() {
        return style == PilotControlStyle.SPRING_STICK ? EXPERIMENTAL.vertical() : STEERING.vertical();
    }

    /** Keyboard Helm deliberately leaves the pointer free; Alt still permits ordinary free-look. */
    public static boolean freeCursor() {
        Minecraft client = Minecraft.getInstance();
        return active() && style == PilotControlStyle.KEYBOARD_HELM && takesKeys(client) && !down("free_look");
    }

    private static void cursor(Minecraft client) {
        if (freeCursor()) {
            if (client.mouseHandler.isMouseGrabbed()) {
                client.mouseHandler.releaseMouse();
            }
            cursorReleased = true;
        } else if (cursorReleased && client.screen == null && client.isWindowActive()) {
            cursorReleased = false;
            client.mouseHandler.grabMouse();
        }
    }

    /**
     * Whether the fighter's keys and mouse are the pilot's now: no screen has them, the window has the focus, and the
     * Warp camera's view is not open ({@link WarpInputGate}). These keys are polled from the keyboard, past vanilla's
     * bindings, so the view must be asked here as well.
     */
    private static boolean takesKeys(Minecraft client) {
        return client.screen == null && Gamepad.listening(client) && !WarpInputGate.holds();
    }

    private static Quaterniond orientation(Minecraft client) {
        if (style != PilotControlStyle.DRONE_ASSIST && style != PilotControlStyle.AIM_FOLLOW
                && style != PilotControlStyle.BANKED_TURNS && style != PilotControlStyle.FLICK_STEPS
                && style != PilotControlStyle.COURSE_CAST
                || client.player == null || client.level == null) {
            return null;
        }
        return ClientShips.engine().shipCarrying(client.player)
                .flatMap(id -> ClientShips.engine().renderShipToWorld(client.level, id))
                .map(matrix -> matrix.getNormalizedRotation(new Quaterniond()).normalize()).orElse(null);
    }

    private static void clear() {
        resetSteering();
        HANDOFF.reset();
        PRESSED.clear();
        KEYS.keySet().forEach(name -> PREVIOUS.put(name, down(name)));
        last = null;
        looking = false;
        hadControl = false;
        needsNeutral = true;
        capitalTransition = false;
        SeatChaseView.recenter();
    }

    private static void recenter(Minecraft client) {
        SeatChaseView.recenter();
        if (client.player != null && client.player.getVehicle() != null) {
            float yaw = client.player.getVehicle().getYRot();
            client.player.setYRot(yaw);
            client.player.yRotO = yaw;
            client.player.setYHeadRot(yaw);
            client.player.setXRot(0);
            client.player.xRotO = 0;
        }
    }

    private static int axis(String positive, String negative) {
        return (down(positive) ? 127 : 0) - (down(negative) ? 127 : 0);
    }

    private static int flightKeys() {
        int mask = dev.voidcraft.client.gamepad.Pad.flightKeys(Gamepad.stick(), Gamepad.stopping());
        for (int index = 0; index < FLIGHT_KEYS.length; index++) {
            if (index == 9 && style != PilotControlStyle.MOUSE_STRAFE && style != PilotControlStyle.COURSE_CAST
                    || (index == 10 || index == 11) && style != PilotControlStyle.KEYBOARD_HELM
                    || index >= 12 && style != PilotControlStyle.KEYBOARD_HELM
                            && style != PilotControlStyle.MOUSE_YOKE) {
                continue;
            }
            if (down(FLIGHT_KEYS[index])) {
                mask |= 1 << index;
            }
        }
        return mask;
    }

    private static boolean neutralKeys() {
        return flightKeys() == 0;
    }

    private static boolean pressed(String name) {
        boolean now = down(name);
        boolean previous = Boolean.TRUE.equals(PREVIOUS.put(name, now));
        return PRESSED.remove(name) || now && !previous;
    }

    private static boolean down(String name) {
        KeyMapping mapping = KEYS.get(name);
        if (mapping == null) {
            return false;
        }
        InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(mapping);
        if (key.getValue() < 0) {
            return false;
        }
        long window = Minecraft.getInstance().getWindow().getWindow();
        if (key.getType() == InputConstants.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
        }
        if (key.getType() == InputConstants.Type.SCANCODE) {
            return SCANCODES_DOWN.contains(key.getValue());
        }
        return key.getType() == InputConstants.Type.KEYSYM && InputConstants.isKeyDown(window, key.getValue());
    }

    /** GLFW has no scan-code polling API, so retain keyboard events for scan-code bindings. */
    public static void keyEvent(long window, int keyCode, int scanCode, int action) {
        if (window != Minecraft.getInstance().getWindow().getWindow() || scanCode < 0) {
            return;
        }
        if (action == GLFW.GLFW_RELEASE) {
            SCANCODES_DOWN.remove(scanCode);
        } else if (action == GLFW.GLFW_PRESS && Minecraft.getInstance().isWindowActive()) {
            SCANCODES_DOWN.add(scanCode);
            // A menu can open and close between client ticks. Its key presses must never queue flight actions.
            if (!SeatClientState.seated() || Minecraft.getInstance().screen != null || WarpInputGate.holds()) {
                return;
            }
            KEYS.forEach((name, mapping) -> {
                // The profile switch must also retain a brief press when the current profile is capital.
                if (!fighter && !name.equals("mode")) {
                    return;
                }
                InputConstants.Key bound = KeyBindingHelper.getBoundKeyOf(mapping);
                if (bound.getType() == InputConstants.Type.KEYSYM && bound.getValue() == keyCode
                        || bound.getType() == InputConstants.Type.SCANCODE && bound.getValue() == scanCode) {
                    PRESSED.add(name);
                }
            });
        }
    }

    private static void migrateBindings(Minecraft client) {
        boolean missing = !java.nio.file.Files.exists(configPath());
        if (!missing && preferences.bindingsVersion() >= FighterBindings.VERSION) {
            return;
        }
        Map<String, String> current = new LinkedHashMap<>();
        KEYS.forEach((name, key) -> current.put(name, KeyBindingHelper.getBoundKeyOf(key).getName()));
        FighterBindings.migrateDefaults(missing ? 1 : preferences.bindingsVersion(), current)
                .forEach((name, key) -> KEYS.get(name).setKey(InputConstants.getKey(key)));
        KeyMapping.resetMapping();
        client.options.save();
        preferences = new FighterPreferences(preferences.sensitivity(), preferences.stabilization(),
                preferences.velocityDamping());
        try {
            preferences.save(configPath());
        } catch (IOException failed) {
            LoggerFactory.getLogger("voidcraft/flight").warn("could not save flight binding migration", failed);
        }
    }

    private static java.nio.file.Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("voidcraft-flight.properties");
    }

    private static void announce(Minecraft client) {
        if (client.player != null) {
            if (Gamepad.active()) {
                var orders = Gamepad.hint(dev.voidcraft.client.gamepad.Pad.Action.COMMANDS, "");
                var confirm = Gamepad.hint(dev.voidcraft.client.gamepad.Pad.Action.FIRE, "");
                client.player.displayClientMessage(Component.literal("Flight   /   Stand    " + orders
                        + "   Orders, point down and press " + confirm), true);
                return;
            }
            client.player.displayClientMessage(Component.translatable(fighter
                    ? "message.voidcraft.fighter.settings" : "message.voidcraft.fighter.capital",
                    stabilization() ? "ON" : "OFF", damping() ? "ON" : "OFF",
                    String.format(java.util.Locale.ROOT, "%.1f", preferences.sensitivity()), exitKey()), true);
        }
    }
}
