package dev.voidcraft.adapter.fabric.client.seat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.seat.HoldTimer;
import dev.voidcraft.client.seat.ReticlePicker;
import dev.voidcraft.client.seat.StickComposer;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.contract.seat.SeatPage;
import dev.voidcraft.contract.seat.SeatStatusProjection;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * A seated pilot's controls (ADR-0126 D6): turns held keys, the mouse and the wheel into seat requests, and keeps
 * vanilla's own uses of those inputs out of the way while a Voidcraft seat is ridden.
 *
 * <p>Flight reuses the player's own movement bindings and the Helm's attitude bindings; every seat-only action has a
 * mapping of its own on a key vanilla leaves free, because Minecraft gives one key to one mapping and a seat binding
 * laid over a vanilla key would take that key from vanilla everywhere, not only in the seat. Chat, Escape and every
 * screen keep working: any open screen pauses the seat's input.
 *
 * <p>Nothing here decides an outcome. Every press is a request the server answers through the station pipeline.
 */
public final class SeatInput {

    /** The category every seat mapping is listed under in Controls. */
    public static final String CATEGORY = "key.categories.voidcraft.seat";
    /** How long the sneak key is held to stand up: 0.6 s. */
    public static final int STAND_TICKS = 12;
    /** How long the release key is held to give up control: 1 s. */
    public static final int RELEASE_TICKS = 20;
    /** How far one wheel notch moves the throttle lever, in permille. */
    public static final int WHEEL_STEP_PERMILLE = 20;

    private static KeyMapping mouseFlight;
    private static KeyMapping freeLook;
    private static KeyMapping throttleUp;
    private static KeyMapping throttleDown;
    private static KeyMapping targetReticle;
    private static KeyMapping targetNext;
    private static KeyMapping targetRelease;
    private static KeyMapping fireGroup;
    private static KeyMapping pointDefence;
    private static KeyMapping release;
    private static KeyMapping powerEngines;
    private static KeyMapping powerShields;
    private static KeyMapping powerWeapons;
    private static KeyMapping powerBalance;
    private static final KeyMapping[] SHIELD_FOCUS = new KeyMapping[ShieldRegion.values().length];
    /** ADR-0128: the command chair's keys that take a console's controls, and the one that hands them all back. */
    private static final SeatPage[] CLAIMABLE = {SeatPage.HELM, SeatPage.TACTICAL, SeatPage.ENGINEERING,
        SeatPage.SCIENCE};
    private static final KeyMapping[] CLAIM = new KeyMapping[CLAIMABLE.length];
    private static KeyMapping returnClaims;
    private static final HoldTimer STAND = new HoldTimer(STAND_TICKS);
    private static final HoldTimer RELEASE = new HoldTimer(RELEASE_TICKS);

    /** How long a throttle the seat sent stays the base of the next step, before the server's lever is again. */
    private static final int THROTTLE_ECHO_TICKS = 10;
    /** Every seat-only mapping, so presses made while standing can be thrown away rather than fire on sitting. */
    private static final List<KeyMapping> ALL = new ArrayList<>();
    private static final int[] NEUTRAL = new int[6];

    private static int[] lastStick = new int[6];
    private static int pendingThrottle;
    private static int lastThrottle = -1;
    private static long lastThrottleTick;
    private static double scrollAccumulated;

    private SeatInput() {
    }

