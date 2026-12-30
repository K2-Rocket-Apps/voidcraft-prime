package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.client.shield.ShieldPresentationKind;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Receives committed shield impacts and turns each into the client-side feedback the viewer
 * actually experiences: a localized exterior ripple, a positional sound, and — when the viewer is
 * aboard the struck ship — a status line.
 *
 * <p>The decode is deliberately defensive. Region and severity arrive as ordinals, so a payload
 * from a newer server naming an enum constant this client does not have is dropped rather than
 * throwing out of the network thread; a client that silently shows nothing is a far better failure
 * than one that disconnects. The same holds for a payload of the wrong length — a server of another
 * version, since the colour byte (ADR-0063 D13) lengthened it — which is dropped whole, as the
 * readout and systems receivers drop theirs, rather than read into the wrong fields.
 *
 * <p>Nothing here decides an outcome. Severity, region, and the ship-local anchor are all
 * server-committed values; this class rebuilds the exact {@code ShieldSurfaceAnchor} the server
 * computed — from the face basis, which is a pure function of the region, and the face half-extents
 * the payload carries — and hands it to the presentation store unchanged. The struck ship's bubble
 * colour (ADR-0063 D13) rides every payload and is handed over with it; a colour this client does
 * not know is drawn in the default rather than dropping a real impact. So, for an impact, do what struck
 * and the energy its face absorbed (ADR-0063's 2026-12-28 amendment); a source this client does not know
 * is drawn as {@code OTHER}.
 */
public final class ShieldImpactClientNetworking {

    private ShieldImpactClientNetworking() {
    }

    /** Registers the impact receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ShieldImpactPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ShieldImpactPacket.Payload payload;
                    try {
                        payload = ShieldImpactPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    if (buf.isReadable()) {
                        // Longer than this client's layout: a server of another version.
                        return;
                    }
                    client.execute(() -> apply(client, payload));
                });
        // Both resets are handed to the client thread rather than run inline: DISCONNECT can fire
        // from the network thread, and the effect store is documented as client-thread confined.
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(ShieldImpactClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(ShieldImpactClientState::reset));
    }

    private static void apply(Minecraft client, ShieldImpactPacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        Optional<ShieldSurfaceAnchor> anchor = ShieldImpactAnchors.rebuild(
                payload.regionOrdinal(),
                payload.localX(),
                payload.localY(),
                payload.localZ(),
                payload.rippleRadiusCapMetres(),
                payload.halfExtentU(),
                payload.halfExtentV());
        Optional<ShieldPresentationTransition> transition =
                ShieldImpactAnchors.transition(payload.transitionOrdinal());
        if (anchor.isEmpty() || transition.isEmpty()) {
            return;
        }
        ShieldImpactEffects effects = ShieldImpactClientState.effects();
        long tick = ShieldImpactClientState.tick();
        AccessibilityConfig config = AccessibilityHolder.get();
        ShieldColour colour = ShieldImpactAnchors.colour(payload.colourWireId());
        Optional<ShieldImpactEffects.ImpactCue> cue = switch (transition.get()) {
            case IMPACT -> {
                Optional<ShieldImpactSeverity> severity =
                        ShieldImpactAnchors.severity(payload.severityOrdinal());
                if (severity.isPresent() && client.screen instanceof TacticalHoloScreen desk) {
                    desk.shieldImpact(payload.shipId(), anchor.get().point());
                }
                yield severity.isEmpty()
                        ? Optional.empty()
                        : effects.accept(
                                payload.shipId(), anchor.get(), severity.get(),
                                payload.collapsed(), colour, ShieldHitSource.fromWireId(payload.sourceWireId()),
                                payload.absorbedEnergy(), tick, config);
            }
            case RECOVERY -> effects.acceptRecovery(payload.shipId(), anchor.get(), colour, tick, config);
            case OVERLOAD_ENGAGED ->
                    effects.acceptOverload(payload.shipId(), anchor.get(), true, colour, tick, config);
            case OVERLOAD_CLEARED ->
                    effects.acceptOverload(payload.shipId(), anchor.get(), false, colour, tick, config);
        };
        cue.ifPresent(present -> announce(client, payload, anchor.get(), present));
    }

    /**
     * Plays the one-shot audio cue at the impact.
     *
     * <p>The text status is deliberately <b>not</b> raised here: {@code ShieldImpactHud} draws it
     * for the struck ship's crew, with the colour, the shake, and the same lifetime as the ripple.
     * Raising a vanilla overlay message as well would put the identical string on two surfaces at
     * once.
     */
    private static void announce(
            Minecraft client,
            ShieldImpactPacket.Payload payload,
            ShieldSurfaceAnchor anchor,
            ShieldImpactEffects.ImpactCue cue) {
        Optional<Matrix4dc> transform =
                VsClientShipTransforms.renderShipToWorld(client.level, payload.shipId());
        if (transform.isPresent() && client.level != null) {
            Vector3d at = transform.get().transformPosition(new Vector3d(
                    anchor.point().x(), anchor.point().y(), anchor.point().z()));
            // Issue #168: the shield's own samples. CombatAudio picks the sample from the cue's
            // Issue #151 kind, and the volume it carries has already been through the viewer's
            // accessibility damping — a muted viewer, or a zero-volume clear, gets no play at all.
            CombatAudioClient.play(client.level, CombatAudio.shield(cue), at);
            sparks(client, cue, transform.get(), anchor, at);
        }
    }

    /** How fast a spark leaves the field, in blocks per tick. */
    private static final double SPARK_SPEED = 0.35;

    /**
     * A burst of sparks off the field where a hit landed, thrown outward along the struck face's
     * normal and scattered across it: the spray the reference art draws at every impact.
     *
     * <p>Only for a hit — an absorption or a collapse — never for a recovery or a strain edge, which
     * are not impacts. The count rises with severity, halves for a viewer who asked for reduced
     * flashes, and is metered by the store's spark budget, so a barrage costs a constant. The
     * position is the committed anchor on the struck face, the same point the ripple is drawn at.
     */
    private static void sparks(
            Minecraft client,
            ShieldImpactEffects.ImpactCue cue,
            Matrix4dc shipToWorld,
            ShieldSurfaceAnchor anchor,
            Vector3d at) {
        if (cue.kind() != ShieldPresentationKind.ABSORPTION
                && cue.kind() != ShieldPresentationKind.COLLAPSE) {
            return;
        }
        int requested = switch (cue.severity()) {
            case NONE -> 0;
            case WEAK -> 5;
            case HEAVY -> 9;
            case OVERLOAD -> 11;
            case COLLAPSE -> 16;
        };
        if (AccessibilityHolder.get().flashReduced()) {
            requested /= 2;
        }
        int granted = ShieldImpactClientState.grantSparks(requested);
        if (granted <= 0 || client.level == null) {
            return;
        }
        Vector3d normal = shipToWorld.transformDirection(new Vector3d(
                anchor.outward().x(), anchor.outward().y(), anchor.outward().z())).normalize();
        Vector3d u = shipToWorld.transformDirection(new Vector3d(
                anchor.tangentU().x(), anchor.tangentU().y(), anchor.tangentU().z())).normalize();
        Vector3d v = shipToWorld.transformDirection(new Vector3d(
                anchor.tangentV().x(), anchor.tangentV().y(), anchor.tangentV().z())).normalize();
        for (int spark = 0; spark < granted; spark++) {
            // Deterministic spread from the spark's index: presentation variation, never a claim.
            double angle = spark * 2.399963;
            double spread = 0.35 + 0.65 * ((spark * 37 % 11) / 10.0);
            double cos = Math.cos(angle) * SPARK_SPEED * spread;
            double sin = Math.sin(angle) * SPARK_SPEED * spread;
            double vx = normal.x * SPARK_SPEED + u.x * cos + v.x * sin;
            double vy = normal.y * SPARK_SPEED + u.y * cos + v.y * sin;
            double vz = normal.z * SPARK_SPEED + u.z * cos + v.z * sin;
            client.level.addParticle(spark % 3 == 2 ? ParticleTypes.CRIT : ParticleTypes.ELECTRIC_SPARK,
                    at.x, at.y, at.z, vx, vy, vz);
        }
    }

}
