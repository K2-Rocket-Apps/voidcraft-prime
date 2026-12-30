package dev.voidcraft.adapter.fabric.client.weapon;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.ShipPoints;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.fabric.client.projectile.FlakFxRenderer;
import dev.voidcraft.adapter.fabric.client.projectile.FlakFxState;
import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.client.weapon.FlakBurstPlan;
import dev.voidcraft.client.weapon.FlakCameraKick;
import dev.voidcraft.client.weapon.FlakFlyby;
import dev.voidcraft.client.weapon.FlakImpactPlan;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The flak turret's client side (Issue #716): its two receivers, its once-a-tick advance and its renderer.
 */
public final class FlakTurretClient {

    private static final FlakFlyby FLYBY = new FlakFlyby();
    private static final FlakCameraKick CAMERA = new FlakCameraKick();

    private FlakTurretClient() {
    }

    /** Registers everything. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.SHOT_CHANNEL, (client, handler, buf, sender) -> {
            FlakTurretPackets.Shot shot;
            try {
                shot = FlakTurretPackets.readShot(buf);
            } catch (RuntimeException malformed) {
                return;
            }
            if (shot.grade() < 0 || shot.grade() >= ComponentGrade.values().length) {
                return;
            }
            ComponentGrade grade = ComponentGrade.values()[shot.grade()];
            client.execute(() -> {
                FlakTurretClientState.shot(BlockPos.asLong(shot.x(), shot.y(), shot.z()), shot.barrageIndex(),
                        shot.headingX(), shot.headingY(), shot.headingZ(), grade);
                FlakFxState.shell(shot.shellId(), grade);
                CAMERA.fired(grade, distanceTo(client, shot.x() + 0.5, shot.y() + 0.5, shot.z() + 0.5));
                if (client.level != null) {
                    // The packet names the mount's shipyard cell. Played there it is out of everyone's earshot, so
                    // the report was never heard from a cannon on a ship; it sounds where the mount is drawn.
                    ShipPoints.ofBlock(client.level, new BlockPos(shot.x(), shot.y(), shot.z())).ifPresent(at -> {
                        CombatAudioClient.play(client.level, CombatAudio.flakFire(grade, shot.shellId(),
                                AccessibilityHolder.get()), at);
                        CombatAudioClient.play(client.level, CombatAudio.weaponVent(grade,
                                AccessibilityHolder.get(), SoundSetHolder.get()), at);
                    });
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.BURST_CHANNEL, (client, handler, buf, sender) -> {
            FlakTurretPackets.Burst burst;
            try {
                burst = FlakTurretPackets.readBurst(buf);
            } catch (RuntimeException malformed) {
                return;
            }
            if (burst.grade() < 0 || burst.grade() >= ComponentGrade.values().length) {
                return;
            }
            ComponentGrade grade = ComponentGrade.values()[burst.grade()];
            client.execute(() -> {
                FlakFxState.burst(burst.shellId(), burst.x(), burst.y(), burst.z(), grade, quality());
                CAMERA.burst(grade, distanceTo(client, burst.x(), burst.y(), burst.z()), 1.0, false);
                if (client.level != null) {
                    CombatAudioClient.play(client.level, CombatAudio.flakBurst(grade, burst.shellId(),
                            AccessibilityHolder.get()), new Vector3d(burst.x(), burst.y(), burst.z()));
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.IMPACT_CHANNEL,
                (client, handler, buf, sender) -> {
                    FlakTurretPackets.Impact impact;
                    try {
                        impact = FlakTurretPackets.readImpact(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    if (impact.grade() < 0 || impact.grade() >= ComponentGrade.values().length) {
                        return;
                    }
                    client.execute(() -> impact(client, impact));
                });
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.STATUS_CHANNEL,
                (client, handler, buf, sender) -> {
                    FlakTurretPackets.Status status;
                    try {
                        status = FlakTurretPackets.readStatus(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> {
                        for (FlakTurretPackets.Turret turret : status.turrets()) {
                            FlakTurretClientState.status(BlockPos.asLong(turret.x(), turret.y(), turret.z()),
                                    turret.aimX(), turret.aimY(), turret.aimZ(), turret.tracking(), turret.charge());
                        }
                    });
                });
        ClientTickEvents.END_CLIENT_TICK.register(FlakTurretClient::tick);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(FlakTurretClient::reset));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(FlakTurretClient::reset));
        FlakCannonRenderer.registerAll();
        FlakFxRenderer.registerAll();
    }

    /** @return the flak effect quality the player's graphics preset stands for */
    public static FlakBurstPlan.Quality quality() {
        return FlakBurstPlan.Quality.fromImpactSequences(
                GraphicsSettingsHolder.get().profile().targets().impactSequences());
    }

