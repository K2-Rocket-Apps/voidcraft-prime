package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Pair;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Angle;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The tractor movie on the Warp camera's own key, when there is no warp to watch: the films' shots of the beam that
 * holds the viewer's ship, or that she holds another by. It only watches; nothing here changes what a beam does.
 */
public final class TractorCamera {

    private static final TractorCameraKeeper KEEPER = new TractorCameraKeeper();
    private static final double HINTS = 8.0;
    /** How long what a server said is still worth opening the movie for, seconds. */
    private static final double FRESH = 10.0;

    private static TractorReel reel = new TractorReel(true);
    private static Angle angle = Angle.FILM;
    private static Track track;
    private static double told = Double.NEGATIVE_INFINITY;
    private static double opened;
    private static int health;
    private static Shot shot;
    private static Side side = Side.FILM;
    private static TractorShots.View last;

    /** Where a shot is taken from: the films' side, the other one, or higher up when a hull is in both ways. */
    enum Side {
        FILM, OTHER, HIGHER
    }

    /**
     * Two ships and what is between them, on their own blocks, so that they can be found again in every frame.
     *
     * @param source the ship whose emitters these are
     * @param lead the emitter
     * @param second the second one
     * @param target the held ship
     * @param grip where she is held, nothing while it still charges
     */
    private record Track(long source, ModelPoint lead, @Nullable ModelPoint second, long target,
            @Nullable ModelPoint grip) {
    }

    private TractorCamera() {
    }

    private static double seconds() {
        return System.nanoTime() / 1e9;
    }

    /** @return whether the movie is on */
    public static boolean on() {
        return KEEPER.isOpen();
    }

    /**
     * What the server says has happened to a beam: the films are cut on this.
     *
     * @param beat what happened
     * @param source the ship whose emitters these are
     * @param lead the emitter it is about
     * @param target the held ship
     */
    static void beat(TractorReel.Beat beat, long source, ModelPoint lead, long target) {
        double now = seconds();
        boolean same = track != null && track.source() == source && track.target() == target;
        if (on() && !same) {
            return;
        }
        if (!on()) {
            Optional<Long> aboard = aboard();
            if (aboard.isEmpty() || aboard.get() != source && aboard.get() != target) {
                return;
            }
            if (!same || now - told > FRESH) {
                reel = new TractorReel(true);
            }
        }
        if (!same) {
            track = new Track(source, lead, null, target, null);
        }
        told = now;
        reel.beat(beat, now);
    }

