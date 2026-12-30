package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;

/** Exposure and sky colour on Tactical's existing authorised feed. Never requests a second world render. */
final class TacticalOptics {
    private TacticalOptics() {
    }

    static boolean draw(BridgeGlass g, HoloExteriorView.Shown shown, int x, int y, int width, int height) {
        var program = BridgePrograms.OPTICS.shader();
        if (program == null || program.getUniform("Optics") == null || shown.pose().isEmpty()) {
            return false;
        }
        var view = shown.pose().orElseThrow();
        var picture = shown.picture().orElseThrow();
        g.p.flushText();
        g.p.graphics.flush();
        HoloDraw.normal();
        try {
            BridgePrograms.OPTICS.bind(g.f);
            RenderSystem.setShaderTexture(0, picture.texture());
            float half = (float) Math.tan(Math.toRadians(view.verticalFovDegrees()) * .5);
            program.safeGetUniform("Optics").set(picture.uMax(), picture.vMax(), half * 16f / 9f, half);
            program.safeGetUniform("Right").set((float) view.rightX(), (float) view.rightY(), (float) view.rightZ());
            program.safeGetUniform("Up").set((float) view.upX(), (float) view.upY(), (float) view.upZ());
            program.safeGetUniform("Front").set((float) view.forwardX(), (float) view.forwardY(),
                    (float) view.forwardZ());
            var buffer = HoloDraw.begin();
            HoloDraw.quad(buffer, g.p.graphics.pose().last().pose(), x, y, x + width, y + height, 0xffffffff);
            HoloDraw.end();
            return true;
        } finally {
            HoloDraw.restore();
        }
    }
}
