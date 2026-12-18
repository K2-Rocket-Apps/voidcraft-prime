package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.vs.client.camera.CameraCollisionGeometry;
import dev.voidcraft.adapter.vs.client.camera.VsChaseCameraCollision;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.client.helm.ChaseCameraBoom;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.lwjgl.glfw.GLFW;

/**
 * The Helm's flight view (task #34, ADR-0099): the Helm console with its panel put away, a chase camera behind the
 * ship, a flight HUD and a navigation plot over the world, and the keyboard flying her.
 *
 * <p>It is the same seat: the console's menu stays open, so the lease, the course and every key are exactly the
 * panel's. A key in the view presses the panel key of the same name, through the same menu-button id, and the
 * server decides it as it decides a click. Nothing here moves the ship or the player; the camera is this client's
 * own, drawn from the transform Valkyrien Skies already renders her with.
 *
 * <p>Every key is a vanilla {@link KeyMapping}, so a player rebinds them under Controls. Translation uses the
 * player's own movement keys (forward, back, left, right, jump, sneak).
 */
public final class HelmFlightView {

    /** The Controls category the view's keys are listed under. */
    public static final String CATEGORY = "key.categories.voidcraft.helm";

    private static KeyMapping toggle;
    private static KeyMapping yawLeft;
    private static KeyMapping yawRight;
    private static KeyMapping pitchUp;
    private static KeyMapping pitchDown;
    private static KeyMapping rollLeft;
    private static KeyMapping rollRight;
    private static KeyMapping allStop;

    /** Whether the Helm console shows the flight view rather than its panel; kept between consoles, as the page is. */
    private static boolean on;
    /** Whether this frame's camera is the chase camera: what the view, hand and crosshair hooks read. */
    private static boolean chasing;
    private static Optional<ChaseCamera.Pose> resolvedCamera = Optional.empty();
    private static final ChaseCameraBoom BOOM = new ChaseCameraBoom();
    private static Level cameraLevel;
    private static long cameraShip;

    private HelmFlightView() {
    }

    /** Registers the view's keys; once, from the client bootstrap. */
    public static void register() {
        // Title-screen frames no longer run Camera.setup: release the last level and chase frame on disconnect.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(() -> resolvedCamera(Optional.empty())));
        toggle = key("key.voidcraft.helm.flight_view", GLFW.GLFW_KEY_V);
        yawLeft = key("key.voidcraft.helm.yaw_left", GLFW.GLFW_KEY_LEFT);
        yawRight = key("key.voidcraft.helm.yaw_right", GLFW.GLFW_KEY_RIGHT);
        pitchUp = key("key.voidcraft.helm.pitch_up", GLFW.GLFW_KEY_UP);
        pitchDown = key("key.voidcraft.helm.pitch_down", GLFW.GLFW_KEY_DOWN);
        rollLeft = key("key.voidcraft.helm.roll_left", GLFW.GLFW_KEY_Z);
        rollRight = key("key.voidcraft.helm.roll_right", GLFW.GLFW_KEY_C);
        allStop = key("key.voidcraft.helm.all_stop", GLFW.GLFW_KEY_X);
    }

    /**
     * The Helm's attitude and stop keys as held this tick, for a seated pilot (ADR-0130 D6), who flies with the
     * same rebindable keys as the Helm's flight view rather than a second set bound over them. Called only with no
     * screen open.
     *
     * <p>A key is held when its mapping says so <em>or</em> the key it is bound to is physically down. Minecraft gives
     * one key to one mapping, and two of these defaults share a key with vanilla: roll right (C) with the save-hotbar
     * activator and all stop (X) with the load-hotbar activator. Which of the two mappings gets the press then depends
     * on the order the mappings were indexed in, so a pilot's C could roll the ship or do nothing. The solo shuttle
     * smoke found it: holding C left the Helm's stick centred. The bound key is still the player's to rebind.
     *
     * @return yaw left, yaw right, pitch up, pitch down, roll left, roll right, all stop
     */
    public static boolean[] attitudeKeysDown() {
        if (yawLeft == null) {
            return new boolean[7];
        }
        return new boolean[] {held(yawLeft), held(yawRight), held(pitchUp), held(pitchDown), held(rollLeft),
            held(rollRight), held(allStop)};
    }

    private static boolean held(KeyMapping mapping) {
        long window = Minecraft.getInstance().getWindow().getWindow();
        return held(mapping.isDown(), KeyBindingHelper.getBoundKeyOf(mapping),
                key -> InputConstants.isKeyDown(window, key));
    }

    /**
     * Whether a flight key is held: its mapping says so, or the keyboard key it is bound to is physically down.
     * Minecraft gives one key to one mapping, so a Helm key that shares its default with a vanilla one (C and X are
     * the save- and load-hotbar activators) can read up while the pilot holds it; the physical key cannot. A mouse
     * button or an unbound mapping is read from the mapping alone.
     *
     * @param mapped the mapping's own state
     * @param bound the key the mapping is bound to
     * @param physicallyDown whether a GLFW key code is down on the window
     * @return whether the key is held
     */
    static boolean held(boolean mapped, InputConstants.Key bound, java.util.function.IntPredicate physicallyDown) {
        if (mapped) {
            return true;
        }
        if (bound.getType() != InputConstants.Type.KEYSYM || bound.getValue() == InputConstants.UNKNOWN.getValue()) {
            return false;
        }
        return physicallyDown.test(bound.getValue());
    }