    static void register() {
        mouseFlight = key("mouse_flight", GLFW.GLFW_KEY_CAPS_LOCK);
        freeLook = key("free_look", GLFW.GLFW_KEY_LEFT_ALT);
        throttleUp = key("throttle_up", GLFW.GLFW_KEY_R);
        throttleDown = key("throttle_down", GLFW.GLFW_KEY_G);
        targetReticle = key("target_reticle", GLFW.GLFW_KEY_Y);
        targetNext = key("target_next", GLFW.GLFW_KEY_U);
        targetRelease = key("target_release", GLFW.GLFW_KEY_J);
        fireGroup = key("fire_group", GLFW.GLFW_KEY_B);
        pointDefence = key("point_defence", GLFW.GLFW_KEY_O);
        release = key("release", GLFW.GLFW_KEY_BACKSPACE);
        powerEngines = key("power_engines", GLFW.GLFW_KEY_F6);
        powerShields = key("power_shields", GLFW.GLFW_KEY_F7);
        powerWeapons = key("power_weapons", GLFW.GLFW_KEY_F8);
        powerBalance = key("power_balance", GLFW.GLFW_KEY_F9);
        int[] claimKeys = {GLFW.GLFW_KEY_K, GLFW.GLFW_KEY_N, GLFW.GLFW_KEY_M, GLFW.GLFW_KEY_PERIOD};
        for (int index = 0; index < CLAIMABLE.length; index++) {
            CLAIM[index] = key("claim_" + CLAIMABLE[index].name().toLowerCase(java.util.Locale.ROOT),
                    claimKeys[index]);
        }
        returnClaims = key("claim_return", GLFW.GLFW_KEY_COMMA);
        int[] numpad = {GLFW.GLFW_KEY_KP_8, GLFW.GLFW_KEY_KP_2, GLFW.GLFW_KEY_KP_4, GLFW.GLFW_KEY_KP_6,
            GLFW.GLFW_KEY_KP_9, GLFW.GLFW_KEY_KP_3};
        ShieldRegion[] regions = ShieldRegion.values();
        for (int index = 0; index < regions.length; index++) {
            SHIELD_FOCUS[index] = key("shield_" + regions[index].name().toLowerCase(java.util.Locale.ROOT),
                    numpad[index % numpad.length]);
        }
    }

    /** @return the release-control key's current binding, for the hint that names it; empty before registration */
    public static java.util.Optional<net.minecraft.network.chat.Component> releaseKey() {
        return release == null ? java.util.Optional.empty() : java.util.Optional.of(release.getTranslatedKeyMessage());
    }

    private static KeyMapping key(String name, int glfwKey) {
        KeyMapping mapping = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.voidcraft.seat." + name, InputConstants.Type.KEYSYM, glfwKey, CATEGORY));
        ALL.add(mapping);
        return mapping;
    }

    /**
     * Before vanilla reads its key presses, a seated pilot's number keys choose a focus and their triggers fire;
     * the presses are consumed so vanilla does not also change the hotbar slot, drop the held item or swing.
     *
     * @param minecraft the client
     */
    public static void beforeKeybinds(Minecraft minecraft) {
        if (minecraft.screen != null || !SeatClientState.seated()) {
            return;
        }
        Options options = minecraft.options;
        for (int slot = 0; slot < options.keyHotbarSlots.length; slot++) {
            while (options.keyHotbarSlots[slot].consumeClick()) {
                SeatClientState.mode(SeatClientState.mode().orSlot(slot));
            }
        }
        while (options.keyDrop.consumeClick()) {
            // Nothing to drop from a chair.
        }
        while (options.keySwapOffhand.consumeClick()) {
            // Hands are on the controls.
        }
        while (options.keyPickItem.consumeClick()) {
            // Nothing to pick from a chair.
        }
        while (options.keyAttack.consumeClick()) {
            List<SeatFireGroups.Group> groups = SeatFireGroups.of(readiness());
            SeatFireGroups.Group group = groups.get(Math.floorMod(SeatClientState.fireGroup(), groups.size()));
            SeatNetworking.send(new SeatCommand.Button(SeatPage.TACTICAL, group.button()));
        }
        while (options.keyUse.consumeClick()) {
            SeatNetworking.send(new SeatCommand.Button(SeatPage.TACTICAL, TacticalBankButtons.TORPEDO_SALVO));
        }
    }

