package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The emitters of the view being drawn. The game's own pass over block entities says which are there and where, aboard
 * ships too; their metal is drawn once that pass is over, and their light with the beams'. Render thread only.
 */
final class EmitterViews {

    /** Seconds between two looks at the room round an emitter. */
    private static final double LOOKS_AGAIN = 2.0;
    /** Seconds after which one that is no longer drawn is forgotten. */
    private static final double FORGOTTEN = 5.0;

    private static final Map<BlockPos, Kept> KEPT = new HashMap<>();
    private static final List<Seen> SEEN = new ArrayList<>();
    private static List<EmitterPainter.Drawn> drawn = List.of();
    private static final Map<BlockPos, Kept> PLACED = new HashMap<>();

    /** What is remembered of an emitter from frame to frame. */
    private static final class Kept {
        private final EmitterMotion motion = new EmitterMotion();
        private EmitterRoom.Place place;
        private double looked = Double.NEGATIVE_INFINITY;
        private double seen;
        private Matrix4f stand;
        private GravitonPose pose;
    }

    private record Seen(Kept kept, Matrix4f pose, GravitonPose.State state, int light) {
    }

    /**
     * Where a beam leaves an emitter.
     *
     * @param core the middle of its core, metres from the camera
     * @param radius how far from there the beam begins, metres
     * @param width how wide the emitter is, blocks
     */
    record Root(Vector3d core, double radius, double width) {
    }

    private EmitterViews() {
    }

    /** Another world: none of its emitters is one of the last one's, wherever it stands. */
    static void clear() {
        KEPT.clear();
        SEEN.clear();
        PLACED.clear();
        drawn = List.of();
    }

    /** A view begins. */
    static void begin(double seconds) {
        SEEN.clear();
        PLACED.clear();
        drawn = List.of();
        KEPT.values().removeIf(kept -> seconds - kept.seen > FORGOTTEN || seconds < kept.seen - 1.0);
    }

    /** The game draws the block entity of an emitter. */
    static void see(Level level, BlockPos at, Direction facing, int grade, EmitterMotion.Told told, PoseStack poses,
            double seconds, boolean calm) {
        Kept kept = KEPT.computeIfAbsent(at.immutable(), any -> new Kept());
        kept.seen = seconds;
        if (Math.abs(seconds - kept.looked) > LOOKS_AGAIN) {
            kept.looked = seconds;
            kept.place = EmitterRoom.place(grade, hull(level, at, facing));
        }
        GravitonPose.State state = kept.motion.at(told, seconds);
        state = calm ? EmitterMotion.calm(state) : state;
        kept.pose = GravitonPose.of(state, seconds, kept.motion.turned());
        // The block itself is solid: the light is what falls on the side it faces.
        SEEN.add(new Seen(kept, new Matrix4f(poses.last().pose()).mul(EmitterRoom.stand(facing.getStepX(),
                facing.getStepY(), facing.getStepZ(), kept.place)), state, LevelRenderer.getLightColor(level,
                at.relative(facing))));
        PLACED.put(at.immutable(), kept);
    }

    /** The pass over block entities is over: draws their metal. */
    static void metal(Matrix4f camera, double seconds, boolean calm, Vector3f sun, float day) {
        if (SEEN.isEmpty()) {
            return;
        }
        Matrix4f away = new Matrix4f(camera).invert();
        List<EmitterPainter.Drawn> all = new ArrayList<>(SEEN.size());
        for (Seen seen : SEEN) {
            Kept kept = seen.kept();
            kept.stand = new Matrix4f(away).mul(seen.pose());
            double far = kept.stand.getTranslation(new Vector3f()).length();
            all.add(new EmitterPainter.Drawn(kept.stand, EmitterRoom.level(far, kept.place.width()), kept.pose,
                    calm ? List.of() : EmitterSparks.of(kept.pose, seen.state(), seconds),
                    seen.light() >> 4 & 15, seen.light() >> 20 & 15));
        }
        drawn = all;
        EmitterPainter.metal(camera, all, sun, day);
    }

    /** Those whose metal was drawn in this view. */
    static List<EmitterPainter.Drawn> drawn() {
        return drawn;
    }

    /** Where the beam of the emitter at this block leaves it, when it is drawn in this view. */
    static Optional<Root> root(BlockPos at) {
        Kept kept = PLACED.get(at);
        if (kept == null || kept.stand == null || drawn.isEmpty()) {
            return Optional.empty();
        }
        Vector3f core = kept.stand.transformPosition(new Vector3f((float) kept.pose.core().x,
                (float) kept.pose.core().y, (float) kept.pose.core().z));
        return Optional.of(new Root(new Vector3d(core), (kept.pose.radius() + 0.02) * kept.place.width(),
                kept.place.width()));
    }

    static EmitterMotion.Told cold() {
        return new EmitterMotion.Told(TractorEmitterPhase.COLD, 1.0, false, 0.0, 0.0);
    }

    private static EmitterRoom.Hull hull(BlockGetter level, BlockPos at, Direction facing) {
        Direction across = facing.getAxis() == Direction.Axis.X ? Direction.UP : Direction.EAST;
        Direction along = facing.getAxis() == Direction.Axis.Z ? Direction.UP : Direction.SOUTH;
        return (i, j, up) -> {
            BlockPos there = at.relative(across, i).relative(along, j).relative(facing, up);
            return !level.getBlockState(there).getCollisionShape(level, there).isEmpty();
        };
    }
}
