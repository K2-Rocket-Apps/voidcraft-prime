package dev.voidcraft.adapter.fabric.client.fighter;

import dev.voidcraft.adapter.fabric.client.fighter.FighterKeys.Key;
import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatNetworking;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.fighter.FighterNetworking;
import dev.voidcraft.contract.fighter.FighterCodec;
import dev.voidcraft.contract.fighter.FighterControls;
import dev.voidcraft.contract.fighter.FighterScene;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterGuns;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.network.FriendlyByteBuf;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The pilot's own half of the fighter: reads the controls every drawn frame, turns the nose at once by the same law
 * the server flies her by, and draws everything at one moment of the server's time.
 *
 * <p><b>Why aiming is exact.</b> The mouse turns the aim, and the camera is the aim: there is nothing between the hand
 * and the crosshair. The hull follows it by {@link FighterCraft} on this client, without waiting for the server.
 *
 * <p><b>Why hits are honest.</b> Hull, drones and shots are all drawn at {@link #clock()}, a little behind the newest
 * tick told. Every shot carries that time, and the server tests it against where the drones were then.
 */
public final class FighterPilot {

    /** How far behind the newest tick the world is drawn, ticks: enough to ride out an uneven network. */
    private static final double BEHIND = 1.6;
    private static final int KEPT = 30;
    /** One unit of Minecraft's own turning, degrees. */
    private static final double MOUSE_UNIT = 0.15;
    private static final double STAND_SECONDS = 0.5;
    /** The share of a mark's movement a stick's aim is carried along, and how near the aim has to be, radians. */
    private static final double STICK_HELP = 0.6;
    private static final double STICK_HELP_WITHIN = Math.toRadians(9);
    /** How long the controls are shown before they fold away; H shows them again. */
    private static final double HELP_SECONDS = 12;

    private static final List<FighterScene> SCENES = new ArrayList<>();
    private static FighterCraft craft;
    private static final FighterGuns GUNS = new FighterGuns(1);
    private static FighterStyle style = FighterStyle.ARCADE;
    private static Rotation aim = Rotation.IDENTITY;
    private static double lever = 0.6;
    private static boolean assist = true;
    private static FighterInput input = FighterInput.stop(Rotation.IDENTITY);
    private static FighterActivity wanted;
    private static long heardAt;
    private static double clock;
    private static double early;
    private static WorldPoint at = new WorldPoint(0, 0, 0);
    private static long lastFrame;
    private static double mouseYaw;
    private static double mousePitch;
    private static double lookYaw;
    private static double lookPitch;
    private static boolean flipAsked;
    private static double standing;
    private static WorldVector markWas;
    private static boolean help = true;
    private static double flown;
    private static ModelVector seatEye;
    private static Vector3d pivot;
    private static boolean wasActive;
    private static double padX;
    private static double padY;
    private static double padThrottle;
    private static double padStrafe;
    private static int padButtons;
    private static int padWas;
    private static double padFire;
    private static double padBrake;

    private FighterPilot() {
    }

    /** Registers the keys, the channel and the displays, once. */
    public static void registerAll() {
        FighterKeys.register();
        ClientPlayNetworking.registerGlobalReceiver(FighterNetworking.SCENE, (client, handler, buf, sender) -> {
            Optional<FighterScene> scene;
            try {
                scene = buf.isReadable() ? Optional.of(FighterCodec.scene(buf.readByteArray(
                        FighterCodec.MAX_SCENE_BYTES))) : Optional.empty();
            } catch (RuntimeException malformed) {
                return;
            }
            // When it came, not when the game gets to it: a slow frame must not look like a slow network.
            double came = System.nanoTime() / 5e7;
            client.execute(() -> scene.ifPresentOrElse(s -> heard(s, came), FighterPilot::stop));
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
        FighterSky.registerAll();
        FighterHud.registerAll();
    }

    /** @return whether this player is flying a fighter now */
    public static boolean active() {
        return craft != null && !SCENES.isEmpty() && SeatClientState.ridesSeat();
    }

    private static void stop() {
        if (craft != null) {
            ClientShips.engine().releasePose();
            FighterSounds.stop();
            FighterSky.clear();
        }
        craft = null;
        SCENES.clear();
        seatEye = null;
        pivot = null;
    }

    private static void heard(FighterScene scene, double now) {
        if (craft == null) {
            style = scene.style();
            assist = true;
            craft = new FighterCraft(style.tuning(), scene.attitude());
            aim = scene.attitude();
            at = scene.at();
            clock = scene.tick() - BEHIND;
            early = now - scene.tick();
            lever = 0.6;
            flown = 0;
            help = true;
            lastFrame = 0;
            SCENES.clear();
        }
        if (!SCENES.isEmpty() && scene.tick() <= newest().tick()) {
            return;
        }
        double measured = now - scene.tick();
        early = Math.abs(measured - early) > 8 ? measured : early + (measured - early) * 0.06;
        heardAt = System.nanoTime();
        SCENES.add(scene);
        if (SCENES.size() > KEPT) {
            SCENES.remove(0);
        }
        // Her speed and boost are the server's; the client's own copy only runs ahead of them.
        WorldVector off = scene.velocity().minus(craft.velocity());
        craft.velocity(off.length() > 45 ? scene.velocity() : craft.velocity().plus(off.scaled(0.1)));
        double energyOff = scene.energy() - craft.energy();
        craft.energy(Math.abs(energyOff) > 15 ? scene.energy() : craft.energy() + energyOff * 0.1,
                Math.abs(energyOff) > 15 ? scene.locked() : craft.locked());
        if (Math.abs(scene.heat() - GUNS.heat()) > 25) {
            GUNS.set(scene.heat(), scene.jammed());
        }
    }

    static FighterScene newest() {
        return SCENES.get(SCENES.size() - 1);
    }

    static FighterCraft craft() {
        return craft;
    }

    static FighterGuns guns() {
        return GUNS;
    }

    static FighterStyle style() {
        return style;
    }

    static boolean assist() {
        return assist;
    }

    static double lever() {
        return lever;
    }

    static FighterInput input() {
        return input;
    }

    static boolean help() {
        return help;
    }

    /** @return seconds since she was taken over */
    static double flown() {
        return flown;
    }

    /** @return the moment of the server's time that is drawn, in ticks */
    static double clock() {
        return clock;
    }

    /** @return where her centre of mass is drawn */
    static WorldPoint at() {
        return at;
    }

    /** @return the way the crosshair points, free look left out */
    static Rotation aim() {
        return aim;
    }

    /** @return the way the camera points */
    static Rotation view() {
        return lookYaw == 0 && lookPitch == 0 ? aim
                : FighterMath.turned(FighterMath.turned(aim, 0, lookYaw, 0), lookPitch, 0, 0);
    }

    /** @return the pilot's eye in her own axes from her centre of mass */
    static ModelVector seatEye() {
        if (seatEye == null && pivot != null) {
            SeatClientState.chair().ifPresent(chair -> seatEye = new ModelVector(chair.getX() + 0.5 - pivot.x,
                    chair.getY() + 1.45 - pivot.y, chair.getZ() + 0.5 - pivot.z));
        }
        return seatEye == null ? new ModelVector(0, 1, 6) : seatEye;
    }

    /** The mouse, in Minecraft's own turning units. @return whether it was taken */
    public static boolean mouseTurn(net.minecraft.world.entity.Entity entity, double yaw, double pitch) {
        if (!active() || entity != Minecraft.getInstance().player) {
            return false;
        }
        mouseYaw += yaw * MOUSE_UNIT;
        mousePitch += pitch * MOUSE_UNIT;
        return true;
    }

    /** One wheel step sets the throttle. @return whether it was taken */
    public static boolean scrolled(double steps) {
        if (!active()) {
            return false;
        }
        lever = FighterMath.clamp(lever + steps * 0.1, 0, 1);
        return true;
    }

    /** The pad's sticks, triggers (0 to 1) and buttons for this frame. */
    public static void pad(double lx, double ly, double rx, double ry, double lt, double rt, int buttons) {
        padStrafe = -lx;
        padThrottle = -ly;
        padX = rx;
        padY = ry;
        padBrake = lt;
        padFire = rt;
        padButtons = buttons;
    }

    private static boolean padDown(int button) {
        return (padButtons & 1 << button) != 0;
    }

    private static boolean padPressed(int button) {
        return padDown(button) && (padWas & 1 << button) == 0;
    }

    /** What the ordinary game must not act on while she is flown. */
    public static void takeKeys(Minecraft client) {
        if (!active() || client.screen != null) {
            return;
        }
        Options o = client.options;
        for (KeyMapping key : o.keyHotbarSlots) {
            drain(key);
        }
        for (KeyMapping key : new KeyMapping[] {o.keyDrop, o.keyInventory, o.keySwapOffhand, o.keyPickItem, o.keyAttack,
            o.keyUse, o.keyTogglePerspective}) {
            drain(key);
        }
        FighterKeys.keepFromOthers(o.keyMappings);
    }

    static void drain(KeyMapping key) {
        while (key.consumeClick()) {
            // Taken, and nothing done with it.
        }
    }

    /** One drawn frame, after the mouse was read and before anything is drawn. */
    public static void frame() {
        boolean now = active();
        if (wasActive && !now && craft != null) {
            stop();
        }
        wasActive = now;
        if (!now) {
            return;
        }
        long nanos = System.nanoTime();
        double passed = lastFrame == 0 ? 0 : Math.min(1, (nanos - lastFrame) / 1e9);
        double dt = Math.min(0.1, passed);
        lastFrame = nanos;
        boolean early = flown < HELP_SECONDS;
        flown += dt;
        if (early && flown >= HELP_SECONDS) {
            help = false;
        }
        if (nanos - heardAt > 3_000_000_000L) {
            stop();
            return;
        }
        controls(dt);
        craft.tuning(style.tuning());
        craft.fly(input, dt);
        time(nanos, passed);
        holdHull();
        FighterView.frame(dt);
        FighterSky.frame(dt);
        FighterSounds.frame(dt);
    }

    private static void controls(double dt) {
        for (Key key : new Key[] {Key.ARCADE, Key.SIM_LITE, Key.DOGFIGHT}) {
            if (FighterKeys.pressed(key)) {
                choose(FighterStyle.fromId(key.ordinal() - Key.ARCADE.ordinal() + 1));
            }
        }
        if (padPressed(14)) {
            choose(FighterStyle.fromId(style.id() == 1 ? 3 : style.id() - 1));
        }
        if (padPressed(12)) {
            choose(FighterStyle.fromId(style.id() == 3 ? 1 : style.id() + 1));
        }
        if (FighterKeys.pressed(Key.CAMERA) || padPressed(3)) {
            FighterView.next();
        }
        if (FighterKeys.pressed(Key.HELP) || padPressed(7)) {
            help = !help;
        }
        if (FighterKeys.pressed(Key.ACTIVITY) || padPressed(13)) {
            wanted = (wanted == null ? newest().activity() : wanted).next();
        }
        if (FighterKeys.pressed(Key.ASSIST) || padPressed(2)) {
            assist = !assist || !style.assistCanBeOff();
        }
        flipAsked |= FighterKeys.pressed(Key.FLIP) || padPressed(1);
        standing = FighterKeys.down(Key.STAND) || padDown(6) ? standing + dt : 0;
        if (standing > STAND_SECONDS) {
            standing = -10;
            SeatNetworking.send(new SeatCommand.Stand());
        }

        double yaw = -Math.toRadians(mouseYaw);
        double pitch = Math.toRadians(mousePitch);
        mouseYaw = 0;
        mousePitch = 0;
        double friction = FighterHud.overTarget() ? 0.5 : 1;
        double rate = Math.toRadians(style.tuning().turn() * 0.95) * friction;
        yaw -= curved(padX) * rate * dt;
        pitch += curved(padY) * rate * dt;
        ModelVector help = steadied();
        yaw += help.x() * STICK_HELP;
        pitch += help.y() * STICK_HELP;
        if (FighterKeys.down(Key.LOOK) || padDown(10)) {
            lookYaw = FighterMath.clamp(lookYaw + yaw, -Math.PI, Math.PI);
            lookPitch = FighterMath.clamp(lookPitch + pitch, -1.3, 1.3);
            yaw = 0;
            pitch = 0;
        } else {
            double back = Math.exp(-10 * dt);
            lookYaw = Math.abs(lookYaw) < 0.002 ? 0 : lookYaw * back;
            lookPitch = Math.abs(lookPitch) < 0.002 ? 0 : lookPitch * back;
        }
        double roll = axis(Key.ROLL_RIGHT, Key.ROLL_LEFT) + (padDown(5) ? 1 : 0) - (padDown(4) ? 1 : 0);
        aim = FighterMath.turned(aim, pitch, yaw, FighterMath.clamp(roll, -1, 1) * Math.toRadians(130) * dt);
        if (roll == 0 && style.tuning().level() > 0) {
            level(dt);
        }
        if (flipAsked && craft.canFlip()) {
            // The far side of the sky, over the pilot's left shoulder: the camera goes there at once with the nose.
            aim = FighterMath.turned(aim, 0, Math.PI, 0);
        }
        double cone = craft.flipping() || flipAsked ? Math.PI : Math.toRadians(style.tuning().lead());
        aim = FighterMath.withinCone(aim, craft.attitude(), cone);

        boolean brake = FighterKeys.down(Key.BRAKE) || padBrake > 0.5 && style != FighterStyle.DOGFIGHT;
        boolean drift = FighterKeys.down(Key.DRIFT) || padBrake > 0.5 && style == FighterStyle.DOGFIGHT;
        double push = FighterMath.clamp(axis(Key.FASTER, Key.SLOWER) + curved(padThrottle), -1, 1);
        if (!style.assistCanBeOff()) {
            assist = true;
        }
        if (style.lever()) {
            if (assist) {
                lever = FighterMath.clamp(lever + push * 1.1 * dt, 0, 1);
            }
        } else {
            double rest = style.tuning().cruise() / style.tuning().max();
            lever = push >= 0 ? rest + (1 - rest) * push : rest + (rest - 0.12) * push;
        }
        input = new FighterInput(aim, lever, push,
                FighterMath.clamp(axis(Key.LEFT, Key.RIGHT) + curved(padStrafe), -1, 1),
                FighterMath.clamp(axis(Key.UP, Key.DOWN) + (padDown(9) ? 1 : 0), -1, 1),
                FighterKeys.down(Key.BOOST) || padDown(0), brake, drift, assist, flipAsked);
        flipAsked &= craft.canFlip() && !craft.flipping();
        padWas = padButtons;
    }

    /**
     * While a stick, never the mouse, turns the aim and it is near the mark to shoot at, the aim is carried part of the
     * way the mark moves. The pilot still has to find it, close the rest and choose when to fire.
     *
     * @return how far the mark moved across the aim since the last frame: to port and up, radians
     */
    private static ModelVector steadied() {
        Optional<WorldPoint> mark = FighterHud.mark();
        WorldVector way = mark.map(m -> FighterMath.unit(m.minus(FighterView.eye()))).orElse(null);
        WorldVector was = markWas;
        markWas = way;
        if (way == null || was == null || curved(padX) == 0 && curved(padY) == 0
                || FighterMath.angle(way, aim.rotate(FighterMath.NOSE)) > STICK_HELP_WITHIN
                || FighterMath.angle(way, was) > STICK_HELP_WITHIN) {
            return ModelVector.ZERO;
        }
        return aim.unrotate(way.minus(was));
    }

    private static void choose(FighterStyle next) {
        if (next != style) {
            style = next;
            assist = true;
            lever = Math.max(lever, 0.5);
            FighterHud.say(next.label());
        }
    }

    /** Turns the horizon level a little, and not at all while she points nearly straight up or down. */
    private static void level(double dt) {
        WorldVector nose = aim.rotate(FighterMath.NOSE);
        WorldVector left = aim.rotate(FighterMath.LEFT);
        WorldVector up = aim.rotate(FighterMath.UP);
        double flat = Math.hypot(nose.x(), nose.z());
        if (flat < 0.2) {
            return;
        }
        // +roll lowers the right side, which lifts the left.
        double tilt = Math.atan2(-left.y(), up.y());
        aim = FighterMath.turned(aim, 0, 0, tilt * (1 - Math.exp(-style.tuning().level() * flat * dt)));
    }

    private static double axis(Key plus, Key minus) {
        return (FighterKeys.down(plus) ? 1 : 0) - (FighterKeys.down(minus) ? 1 : 0);
    }

    /** A stick is gentle round its middle and full at its edge. */
    private static double curved(double value) {
        double dead = Math.abs(value) < 0.08 ? 0 : (Math.abs(value) - 0.08) / 0.92;
        return Math.copySign(dead * dead * 0.7 + dead * 0.3, value);
    }

    /** Moves the drawn moment on smoothly, and her drawn place with it. */
    private static void time(long nanos, double dt) {
        double target = Math.min(nanos / 5e7 - early - BEHIND, newest().tick() + 1.0);
        double before = clock;
        clock = Math.abs(target - clock) > 6 ? target
                : Math.max(clock, clock + dt * 20 + FighterMath.clamp((target - clock) * 3 * dt, -dt * 12, dt * 20));
        FighterScene a = before(clock);
        WorldPoint told = a.at().plus(a.velocity().scaled((clock - a.tick()) * 0.05));
        FighterScene b = after(clock);
        if (b != null) {
            double share = (clock - a.tick()) / (b.tick() - a.tick());
            told = a.at().plus(b.at().minus(a.at()).scaled(share));
        }
        // What the server measured moves in whole physics steps; her drawn place moves by her speed and is only
        // drawn toward it.
        WorldPoint moved = at.plus(a.velocity().scaled((clock - before) * 0.05));
        WorldVector off = told.minus(moved);
        at = off.length() > 30 ? told : moved.plus(off.scaled(1 - Math.exp(-5 * dt)));
        for (FighterScene scene : SCENES) {
            if (scene.tick() > before && scene.tick() <= clock) {
                scene.events().forEach(event -> happened(scene, event));
            }
        }
    }

    /** @return the newest scene no later than a moment */
    static FighterScene before(double moment) {
        for (int i = SCENES.size() - 1; i > 0; i--) {
            if (SCENES.get(i).tick() <= moment) {
                return SCENES.get(i);
            }
        }
        return SCENES.get(0);
    }

    /** @return the scene that follows {@link #before}; null when none was told yet */
    static FighterScene after(double moment) {
        long from = before(moment).tick();
        for (FighterScene scene : SCENES) {
            if (scene.tick() > from) {
                return scene;
            }
        }
        return null;
    }

    private static void happened(FighterScene scene, FighterEvent event) {
        FighterSky.happened(scene, event);
        FighterHud.happened(scene, event);
        FighterSounds.happened(event);
        if (event.kind() == FighterEvent.Kind.STRUCK || event.kind() == FighterEvent.Kind.DOWN) {
            FighterView.shake(event.kind() == FighterEvent.Kind.DOWN ? 1.5 : 0.6);
        }
    }

    private static void holdHull() {
        Minecraft client = Minecraft.getInstance();
        SeatClientState.chair().flatMap(chair -> ClientShips.engine().shipOwningPlacedBlock(client.level, chair))
                .ifPresent(id -> ClientShips.engine().holdPose(client.level, id, FighterPilot::pose));
    }

    private static boolean pose(Vector3dc centreOfMass, Vector3d position, Quaterniond rotation) {
        pivot = new Vector3d(centreOfMass);
        if (!active()) {
            return false;
        }
        position.set(at.x(), at.y(), at.z());
        Rotation r = craft.attitude();
        rotation.set(r.x(), r.y(), r.z(), r.w());
        return true;
    }

    /** One client tick: the guns, and what the server is told. */
    private static void tick() {
        if (!active()) {
            return;
        }
        GUNS.cool();
        boolean trigger = FighterKeys.down(Key.FIRE) || padFire > 0.4;
        Optional<WorldVector> shot = Optional.empty();
        if (trigger && GUNS.fire()) {
            WorldVector way = FighterSky.shoot();
            shot = Optional.of(way);
            FighterSounds.shot();
            FighterView.shake(0.06);
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(FighterCodec.encode(new FighterControls(style, Optional.ofNullable(wanted), input, clock,
                shot)));
        wanted = null;
        ClientPlayNetworking.send(FighterNetworking.CONTROLS, buf);
    }

    static boolean padInUse() {
        return Gamepad.active();
    }
}
