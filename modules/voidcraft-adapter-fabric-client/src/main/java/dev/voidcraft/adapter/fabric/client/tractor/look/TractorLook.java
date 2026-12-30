package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The tractor beams of one view as the approved film draws them. It decides nothing about a beam: which there are is
 * the store's, from the server's packets; what each looks like at its age is {@link BeamFilm}'s.
 */
public final class TractorLook {

    private static final BeamLives LIVES = new BeamLives();
    /** The clock wraps, so that the flow keeps its precision in a game that has run for days. */
    private static final double CLOCK = 3000.0;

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
        for (BeamLives.Life life : LIVES.now(seconds, beams)) {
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
            from.add(out);
            to.sub(out);
            BeamFilm.Width width = BeamFilm.Width.of(1.0, length, wide(level, target));
            int seed = Math.floorMod(life.sample().emitter().hashCode() * 31 + Long.hashCode(life.source()), 16);
            for (BeamFilm.Piece piece : BeamFilm.pieces(life.sample().mode(), life.age(), life.ended(),
                    life.snapped(), life.strain())) {
                drawn.add(new BeamPainter.Drawn(from, to, width, piece, seed));
            }
        }
        if (drawn.isEmpty()) {
            return;
        }
        float dust = switch (Minecraft.getInstance().options.particles().get()) {
            case ALL -> 1.0f;
            case DECREASED -> 0.5f;
            case MINIMAL -> 0.15f;
        };
        BeamPainter.draw(context.matrixStack().last().pose(), context.camera().getLookVector(),
                context.camera().getUpVector(), drawn, still ? 0.0f : (float) (seconds % CLOCK), still || calm, dust);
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
