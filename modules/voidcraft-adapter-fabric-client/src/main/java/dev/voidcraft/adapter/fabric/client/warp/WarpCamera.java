package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCamera;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * The Warp camera: a key aboard a ship going to warp puts the view outside her, on the bridge demo Movie's own camera
 * direction ({@link WarpShots}), to watch her come about, go, travel and arrive; left and right hold one angle instead.
 * It is this client's camera and nothing else: the player stands where they stood, and a hit, stepping off her, or the
 * end of the trip brings them back to their own eyes.
 *
 * <p>From it her own hull is drawn as a watcher sees one: stretching and gone at the snap, swaying in her bubble under
 * way, caught by the net as she comes in ({@link MovieOutside}); a render-only motion, as every other ship's is.
 */
public final class WarpCamera {

    /** The sky from outside: warp space from this long after the snap until this long before the drop-out, seconds. */
    static final double SPACE_AFTER = 2.0;
    static final double SPACE_BEFORE = 0.8;
    /** Transwarp's way out is seen to crack first. */
    private static final double TRANSWARP_BEFORE = 2.4;
    /** The Movie's camera from outside, degrees high. */
    private static final double FOV = 46;
    private static final double TUNNEL_FOV = 52;

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("voidcraft/warp-client");
    private static KeyMapping toggle;
    /**
     * The angle keys: bindings of their own (2026-12-28), beside {@code =}. They were the raw arrow keys, which are the
     * Helm flight view's and the seated pilot's yaw keys, and a pilot under way could press both at once.
     */
    private static KeyMapping previous;
    private static KeyMapping next;
    private static boolean on;
    private static WarpShots.Angle angle = WarpShots.Angle.MOVIE;
    private static long since;
    private static long snapAt;
    private static long endAt;
    private static int health;
    /** Whose the view is, and when it closes: the ship it opened on, until the key, a hurt, a step off or the end. */
    private static final WarpCameraKeeper KEEPER = new WarpCameraKeeper();
    /** Which way was ahead when the view opened, so that she is seen to turn in front of a camera that does not. */
    private static WarpHull opened;
    private static long ship = -1;
    /** The console the player was at when a view opened, given back when it closes. */
    private static final ConsoleAside<AbstractContainerMenu, Screen> ASIDE = new ConsoleAside<>();
    private static final ConsoleAside.Hands<AbstractContainerMenu, Screen> HANDS = new ConsoleAside.Hands<>() {
        @Override
        public AbstractContainerMenu menu() {
            return Minecraft.getInstance().player.containerMenu;
        }

        @Override
        public Screen screen() {
            return Minecraft.getInstance().screen;
        }

        @Override
        public void show(Screen screen) {
            Minecraft.getInstance().setScreen(screen);
        }

        @Override
        public void leave() {
            Minecraft.getInstance().player.closeContainer();
        }
    };

    private WarpCamera() {
    }

    static void register() {
        toggle = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.warp_camera",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_EQUAL, "key.categories.voidcraft"));
        previous = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.warp_camera.previous",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_0, "key.categories.voidcraft"));
        next = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.warp_camera.next",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_MINUS, "key.categories.voidcraft"));
        ClientTickEvents.END_CLIENT_TICK.register(WarpCamera::tick);
    }

    /** @return whether the view is outside her now */
    public static boolean on() {
        return on;
    }

    /** @return the ship the view watches, -1 when it is off */
    static long ship() {
        return on ? KEEPER.ship() : -1;
    }

    /**
     * For a screen, which takes the keys: the Warp camera's key opens the view from it, and it is back when the view
     * closes.
     *
     * @return whether the key was the Warp camera's
     */
    public static boolean keyPressed(int keyCode, int scanCode) {
        if (toggle == null || !toggle.matches(keyCode, scanCode)) {
            return false;
        }
        toggle();
        return true;
    }

