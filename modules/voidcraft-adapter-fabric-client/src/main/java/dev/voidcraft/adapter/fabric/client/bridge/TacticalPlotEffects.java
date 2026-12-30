package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientState;
import dev.voidcraft.client.projectile.ProjectilePose;
import net.minecraft.client.Minecraft;

/** Map the same world-space effects already published to this client. No contact lookup or inferred paths. */
final class TacticalPlotEffects {
    private final ProjectilePose pose = new ProjectilePose();
    private final double[] start = new double[4], end = new double[4];

    void draw(BridgeTable table, BridgeGlass g, double reveal) {
        g.pass(BridgePrograms.PROJECTION);
        long tick = ProjectileClientState.tick();
        double partial = ProjectileClientState.partialTick(Minecraft.getInstance().getFrameTime());
        double gain = g.f.config.flashReduced() ? .38 : 1;
        ProjectileClientState.tracks().forEachTrack(track -> {
            if (!track.expired(tick)) {
                track.sample(tick, partial, pose);
                if (spot(table, g.f, reveal, pose.worldX(), pose.worldY(), pose.worldZ(), start)) {
                    g.p.bloom(start[0], start[1], g.k * 5, 0xff8a4c, .8 * gain);
                    g.fill(start[0] - g.k, start[1] - g.k, 2 * g.k, 2 * g.k, 0xffcc8c, gain);
                }
            }
        });
        long now = WeaponFireClientState.tick();
        for (var shot : WeaponFireClientState.effects().tracers(now)) {
            if (shot.worldSpan().isEmpty()) {
                continue;
            }
            var span = shot.worldSpan().orElseThrow();
            var a = span.origin();
            var b = span.endpoint();
            if (spot(table, g.f, reveal, a.x(), a.y(), a.z(), start)
                    && spot(table, g.f, reveal, b.x(), b.y(), b.z(), end)) {
                g.p.line(start[0], start[1], end[0], end[1], 0xff9868, gain * shot.beamBrightness(now, partial), g.k);
            }
        }
    }

    private static boolean spot(BridgeTable table, TacticalHoloFrame f, double reveal, double x, double y,
            double z, double[] out) {
        double dx = x - f.ownX, dz = z - f.ownZ;
        double d = Math.max(.000001, Math.hypot(dx, dz)), r = BridgeTable.rangeRadius(d);
        return table.spot(dx / d * r * reveal, -.28 + (y - f.ownY) / Math.max(150, d) * r * .75,
                dz / d * r * reveal, out);
    }
}