    /**
     * One committed flak hit (Issue #716, Stage 6). A shield hit peppers the struck face through the shield's own
     * ripple store, around the anchor the server committed, and leaves its arcs here; a hull hit leaves its
     * sparks, ricochets, debris and smoke. Nothing is decided: the surface, class, anchor and strength are all the
     * server's.
     */
    public static void impact(Minecraft client, FlakTurretPackets.Impact impact) {
        if (client.level == null) {
            return;
        }
        ComponentGrade grade = ComponentGrade.values()[impact.grade()];
        AccessibilityConfig config = AccessibilityHolder.get();
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(client.level, impact.shipId());
        if (impact.kind() == FlakTurretPackets.IMPACT_SHIELD) {
            Optional<ShieldSurfaceAnchor> rebuilt = ShieldImpactAnchors.rebuild(impact.region(), impact.x(),
                    impact.y(), impact.z(), impact.cap(), impact.halfU(), impact.halfV());
            if (rebuilt.isEmpty()) {
                return;
            }
            ShieldSurfaceAnchor anchor = rebuilt.get();
            FlakImpactPlan.Plan plan = FlakImpactPlan.shield(grade, impact.seed(), impact.intensity(),
                    anchor.halfExtentU(), anchor.halfExtentV(), quality(), config.flashReduced());
            List<ShieldImpactEffects.PepperFlash> flashes = new ArrayList<>(plan.flashes().size());
            for (FlakImpactPlan.Flash flash : plan.flashes()) {
                flashes.add(new ShieldImpactEffects.PepperFlash(anchor.point()
                        .plus(anchor.tangentU().scaled(flash.u()))
                        .plus(anchor.tangentV().scaled(flash.v())), flash.delay(), flash.size()));
            }
            // The intensity is the face's absorbed share of the class's whole shell (FlakImpactPresentation), so the
            // energy it absorbed is that share of the shell: what the pepper's bubbles say (ADR-0063, 2026-12-28).
            double absorbed = impact.intensity() * dev.voidcraft.model.weapon.FlakTuning.of(grade).shellEnergy();
            ShieldImpactClientState.effects().acceptPepper(impact.shipId(), anchor, flashes, impact.intensity(),
                    absorbed, ShieldImpactAnchors.colour(impact.colour()), ShieldImpactClientState.tick(), config);
            toWorld.ifPresent(matrix -> {
                double[] at = world(matrix, anchor.point().x(), anchor.point().y(), anchor.point().z());
                CAMERA.burst(grade, distanceTo(client, at[0], at[1], at[2]), impact.intensity() * 0.6,
                        aboard(client, impact.shipId()));
            });
            toWorld.ifPresent(matrix -> FlakFxState.hit(plan, impact.shipId(),
                    vec(anchor.point().x(), anchor.point().y(), anchor.point().z()),
                    vec(anchor.outward().x(), anchor.outward().y(), anchor.outward().z()),
                    vec(anchor.tangentU().x(), anchor.tangentU().y(), anchor.tangentU().z()),
                    vec(anchor.tangentV().x(), anchor.tangentV().y(), anchor.tangentV().z()),
                    world(matrix, anchor.point().x(), anchor.point().y(), anchor.point().z())));
            return;
        }
        if (toWorld.isEmpty()) {
            return;
        }
        boolean heavy = impact.kind() == FlakTurretPackets.IMPACT_HULL_HEAVY;
        double[] normal = unit(impact.normalX(), impact.normalY(), impact.normalZ());
        double[] u = perpendicular(normal);
        double[] v = {normal[1] * u[2] - normal[2] * u[1], normal[2] * u[0] - normal[0] * u[2],
            normal[0] * u[1] - normal[1] * u[0]};
        FlakImpactPlan.Plan plan = FlakImpactPlan.hull(heavy, grade, impact.seed(), impact.intensity(), quality());
        double[] at = world(toWorld.get(), impact.x(), impact.y(), impact.z());
        FlakFxState.hit(plan, impact.shipId(), vec(impact.x(), impact.y(), impact.z()), normal, u, v, at);
        CAMERA.burst(grade, distanceTo(client, at[0], at[1], at[2]), impact.intensity(), aboard(client,
                impact.shipId()));
    }

