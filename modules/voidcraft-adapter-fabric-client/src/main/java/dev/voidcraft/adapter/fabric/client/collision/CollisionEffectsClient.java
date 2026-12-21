package dev.voidcraft.adapter.fabric.client.collision;

import dev.voidcraft.adapter.fabric.client.audio.CollisionAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientState;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.fabric.collision.CollisionEventNetworking;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.collision.CollisionEffectPlan;
import dev.voidcraft.contract.collision.CollisionEventProjection;
import dev.voidcraft.contract.collision.CollisionEventWire;
import dev.voidcraft.model.collision.CollisionCue.Fracture;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.Blocks;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #683 (E1): draws {@code voidcraft:collision_event} as particles on the struck hull. Each event's anchor is
 * ship-local and carried into the world with her transform at the moment it is drawn, so the burst lands where the
 * server said on a moving, turning ship. Every particle comes out of the shared hull-spark budget
 * ({@code HullImpactSparkBudget}, capped per tick by the graphics preset's {@code hullSparksPerTick}), so a burst of
 * collisions can never cost more than a burst of weapon hits. Nothing here is gameplay: a dropped packet, an unknown
 * ship or {@code -Dvoidcraft.collisionVfx=off} changes only what is drawn.
 */
public final class CollisionEffectsClient {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/collision");
    /** {@code -Dvoidcraft.collisionVfx=off} (or {@code false}) draws no collision effect at all. */
    public static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("voidcraft.collisionVfx", "on"))
            && !"false".equalsIgnoreCase(System.getProperty("voidcraft.collisionVfx", "on"));
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);
    /** The most effects logged in one session, as evidence a client drew them where the server said. */
    private static final int LOGGED = 64;
    private static long received;
    private static long drawn;
    private static int logged;

    private CollisionEffectsClient() {
    }

    /** Registers the receiver; once, at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(CollisionEventNetworking.EVENT, (client, handler, buf, sender) -> {
            List<CollisionEventProjection> events;
            try {
                byte[] bytes = buf.readByteArray(CollisionEventWire.BATCH_BYTES);
                if (buf.isReadable()) {
                    throw new IllegalArgumentException("trailing bytes");
                }
                events = CollisionEventWire.decode(bytes);
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed collision event payload: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> events.forEach(event -> draw(client, event)));
        });
    }

    private static void draw(Minecraft client, CollisionEventProjection event) {
        received++;
        if (client.level == null) {
            return;
        }
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(client.level, event.engineId());
        if (transform.isEmpty()) {
            return;
        }
        // E2 (#684): the event's sound, whether or not its particles are drawn.
        CollisionAudioClient.event(client, event, transform.get());
        if (!ENABLED) {
            return;
        }
        int asked = CollisionEffectPlan.requested(event.kind(), event.band());
        if (asked == 0) {
            return;
        }
        int cap = GraphicsSettingsHolder.get().profile().targets().hullSparksPerTick();
        int granted = HullImpactClientState.sparkBudget().grant(asked, HullImpactClientState.tick(), cap);
        int before = (int) drawn;
        Vector3d world = transform.get().transformPosition(new Vector3d(event.anchor().x(), event.anchor().y(),
                event.anchor().z()));
        long seed = event.generation() * 0x9E3779B97F4A7C15L ^ event.ordinal() * 0xC2B2AE3D27D4EB4FL ^ event.tick();
        for (CollisionEffectPlan.Spawn spawn : CollisionEffectPlan.plan(event.kind(), event.band(), event.anchor(),
                event.normal(), event.pathEnd(), granted, seed, event.fracture(), event.against())) {
            Vector3d at = transform.get().transformPosition(new Vector3d(spawn.at().x(), spawn.at().y(),
                    spawn.at().z()));
            Vector3d velocity = transform.get().transformDirection(new Vector3d(spawn.velocity().x(),
                    spawn.velocity().y(), spawn.velocity().z()));
            var options = particle(spawn.particle(), event.fracture());
            if (spawn.particle() == CollisionEffectPlan.Particle.SHARD
                    && client.options.particles().get() == ParticleStatus.ALL
                    && client.gameRenderer.getMainCamera().getPosition().distanceToSqr(at.x, at.y, at.z) <= 1024) {
                // The vanilla terrain factory randomises its input speed. Restore the directed trajectory.
                var shard = client.particleEngine.createParticle(options, at.x, at.y, at.z,
                        velocity.x, velocity.y, velocity.z);
                if (shard != null) {
                    shard.setParticleSpeed(velocity.x, velocity.y, velocity.z);
                    shard.setLifetime(16);
                    CollisionAudioClient.flyby(client, shard, velocity);
                }
            } else {
                client.level.addParticle(options, at.x, at.y, at.z, velocity.x, velocity.y, velocity.z);
            }
            drawn++;
        }
        if (logged < LOGGED) {
            logged++;
            LOG.info("collision vfx {} {} ship={} episode=ce-{}-{} at=({}, {}, {}) particles={}", event.kind(),
                    event.band(), event.engineId(), event.generation(), event.ordinal(),
                    String.format(java.util.Locale.ROOT, "%.2f", world.x),
                    String.format(java.util.Locale.ROOT, "%.2f", world.y),
                    String.format(java.util.Locale.ROOT, "%.2f", world.z), (int) drawn - before);
        }
    }

    private static ParticleOptions particle(CollisionEffectPlan.Particle particle, Fracture fracture) {
        return switch (CollisionEffectPlan.visible(particle, AccessibilityHolder.get().flashReduced())) {
            case SPARK -> ParticleTypes.ELECTRIC_SPARK;
            case DUST -> ParticleTypes.LARGE_SMOKE;
            case PUFF -> ParticleTypes.CLOUD;
            case PLUME -> ParticleTypes.CAMPFIRE_COSY_SMOKE;
            case SHARD -> new BlockParticleOption(ParticleTypes.BLOCK, switch (fracture) {
                case STONE -> Blocks.STONE.defaultBlockState();
                case GLASS -> Blocks.GLASS.defaultBlockState();
                case MACHINERY -> Blocks.COPPER_BLOCK.defaultBlockState();
                case ARMOR -> Blocks.NETHERITE_BLOCK.defaultBlockState();
                case PLATING -> Blocks.IRON_BLOCK.defaultBlockState();
                case OTHER, NONE -> Blocks.GRAY_CONCRETE.defaultBlockState();
            });
        };
    }

    /** @return {@code collision vfx: received= drawn= enabled=}, for the client's diagnostics */
    public static String describe() {
        return "collision vfx #683: received=" + received + " drawn=" + drawn + " enabled=" + ENABLED;
    }
}
