package dev.voidcraft.adapter.fabric.client.damage;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.damage.HullImpactSparkBudget;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Spawns one bounded, one-shot spark/debris burst at a real struck cell.
 *
 * <p>The world position is computed from the struck ship's own transform, the same way
 * {@code WeaponFireClientNetworking.emitImpactSparks} anchors its bursts — so the effect lands on
 * the cell the server said was actually destroyed, not on a stale ship-local guess. The burst is a
 * single one-shot spawn rather than a per-frame draw: at a flash's timescale a hull cannot move far
 * enough for the difference to read, and a bounded one-shot is what keeps this off the per-frame
 * render budget entirely. Vanilla particles carry their own lifetime and physics, so nothing here
 * needs to track or expire what it spawns.
 *
 * <p>Every particle is metered through {@link dev.voidcraft.client.damage.HullImpactSparkBudget},
 * so committed magnitude scales how many particles are requested but never how many are actually
 * spent past the tuned per-impact and per-tick caps — Issue #158's own performance section.
 */
public final class HullImpactRenderer {

    private static final double PARTICLE_SPEED_BLOCKS_PER_TICK = 0.12;

    private HullImpactRenderer() {
    }

    /**
     * Spawns the burst for one already-accepted impact.
     *
     * @param client the running client
     * @param shipId the struck ship's Valkyrien Skies id
     * @param cell the ship-local cell that was actually destroyed
     * @param region which face the cell is closest to; presently unused by the burst itself, kept
     *     for a future directional bias without changing the call site
     * @param intensity the coarse 0..255 committed-magnitude scale
     */
    public static void spawnBurst(
            Minecraft client, long shipId, BlockCell cell, ShieldRegion region, int intensity) {
        if (client.level == null) {
            return;
        }
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(client.level, shipId);
        if (transform.isEmpty()) {
            return;
        }
        ModelPoint local = cell.centreInModel();
        Vector3d at = transform.get().transformPosition(
                new Vector3d(local.x(), local.y(), local.z()));
        HullImpactSparkBudget budget = HullImpactClientState.sparkBudget();
        int requested = requestedParticleCount(intensity, budget.maxPerImpact());
        int cap = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.get().profile().targets()
                .hullSparksPerTick();
        int granted = budget.grant(requested, HullImpactClientState.tick(), cap);
        if (granted <= 0) {
            return;
        }
        RandomSource random = client.level.getRandom();
        int sparks = Math.max(1, granted * 2 / 3);
        int debris = Math.max(0, granted - sparks);
        for (int i = 0; i < sparks; i++) {
            client.level.addParticle(
                    ParticleTypes.ELECTRIC_SPARK,
                    at.x, at.y, at.z,
                    signedUnit(random) * PARTICLE_SPEED_BLOCKS_PER_TICK,
                    signedUnit(random) * PARTICLE_SPEED_BLOCKS_PER_TICK,
                    signedUnit(random) * PARTICLE_SPEED_BLOCKS_PER_TICK);
        }
        for (int i = 0; i < debris; i++) {
            client.level.addParticle(
                    ParticleTypes.SMOKE,
                    at.x, at.y, at.z,
                    signedUnit(random) * PARTICLE_SPEED_BLOCKS_PER_TICK * 0.5,
                    Math.abs(signedUnit(random)) * PARTICLE_SPEED_BLOCKS_PER_TICK,
                    signedUnit(random) * PARTICLE_SPEED_BLOCKS_PER_TICK * 0.5);
        }
    }

    /**
     * Committed magnitude, scaled to a particle request. Never larger than the per-impact cap
     * itself asks for — the budget clamps regardless, but there is no reason to compute a count the
     * budget can only refuse. Scaled against the live budget's own {@code maxPerImpact}, not the
     * class's default constant, so a request stays correct even if the budget in play was ever
     * built with non-default caps.
     */
    private static int requestedParticleCount(int intensity, int maxPerImpact) {
        int scaled = 2 + Math.round(intensity / 255.0f * maxPerImpact);
        return Math.min(scaled, maxPerImpact);
    }

    private static double signedUnit(RandomSource random) {
        return random.nextDouble() * 2.0 - 1.0;
    }
}
