package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Pair;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Angle;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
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

    private static final TractorFilm FILM = new TractorFilm();
    private static Angle angle = Angle.FILM;
    private static double opened;
    private static int health;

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
        TractorLive.beat(beat, source, lead, target);
        double now = seconds();
        boolean same = FILM.about(source, target);
        if (on() && !same) {
            return;
        }
        if (!on()) {
            Optional<Long> aboard = aboard();
            if (aboard.isEmpty() || aboard.get() != source && aboard.get() != target) {
                return;
            }
            if (!same || now - FILM.told() > FRESH) {
                FILM.restart();
            }
        }
        FILM.beat(beat, source, lead, target, now);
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
                VsClientShipTransforms.renderShipToWorld(client.level, life.source())
                        .map(ship -> TractorFilm.world(ship, life.sample().emitter()).distance(eye.x, eye.y, eye.z))
                        .orElse(Double.POSITIVE_INFINITY));
        boolean fresh = FILM.track() != null && now - FILM.told() < FRESH;
        if (pair.isEmpty() && !fresh) {
            return false;
        }
        if (pair.isPresent()) {
            BeamLives.Life lead = pair.get().lead();
            if (!fresh || !FILM.about(lead.source(), lead.sample().targetId())) {
                FILM.restart();
            }
            FILM.follow(pair.get());
        }
        if (!FILM.there(client.level)) {
            return false;
        }
        KEEPER.open(now);
        WarpInputGate.viewChanged(true);
        opened = now;
        health = (int) Math.ceil(player.getHealth());
        FILM.rewind();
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
        FILM.recut();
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
        Pair pair = TractorCameraKeeper.pair(TractorLook.lives(), FILM.track().source(),
                FILM.track().target());
        Optional<TractorCameraKeeper.Close> why = KEEPER.tick(now, warp, hearts < health || !client.player.isAlive(),
                pair != null || now - FILM.told() < 1.0, FILM.there(client.level));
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
        return FILM.frame(level, TractorLook.lives(), seconds(), angle, AccessibilityHolder.get().motionReduced())
                .map(TractorCamera::pose);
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
        return KEEPER.isOpen() && FILM.last() != null ? FILM.last().fov() : own;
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
