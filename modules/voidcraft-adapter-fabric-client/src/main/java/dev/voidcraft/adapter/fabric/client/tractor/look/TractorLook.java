package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.space.SkyProjectionClientState;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry;
import dev.voidcraft.client.space.SunVisibility;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The tractor beams of one view as the approved film draws them. It decides nothing about a beam: which there are is
 * the store's, from the server's packets; what each looks like at its age is {@link BeamFilm}'s.
 */
public final class TractorLook {

    private static final BeamLives LIVES = new BeamLives();
    private static List<BeamLives.Life> shown = List.of();
    /** The clock wraps, so that the flow keeps its precision in a game that has run for days. */
    private static final double CLOCK = 3000.0;

    /** How wide the page's beam leaves an emitter that is one wide. */
    private static final double PER_EMITTER = 0.35;

    private TractorLook() {
    }

    /**
     * @param context the view
     * @param beams what the store holds now
     * @param seconds the clock beams live by
     * @param still no motion in the beam, for a viewer who asked for less of it
     * @param calm no shaking and no flicker
     */
    public static void draw(WorldRenderContext context, List<TractorBeamEffects.Beam> beams, double seconds,
            boolean still, boolean calm) {
        ClientLevel level = context.world();
        Vec3 eye = context.camera().getPosition();
        Vector3d camera = new Vector3d(eye.x, eye.y, eye.z);
        List<BeamPainter.Drawn> drawn = new ArrayList<>();
        List<BeamPainter.Lit> lights = new ArrayList<>();
        List<EmitterSparks.Sprite> sprites = new ArrayList<>();
        shown = LIVES.now(seconds, beams);
        for (BeamLives.Life life : shown) {
            long target = life.sample().targetId();
            if (VsShipHide.hides(life.source()) || VsShipHide.hides(target)) {
                // ADR-0148: nothing is drawn from or to a ship hidden from this player.
                continue;
            }
            Optional<Matrix4dc> source = VsClientShipTransforms.renderShipToWorld(level, life.source());
            Optional<Matrix4dc> held = VsClientShipTransforms.renderShipToWorld(level, target);
            if (source.isEmpty() || held.isEmpty()) {
                // A ship is gone for one frame while the client loads it.
                continue;
            }
            Vector3d[] ends = TractorBeamGeometry.worldEnds(source.get(), held.get(), life.sample());
            Vector3d from = ends[0].sub(camera);
            Vector3d to = ends[1].sub(camera);
            Vector3d out = new Vector3d(to).sub(from);
            double length = out.length();
            if (!Double.isFinite(length) || length < 4.0 * TractorBeamStyle.SURFACE_OFFSET_METRES) {
                continue;
            }
            // Both ends are the middles of solid blocks.
            out.mul(TractorBeamStyle.SURFACE_OFFSET_METRES / length);
            to.sub(out);
            Optional<EmitterViews.Root> root = EmitterViews.root(block(life.sample().emitter()));
            BeamFilm.Width width = BeamFilm.Width.of(root.map(EmitterViews.Root::width).orElse(4.0) / 4.0, length,
                    wide(level, target));
            if (root.isPresent() && root.get().radius() < length * 0.5) {
                // It leaves the field round the emitter's core, as wide as the page has it there.
                Vector3d core = root.get().core();
                from = new Vector3d(to).sub(core).normalize().mul(root.get().radius()).add(core);
                width = new BeamFilm.Width(Math.min(width.emitter(), PER_EMITTER * root.get().width()), width.grip());
            } else {
                from.add(out);
            }
            int seed = Math.floorMod(life.sample().emitter().hashCode() * 31 + Long.hashCode(life.source()), 16);
            for (BeamFilm.Piece piece : BeamFilm.pieces(life.sample().mode(), life.age(), life.ended(),
                    life.snapped(), life.strain())) {
                drawn.add(new BeamPainter.Drawn(from, to, width, piece, seed));
            }
            BeamSparks sparks = BeamSparks.of(from, to, width, life.sample().mode(), life.age(), life.ended(),
                    life.snapped(), life.strain(), still ? 0.0 : seconds % CLOCK, still || calm);
            sprites.addAll(sparks.sprites());
            for (BeamSparks.Shine shine : sparks.shines()) {
                BeamPainter.Hull hull = shine.grip() == null ? null
                        : VsClientShipTransforms.blockExtent(level, target).map(extent -> hull(held.get(), camera,
                                life.sample().attachment(), extent)).orElse(null);
                lights.add(new BeamPainter.Lit(shine, hull));
            }
        }
        if (drawn.isEmpty() && lights.isEmpty() && sprites.isEmpty() && EmitterViews.drawn().isEmpty()) {
            return;
        }
        float dust = switch (Minecraft.getInstance().options.particles().get()) {
            case ALL -> 1.0f;
            case DECREASED -> 0.5f;
            case MINIMAL -> 0.15f;
        };
        BeamPainter.draw(context.matrixStack().last().pose(), context.camera().getLookVector(),
                context.camera().getUpVector(), drawn, still ? 0.0f : (float) (seconds % CLOCK), still || calm, dust,
                EmitterViews.drawn(), lights, sprites);
    }