    /**
     * The wheel while seated moves the throttle lever instead of the hotbar, a step per whole notch. Fractional
     * scrolls (trackpads, smooth-scrolling mice) are accumulated as vanilla's own hotbar scroll accumulates them,
     * under the player's scroll sensitivity and discrete-scroll options, so one swipe is not dozens of steps.
     *
     * @param offset the wheel's raw offset, positive away from the pilot
     * @return true when the seat took the scroll
     */
    public static boolean scrolled(double offset) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || !SeatClientState.seated() || offset == 0.0) {
            return false;
        }
        Options options = minecraft.options;
        double scaled = (options.discreteMouseScroll().get() ? Math.signum(offset) : offset)
                * options.mouseWheelSensitivity().get();
        if (scrollAccumulated != 0.0 && Math.signum(scaled) != Math.signum(scrollAccumulated)) {
            scrollAccumulated = 0.0;
        }
        scrollAccumulated += scaled;
        int notches = (int) scrollAccumulated;
        if (notches != 0) {
            scrollAccumulated -= notches;
            pendingThrottle += notches * WHEEL_STEP_PERMILLE;
        }
        return true;
    }

    /**
     * The mouse would turn the seated pilot's head: with mouse flight on and free look not held, it moves the
     * virtual stick instead.
     *
     * @param yawDelta the yaw the mouse asked for, in vanilla's turn units (0.15 of a degree)
     * @param pitchDelta the pitch the mouse asked for, in the same units
     * @return true when the stick took the movement
     */
    public static boolean turned(double yawDelta, double pitchDelta) {
        if (!SeatClientState.mouseFlight() || SeatClientState.freeLook() || !SeatClientState.seated()) {
            return false;
        }
        SeatClientState.stick().move(yawDelta * 0.15, pitchDelta * 0.15);
        return true;
    }

    static void tick(Minecraft minecraft) {
        SeatClientState.advanceTick();
        LocalPlayer player = minecraft.player;
        if (player == null || !SeatClientState.seated()) {
            lastStick = new int[6];
            lastThrottle = -1;
            pendingThrottle = 0;
            scrollAccumulated = 0.0;
            // Presses of seat keys made while standing are thrown away, not kept to fire on sitting down.
            for (KeyMapping mapping : ALL) {
                while (mapping.consumeClick()) {
                    // Discarded.
                }
            }
            return;
        }
        Options options = minecraft.options;
        boolean screenOpen = minecraft.screen != null;
        // Standing up first, and even with a screen open: it is the one control that must always work.
        if (STAND.tick(options.keyShift.isDown())) {
            SeatNetworking.send(new SeatCommand.Stand());
            return;
        }
        if (screenOpen) {
            SeatClientState.freeLook(false);
            // A screen takes the keys away (vanilla lifts them), so the stick is centred and the server told: the
            // ship must not go on accelerating or turning on the last demand while chat or a menu is open. The
            // mouse stick is centred too; it is the pilot's hand leaving the controls, not a held deflection.
            if (!Arrays.equals(lastStick, NEUTRAL)) {
                SeatClientState.stick().centre();
                SeatNetworking.send(new SeatCommand.Stick(0, 0, 0, 0, 0, 0));
                lastStick = new int[6];
            }
            return;
        }
        SeatClientState.freeLook(freeLook.isDown());
        boolean held = RELEASE.tick(release.isDown());
        if (held) {
            SeatNetworking.send(new SeatCommand.Release());
        } else if (RELEASE.tapped() && !SeatClientState.status().map(SeatStatusProjection::seated).orElse(false)) {
            // A tap takes control back only after it was released; the server ignores it otherwise, too.
            SeatNetworking.send(new SeatCommand.Take());
        }
        while (mouseFlight.consumeClick()) {
            SeatClientState.toggleMouseFlight();
        }
        while (throttleUp.consumeClick()) {
            pendingThrottle += 100;
        }
        while (throttleDown.consumeClick()) {
            pendingThrottle -= 100;
        }
        while (fireGroup.consumeClick()) {
            SeatClientState.fireGroup(SeatClientState.fireGroup() + 1);
        }
        while (pointDefence.consumeClick()) {
            // The toggle reads the mounts' own modes from the readiness report, so it never sends the state they
            // are already in: any mount engaging on its own means it is on, so the press turns them all off.
            SeatNetworking.send(new SeatCommand.Button(SeatPage.TACTICAL, pointDefenceOn(readiness())
                    ? TacticalBankButtons.POINT_DEFENSE_OFF_ALL : TacticalBankButtons.POINT_DEFENSE_AUTO_ALL));
        }
        while (targetNext.consumeClick()) {
            SeatNetworking.send(new SeatCommand.Button(SeatPage.TACTICAL,
                    BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT));
        }
        while (targetRelease.consumeClick()) {
            SeatNetworking.send(new SeatCommand.Button(SeatPage.TACTICAL,
                    BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET));
        }
        while (targetReticle.consumeClick()) {
            reticleTarget(player).ifPresent(token -> SeatNetworking.send(new SeatCommand.Designate(token)));
        }
        power(powerEngines, PowerFamily.ENGINES);
        power(powerShields, PowerFamily.SHIELDS);
        power(powerWeapons, PowerFamily.WEAPONS);
        while (powerBalance.consumeClick()) {
            SeatNetworking.send(new SeatCommand.Button(SeatPage.HELM, HelmNavKeys.POWER_BALANCE));
        }
        for (int index = 0; index < CLAIMABLE.length; index++) {
            while (CLAIM[index].consumeClick()) {
                SeatNetworking.send(new SeatCommand.Claim(CLAIMABLE[index], true));
            }
        }
        while (returnClaims.consumeClick()) {
            for (SeatPage console : CLAIMABLE) {
                SeatNetworking.send(new SeatCommand.Claim(console, false));
            }
        }
        ShieldRegion[] regions = ShieldRegion.values();
        for (int index = 0; index < regions.length; index++) {
            while (SHIELD_FOCUS[index].consumeClick()) {
                focusShields(player, regions, index);
            }
        }
        sendThrottle(player.level().getGameTime());
        sendStick(options);
    }

    /** Whether any of the ship's point-defence mounts engages on its own, by her readiness report. */
    static boolean pointDefenceOn(Optional<dev.voidcraft.contract.tactical.TacticalReadinessProjection> readiness) {
        return readiness.map(report -> report.pointDefense().stream()
                .anyMatch(mount -> mount.mode() == dev.voidcraft.model.pointdefense.PointDefenseMode.AUTO))
                .orElse(false);
    }

    private static void power(KeyMapping key, PowerFamily family) {
        while (key.consumeClick()) {
            SeatNetworking.send(new SeatCommand.Button(SeatPage.HELM, HelmNavKeys.powerSetId(family, 8)));
        }
    }

    /** One region raised to high priority, every other lowered: Engineering's allocation keys, six presses. */
    private static void focusShields(LocalPlayer player, ShieldRegion[] regions, int focused) {
        // A face her systems report shows with no emitter has nothing to allocate, and asking would only be refused
        // (COMPONENT_UNAVAILABLE, which the solo shuttle smoke saw on the Halcyon's flanks): it is left out. With no
        // report yet, every face is asked, as before.
        java.util.Set<ShieldRegion> bare = java.util.EnumSet.noneOf(ShieldRegion.class);
        VsClientShipTransforms.shipCarrying(player)
                .flatMap(dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState::projection)
                .ifPresent(report -> report.shields().stream().filter(face -> face.emitters() == 0)
                        .forEach(face -> bare.add(face.region())));
        for (int index = 0; index < regions.length; index++) {
            if (bare.contains(regions[index])) {
                continue;
            }
            int button = BridgeStationBlockEntity.BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE + index * 2
                    + (index == focused ? 1 : 0);
            SeatNetworking.send(new SeatCommand.Button(SeatPage.ENGINEERING, button));
        }
    }

    /**
     * Sends the throttle the pending steps ask for. A step is taken from the lever the server reports, so an
     * autopilot, an all-stop, another console or a refused request is never stepped over; only while a value this
     * seat sent may not yet have come back (a few ticks) is it stepped from that value instead, so quick presses
     * add up.
     */
    private static void sendThrottle(long now) {
        if (pendingThrottle == 0) {
            return;
        }
        java.util.OptionalInt reported = SeatHelmWords.throttlePermille();
        boolean echoPending = lastThrottle >= 0 && now - lastThrottleTick < THROTTLE_ECHO_TICKS;
        int base = echoPending || reported.isEmpty() ? Math.max(0, lastThrottle) : reported.getAsInt();
        int next = Math.max(0, Math.min(1000, base + pendingThrottle));
        pendingThrottle = 0;
        if (next != base || reported.isEmpty()) {
            SeatNetworking.send(new SeatCommand.Throttle(next));
            lastThrottle = next;
            lastThrottleTick = now;
        }
    }

    private static void sendStick(Options options) {
        boolean[] helm = HelmFlightView.attitudeKeysDown();
        if (helm[6]) {
            SeatNetworking.send(new SeatCommand.Button(SeatPage.HELM,
                    BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 8));
            SeatClientState.stick().centre();
            lastStick = new int[6];
            return;
        }
        StickComposer.Keys keys = new StickComposer.Keys(options.keyUp.isDown(), options.keyDown.isDown(),
                options.keyLeft.isDown(), options.keyRight.isDown(), options.keyJump.isDown(),
                options.keySprint.isDown(), helm[2], helm[3], helm[0], helm[1], helm[4], helm[5]);
        int[] axes = StickComposer.compose(keys,
                SeatClientState.mouseFlight() && !SeatClientState.freeLook() ? SeatClientState.stick() : null);
        if (!Arrays.equals(axes, lastStick)) {
            SeatNetworking.send(new SeatCommand.Stick(axes[0], axes[1], axes[2], axes[3], axes[4], axes[5]));
            lastStick = axes;
        }
    }

    /**
     * The contact nearest the reticle, from this seat's own disclosed picture: a contact with a believed position by
     * the direction to it, one with only a bearing sector by the middle of that sector on the level. The reticle is
     * where the camera looks in the world, so a seat on a turned ship looks through her rotation, not the rider's own
     * ship-relative angles.
     */
    private static OptionalLong reticleTarget(LocalPlayer player) {
        Optional<OverlayContacts> contacts = ScienceClientState.current().map(OverlayContacts::of);
        if (contacts.isEmpty()) {
            return OptionalLong.empty();
        }
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 eye = minecraft.gameRenderer.getMainCamera().getPosition();
        org.joml.Vector3f forward = minecraft.gameRenderer.getMainCamera().getLookVector();
        List<ReticlePicker.Candidate> candidates = new ArrayList<>();
        for (OverlayContact contact : contacts.get().contacts()) {
            if (contact.positioned()) {
                candidates.add(new ReticlePicker.Candidate(contact.token().value(),
                        contact.positionX() - eye.x, contact.positionY() - eye.y, contact.positionZ() - eye.z));
            } else if (contact.bearing()) {
                // Only a sector is known: the candidate is the sector's bearing nearest the look, at the look's own
                // elevation, so the reticle anywhere inside the sector picks it and nothing claims more.
                double look = Math.toDegrees(Math.atan2(forward.x(), -forward.z()));
                double clamped = clampToSector(look < 0 ? look + 360.0 : look, contact.bearingFromDegrees(),
                        contact.bearingToDegrees());
                double bearing = Math.toRadians(clamped);
                double level = Math.sqrt(Math.max(0.0, 1.0 - forward.y() * forward.y()));
                candidates.add(new ReticlePicker.Candidate(contact.token().value(), Math.sin(bearing) * level,
                        forward.y(), -Math.cos(bearing) * level, false));
            }
        }
        return ReticlePicker.nearest(forward.x(), forward.y(), forward.z(), candidates);
    }

    /** The bearing in a clockwise sector {@code [from, to]} nearest {@code bearing}, all in degrees 0 to 360. */
    static double clampToSector(double bearing, double from, double to) {
        if (bearing >= from && bearing <= to) {
            return bearing;
        }
        double toFrom = Math.abs(Math.IEEEremainder(bearing - from, 360.0));
        double toTo = Math.abs(Math.IEEEremainder(bearing - to, 360.0));
        return toFrom <= toTo ? from : to;
    }

    /** @return the readiness report for the ship the local player is aboard */
    static Optional<dev.voidcraft.contract.tactical.TacticalReadinessProjection> readiness() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(player).flatMap(TacticalReadinessClientState::report);
    }

    /** @return how far through the stand-up hold the sneak key is, 0 to 1 */
    public static double standProgress() {
        return STAND.progress();
    }

    /** @return how far through the release hold the release key is, 0 to 1 */
    public static double releaseProgress() {
        return RELEASE.progress();
    }
}