    private static boolean aboard(Minecraft client, long shipId) {
        return client.player != null
                && ShieldImpactClientState.aboard(client.player).map(id -> id == shipId).orElse(false);
    }

    private static double distanceTo(Minecraft client, double x, double y, double z) {
        if (client.gameRenderer == null) {
            return Double.POSITIVE_INFINITY;
        }
        var eye = client.gameRenderer.getMainCamera().getPosition();
        double dx = x - eye.x;
        double dy = y - eye.y;
        double dz = z - eye.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Applies the flak camera kick and shake to the world view (Issue #716), from the hurt-tilt hook.
     *
     * @param pose the view's pose stack
     * @param partialTick the frame's share of the tick
     */
    public static void applyCameraKick(PoseStack pose, float partialTick) {
        if (!CAMERA.active()) {
            return;
        }
        double[] offset = CAMERA.offset(partialTick, AccessibilityHolder.get());
        if (offset[2] != 0.0) {
            pose.mulPose(Axis.ZP.rotationDegrees((float) offset[2]));
        }
        if (offset[0] != 0.0) {
            pose.mulPose(Axis.XP.rotationDegrees((float) offset[0]));
        }
        if (offset[1] != 0.0) {
            pose.mulPose(Axis.YP.rotationDegrees((float) offset[1]));
        }
    }

    /** A shell passing the listener close by is heard once, at its nearest. */
    private static void flybys(Minecraft client, net.minecraft.client.multiplayer.ClientLevel level) {
        var eye = client.gameRenderer.getMainCamera().getPosition();
        int flak = MunitionKind.FLAK.ordinal();
        long now = ProjectileClientState.tick();
        ProjectilePose pose = new ProjectilePose();
        AccessibilityConfig config = AccessibilityHolder.get();
        ProjectileClientState.tracks().forEachTrack(track -> {
            if (track.munitionKindOrdinal() != flak || track.expired(now)) {
                return;
            }
            track.sample(now, 0.0, pose);
            double dx = pose.worldX() - eye.x;
            double dy = pose.worldY() - eye.y;
            double dz = pose.worldZ() - eye.z;
            if (FLYBY.observe(track.projectileVisualId(), Math.sqrt(dx * dx + dy * dy + dz * dz))) {
                FlakFxState.Shell shell = FlakFxState.shell(track.projectileVisualId());
                ComponentGrade grade = shell == null ? ComponentGrade.STANDARD : shell.grade();
                CombatAudioClient.play(level, CombatAudio.flakFlight(grade, config),
                        new Vector3d(pose.worldX(), pose.worldY(), pose.worldZ()));
            }
        });
        FLYBY.endTick();
    }

    private static double[] vec(double x, double y, double z) {
        return new double[] {x, y, z};
    }

    private static double[] world(Matrix4dc matrix, double x, double y, double z) {
        Vector3d at = matrix.transformPosition(new Vector3d(x, y, z));
        return new double[] {at.x, at.y, at.z};
    }

    private static double[] unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return length > 1e-6 && Double.isFinite(length) ? new double[] {x / length, y / length, z / length}
                : new double[] {0, 1, 0};
    }

    private static double[] perpendicular(double[] n) {
        double[] seed = Math.abs(n[1]) < 0.9 ? new double[] {0, 1, 0} : new double[] {1, 0, 0};
        double[] c = {n[1] * seed[2] - n[2] * seed[1], n[2] * seed[0] - n[0] * seed[2],
            n[0] * seed[1] - n[1] * seed[0]};
        return unit(c[0], c[1], c[2]);
    }

    private static void reset() {
        FlakTurretClientState.reset();
        FlakFxState.reset();
        FLYBY.reset();
        CAMERA.reset();
    }

    private static void tick(Minecraft client) {
        if (client.isPaused()) {
            return;
        }
        FlakFxState.advance();
        CAMERA.advance();
        var level = client.level;
        if (level != null && client.gameRenderer != null) {
            flybys(client, level);
        }
        FlakTurretClientState.advance(pos -> level == null ? null
                : FlakCannonRenderer.mountOf(level.getBlockState(BlockPos.of(pos))),
                AccessibilityHolder.get().motionReduced());
    }
}
