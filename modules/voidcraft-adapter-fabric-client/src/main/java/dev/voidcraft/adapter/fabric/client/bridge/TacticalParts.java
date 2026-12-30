package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.client.tactical.holo.HoloCam;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.opengl.GL11;

/** Component geometry uses the hull's retained depth, including the cut plane. */
final class TacticalParts {
    private record Box(double x, double y, double z, double radius, int colour) {
    }

    private final List<Box> boxes = new ArrayList<>();

    void reset() {
        boxes.clear();
    }

    void add(double x, double y, double z, double radius, int rgb, double alpha, int kind) {
        int level = (int) Math.round(31 * Math.min(1, alpha));
        if (level > 0) {
            boxes.add(new Box(x, y, z, radius, rgb & 0xffffff | (kind * 32 + level) << 24));
        }
    }

    void draw(BridgeGlass g, HoloCam eye, double yaw, double pitch, double cx, double cy, double unit, double back) {
        if (boxes.isEmpty()) {
            return;
        }
        g.p.flushText();
        HoloDraw.normal();
        RenderSystem.enableDepthTest();
        try {
            pass(g, eye, yaw, pitch, cx, cy, unit, back, true);
            pass(g, eye, yaw, pitch, cx, cy, unit, 1, false);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            HoloDraw.normal();
            HoloDraw.restore();
        }
    }

    private void pass(BridgeGlass g, HoloCam eye, double yaw, double pitch, double cx, double cy, double unit,
            double strength, boolean hidden) {
        var pass = hidden ? BridgePrograms.PARTS_BACK : BridgePrograms.PARTS;
        var program = pass.shader();
        if (program == null || program.getUniform("Pose") == null) {
            return;
        }
        pass.bind(g.f);
        program.safeGetUniform("Eye").set((float) eye.eyeX(), (float) eye.eyeY(), (float) eye.eyeZ(), (float) unit);
        program.safeGetUniform("Turn").set((float) Math.cos(yaw), (float) Math.sin(yaw),
                (float) Math.cos(pitch), (float) Math.sin(pitch));
        program.safeGetUniform("Lens").set((float) cx, (float) cy, (float) eye.focal(), (float) g.p.alpha);
        program.safeGetUniform("Pose").set(g.p.graphics.pose().last().pose());
        program.safeGetUniform("Pass").set((float) strength, hidden ? 1f : 0f);
        RenderSystem.depthFunc(hidden ? GL11.GL_GREATER : GL11.GL_LEQUAL);
        RenderSystem.depthMask(!hidden);
        var buffer = HoloDraw.begin();
        for (var b : boxes) {
            double dx = eye.eyeX() - b.x, dy = eye.eyeY() - b.y, dz = eye.eyeZ() - b.z;
            double bias = .6 * unit / Math.max(.001, Math.sqrt(dx * dx + dy * dy + dz * dz));
            double x = b.x + bias * dx, y = b.y + bias * dy, z = b.z + bias * dz;
            double sx = Math.copySign(b.radius, dx), sy = Math.copySign(b.radius, dy);
            double sz = Math.copySign(b.radius, dz);
            for (int side = 0; side < 3; side++) {
                for (int j = 0; j < 4; j++) {
                    int u = j == 1 || j == 2 ? 1 : -1, v = j >= 2 ? 1 : -1;
                    HoloDraw.vertex(buffer, x + sx * (side == 1 ? 1 : u), y + sy * (side == 0 ? 1 : v),
                            z + sz * (side == 2 ? 1 : side == 1 ? u : v), b.colour);
                }
            }
        }
        HoloDraw.end();
    }
}