    private static KeyMapping key(String name, int glfwKey) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping(name, InputConstants.Type.KEYSYM, glfwKey, CATEGORY));
    }

    /** @return whether the Helm console opens, and stays, in the flight view */
    static boolean on() {
        return on;
    }

    static void set(boolean value) {
        on = value;
    }

    /**
     * Whether the camera set up for this frame is the chase camera. The gravity view (ADR-0079), the first-person
     * hand and the crosshair belong to the player's own eyes, and stand down while it is.
     *
     * @return true from the camera's setup until the next one that is not the chase camera
     */
    public static boolean chasing() {
        return chasing;
    }

    /**
     * Records whether this frame's camera is the chase camera; the camera's own setup calls it.
     *
     * @param pose the collision-resolved pose, absent for a normal view
     */
    public static void resolvedCamera(Optional<ChaseCamera.Pose> pose) {
        resolvedCamera = pose;
        chasing = pose.isPresent();
        if (pose.isEmpty()) {
            BOOM.reset();
            cameraLevel = null;
        }
    }

    /** The setup hook's answer, reused after VS mounts the camera without a second query or smoothing step. */
    public static Optional<ChaseCamera.Pose> resolvedCamera() {
        return resolvedCamera;
    }

    /**
     * Whether a key press is the view's toggle.
     *
     * @param keyCode the key
     * @param scanCode its scan code
     * @return true for the flight-view key
     */
    static boolean isToggle(int keyCode, int scanCode) {
        return toggle != null && toggle.matches(keyCode, scanCode);
    }

    /**
     * The panel key a key press stands for in the flight view.
     *
     * @param keyCode the key
     * @param scanCode its scan code
     * @return the menu-button id of the maneuver, empty for any other key
     */
    static OptionalInt maneuverFor(int keyCode, int scanCode) {
        Minecraft client = Minecraft.getInstance();
        List<Binding> bindings = List.of(
                new Binding(client.options.keyUp, HelmManeuvers.FORWARD),
                new Binding(client.options.keyDown, HelmManeuvers.BACK),
                new Binding(client.options.keyLeft, HelmManeuvers.PORT),
                new Binding(client.options.keyRight, HelmManeuvers.STARBOARD),
                new Binding(client.options.keyJump, HelmManeuvers.UP),
                new Binding(client.options.keyShift, HelmManeuvers.DOWN),
                new Binding(yawLeft, HelmManeuvers.YAW_LEFT),
                new Binding(yawRight, HelmManeuvers.YAW_RIGHT),
                new Binding(pitchUp, HelmManeuvers.PITCH_UP),
                new Binding(pitchDown, HelmManeuvers.PITCH_DOWN),
                new Binding(rollLeft, HelmManeuvers.ROLL_LEFT),
                new Binding(rollRight, HelmManeuvers.ROLL_RIGHT),
                new Binding(allStop, HelmManeuvers.ALL_STOP));
        for (Binding binding : bindings) {
            if (binding.key() != null && binding.key().matches(keyCode, scanCode)) {
                return OptionalInt.of(binding.maneuver().buttonId());
            }
        }
        return OptionalInt.empty();
    }

    /** One key and the panel key it presses. */
    private record Binding(KeyMapping key, HelmManeuvers.Key maneuver) {
    }

    /**
     * The key names the view's hint line shows, in the player's own bindings.
     *
     * @return toggle, then the yaw, pitch and roll pairs, then All Stop
     */
    static List<String> keyNames() {
        return List.of(name(toggle), name(yawLeft) + name(yawRight), name(pitchUp) + name(pitchDown),
                name(rollLeft) + name(rollRight), name(allStop));
    }

    private static String name(KeyMapping key) {
        return key == null ? "?" : shortName(key.getTranslatedKeyMessage().getString());
    }

    /**
     * A key's name as short as the hint line needs it: the arrows as arrows, and left-hand modifiers by their own
     * name.
     *
     * @param name the key's name as the game words it
     * @return the short name
     */
    static String shortName(String name) {
        return switch (name) {
            case "Left Arrow" -> "←";
            case "Right Arrow" -> "→";
            case "Up Arrow" -> "↑";
            case "Down Arrow" -> "↓";
            case "Left Shift" -> "Shift";
            case "Left Control" -> "Ctrl";
            case "Left Alt" -> "Alt";
            default -> name;
        };
    }

    /**
     * The chase camera for this frame, when the flight view is up.
     *
     * @return the pose; empty when the view is not up or her transform is not loaded here
     */
    public static Optional<ChaseCamera.Pose> camera() {
        Minecraft client = Minecraft.getInstance();
        if (!on || !(client.screen instanceof HelmConsoleScreen)) {
            return Optional.empty();
        }
        return chaseOfShipCarrying(client);
    }

    /**
     * The chase camera behind and above the ship carrying the local player: her centre, her bow and her length,
     * from Valkyrien Skies' render transform. The Helm's flight view and a seated pilot's chase view both stand here.
     *
     * @param client the client
     * @return the pose, empty when no ship carries the player or hers is not rendered
     */
    public static Optional<ChaseCamera.Pose> chaseOfShipCarrying(Minecraft client) {
        if (client.player == null || client.level == null) {
            return Optional.empty();
        }
        Optional<Long> ship = VsClientShipTransforms.shipCarrying(client.player);
        if (ship.isEmpty()) {
            return Optional.empty();
        }
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(client.level, ship.get());
        Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(client.level, ship.get());
        if (transform.isEmpty() || extent.isEmpty()) {
            return Optional.empty();
        }
        BlockRegion blocks = extent.get();
        Vector3d centre = transform.get().transformPosition(new Vector3d(
                (blocks.min().x() + blocks.max().x() + 1) / 2.0,
                (blocks.min().y() + blocks.max().y() + 1) / 2.0,
                (blocks.min().z() + blocks.max().z() + 1) / 2.0));
        // Ship-local +Z is her bow (ADR-0015), so her length is her extent along it.
        Vector3d forward = transform.get().transformDirection(new Vector3d(0, 0, 1)).normalize();
        double length = blocks.max().z() - blocks.min().z() + 1;
        if (cameraLevel != client.level || cameraShip != ship.get()) {
            BOOM.reset();
            cameraLevel = client.level;
            cameraShip = ship.get();
        }
        // GameRenderer has installed this frame's world projection before Camera.setup, including dynamic FOV.
        double radius = CameraCollisionGeometry.nearPlaneRadius(RenderSystem.getProjectionMatrix());
        AABB bounds = new AABB(blocks.min().x(), blocks.min().y(), blocks.min().z(),
                (double) blocks.max().x() + 1, (double) blocks.max().y() + 1, (double) blocks.max().z() + 1);
        var budget = new CameraCollisionGeometry.Budget();
        return exterior(centre, forward, length, transform.get(), bounds, radius,
                (from, to) -> VsChaseCameraCollision.clearFraction(client.level, from, to, radius, budget),
                BOOM, System.nanoTime() / 1e9);
    }

    @FunctionalInterface
    interface Sweep {
        double clear(Vec3 anchor, Vec3 eye);
    }

    static Optional<ChaseCamera.Pose> exterior(Vector3d centre, Vector3d forward, double length,
            Matrix4dc transform, AABB bounds, double radius, Sweep sweep, ChaseCameraBoom boom, double seconds) {
        var ideal = ChaseCamera.behind(centre.x, centre.y, centre.z, forward.x, forward.y, forward.z, length);
        Vec3 pivot = new Vec3(centre.x, centre.y, centre.z);
        Vec3 aft = new Vec3(ideal.x(), ideal.y(), ideal.z());
        // A turning hull can bury the stern anchor in a ridge. Swap height and
        // setback to try one steeper view, sharing the original frame budget.
        for (int ray = 0; ray < 2; ray++) {
            Vec3 eye = ray == 0 ? aft : pivot.add((aft.x - pivot.x) * ChaseCamera.HEIGHT_SHARE,
                    ideal.distance(), (aft.z - pivot.z) * ChaseCamera.HEIGHT_SHARE);
            double outside = CameraCollisionGeometry.exteriorFraction(pivot, eye, radius, transform, bounds);
            if (!Double.isFinite(outside)) return Optional.empty();
            Vec3 anchor = pivot.lerp(eye, outside);
            double full = Math.max(1, outside + 0.25 / pivot.distanceTo(eye));
            eye = pivot.lerp(eye, full);
            double clear = sweep.clear(anchor, eye);
            if (!(clear >= 0 && clear <= 1)) return Optional.empty();
            if (clear == 0) continue;
            double span = anchor.distanceTo(eye);
            double safe = clear == 1 ? span : Math.max(0, span * clear - 0.01);
            double extension = boom.update(safe, seconds);
            if (ray == 0) {
                double distance = ideal.distance() * (outside + (full - outside) * extension / span);
                return Optional.of(ChaseCamera.behind(centre.x, centre.y, centre.z,
                        forward.x, forward.y, forward.z, length, distance));
            }
            Vec3 high = anchor.lerp(eye, extension / span);
            double setback = Math.hypot(high.x - pivot.x, high.z - pivot.z);
            float pitch = (float) Math.toDegrees(Math.atan2(high.y - pivot.y, setback));
            return Optional.of(new ChaseCamera.Pose(high.x, high.y, high.z, ideal.yaw(), pitch, setback));
        }
        return Optional.empty();
    }

    /**
     * Takes one press of the flight-view key made while no screen was open, for a seated pilot's chase view: the
     * game turns those into clicks, which only a reader that consumes them sees.
     *
     * @return whether the key was pressed since the last call
     */
    public static boolean consumeToggle() {
        return toggle != null && toggle.consumeClick();
    }
}