    /** Opens the view, or closes it; says why when there is nothing to watch. */
    static void toggle() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return;
        }
        if (on) {
            off();
            return;
        }
        if (TractorCamera.on()) {
            TractorCamera.close();
            return;
        }
        Optional<Long> aboard = WarpHold.aboard(client.player);
        Optional<WarpHull> hull = aboard.flatMap(id -> WarpHull.of(client.level, id, true));
        LOGGER.info("WARP-CAMERA asked for: state={} hull={}", WarpClient.visuals().current().state(),
                hull.isPresent());
        if (hull.isEmpty() || !WarpCameraKeeper.watchable(WarpClient.visuals().current().state())) {
            // One aboard a ship asked to see her: the list of films is for one who is not (the owner's = at the Helm of
            // a chase opened it over the chase, and the film he picked there was refused).
            if (TractorCamera.openIfWatchable(aboard.isEmpty())) {
                if (TractorCamera.on()) {
                    ASIDE.put(HANDS);
                }
                return;
            }
            client.player.displayClientMessage(Component.translatable("voidcraft.warp_camera.nothing")
                    .withStyle(ChatFormatting.GRAY), true);
            return;
        }
        long now = System.nanoTime();
        KEEPER.open(aboard.get(), now);
        KEEPER.frame(hull);
        on = true;
        // From here the pilot only watches: held keys are let go and nothing reaches her until it closes.
        WarpInputGate.viewChanged(true);
        since = now;
        endAt = 0;
        health = (int) Math.ceil(client.player.getHealth());
        opened = hull.get();
        double k = WarpClient.visuals().snapClock(now);
        snapAt = WarpClient.visuals().current().state() == Warp.State.TRANSIT ? now - (long) (Math.max(SPACE_AFTER,
                Double.isNaN(k) ? SPACE_AFTER : k) * 1e9) : 0;
        ASIDE.put(HANDS);
    }

    /**
     * Filming only: opens the view at one angle.
     *
     * @param wanted the angle
     */
    static void film(WarpShots.Angle wanted) {
        angle = wanted;
        if (!on && !TractorCamera.on()) {
            toggle();
        }
    }

    static void off() {
        on = false;
        WarpInputGate.viewChanged(false);
        KEEPER.close();
        opened = null;
        ship = -1;
    }

    private static void tick(Minecraft client) {
        while (toggle.consumeClick()) {
            toggle();
        }
        int turn = 0;
        while (next.consumeClick()) {
            turn++;
        }
        while (previous.consumeClick()) {
            turn--;
        }
        helm();
        if (client.player == null) {
            ASIDE.forget();
        } else {
            ASIDE.tick(HANDS, on || TractorCamera.on());
        }
        if (!on) {
            if (turn != 0 && TractorCamera.on()) {
                TractorCamera.turn(turn);
            }
            if (TractorCamera.tick(TractorCamera.on()
                    && WarpCameraKeeper.watchable(WarpClient.visuals().current().state())
                    && client.player != null && WarpHold.aboard(client.player).isPresent())) {
                ASIDE.giveUp();
            }
            return;
        }
        if (client.player == null || client.level == null) {
            off();
            return;
        }
        long now = System.nanoTime();
        int hearts = (int) Math.ceil(client.player.getHealth());
        Warp.State state = WarpClient.visuals().current().state();
        if (state == Warp.State.TRANSIT && snapAt == 0) {
            snapAt = now;
        }
        if (WarpCameraKeeper.watchable(state)) {
            endAt = 0;
        } else if (endAt == 0) {
            endAt = now;
        }
        long mine = KEEPER.ship();
        double past = WarpHold.pastBubble(client.player, mine);
        Optional<WarpCameraKeeper.Close> closed = KEEPER.tick(now, state, past,
                hearts < health || !client.player.isAlive(), WarpShots.ARRIVAL_WATCHED);
        if (closed.isPresent()) {
            LOGGER.info("WARP-CAMERA closed: {} state={} ship={} past={} hearts={} of {}", closed.get(), state, mine,
                    String.format(java.util.Locale.ROOT, "%.1f", past), hearts, health);
            if (!closed.get().backToConsole()) {
                ASIDE.giveUp();
            }
            off();
            return;
        }
        health = hearts;
        if (turn != 0) {
            angle = angle.next(turn);
        }
        if (moves(now) && !(ship == mine && ClientShips.engine().warpMoving(ship))) {
            if (ClientShips.engine().startWarp(client.level, mine, new Own(mine))) {
                ship = mine;
            }
        }
    }

    /** Her own hull's motion while she is watched from outside: over as soon as she is not. */
    private record Own(long id) implements WarpRenderMotion {
        @Override
        public double[] at(long nanos) {
            if (!on || !moves(nanos)) {
                return null;
            }
            Optional<WarpHull> hull = WarpHull.of(Minecraft.getInstance().level, id, true);
            if (WarpPainter.own(nanos) != null) {
                return hull.map(h -> WarpMates.turning(id, drawn(h, nanos), nanos)).orElse(null);
            }
            return hull.map(h -> WarpMates.turning(id, MovieOutside.drawn(h, pose(nanos), nanos / 1e9, sway(nanos),
                    transit(nanos), AccessibilityHolder.get().motionReduced()), nanos)).orElse(null);
        }

        @Override
        public boolean holdsThroughJump() {
            // The camera goes with her into the corridor, so there is nowhere to hold her.
            return false;
        }
    }

    /** @return whether she is drawn moved from where she is: from the spin-up until her bubble has gone */
    static boolean moves(long now) {
        WarpVisuals v = WarpClient.visuals();
        return v.underWay(now);
    }

    /** @return seconds from the snap, NaN before the spin-up and once under way */
    static double going(long now) {
        double k = WarpClient.visuals().snapClock(now);
        return transit(now) || Double.isNaN(k) ? Double.NaN : k;
    }

    /** @return seconds from the drop-out, negative while she comes in, NaN when she is not arriving */
    static double coming(long now) {
        WarpVisuals v = WarpClient.visuals();
        double left = v.secondsToDropOut(now);
        if (!Double.isNaN(left)) {
            return act(now) == Act.COMING ? -left : Double.NaN;
        }
        double q = v.catchClock(now);
        return q >= 0 ? q : Double.NaN;
    }

    private static boolean transwarp() {
        return WarpClient.visuals().way() == Warp.Kind.TRANSWARP;
    }

    private static boolean riptide() {
        return WarpClient.visuals().way() == Warp.Kind.RIPTIDE;
    }

    private static double before() {
        return transwarp() ? TRANSWARP_BEFORE : SPACE_BEFORE;
    }

    /** What is seen of her from outside while she is in the lane: her going, her warp, her coming; one at a time. */
    enum Act { GOING, UNDER_WAY, COMING }

    /** @return what is seen of her from outside while she is in the lane */
    static Act act(long now) {
        WarpVisuals v = WarpClient.visuals();
        return act(v.snapClock(now), WarpMates.behind(), v.secondsToDropOut(now), before());
    }

    /**
     * @param snap seconds from her jump, NaN when its clock does not run
     * @param behind how much longer it takes until those of her group who go after her are gone too, seconds
     * @param left seconds until she comes out, NaN when it is not known
     * @param before how long before that her coming is seen, seconds
     * @return what is seen of her
     */
    static Act act(double snap, double behind, double left, double before) {
        boolean nearly = left <= before;
        // Those who go after her are not watched into her own coming, on a short trip.
        if (snap < SPACE_AFTER + (nearly ? 0 : behind)) {
            return Act.GOING;
        }
        return nearly ? Act.COMING : Act.UNDER_WAY;
    }

    /** @return whether she is in warp space as seen from outside: past her going, before her coming */
    static boolean transit(long now) {
        return WarpClient.visuals().current().state() == Warp.State.TRANSIT && act(now) == Act.UNDER_WAY;
    }

    /** @return how she is drawn now, from outside */
    static WarpMotion.Pose pose(long now) {
        boolean calm = AccessibilityHolder.get().motionReduced();
        double k = going(now);
        if (!Double.isNaN(k)) {
            return WarpMotion.departure(k, now / 1e9, calm);
        }
        double q = coming(now);
        if (!Double.isNaN(q)) {
            return WarpMotion.arrival(q, calm);
        }
        return transit(now) ? WarpStorm.thrown(
                WarpMotion.underWay(gone(now) - SPACE_AFTER - WarpMates.behind(), calm), now)
                : WarpMotion.Pose.REST;
    }

    /** How she is drawn on a warp with a painter of its own. */
    private static double[] drawn(WarpHull h, long now) {
        boolean calm = AccessibilityHolder.get().motionReduced();
        double k = going(now);
        double q = coming(now);
        WarpPainter painter = WarpPainter.own(now);
        return !Double.isNaN(k) ? painter.drawn(h, k, true, now, calm)
                : !Double.isNaN(q) ? painter.drawn(h, q, false, now, calm)
                : transwarp() ? TranswarpOutside.drawn(h, TranswarpOutside.underWay(now, calm))
                : RiptideOutside.drawn(h, RiptideOutside.underWay(now, calm));
    }

    /** @return how much of her sway she has now, 0 to 1 */
    static double sway(long now) {
        double k = going(now);
        double q = coming(now);
        return !Double.isNaN(k) ? WarpMotion.departureSway(k) : !Double.isNaN(q) ? WarpMotion.arrivalSway(q)
                : transit(now) ? 1 : 0;
    }

    /** @return seconds since the snap */
    private static double gone(long now) {
        return snapAt == 0 ? 0 : (now - snapAt) / 1e9;
    }

    private static Optional<WarpHull> hull(Minecraft client) {
        if (!on || client.player == null || client.level == null) {
            return Optional.empty();
        }
        // The ship it opened on, whatever carries the player: where she is in this very frame, without what her motion
        // does to her. For the frames her jump leaves this client with her nowhere the view stays on her as she was:
        // it never blinks to the player's own eyes.
        long id = KEEPER.ship();
        return KEEPER.frame(WarpHull.of(client.level, id, true));
    }

    /** @return the angle the viewer holds */
    static WarpShots.Angle angle() {
        return angle;
    }

    /** @return her own hull at rest while she is watched from outside */
    static Optional<WarpHull> watched() {
        return on ? hull(Minecraft.getInstance()) : Optional.empty();
    }

    /** @return this frame's camera, when the view is on */
    public static Optional<ChaseCamera.Pose> camera() {
        if (!on) {
            return Optional.empty();
        }
        Optional<WarpHull> hull = hull(Minecraft.getInstance());
        if (hull.isEmpty()) {
            return Optional.empty();
        }
        long now = WarpFrame.now();
        WarpHull h = hull.get();
        WarpShots.Flock f = WarpMates.flock(h, now);
        double la = f.la();
        double k = going(now);
        double q = coming(now);
        WarpShots.Shot broken = breach(now);
        WarpShots.Shot shot;
        if (broken != null) {
            shot = broken;
        } else if (angle != WarpShots.Angle.MOVIE) {
            boolean leaving = !Double.isNaN(k);
            double through = transwarp() ? leaving ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND
                    : riptide() ? leaving ? dev.voidcraft.client.warp.RiptideMotion.WATER_AHEAD
                            : dev.voidcraft.client.warp.RiptideMotion.WATER_BEHIND : 0;
            shot = held(angle, f, through, k, q);
        } else if (!Double.isNaN(k)) {
            shot = transwarp() ? WarpShots.transwarpLeaving(k, f) : riptide() ? WarpShots.riptideLeaving(k, f)
                    : WarpShots.leaving(k, f);
        } else if (!Double.isNaN(q)) {
            shot = transwarp() ? WarpShots.transwarpArriving(q, f) : riptide() ? WarpShots.riptideArriving(q, f)
                    : WarpShots.arriving(q, f);
        } else if (transit(now)) {
            double left = WarpClient.visuals().secondsToDropOut(now);
            boolean still = AccessibilityHolder.get().motionReduced();
            WarpShots.Shot stream = !riptide() || Double.isNaN(left) ? null : WarpShots.stream(
                    WarpClient.visuals().secondsSinceJump(now), left, RiptideOutside.underWay(now, still), f);
            shot = stream != null ? stream : transwarp() ? WarpShots.tunnel(gone(now), Double.isNaN(left) ? 30 : left,
                    TranswarpMotion.underWay(now / 1e9, WarpLook.sway(), AccessibilityHolder.get().motionReduced()), f)
                    : WarpShots.underWay(gone(now), Double.isNaN(left) ? 30 : left,
                            WarpMotion.sway(now / 1e9, true), f);
        } else if (snapAt != 0) {
            shot = WarpShots.arriving(endAt == 0 ? 0 : (now - endAt) / 1e9, f);
        } else {
            shot = WarpShots.charging((now - since) / 1e9, f);
        }
        if (angle == WarpShots.Angle.MOVIE && broken == null) {
            // A group is watched from where all of it is in the picture.
            double closer = 1 - (1 - closer(la)) * (1 - f.many());
            for (int a = 0; a < 3; a++) {
                shot.eye()[a] *= closer;
            }
        }
        if (transit(now)) {
            WarpStorm.shake(shot, la, now);
            WarpBreach.shake(shot, la, now);
        }
        // While she comes about the camera keeps the way it opened, and goes only where she goes.
        WarpHull axes = snapAt == 0 && Double.isNaN(k) && opened != null ? opened : h;
        double[] eye = place(h, axes, shot.eye());
        double[] at = place(h, axes, shot.at());
        double dx = at[0] - eye[0];
        double dy = at[1] - eye[1];
        double dz = at[2] - eye[2];
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz)));
        boolean calm = AccessibilityHolder.get().motionReduced();
        return Optional.of(new ChaseCamera.Pose(eye[0], eye[1], eye[2], yaw, pitch,
                Math.sqrt(dx * dx + dy * dy + dz * dz), calm ? 0 : (float) Math.toDegrees(shot.roll())));
    }

    /**
     * A held angle: near a big ship while she is alone in it, and from as far as it takes while what she goes through
     * is in it with her. It looks the same way all the time.
     *
     * @param angle the angle
     * @param f her, or the group she is in
     * @param through where what she goes through is, her lengths from her place; 0 when there is nothing
     * @param k seconds from the jump, NaN when she is not going
     * @param q seconds from the drop-out, NaN when she is not coming
     * @return the shot
     */
    static WarpShots.Shot held(WarpShots.Angle angle, WarpShots.Flock f, double through, double k, double q) {
        WarpShots.Shot shot = WarpShots.held(angle, f);
        double la = f.la();
        double toward = through == 0 ? 0 : WarpShots.toward(angle, through, k, q);
        double together = through == 0 ? 0 : toward / (through * 0.5);
        double closer = 1 - (1 - closer(la)) * (1 - f.many());
        double far = (through == 0 ? 1 : WarpShots.back(angle, through, k, q)) * (closer + (1 - closer) * together);
        for (int a = 0; a < 3; a++) {
            shot.eye()[a] = shot.at()[a] + (shot.eye()[a] - shot.at()[a]) * far;
        }
        shot.eye()[2] += la * toward;
        shot.at()[2] += la * toward;
        return shot;
    }

    /**
     * How much of the Movie's distance the camera stands off at. Its shots are measured in her lengths, so a ship of
     * five hundred blocks would be watched from a thousand, a block to a pixel; a big one is watched from nearer, and
     * fills more of the picture, so that her blocks are still seen.
     *
     * @param la her length, metres
     * @return 1 for a small ship, falling to 0.62 for the biggest
     */
    static double closer(double la) {
        return 1 - 0.38 * WarpMotion.ease(150, 450, la);
    }

    private static double[] place(WarpHull middle, WarpHull axes, double[] v) {
        double[] out = middle.centre().clone();
        for (int a = 0; a < 3; a++) {
            out[a] += axes.right()[a] * v[0] + axes.up()[a] * v[1] + axes.bow()[a] * v[2];
        }
        return out;
    }

    /** @return the field of view the world is drawn with: the Movie's while the view is outside */
    public static double fov(double own) {
        long now = WarpFrame.now();
        if (!on) {
            return own;
        }
        WarpShots.Shot broken = breach(now);
        return (broken != null ? WarpShots.fov(broken.zoom(), aspect())
                : transwarp() && transit(now) ? TUNNEL_FOV : FOV)
                + (transit(now) ? WarpStorm.rush(now) : 0);
    }

    /** @return how much wider the picture is than high */
    static double aspect() {
        com.mojang.blaze3d.platform.Window window = Minecraft.getInstance().getWindow();
        return window.getWidth() / (double) Math.max(1, window.getHeight());
    }

    /** The shot a chase is watched by now, or null. The lens is asked for before the place, so both take this one. */
    private static WarpShots.Shot breach(long now) {
        if (!transit(now)) {
            return null;
        }
        WarpShots.Shot shot = WarpBreach.shot(angle, now);
        // What shakes the camera moves the eye it is given.
        return shot == null ? null : new WarpShots.Shot(shot.eye().clone(), shot.at().clone(), shot.roll(),
                shot.zoom());
    }

    /**
     * Whether an entity is left out of the picture: the crew stay where they stand while her hull is drawn shooting
     * away and swaying, so from outside they would hang in space beside her.
     *
     * @param entity the entity
     * @return whether not to draw it
     */
    public static boolean hides(Entity entity) {
        if (WarpMates.hides(entity)) {
            return true;
        }
        if (!on || !moves(WarpFrame.now())) {
            return false;
        }
        Optional<WarpHull> hull = hull(Minecraft.getInstance());
        if (hull.isEmpty()) {
            return false;
        }
        double[] d = hull.get().at(new Vec3(entity.getX(), entity.getY(), entity.getZ()), 0, 0, 0);
        double reach = hull.get().length() * 0.75;
        return d[0] * d[0] + d[1] * d[1] + d[2] * d[2] < reach * reach;
    }

    /** Keeps account of the viewer's own break-in, view open or not: it may be opened long after she is through. */
    private static void helm() {
        if (WarpClient.visuals().current().state() != Warp.State.TRANSIT) {
            WarpChaseClient.helmFree().clear();
        }
    }

    /**
     * The keys, small at the foot of the picture, for as long as it takes to read them; and, once she has broken into
     * another's bubble and flies again, that she does, because this view holds the flight keys.
     */
    static void hint(GuiGraphics graphics, Minecraft client, int width, int height) {
        TractorCamera.overlay(graphics, previous, next, toggle);
        long now = System.nanoTime();
        if (on && WarpHelmPrompt.shown(WarpChaseClient.helmFree().since(), since, now)) {
            graphics.drawCenteredString(client.font, Component.translatable("voidcraft.warp_camera.fly",
                    Gamepad.binding(Action.BACK, toggle)), width / 2, height - 24, 0xFF7FE7FF);
            return;
        }
        if (!on || System.nanoTime() - since > 8_000_000_000L) {
            return;
        }
        Component text = Component.translatable("voidcraft.warp_camera.hint",
                Gamepad.binding(Action.PREVIOUS, previous), Gamepad.binding(Action.NEXT, next),
                Gamepad.binding(Action.BACK, toggle));
        graphics.drawCenteredString(client.font, text, width / 2, height - 24, 0xFFD8E8F0);
    }
}