    /**
     * A ship's blocks as a shader can hold them: her yard is millions of blocks from the world's middle, so they are
     * counted from the one that is held.
     */
    static BeamPainter.Hull hull(Matrix4dc shipToWorld, Vector3d camera, ModelPoint grip, BlockRegion extent) {
        double x = Math.floor(grip.x());
        double y = Math.floor(grip.y());
        double z = Math.floor(grip.z());
        Matrix4d blocks = new Matrix4d().translation(-x, -y, -z).mul(new Matrix4d(shipToWorld).invert())
                .translate(camera);
        return new BeamPainter.Hull(new Matrix4f(blocks), new Vector3f((float) (extent.min().x() - x),
                (float) (extent.min().y() - y), (float) (extent.min().z() - z)),
                new Vector3f((float) (extent.max().x() + 1.0 - x), (float) (extent.max().y() + 1.0 - y),
                        (float) (extent.max().z() + 1.0 - z)));
    }

    /** @return every beam as the last frame had it */
    static List<BeamLives.Life> lives() {
        return shown;
    }

    /** A view begins: the emitters of the last one are forgotten. */
    public static void begin(double seconds) {
        EmitterViews.begin(seconds);
    }

    /** Draws the metal of the emitters the game's pass over block entities came by. */
    public static void emitters(WorldRenderContext context, double seconds, boolean calm) {
        ClientLevel level = context.world();
        Vector3f sun;
        float day;
        if (level.dimension().equals(SpaceDimension.LEVEL)) {
            Optional<SunVisibility.Sunlight> star = SunVisibility.of(SkyProjectionClientState.current(), false);
            sun = star.map(light -> new Vector3f((float) light.direction().x(), (float) light.direction().y(),
                    (float) light.direction().z())).orElse(new Vector3f(0.0f, 1.0f, 0.0f));
            day = star.map(light -> (float) light.visible()).orElse(0.0f);
        } else {
            float angle = level.getSunAngle(context.tickDelta());
            sun = new Vector3f((float) -Math.sin(angle), (float) Math.cos(angle), 0.0f);
            day = Math.max(0.0f, Math.min(1.0f, sun.y * 3.0f)) * (1.0f - level.getRainLevel(context.tickDelta()));
        }
        EmitterViews.metal(context.matrixStack().last().pose(), seconds, calm, sun, day);
    }

    /** What draws an emitter's block entity, told of it by {@code watch}. */
    public static <T extends BlockEntity> BlockEntityRenderer<T> renderer(EmitterRenderer.Watch watch) {
        return new EmitterRenderer<>(watch);
    }

    private static BlockPos block(ModelPoint at) {
        return BlockPos.containing(at.x(), at.y(), at.z());
    }

    /** How wide a ship is: the middle of her three measures, so neither her mast nor her length counts. */
    private static double wide(ClientLevel level, long ship) {
        Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
        return extent.map(region -> middle(region.max().x() - region.min().x() + 1.0,
                region.max().y() - region.min().y() + 1.0, region.max().z() - region.min().z() + 1.0)).orElse(16.0);
    }

    static double middle(double a, double b, double c) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }
}
