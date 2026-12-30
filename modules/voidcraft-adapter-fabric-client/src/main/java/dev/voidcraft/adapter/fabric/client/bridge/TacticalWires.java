package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalMapClient;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.contract.sensor.TacticalWirePage.Run;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.List;
import org.lwjgl.opengl.GL11;

/** Holographic power runs, drawn twice against the same depth as the real cells. */
final class TacticalWires {
    private final double[] a = new double[4], b = new double[4];
    private final int[] far = new int[9];
    private final PowerNetworkReading[] buses = new PowerNetworkReading[9];
    private List<Run> source = List.of();
    private double nearest;
    private PowerNetworkReading hovered;
    private double light;
    private long last;

    void draw(BridgeGlass g, HoloCam camera, TacticalHoloScreen screen, TacticalNetworkTrace trace,
            Box area, double high) {
        var f = g.f;
        var program = BridgePrograms.WIRES.shader();
        if (program == null || !f.seatDesignates() || f.science.isEmpty() || f.reportHeldTicks > 40) {
            source = List.of();
            return;
        }
        long token = f.designated.token().value();
        var paths = TacticalMapClient.wires(f.science.orElseThrow(), token);
        if (source != paths) {
            source = paths;
            java.util.Arrays.fill(far, 0);
            for (var run : paths) {
                far[run.label()] = Math.max(far[run.label()], run.distance() + run.length());
            }
        }
        if (paths.isEmpty()) {
            return;
        }
        var order = TargetDesk.aim(f) instanceof AimSpec.Salvo s ? s : null;
        int focus = order == null ? 0 : order.networkIndex();
        boolean recent = false;
        java.util.Arrays.fill(buses, null);
        for (var net : TargetDesk.networks(TargetDesk.contact(f))) {
            buses[net.index()] = net;
            recent |= trace.progress(net) < 1 || f.nowMs - trace.foundAt(net) < 700;
        }
        double goal = recent ? .95 : screen.tab == 1 || focus != 0 ? .75
                : order != null && order.includes(TargetGroup.POWER) ? .22 : 0;
        light += (goal - light) * (f.config.motionReduced() ? 1 : 1 - Math.exp(-.006 * Math.min(100, f.nowMs - last)));
        last = f.nowMs;
        if (light < .02) {
            return;
        }
        nearest = 81 * g.k * g.k;
        hovered = null;
        boolean picking = screen.tab == 1 && !screen.boxMode && area.holds(f.mouseX, f.mouseY);
        g.p.flushText();
        HoloDraw.additive();
        BridgePrograms.WIRES.bind(f);
        program.safeGetUniform("Pose").set(g.p.graphics.pose().last().pose());
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        try {
            for (int pass = 0; pass < 2; pass++) {
                RenderSystem.depthFunc(pass == 0 ? GL11.GL_GREATER : GL11.GL_LEQUAL);
                var buffer = HoloDraw.begin();
                for (var run : paths) {
                    var bus = buses[run.label()];
                    if (bus != null) {
                        double alpha = light * (pass == 0 ? .6 : 1) * (focus == 0 || focus == run.label() ? 1 : .22);
                        line(buffer, g, camera, run, trace.progress(bus), high, alpha, picking && pass == 1);
                    }
                }
                HoloDraw.end();
            }
        } finally {
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            HoloDraw.normal();
            HoloDraw.restore();
        }
        if (hovered != null) {
            var net = hovered;
            var spot = new Box((int) f.mouseX - 2, (int) f.mouseY - 2, 5, 5);
            g.hit(spot, () -> {
                if (trace.progress(net) < 1) {
                    trace.prefer(net);
                } else {
                    var pick = AimSpec.Salvo.network(net.index(), net.version(),
                            order != null && order.destroy(), order != null && order.spread());
                    screen.submitSet(token, pick.argument());
                }
            }, null);
        }
    }

    private void line(BufferBuilder buffer, BridgeGlass g, HoloCam camera, Run run,
            double progress, double cut, double opacity, boolean picking) {
        boolean finding = progress < 1;
        double front = progress * (far[run.label()] + 6);
        if (finding && (run.distance() < 0 || front <= run.distance())) {
            return;
        }
        double start = 0, end = finding ? Math.min(1, (front - run.distance()) / run.length()) : 1;
        double x = run.x() / 32767., y = run.y() / 32767., z = run.z() / 32767.;
        double u = (run.u() - run.x()) / 32767., v = (run.v() - run.y()) / 32767., w = (run.w() - run.z()) / 32767.;
        if (v > 0) {
            end = Math.min(end, (cut - y) / v);
        } else if (v < 0) {
            start = Math.max(start, (cut - y) / v);
        } else if (y > cut) {
            return;
        }
        if (start >= end || !camera.project(x + u * start, y + v * start, z + w * start, a)
                || !camera.project(x + u * end, y + v * end, z + w * end, b)) {
            return;
        }
        double dx = b[0] - a[0], dy = b[1] - a[1], length = Math.hypot(dx, dy);
        if (length < .001) {
            return;
        }
        if (picking) {
            double mx = g.f.mouseX - a[0], my = g.f.mouseY - a[1];
            double t = Math.min(1, Math.max(0, (mx * dx + my * dy) / (length * length)));
            double dist = (mx - t * dx) * (mx - t * dx) + (my - t * dy) * (my - t * dy);
            if (dist < nearest) {
                nearest = dist;
                hovered = buses[run.label()];
            }
        }
        double perCell = Math.sqrt(u * u + v * v + w * w) / run.length();
        for (int i = 0; i < 4; i++) {
            var p = i < 2 ? a : b;
            double d = run.distance() + run.length() * (i < 2 ? start : end);
            int code = run.distance() < 0 ? 0 : 1 + (int) Math.round(finding ? front - d : d);
            int packed = Math.min(65535, code) << 8 | run.label() | (finding ? 16 : 0);
            double width = Math.max(.275 * g.k, .30 * perCell * p[3]) / length;
            double offset = i == 0 || i == 3 ? width : -width;
            HoloDraw.vertex(buffer, p[0] - dy * offset, p[1] + dx * offset, p[2],
                    HoloDraw.argb(opacity * g.p.alpha, packed));
        }
    }
}
