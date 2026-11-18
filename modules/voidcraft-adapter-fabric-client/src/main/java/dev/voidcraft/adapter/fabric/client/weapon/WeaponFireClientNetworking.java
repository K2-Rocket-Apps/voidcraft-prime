package dev.voidcraft.adapter.fabric.client.weapon;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.weapon.WeaponFirePacket;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.weapon.WeaponTracerEffects;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Receives resolved fire attempts and turns each into the client-side feedback a viewer actually
 * experiences: a tracer stored for {@code WeaponBeamRenderer} to draw, a Voidcraft discharge sound
 * at the muzzle (Issue #168), and — for a hit, and only for a hit — an impact sound and a bounded
 * burst of sparks at the cell it landed on. Mirrors {@code ShieldImpactClientNetworking} exactly,
 * including its defensive decode discipline: an unrecognized weapon-kind ordinal from a newer
 * server is dropped rather than thrown out of the network thread.
 *
 * <p><b>Why the sparks are emitted here rather than in the renderer.</b> A spark burst is a
 * one-shot event, not a thing with a lifetime the renderer has to keep re-drawing: vanilla's
 * particle engine owns each particle once it is spawned, and drops them all when the level goes.
 * The {@code hit} flag is passed straight through to
 * {@link dev.voidcraft.client.weapon.WeaponImpactSparkBudget#grantForImpact}, which is where the
 * miss is refused; nothing on this path re-decides whether a shot connected, which the architecture
 * forbids. The other half of that rule lives in the geometry: an impact <i>flash</i> is dropped on
 * a miss too, so all three impact cues — sound, flash, sparks — follow the one authoritative flag.
 */
public final class WeaponFireClientNetworking {

    /** How fast a spark leaves the impact cell, in blocks per tick, on each axis. */
    private static final double SPARK_SPEED_BLOCKS_PER_TICK = 0.12;

    private WeaponFireClientNetworking() {
    }

    /** Registers the fire receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                WeaponFirePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    WeaponFirePacket.Payload payload = WeaponFirePacket.read(buf);
                    client.execute(() -> apply(client, payload));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(WeaponFireClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(WeaponFireClientState::reset));
    }

    private static void apply(Minecraft client, WeaponFirePacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        Optional<WeaponKind> kind = weaponKind(payload.weaponKindOrdinal());
        if (kind.isEmpty()) {
            return;
        }
        WeaponTracerEffects effects = WeaponFireClientState.effects();
        effects.accept(
                payload.shipId(),
                new ModelPoint(payload.originX(), payload.originY(), payload.originZ()),
                new ModelPoint(payload.endpointX(), payload.endpointY(), payload.endpointZ()),
                payload.hit(),
                kind.get().ordinal(),
                WeaponFireClientState.tick(),
                worldSpanOf(payload));
        announce(client, payload, kind.get());
    }

    /** The server's world-space span for the shot, when it sent one (ADR-0067). */
    static Optional<WeaponTracerEffects.WorldSpan> worldSpanOf(WeaponFirePacket.Payload payload) {
        if (!payload.hasWorldSpan()) {
            return Optional.empty();
        }
        return Optional.of(new WeaponTracerEffects.WorldSpan(
                new WorldPoint(payload.worldOriginX(), payload.worldOriginY(), payload.worldOriginZ()),
                new WorldPoint(payload.worldEndpointX(), payload.worldEndpointY(), payload.worldEndpointZ())));
    }

    /**
     * The class of the mount that fired, read from the block the client holds at the shot's origin.
     *
     * <p>The fire packet carries the mount's kind but not its class. The origin is in the ship's own cells, so the
     * block there, or beside it, is the mount; its registered name ends {@code _light} or {@code _capital} for
     * those classes. This is presentation only: a mount the client cannot find sounds as a standard one.
     */
    static ComponentGrade gradeOfMount(Minecraft client, WeaponFirePacket.Payload payload, WeaponKind kind) {
        if (client.level == null || !Double.isFinite(payload.originX() + payload.originY() + payload.originZ())) {
            return ComponentGrade.STANDARD;
        }
        // The origin is the firing mount's own cell, so that block decides. Its neighbours are tried only if the
        // client does not hold a mount there, and only a mount of the kind that fired counts.
        BlockPos origin = BlockPos.containing(payload.originX(), payload.originY(), payload.originZ());
        Optional<ComponentGrade> own = gradeOfMountPath(pathAt(client, origin), kind);
        if (own.isPresent()) {
            return own.get();
        }
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(1, 1, 1))) {
            Optional<ComponentGrade> grade = gradeOfMountPath(pathAt(client, pos), kind);
            if (grade.isPresent()) {
                return grade.get();
            }
        }
        return ComponentGrade.STANDARD;
    }

    private static String pathAt(Minecraft client, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(client.level.getBlockState(pos).getBlock()).getPath();
    }

    /** The class a mount's registered name says, or empty for a block that is not a mount of the kind that fired. */
    static Optional<ComponentGrade> gradeOfMountPath(String path, WeaponKind kind) {
        String prefix = switch (kind) {
            case BEAM -> "beam_mount";
            case PHASER_ARRAY -> "phaser_array";
            case SPINAL -> "spinal_mount";
            default -> null;
        };
        if (prefix == null || !path.startsWith(prefix)) {
            return Optional.empty();
        }
        return Optional.of(path.endsWith("_light") ? ComponentGrade.LIGHT
                : path.endsWith("_capital") ? ComponentGrade.CAPITAL : ComponentGrade.STANDARD);
    }

    private static void announce(
            Minecraft client, WeaponFirePacket.Payload payload, WeaponKind kind) {
        if (client.level == null) {
            return;
        }
        Optional<Matrix4dc> transform =
                VsClientShipTransforms.renderShipToWorld(client.level, payload.shipId());
        Vector3d endpoint;
        Vector3d muzzle;
        if (transform.isPresent()) {
            endpoint = transform.get().transformPosition(new Vector3d(
                    payload.endpointX(), payload.endpointY(), payload.endpointZ()));
            muzzle = transform.get().transformPosition(new Vector3d(
                    payload.originX(), payload.originY(), payload.originZ()));
        } else if (payload.hasWorldSpan()) {
            // The firing ship is not rendered here: the sound and sparks go where the server resolved
            // the shot, exactly as the tracer does.
            endpoint = new Vector3d(payload.worldEndpointX(), payload.worldEndpointY(), payload.worldEndpointZ());
            muzzle = new Vector3d(payload.worldOriginX(), payload.worldOriginY(), payload.worldOriginZ());
        } else {
            return;
        }
        // Two cues, each at the authoritative point it happened: the discharge at the muzzle, the
        // impact — for a hit and only a hit — at the cell it struck. Both follow the one committed
        // flag the packet carries, and neither is re-derived here.
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        ComponentGrade grade = gradeOfMount(client, payload, kind);
        CombatAudioClient.play(client.level,
                CombatAudio.discharge(kind, grade, accessibility, SoundSetHolder.get()), muzzle);
        if (kind == WeaponKind.SPINAL) {
            CombatAudioClient.play(client.level,
                    CombatAudio.weaponVent(ComponentGrade.CAPITAL, accessibility, SoundSetHolder.get()), muzzle);
        }
        CombatAudioClient.play(client.level, CombatAudio.beamImpact(payload.hit(), accessibility), endpoint);
        emitImpactSparks(client, endpoint, WeaponTracerStyle.forKind(kind), payload.hit());
    }

    /**
     * Spawns up to one impact's worth of sparks, whatever the budget is still willing to pay for.
     *
     * <p>The world position is computed from the ship transform the same way the sound's is, so the
     * burst lands on the cell the server said was struck rather than on a stale ship-local guess.
     * The burst is a single one-shot spawn: it is not re-anchored per frame, because at a flash's
     * timescale a hull cannot move far enough for the difference to read, and a bounded one-shot is
     * what keeps this off the per-frame budget entirely.
     */
    private static void emitImpactSparks(
            Minecraft client, Vector3d endpoint, WeaponTracerStyle style, boolean hit) {
        int granted = WeaponFireClientState.sparkBudget()
                .grantForImpact(hit, style.impactSparkCount(), WeaponFireClientState.tick());
        if (granted <= 0) {
            return;
        }
        RandomSource random = client.level.getRandom();
        for (int spark = 0; spark < granted; spark++) {
            // Mostly white-blue electric sparks, with every third an ember: the hot orange spray
            // the reference art throws off a beam strike, from vanilla's own lava particle.
            client.level.addParticle(
                    spark % 3 == 2 ? ParticleTypes.LAVA : ParticleTypes.ELECTRIC_SPARK,
                    endpoint.x, endpoint.y, endpoint.z,
                    signedUnit(random) * SPARK_SPEED_BLOCKS_PER_TICK,
                    signedUnit(random) * SPARK_SPEED_BLOCKS_PER_TICK,
                    signedUnit(random) * SPARK_SPEED_BLOCKS_PER_TICK);
        }
    }

    private static double signedUnit(RandomSource random) {
        return random.nextDouble() * 2.0 - 1.0;
    }

    private static Optional<WeaponKind> weaponKind(int ordinal) {
        WeaponKind[] values = WeaponKind.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return Optional.empty();
        }
        return Optional.of(values[ordinal]);
    }
}