    private static Optional<Long> aboard() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? Optional.empty() : VsClientShipTransforms.shipCarrying(player);
    }

    /** Opens it when there is a beam to watch. */
    public static boolean openIfWatchable() {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return false;
        }
        double now = seconds();
        Vec3 eye = player.getEyePosition();
        Optional<Pair> pair = TractorCameraKeeper.pick(TractorLook.lives(), aboard().orElse(-1L), life ->
                VsClientShipTransforms.renderShipToWorld(client.level, life.source()).map(ship -> world(ship,
                        life.sample().emitter()).distance(eye.x, eye.y, eye.z)).orElse(Double.POSITIVE_INFINITY));
        boolean fresh = track != null && now - told < FRESH;
        if (pair.isEmpty() && !fresh) {
            return false;
        }
        if (pair.isPresent()) {
            Track seen = track(pair.get());
            if (!fresh || track.source() != seen.source() || track.target() != seen.target()) {
                reel = new TractorReel(true);
            }
            track = seen;
        }
        if (scene(client.level, track).isEmpty()) {
            return false;
        }
        KEEPER.open(now);
        WarpInputGate.viewChanged(true);
        opened = now;
        health = (int) Math.ceil(player.getHealth());
        shot = null;
        last = null;
        return true;
    }

    /** Back to the viewer's own eyes. */
    public static void close() {
        if (KEEPER.isOpen()) {
            KEEPER.close();
            WarpInputGate.viewChanged(false);
        }
    }

    /** @param step 1 for the next view, -1 for the one before */
    public static void turn(int step) {
        angle = angle.next(step);
        shot = null;
    }

    /**
     * One client tick.
     *
     * @param warp whether there is a warp to watch, which always wins the key
     */
    public static void tick(boolean warp) {
        if (!KEEPER.isOpen()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            close();
            return;
        }
        double now = seconds();
        int hearts = (int) Math.ceil(client.player.getHealth());
        Pair pair = TractorCameraKeeper.pair(TractorLook.lives(), track.source(), track.target());
        Optional<TractorCameraKeeper.Close> why = KEEPER.tick(now, warp, hearts < health || !client.player.isAlive(),
                pair != null || now - told < 1.0, scene(client.level, track).isPresent());
        health = hearts;
        if (why.isPresent()) {
            WarpInputGate.viewChanged(false);
            if (why.get() == TractorCameraKeeper.Close.WARP) {
                client.player.displayClientMessage(Component.translatable("voidcraft.tractor_movie.warp")
                        .withStyle(ChatFormatting.GRAY), true);
            }
        }
    }

    /** @return this frame's camera, when the movie is on */
    public static Optional<ChaseCamera.Pose> camera() {
        ClientLevel level = Minecraft.getInstance().level;
        if (!KEEPER.isOpen() || level == null) {
            return Optional.empty();
        }
        double now = seconds();
        List<Life> lives = TractorLook.lives();
        Pair pair = TractorCameraKeeper.pair(lives, track.source(), track.target());
        track = pair == null ? track : track(pair);
        TractorReel.Now cut = reel.at(now, pair == null ? new TractorReel.Told(null, 0, 0.0) : new TractorReel.Told(
                pair.lead().sample().mode(), pair.beams(), pair.lead().strain()));
        Optional<TractorShots.Scene> ships = scene(level, track);
        if (ships.isPresent()) {
            TractorShots.Scene scene = ships.get();
            if (angle != Angle.FILM) {
                last = TractorShots.view(angle, scene);
            } else {
                if (cut.shot() != shot) {
                    shot = cut.shot();
                    side = clear(level, scene, shot);
                }
                last = view(scene, shot, side, cut.age());
            }
        }
        if (last == null) {
            // A ship is gone for a frame while the client loads her, and there is no frame before it.
            return Optional.empty();
        }
        boolean calm = AccessibilityHolder.get().motionReduced();
        double shakes = 0.0;
        for (Life life : lives) {
            if (life.source() == track.source() && life.sample().targetId() == track.target()) {
                shakes = Math.max(shakes, TractorCameraKeeper.shakes(life.age(), life.ended(), life.snapped(),
                        life.strain()));
            }
        }
        return Optional.of(pose(TractorShots.shaken(last, shakes, now % 3000.0, calm)));
    }

    static ChaseCamera.Pose pose(TractorShots.View view) {
        Vector3d way = new Vector3d(view.at()).sub(view.eye());
        return new ChaseCamera.Pose(view.eye().x, view.eye().y, view.eye().z,
                (float) Math.toDegrees(Math.atan2(-way.x, way.z)),
                (float) Math.toDegrees(-Math.atan2(way.y, Math.hypot(way.x, way.z))), way.length(),
                (float) Math.toDegrees(view.roll()));
    }

    /** @return the field of view the world is drawn with: the film's own while the movie is on */
    public static double fov(double own) {
        return KEEPER.isOpen() && last != null ? last.fov() : own;
    }

    private static TractorShots.View view(TractorShots.Scene scene, Shot shot, Side side, double age) {
        TractorShots.View view = TractorShots.view(shot, side == Side.OTHER ? scene.mirrored() : scene, age);
        return side != Side.HIGHER ? view : new TractorShots.View(new Vector3d(view.eye()).fma(
                0.6 * view.eye().distance(view.at()), scene.up()), view.at(), view.roll(), view.fov());
    }

    /** From which side nothing stands between the camera and what the shot is about, asked once as it is cut to. */
    private static Side clear(ClientLevel level, TractorShots.Scene scene, Shot shot) {
        for (Side each : Side.values()) {
            TractorShots.View start = view(scene, shot, each, 0.0);
            TractorShots.View end = view(scene, shot, each, shot.seconds());
            if (sees(level, start) && sees(level, end)) {
                return each;
            }
        }
        return Side.FILM;
    }

    /** Whether most of the way is free: what it looks at may be inside a hull itself. */
    private static boolean sees(ClientLevel level, TractorShots.View view) {
        Vec3 eye = new Vec3(view.eye().x, view.eye().y, view.eye().z);
        Vector3d most = new Vector3d(view.eye()).lerp(view.at(), 0.6);
        return level.getBlockState(BlockPos.containing(eye)).isAir()
                && level.clip(new ClipContext(eye, new Vec3(most.x, most.y, most.z), ClipContext.Block.VISUAL,
                        ClipContext.Fluid.NONE, Minecraft.getInstance().player)).getType() == HitResult.Type.MISS;
    }

    private static Track track(Pair pair) {
        Life lead = pair.lead();
        return new Track(lead.source(), lead.sample().emitter(),
                pair.second() == null ? null : pair.second().sample().emitter(), lead.sample().targetId(),
                lead.sample().attachment());
    }

    private static Vector3d world(Matrix4dc ship, ModelPoint at) {
        return ship.transformPosition(new Vector3d(at.x(), at.y(), at.z()));
    }

    /** The two ships where this frame draws them; nothing while either cannot be found. */
    private static Optional<TractorShots.Scene> scene(ClientLevel level, Track of) {
        Optional<Matrix4dc> source = VsClientShipTransforms.renderShipToWorld(level, of.source());
        Optional<Matrix4dc> target = VsClientShipTransforms.renderShipToWorld(level, of.target());
        Optional<BlockRegion> holder = VsClientShipTransforms.blockExtent(level, of.source());
        Optional<BlockRegion> held = VsClientShipTransforms.blockExtent(level, of.target());
        if (source.isEmpty() || target.isEmpty() || holder.isEmpty() || held.isEmpty()) {
            return Optional.empty();
        }
        Vector3d lead = world(source.get(), of.lead());
        Vector3d middle = target.get().transformPosition(middle(held.get()));
        Vector3d grip = of.grip() == null ? new Vector3d(middle).lerp(lead, 0.3) : world(target.get(), of.grip());
        Vector3d bow = target.get().transformDirection(along(held.get())).normalize();
        if (bow.dot(new Vector3d(middle).sub(lead)) < 0.0) {
            // The films end with her bow away from the ship that holds her.
            bow.negate();
        }
        Vector3d up = source.get().transformDirection(new Vector3d(0.0, 1.0, 0.0)).normalize();
        Vector3d ahead = source.get().transformDirection(along(holder.get())).normalize();
        double width = EmitterViews.root(BlockPos.containing(of.lead().x(), of.lead().y(), of.lead().z()))
                .map(EmitterViews.Root::width).orElse(4.0);
        return Optional.of(TractorShots.Scene.of(lead, of.second() == null ? null : world(source.get(), of.second()),
                grip, middle, length(held.get()), bow, source.get().transformPosition(middle(holder.get())),
                length(holder.get()), up, ahead, width));
    }

    private static Vector3d middle(BlockRegion of) {
        return new Vector3d(of.min().x() + of.max().x() + 1.0, of.min().y() + of.max().y() + 1.0,
                of.min().z() + of.max().z() + 1.0).mul(0.5);
    }

    /** Which way a ship is longest on her own decks. */
    static Vector3d along(BlockRegion of) {
        return of.max().x() - of.min().x() > of.max().z() - of.min().z() ? new Vector3d(1.0, 0.0, 0.0)
                : new Vector3d(0.0, 0.0, 1.0);
    }

    static double length(BlockRegion of) {
        return 1.0 + Math.max(of.max().x() - of.min().x(),
                Math.max(of.max().y() - of.min().y(), of.max().z() - of.min().z()));
    }

    /** The keys, small at the foot of the picture, for as long as it takes to read them. */
    public static void hint(GuiGraphics graphics, int width, int height, KeyMapping previous, KeyMapping next,
            KeyMapping toggle) {
        if (!KEEPER.isOpen() || seconds() - opened > HINTS) {
            return;
        }
        graphics.drawCenteredString(Minecraft.getInstance().font, Component.translatable("voidcraft.tractor_movie.hint",
                previous.getTranslatedKeyMessage(), next.getTranslatedKeyMessage(), toggle.getTranslatedKeyMessage()),
                width / 2, height - 24, 0xFFD8E8F0);
    }
}
