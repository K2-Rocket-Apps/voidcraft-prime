package dev.voidcraft.adapter.fabric.client.weapon;

import dev.voidcraft.adapter.fabric.weapon.WeaponFirePacket;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.weapon.WeaponTracerEffects;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Receives resolved fire attempts and turns each into the client-side feedback a viewer actually
 * experiences: a tracer stored for {@code WeaponBeamRenderer} to draw, and a one-shot discharge or
 * impact sound. Mirrors {@code ShieldImpactClientNetworking} exactly, including its defensive
 * decode discipline: an unrecognized weapon-kind ordinal from a newer server is dropped rather than
 * thrown out of the network thread.
 */
public final class WeaponFireClientNetworking {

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
                WeaponFireClientState.tick());
        announce(client, payload);
    }

    private static void announce(Minecraft client, WeaponFirePacket.Payload payload) {
        Optional<Matrix4dc> transform =
                VsClientShipTransforms.renderShipToWorld(client.level, payload.shipId());
        if (transform.isEmpty() || client.level == null) {
            return;
        }
        Vector3d endpoint = transform.get().transformPosition(new Vector3d(
                payload.endpointX(), payload.endpointY(), payload.endpointZ()));
        client.level.playLocalSound(
                endpoint.x, endpoint.y, endpoint.z,
                payload.hit() ? SoundEvents.GENERIC_EXPLODE : SoundEvents.FIRECHARGE_USE,
                SoundSource.BLOCKS,
                payload.hit() ? 0.6f : 0.4f,
                payload.hit() ? 0.9f : 1.3f,
                false);
    }

    private static Optional<WeaponKind> weaponKind(int ordinal) {
        WeaponKind[] values = WeaponKind.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return Optional.empty();
        }
        return Optional.of(values[ordinal]);
    }
}
