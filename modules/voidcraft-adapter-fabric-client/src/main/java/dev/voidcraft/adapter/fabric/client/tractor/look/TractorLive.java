package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Angle;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderTargets;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * The tractor movie as a small live picture on a console: the same shots, cut the same way, drawn through the
 * viewscreens' own pass within its budget. It is this player's alone and changes nothing aboard.
 */
public final class TractorLive {

    /** How long after the console last asked for it the picture is still drawn, seconds. */
    private static final double ASKED = 0.5;
    /** The viewscreen pass cannot show what this client has not loaded. */
    private static final double LOADED = 0.75;

    private static final TractorFilm FILM = new TractorFilm();
    private static double asked = Double.NEGATIVE_INFINITY;
    private static long wantedSource;
    private static long wantedTarget;
    private static int width;
    private static int height;
    private static boolean shows;

    private TractorLive() {
    }

    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> submit(context.world()));
    }

    private static double seconds() {
        return System.nanoTime() / 1e9;
    }

    /** What the server says has happened to a beam, of the two ships the console asked for. */
    static void beat(TractorReel.Beat beat, long source, ModelPoint lead, long target) {
        if (asked != Double.NEGATIVE_INFINITY && source == wantedSource && target == wantedTarget) {
            if (!FILM.about(source, target)) {
                begin();
            }
            FILM.beat(beat, source, lead, target, seconds());
        }
    }

    /** Another beam's film starts, and the picture of the last one is not shown for it. */
    private static void begin() {
        FILM.restart();
        FILM.rewind();
        shows = false;
        ViewscreenRenderer.clearSeatView();
    }

    /** @return what it is a film of */
    static TractorFilm film() {
        return FILM;
    }

    /**
     * Asks for the picture, once a frame for as long as it is wanted.
     *
     * @param source the ship whose emitters these are
     * @param target the ship they hold
     * @param guiWidth how wide it is shown, GUI pixels
     * @param guiHeight how high
     * @return whether there is one to draw
     */
    public static boolean ask(long source, long target, int guiWidth, int guiHeight) {
        asked = seconds();
        wantedSource = source;
        wantedTarget = target;
        if (!FILM.about(source, target)) {
            TractorCameraKeeper.Pair pair = TractorCameraKeeper.pair(TractorLook.lives(), source, target);
            if (pair == null) {
                return false;
            }
            begin();
            FILM.follow(pair);
        }
        width = guiWidth;
        height = guiHeight;
        return shows && ViewscreenRenderer.seatPicture().isPresent();
    }

    /** Draws the last picture taken, at a place on the screen in the pose the graphics have. */
    public static void draw(GuiGraphics graphics, int x, int y, int wide, int high) {
        Optional<ViewscreenRenderTargets.Picture> picture = ViewscreenRenderer.seatPicture();
        if (shows && picture.isPresent()) {
            ViewscreenRenderer.drawPicture(graphics, x, y, wide, high, picture.get());
        }
    }

    /** The console was left: the slot is given back. */
    public static void leave() {
        if (asked != Double.NEGATIVE_INFINITY) {
            asked = Double.NEGATIVE_INFINITY;
            shows = false;
            ViewscreenRenderer.clearSeatView();
        }
    }

    /** Places the camera inside the world render, where the viewscreen pass takes its requests (ADR-0083). */
    private static void submit(ClientLevel level) {
        if (RenderPass.secondary() || asked == Double.NEGATIVE_INFINITY) {
            return;
        }
        double now = seconds();
        Minecraft client = Minecraft.getInstance();
        if (now - asked > ASKED || client.player == null) {
            leave();
            return;
        }
        if (!FILM.about(wantedSource, wantedTarget) || FILM.hidden()) {
            if (shows) {
                shows = false;
                ViewscreenRenderer.clearSeatView();
            }
            return;
        }
        double limit = client.options.getEffectiveRenderDistance() * 16.0 * LOADED;
        Vec3 here = client.player.position();
        Predicate<TractorShots.View> loaded = view -> here.distanceToSqr(view.eye().x, view.eye().y, view.eye().z)
                < limit * limit;
        Optional<TractorShots.View> view = FILM.frame(level, TractorLook.lives(), now, Angle.FILM,
                AccessibilityHolder.get().motionReduced(), loaded);
        shows = view.filter(loaded).isPresent();
        if (shows) {
            ViewscreenRenderer.submitSeatView(pose(view.get()), width, height, view.get().fov());
        } else {
            ViewscreenRenderer.clearSeatView();
        }
    }

    /** @return the shot's camera as the viewscreens' cameras are given, its top leaning to its right */
    static ViewscreenPose pose(TractorShots.View view) {
        Vector3d ahead = new Vector3d(view.at()).sub(view.eye()).normalize();
        Vector3d right = new Vector3d(ahead).cross(0.0, 1.0, 0.0);
        right = right.lengthSquared() < 1e-12 ? new Vector3d(1.0, 0.0, 0.0) : right.normalize();
        Vector3d up = new Vector3d(right).cross(ahead).normalize();
        up.mul(Math.cos(view.roll())).fma(Math.sin(view.roll()), right).normalize();
        return new ViewscreenPose(new WorldPoint(view.eye().x, view.eye().y, view.eye().z),
                new WorldVector(ahead.x, ahead.y, ahead.z), new WorldVector(up.x, up.y, up.z));
    }
}
