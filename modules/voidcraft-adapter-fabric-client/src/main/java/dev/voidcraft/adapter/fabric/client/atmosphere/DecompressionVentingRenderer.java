package dev.voidcraft.adapter.fabric.client.atmosphere;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.atmosphere.DecompressionVentBudget;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Draws directional venting particles at every committed decompression breach a client currently
 * holds, per Issue #160.
 *
 * <p>Nothing here computes a breach, a flow rate, or a severity: every value drawn is a field
 * {@code DecompressionClientState} already holds, exactly as it arrived from {@code
 * DecompressionShipProjection}. This class only turns the committed cell and severity into a
 * world-space particle stream, the same split {@code HullImpactRenderer} makes for hull impacts.
 *
 * <p><b>Position.</b> A source's {@code cellX}/{@code cellY}/{@code cellZ} are ship-local; the
 * world position is resolved through the struck ship's own {@link
 * ClientShipEngine#renderShipToWorld} render transform, the identical pattern {@code
 * HullImpactRenderer#spawnBurst} uses, so a breach's stream lands on the hull the server actually
 * named rather than a stale ship-local guess and follows the hull as it moves or turns.
 *
 * <p><b>Intensity and lifetime.</b> {@code DecompressionSourceProjection#severity()} scales how
 * many particles a breach asks for each tick, through {@link DecompressionVentBudget}'s per-source
 * and global per-tick caps — the issue's own particle-budget requirement. A breach spawns nothing
 * the moment it stops appearing in the ship's source list: this class asks {@link
 * DecompressionClientState#state(long)} fresh every tick and never remembers a source across the
 * gap between an old projection and a new one, so a vent that finishes, is sealed by a closing
 * bulkhead, or ceases for any other server-committed reason simply produces no more particles from
 * the next tick onward. Nothing here polls the bulkhead itself; it only reacts to the source list
 * the server already stopped including.
 *
 * <p><b>Direction.</b> A wire {@code DecompressionSourceProjection} carries no vent normal — only
 * a cell, an area, and a severity — so "directional" here means a stream with a stable trajectory
 * per breach rather than the omnidirectional drift {@code HullImpactRenderer}'s debris uses. Each
 * breach's direction is derived deterministically from its own {@code connectionId} (never from
 * randomness, per ADR-0021), so the same breach streams the same way every tick and two
 * simultaneous breaches on one hull read as two distinct jets rather than one shared cloud.
 */
public final class DecompressionVentingRenderer {

    private static final double BASE_SPEED_BLOCKS_PER_TICK = 0.05;
    private static final double SEVERITY_SPEED_SCALE = 0.22;
    private static final double GOLDEN_ANGLE_RADIANS = 2.399963229728653;

    private DecompressionVentingRenderer() {
    }

    /** Registers the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(DecompressionAtmosphereClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(DecompressionAtmosphereClientState::reset));
    }

    /**
     * Spawns this tick's venting particles for every ship this client currently holds
     * decompression state for.
     *
     * @param client the running client
     */
    public static void tick(Minecraft client) {
        if (client.level == null) {
            return;
        }
        long tick = DecompressionAtmosphereClientState.tick();
        DecompressionVentBudget budget = DecompressionAtmosphereClientState.ventBudget();
        for (long shipId : ventOrder(tick)) {
            Optional<DecompressionShipProjection> state = DecompressionClientState.state(shipId);
            if (state.isEmpty() || !state.get().available()) {
                continue;
            }
            Optional<Matrix4dc> transform = ClientShips.engine().renderShipToWorld(client.level, shipId);
            if (transform.isEmpty()) {
                continue;
            }
            for (DecompressionSourceProjection source : state.get().sources()) {
                spawnVent(client, transform.get(), source, budget, tick);
            }
        }
    }

    /**
     * The ships to grant this tick's particle budget to, in a deterministic order that rotates
     * with the tick clock rather than a fixed hash order.
     *
     * <p>{@link DecompressionClientState#knownShipIds()} is a {@code Set} whose iteration order is
     * unrelated to breach severity or fairness. When total demand across every ship exceeds {@link
     * DecompressionVentBudget}'s global per-tick cap, always granting the same ships first would
     * starve whichever ships happened to land later in that fixed order, every tick, regardless of
     * how severe their breach is. Sorting the ids and rotating the starting point by the tick
     * number instead gives every ship a turn near the front of the queue over time.
     */
    private static List<Long> ventOrder(long tick) {
        List<Long> ships = new ArrayList<>(DecompressionClientState.knownShipIds());
        ships.sort(Long::compareTo);
        int size = ships.size();
        if (size <= 1) {
            return ships;
        }
        int offset = (int) Long.remainderUnsigned(tick, size);
        List<Long> rotated = new ArrayList<>(size);
        rotated.addAll(ships.subList(offset, size));
        rotated.addAll(ships.subList(0, offset));
        return rotated;
    }

    private static void spawnVent(
            Minecraft client,
            Matrix4dc shipToWorld,
            DecompressionSourceProjection source,
            DecompressionVentBudget budget,
            long tick) {
        int requested = requestedParticleCount(source.severity(), budget.maxPerSource());
        int granted = budget.grant(requested, tick);
        if (granted <= 0) {
            return;
        }
        double localX = source.cellX() + 0.5;
        double localY = source.cellY() + 0.5;
        double localZ = source.cellZ() + 0.5;
        Vector3d at = shipToWorld.transformPosition(new Vector3d(localX, localY, localZ));
        Vector3d direction = ventDirection(source.connectionId());
        double speed = BASE_SPEED_BLOCKS_PER_TICK + SEVERITY_SPEED_SCALE * source.severity();
        RandomSource random = client.level.getRandom();
        for (int i = 0; i < granted; i++) {
            double jitterX = (random.nextDouble() - 0.5) * 0.06;
            double jitterY = (random.nextDouble() - 0.5) * 0.06;
            double jitterZ = (random.nextDouble() - 0.5) * 0.06;
            client.level.addParticle(
                    source.vacuum() ? ParticleTypes.CLOUD : ParticleTypes.POOF,
                    at.x, at.y, at.z,
                    direction.x * speed + jitterX,
                    direction.y * speed + jitterY,
                    direction.z * speed + jitterZ);
        }
    }

    /**
     * A stable, non-random per-breach unit direction, so one breach's stream reads as a consistent
     * jet rather than a random puff — the "directional" half of directional venting — while
     * staying deterministic per ADR-0021.
     */
    private static Vector3d ventDirection(long connectionId) {
        double angle = (connectionId % 360L) * GOLDEN_ANGLE_RADIANS;
        double x = Math.cos(angle);
        double z = Math.sin(angle);
        // A gentle upward bias reads as escaping atmosphere rather than a jet firing sideways
        // through the deck.
        Vector3d direction = new Vector3d(x, 0.6, z);
        direction.normalize();
        return direction;
    }

    /**
     * Committed severity, scaled to a particle request. Never larger than the per-source cap
     * itself asks for — the budget clamps regardless, but there is no reason to compute a count
     * the budget can only refuse. Scaled against the live budget's own {@code maxPerSource}, not a
     * class constant, so a request stays correct even if the budget in play was ever built with
     * non-default caps.
     */
    private static int requestedParticleCount(double severity, int maxPerSource) {
        int scaled = 1 + (int) Math.round(severity * maxPerSource);
        return Math.min(scaled, maxPerSource);
    }
}
