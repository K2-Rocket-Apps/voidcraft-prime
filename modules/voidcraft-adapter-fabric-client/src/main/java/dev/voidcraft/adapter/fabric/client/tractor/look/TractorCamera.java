package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState;
import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Pair;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Angle;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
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
    private static final double FRESH = TractorCameraKeeper.FRESH;
    /** How long a view's name shows after it was picked, seconds. */
    private static final double ANGLE = 1.8;
    /** How long after the movie was left it has its title again, seconds. */
    private static final double AGAIN = 30.0;

    private static final TractorFilm FILM = new TractorFilm();
    private static Angle angle = Angle.FILM;
    private static double opened;
    private static double turned = Double.NEGATIVE_INFINITY;
    private static double closed = Double.NEGATIVE_INFINITY;
    private static boolean titled;
    private static Component title = Component.empty();
    private static final TractorFilmPicker.Started STARTED = new TractorFilmPicker.Started();
    private static int health;
    /** The world it was opened in. */
    private static ClientLevel world;

    private TractorCamera() {
    }

    /** Hears which film this player starts, from the picker or in the chat. Called once at client start. */
    static void registerAll() {
        ClientSendMessageEvents.COMMAND.register(command -> STARTED.command(command, seconds()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> STARTED.forget());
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
            long aboard = aboard().orElse(-1L);
            double since = FILM.track() == null ? Double.POSITIVE_INFINITY : now - FILM.told();
            if (!TractorCameraKeeper.follows(aboard >= 0 && (aboard == source || aboard == target),
                    away(source, lead), same, since)) {
                return;
            }
            if (!same || now - FILM.told() > FRESH) {
                FILM.restart();
            }
        }
        FILM.beat(beat, source, lead, target, now);
    }

    /** How far off an emitter is, metres; not a number when its ship cannot be found. */
    private static double away(long source, ModelPoint lead) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            return Double.NaN;
        }
        Vec3 eye = client.player.getEyePosition();
        return ClientShips.engine().renderShipToWorld(client.level, source)
                .map(ship -> TractorFilm.world(ship, lead).distance(eye.x, eye.y, eye.z)).orElse(Double.NaN);
    }

    private static Optional<Long> aboard() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? Optional.empty() : ClientShips.engine().shipCarrying(player);
    }

    /**
     * Opens it when there is a beam to watch.
     *
     * @param films whether to offer the films to pick from, to who may start one, when there is none
     * @return whether the view or the list is up
     */
    public static boolean openIfWatchable(boolean films) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return false;
        }
        double now = seconds();
        Vec3 eye = player.getEyePosition();
        Optional<Pair> pair = TractorCameraKeeper.pick(TractorLook.lives(), aboard().orElse(-1L), life ->
                ClientShips.engine().renderShipToWorld(client.level, life.source())
                        .map(ship -> TractorFilm.world(ship, life.sample().emitter()).distance(eye.x, eye.y, eye.z))
                        .orElse(Double.POSITIVE_INFINITY));
        boolean fresh = FILM.track() != null && now - FILM.told() < FRESH;
        if (pair.isEmpty() && !fresh) {
            return films && TractorFilmPicker.open();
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
        world = client.level;
        titled = now - closed > AGAIN;
        title = TractorCaptions.title(STARTED.of(FILM.track().source(),
                pair.map(seen -> seen.lead().age()).orElse(0.0), now),
                pair.map(seen -> seen.lead().sample().mode()).orElse(null));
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
            closed();
        }
    }

    private static void closed() {
        closed = seconds();
        world = null;
        WarpInputGate.viewChanged(false);
    }

    /** @param step 1 for the next view, -1 for the one before */
    public static void turn(int step) {
        angle = angle.next(step);
        turned = seconds();
        FILM.recut();
    }

    /**
     * One client tick.
     *
     * @param warp whether there is a warp to watch, which always wins the key
     * @return whether it has just closed because the player was hurt
     */
    public static boolean tick(boolean warp) {
        if (!KEEPER.isOpen()) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            close();
            return false;
        }
        double now = seconds();
        int hearts = (int) Math.ceil(client.player.getHealth());
        Pair pair = TractorCameraKeeper.pair(TractorLook.lives(), FILM.track().source(),
                FILM.track().target());
        Optional<TractorCameraKeeper.Close> why = KEEPER.tick(now, warp, hearts < health || !client.player.isAlive(),
                client.level != world || FILM.hidden(), pair != null || now - FILM.told() < 1.0,
                FILM.there(client.level));
        health = hearts;
        if (why.isPresent()) {
            closed();
            if (why.get() == TractorCameraKeeper.Close.WARP) {
                client.player.displayClientMessage(Component.translatable("voidcraft.tractor_movie.warp")
                        .withStyle(ChatFormatting.GRAY), true);
            }
        }
        return why.filter(TractorCameraKeeper.Close.HURT::equals).isPresent();
    }

    /** @return this frame's camera, when the movie is on */
    public static Optional<ChaseCamera.Pose> camera() {
        ClientLevel level = Minecraft.getInstance().level;
        if (!KEEPER.isOpen() || level == null) {
            return Optional.empty();
        }
        return FILM.frame(level, TractorLook.lives(), seconds(), angle, AccessibilityHolder.get().motionReduced(),
                view -> true).map(TractorCamera::pose);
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

    /** The films' words over the picture. */
    public static void overlay(GuiGraphics graphics, KeyMapping previous, KeyMapping next, KeyMapping toggle) {
        TractorReel.Now cut = FILM.cut();
        if (!KEEPER.isOpen() || cut == null) {
            return;
        }
        double now = seconds();
        boolean calm = AccessibilityHolder.get().motionReduced();
        TractorReel.Told holds = FILM.holds();
        // What the server said of the film's emitters: their numbers and heat, the exact strain, what charges.
        TractorReadout.Readout told = readout();
        TractorMovieCard.Read read = holds.mode() == null ? null
                : new TractorMovieCard.Read(TractorCaptions.mode(holds.mode()), FILM.metres(), told.emitters(),
                        holds.strain(), told.twentieths(), FILM.trouble().lost());
        TractorMovieCard.Charge charge = told.charge().map(c -> new TractorMovieCard.Charge(c.booting()
                ? TractorCaptions.say("booting") : TractorCaptions.charging(c.quick()), c.done(), c.left()))
                .orElse(null);
        TractorMovieCard.View view = new TractorMovieCard.View(title, titled ? TractorCaptions.titleShows(now - opened,
                FILM.trouble().trouble(now)) : 0.0, TractorCaptions.of(cut.shot(), holds.beams(), FILM.metres()),
                FILM.saidBefore() ? 0.0 : TractorCaptions.shows(cut.shot(), cut.age()), read, charge,
                cut.shot() == Shot.ALARM && FILM.trouble().lost(),
                TractorCaptions.say("view." + angle.name().toLowerCase(Locale.ROOT)), fades(now - turned, ANGLE),
                Component.translatable("voidcraft.tractor_movie.hint", Gamepad.binding(Action.PREVIOUS, previous),
                        Gamepad.binding(Action.NEXT, next), Gamepad.binding(Action.BACK, toggle)),
                fades(now - opened, HINTS));
        Window window = Minecraft.getInstance().getWindow();
        TractorMovieCard.draw(TractorMovieCard.slate(graphics, Minecraft.getInstance().font, window.getGuiScale()),
                window.getWidth(), window.getHeight(), view, now % 3600.0, calm);
    }

    /** @return how far the chat goes up for the movie's caption, in the GUI's pixels; 0 when the movie is off */
    public static int chatUp() {
        Window window = Minecraft.getInstance().getWindow();
        return KEEPER.isOpen() ? TractorMovieCard.chatUp(window.getWidth(), window.getHeight(), window.getGuiScale())
                : 0;
    }

    private static TractorReadout.Readout readout() {
        TractorFilm.Track track = FILM.track();
        if (track == null) {
            return new TractorReadout.Readout(List.of(), OptionalInt.empty(), java.util.Optional.empty());
        }
        return TractorReadout.of(List.copyOf(TractorEmitterClientState.emitters().forShip(track.source())),
                track.lead(), track.second(), TractorEmitterClientState.tick(),
                Minecraft.getInstance().getFrameTime());
    }

    /** @return 1 until shortly before that long, then less, then 0 */
    private static double fades(double age, double lasts) {
        return Math.max(0.0, Math.min(1.0, (lasts - age) / 0.6));
    }
}
