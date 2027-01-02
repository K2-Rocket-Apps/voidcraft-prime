package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Pair;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Angle;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * One film of one beam as it happens: what the server says is cut into the approved shots, and each frame's camera is
 * found from where the two ships are drawn. The movie on the Warp camera's key is one; a console's live picture is
 * another. It only watches.
 */
final class TractorFilm {

    private TractorReel reel = new TractorReel(true);
    private Track track;
    private double told = Double.NEGATIVE_INFINITY;
    private Shot shot;
    private Side side = Side.FILM;
    /** The fixed view this shot is taken from, or the film's own camera. */
    private Angle instead = Angle.FILM;
    private TractorShots.View last;
    private TractorReel.Now cut;
    private final TractorBreak trouble = new TractorBreak();
    private TractorReel.Told holds = new TractorReel.Told(null, 0, 0.0);
    private double metres;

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
    record Track(long source, ModelPoint lead, @Nullable ModelPoint second, long target,
            @Nullable ModelPoint grip) {
    }

    /** @return what it is about, nothing before there was anything */
    @Nullable Track track() {
        return track;
    }

    /** @return whether it is about this ship holding that one */
    boolean about(long source, long target) {
        return track != null && track.source() == source && track.target() == target;
    }

    /** @return when the server last said something of it */
    double told() {
        return told;
    }

    /** @return the camera of the last frame that had one */
    @Nullable TractorShots.View last() {
        return last;
    }

    /** @return the shot the film is at, whatever the view, and how long it has run */
    @Nullable TractorReel.Now cut() {
        return cut;
    }

    /** @return what the beams do */
    TractorReel.Told holds() {
        return holds;
    }

    /** @return how long the first beam is */
    double metres() {
        return metres;
    }

    /** @return whether this shot's words were already read */
    boolean saidBefore() {
        return reel.saidBefore();
    }

    /** @return what the movie's words say of a beam in trouble */
    TractorBreak trouble() {
        return trouble;
    }

    /** Starts over, with nothing seen yet. */
    void restart() {
        reel = new TractorReel(true);
    }

    /** The next frame begins a shot of its own. */
    void recut() {
        shot = null;
    }

    /** Forgets where the camera was. */
    void rewind() {
        shot = null;
        cut = null;
        last = null;
        trouble.rewind();
    }

    /** Something has happened to the beam between these two. */
    void beat(TractorReel.Beat beat, long source, ModelPoint lead, long target, double now) {
        if (!about(source, target)) {
            track = new Track(source, lead, null, target, null);
        }
        told = now;
        reel.beat(beat, now);
    }

    /** Watches these beams from here on. */
    void follow(Pair pair) {
        Life lead = pair.lead();
        track = new Track(lead.source(), lead.sample().emitter(),
                pair.second() == null ? null : pair.second().sample().emitter(), lead.sample().targetId(),
                lead.sample().attachment());
    }

    /** @return whether it is about a ship this player may not know of (ADR-0148) */
    boolean hidden() {
        return track != null && (ClientShips.engine().hides(track.source())
                || ClientShips.engine().hides(track.target()));
    }

    /** @return whether both ships can be found now */
    boolean there(ClientLevel level) {
        return track != null && !hidden() && scene(level, track).isPresent();
    }

    /**
     * @param lives every beam as the last frame had it
     * @param now the clock, seconds
     * @param angle the film's own cut, or one of its fixed views
     * @param calm held still and level
     * @param shows whether a camera can be shown from where it is; a shot of the film that can't be is taken from a
     *     fixed view that can, to its end
     * @return this frame's camera; the last one while a ship is gone for a frame, nothing before the first
     */
    Optional<TractorShots.View> frame(ClientLevel level, List<Life> lives, double now, Angle angle, boolean calm,
            Predicate<TractorShots.View> shows) {
        Pair pair = TractorCameraKeeper.pair(lives, track.source(), track.target());
        if (pair != null) {
            follow(pair);
        }
        holds = pair == null ? new TractorReel.Told(null, 0, 0.0)
                : new TractorReel.Told(pair.lead().sample().mode(), pair.beams(), pair.lead().strain());
        cut = reel.at(now, holds);
        trouble.frame(cut.shot(), lives, track.source(), track.target(), now);
        Optional<TractorShots.Scene> ships = scene(level, track);
        if (ships.isPresent()) {
            TractorShots.Scene scene = ships.get();
            metres = scene.lead().distance(scene.grip());
            if (angle != Angle.FILM) {
                last = TractorShots.view(angle, scene);
            } else {
                if (cut.shot() != shot) {
                    shot = cut.shot();
                    side = clear(level, scene, shot);
                    instead = Angle.FILM;
                }
                last = view(scene, shot, side, cut.age());
                if (instead == Angle.FILM && !shows.test(last)) {
                    instead = TractorShots.nearer(scene, shows);
                }
                if (instead != Angle.FILM) {
                    last = TractorShots.view(instead, scene);
                }
            }
        }
        if (last == null) {
            // A ship is gone for a frame while the client loads her, and there is no frame before it.
            return Optional.empty();
        }
        double shakes = 0.0;
        for (Life life : lives) {
            if (life.source() == track.source() && life.sample().targetId() == track.target()) {
                shakes = Math.max(shakes, TractorCameraKeeper.shakes(life.age(), life.ended(), life.snapped(),
                        life.strain()));
            }
        }
        return Optional.of(TractorShots.shaken(last, shakes, now % 3000.0, calm));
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

    static Vector3d world(Matrix4dc ship, ModelPoint at) {
        return ship.transformPosition(new Vector3d(at.x(), at.y(), at.z()));
    }

    /** The two ships where this frame draws them; nothing while either cannot be found. */
    private static Optional<TractorShots.Scene> scene(ClientLevel level, Track of) {
        Optional<Matrix4dc> source = ClientShips.engine().renderShipToWorld(level, of.source());
        Optional<Matrix4dc> target = ClientShips.engine().renderShipToWorld(level, of.target());
        Optional<BlockRegion> holder = ClientShips.engine().blockExtent(level, of.source());
        Optional<BlockRegion> held = ClientShips.engine().blockExtent(level, of.target());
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
}
