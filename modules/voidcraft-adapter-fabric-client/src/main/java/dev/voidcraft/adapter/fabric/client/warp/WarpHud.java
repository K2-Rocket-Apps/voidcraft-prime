package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.warp.WarpPalette;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * The warp effects' screen layer (Issue #43's effects overhaul), drawn over the whole view from {@link WarpClient}'s
 * visuals, so it is felt in a corridor with no window as well as on the bridge: a vignette that closes in through the
 * spin-up and holds through the tunnel, rimmed with the field's colour; speed lines racing out from the middle of the
 * view in transit; a charge reticle that fills round the crosshair as the bubble forms; the flash, with a shock ring
 * thrown across the view, when the bubble forms and when it collapses; and a red rim when the field shudders or an
 * emergency field is burning. The browser prototype in {@code verification/warp-visuals/prototype/index.html} is this
 * class line for line. Reduced motion stops the lines and the reticle's spin; reduced flash removes the flash and the
 * flicker.
 */
final class WarpHud {

    private static final int RING_SEGMENTS = 48;
    private static final int[] VIGNETTE = {0, 3, 14};
    private static final int[] DANGER = {255, 30, 20};
    private static final int[] RED_FLASH = {255, 64, 48};
    private static final int[] EMERGENCY_FLASH = {255, 220, 180};
    private static final int[] FLASH = {221, 238, 255};
    private static final int[] WHITE = {255, 255, 255};

    /**
     * One frame of the screen layer.
     *
     * @param tunnel how much of the sky is the tunnel, 0 to 1
     * @param stretch how far spin-up has gone, 0 to 1
     * @param exit the exit shock as the tunnel collapses, 1 falling to 0
     * @param flash how bright the bubble's flash is, 0 to 1 (already 0 under reduced flash)
     * @param shudder how hard the field shudders, 0 to 1
     * @param red whether the flash and the exit are an emergency drop-out's
     * @param emergency whether this is an emergency warp
     * @param seconds the client clock, seconds
     * @param fancy fancy graphics
     * @param reducedMotion whether motion is reduced
     * @param reducedFlash whether flashes and flicker are reduced
     * @param palette {@link WarpPalette}'s colours for the frame
     * @param movie whether the warp has the bridge demo Movie's look: the sky carries the motion, so no speed lines
     *     and no charge reticle are drawn over it, the edges darken less and the flash is the Movie's softer one
     */
    record Frame(double tunnel, double stretch, double exit, double flash, double shudder, boolean red,
            boolean emergency, double seconds, boolean fancy, boolean reducedMotion, boolean reducedFlash,
            int[][] palette, boolean movie) {

        boolean active() {
            return tunnel > 0 || stretch > 0 || exit > 0 || flash > 0 || shudder > 0;
        }
    }

    private WarpHud() {
    }

    /**
     * @param graphics the HUD's graphics
     * @param width the GUI-scaled width
     * @param height the GUI-scaled height
     * @param f the frame
     */
    private static final int[] ROOM_BLUE = {41, 92, 217};
    private static final int[] ROOM_GLOW = {150, 190, 255};

    static void draw(GuiGraphics graphics, int width, int height, Frame f) {
        if (!f.active()) {
            return;
        }
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        Tesselator tesselator = Tesselator.getInstance();
        try {
            // Darkening first, with ordinary blending; every light after it, added.
            // Nothing is begun that would end empty.
            if (vignette(f) > 0) {
                RenderSystem.defaultBlendFunc();
                Pen dark = Pen.begin(tesselator, pose);
                shade(dark, width, height, f);
                tesselator.end();
            }
            if (lit(f)) {
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
                Pen light = Pen.begin(tesselator, pose);
                light(light, width, height, f);
                tesselator.end();
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
        }
    }

    private static void shade(Pen pen, int w, int h, Frame f) {
        double diag = Math.hypot(w, h) / 2;
        pen.annulus(w / 2.0, h / 2.0, diag * 0.42, diag * 1.02, VIGNETTE, 0, vignette(f), RING_SEGMENTS);
    }

    /** @return whether the additive pass draws anything: a vignette's rim, the reticle, the flash or the shudder */
    private static boolean lit(Frame f) {
        return vignette(f) > 0 || f.stretch() > 0 || f.flash() > 0 && !lightsTheWorld(f) || f.shudder() > 0
                && !f.reducedFlash();
    }

    /** @return whether the warp's light falls on the room itself this frame, so none is painted over the screen */
    private static boolean lightsTheWorld(Frame f) {
        return f.movie() && WarpLight.ready();
    }

    /** @return how dark the edges of the view are: closing in through the spin-up, held through the tunnel */
    static double vignette(Frame f) {
        if (lightsTheWorld(f)) {
            return 0;
        }
        return Math.max(f.tunnel() * (f.movie() ? 0.32 : 0.6), Math.max(f.stretch() * 0.45, f.exit() * 0.4));
    }

    private static void light(Pen pen, int w, int h, Frame f) {
        int[][] p = f.palette();
        double cx = w / 2.0;
        double cy = h / 2.0;
        double diag = Math.hypot(w, h) / 2;
        // 1. The vignette's rim, the field's colour.
        double vignette = vignette(f);
        if (vignette > 0) {
            pen.annulus(cx, cy, diag * 0.55, diag * 1.02, f.red() ? DANGER : p[2], 0, vignette * 0.22,
                    RING_SEGMENTS);
        }
        // 2. Speed lines racing out from the middle of the view.
        if (f.tunnel() > 0 && !f.reducedMotion() && !f.movie()) {
            int n = f.fancy() ? 90 : 40;
            for (int i = 0; i < n; i++) {
                double angle = WarpPalette.hash(i, 51) * Math.PI * 2;
                double phase = frac(WarpPalette.hash(i, 52)
                        + f.seconds() * (0.9 + 1.4 * WarpPalette.hash(i, 53)) * (0.5 + 0.5 * f.tunnel()));
                double r0 = diag * (0.3 + 0.75 * phase * phase);
                double length = diag * (0.04 + 0.22 * phase) * (0.6 + 0.4 * WarpPalette.hash(i, 54));
                double alpha = f.tunnel() * 0.4 * Math.sin(phase * Math.PI) * (0.4 + 0.6 * WarpPalette.hash(i, 55));
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                pen.line(cx + cos * r0, cy + sin * r0, cx + cos * (r0 + length), cy + sin * (r0 + length),
                        0.6 + 1.6 * phase, WarpPalette.hash(i, 56) < 0.7 ? p[0] : p[1], alpha);
            }
        }
        // 3. The charge reticle through spin-up: an arc that fills as the bubble forms, and ticks turning round it.
        if (f.stretch() > 0) {
            double s = f.stretch();
            double r = 28 + 10 * (1 - s);
            pen.arc(cx, cy, r, 1.4, 0, Math.PI * 2, p[3], 0.35 * Math.min(1, s * 3));
            pen.arc(cx, cy, r, 1.6, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * s, p[1], 0.95);
            double spin = f.seconds() * (0.6 + 4 * s * s) * (f.reducedMotion() ? 0.1 : 1);
            for (int t = 0; t < 12; t++) {
                double angle = t * Math.PI / 6 + spin;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                pen.line(cx + cos * (r + 5), cy + sin * (r + 5), cx + cos * (r + 10), cy + sin * (r + 10), 1, p[1],
                        0.6 * s);
            }
            if (s > 0.85) {
                double k = (s - 0.85) / 0.15;
                pen.annulus(cx, cy, 0, 6 + 10 * k, p[0], 0.9 * k, 0, 24);
            }
        }
        // 3b. The Movie's room light: in warp the blue of warp space fills where she stands (its "Your ship" bridge
        // is lit [.16, .36, .85] the whole way), breathing a little with the clouds.
        if (f.movie() && !lightsTheWorld(f) && f.tunnel() > 0 && !f.red()) {
            double breath = 0.85 + 0.15 * Math.sin(f.seconds() * 1.3) * Math.sin(f.seconds() * 0.71 + 1);
            pen.rect(0, 0, w, h, ROOM_BLUE, f.tunnel() * 0.075 * breath);
            pen.annulus(cx, cy, 0, diag * 0.7, ROOM_GLOW, f.tunnel() * 0.06 * breath, 0, RING_SEGMENTS);
        }
        // 4. The flash: the bubble forming or collapsing, and a shock ring thrown across the view.
        if (f.flash() > 0 && !lightsTheWorld(f)) {
            double t = 1 - Math.sqrt(f.flash());
            int[] c = f.red() ? RED_FLASH : f.emergency() ? EMERGENCY_FLASH : FLASH;
            pen.rect(0, 0, w, h, c, f.flash() * (f.movie() ? 0.5 : 0.7));
            pen.annulus(cx, cy, 0, diag * 0.5, WHITE, f.flash(), 0, RING_SEGMENTS);
            double r = diag * 1.1 * t;
            pen.annulus(cx, cy, Math.max(0, r - 30 * (1 - t) - 6), r, c, 0, (1 - t) * 0.7, 64);
            pen.annulus(cx, cy, r, r + 10, c, (1 - t) * 0.7, 0, 64);
        }
        // 5. Turbulence and an unstable emergency field: the rim flickers red.
        double burning = f.emergency() && (f.tunnel() > 0 || f.stretch() > 0)
                ? 0.35 + 0.15 * Math.sin(f.seconds() * 6) : 0;
        double danger = Math.max(f.shudder(), burning);
        if (danger > 0 && !f.reducedFlash()) {
            double flicker = f.shudder() > 0 ? 0.5 + 0.5 * Math.sin(f.seconds() * 40) : 1;
            pen.annulus(cx, cy, diag * 0.6, diag * 1.02, DANGER, 0, danger * 0.45 * flicker, RING_SEGMENTS);
        }
    }

    private static double frac(double value) {
        return value - Math.floor(value);
    }

    /** A QUADS buffer in GUI pixels and the flat shapes the layer is drawn with. */
    private record Pen(BufferBuilder buffer, Matrix4f pose) {

        static Pen begin(Tesselator tesselator, Matrix4f pose) {
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            return new Pen(buffer, pose);
        }

        void vertex(double x, double y, int[] rgb, double alpha) {
            buffer.vertex(pose, (float) x, (float) y, 0f).color(rgb[0], rgb[1], rgb[2], WarpPalette.byteOf(alpha))
                    .endVertex();
        }

        /** A ring round a centre whose alpha runs from its inner edge to its outer. */
        void annulus(double cx, double cy, double r0, double r1, int[] rgb, double a0, double a1, int segments) {
            for (int s = 0; s < segments; s++) {
                double t0 = s * Math.PI * 2 / segments;
                double t1 = (s + 1) * Math.PI * 2 / segments;
                vertex(cx + Math.cos(t0) * r0, cy + Math.sin(t0) * r0, rgb, a0);
                vertex(cx + Math.cos(t0) * r1, cy + Math.sin(t0) * r1, rgb, a1);
                vertex(cx + Math.cos(t1) * r1, cy + Math.sin(t1) * r1, rgb, a1);
                vertex(cx + Math.cos(t1) * r0, cy + Math.sin(t1) * r0, rgb, a0);
            }
        }

        /** An even arc of a ring from one angle to another. */
        void arc(double cx, double cy, double r, double half, double from, double to, int[] rgb, double alpha) {
            int steps = Math.max(1, (int) Math.ceil(64 * Math.abs(to - from) / (Math.PI * 2)));
            for (int s = 0; s < steps; s++) {
                double t0 = from + (to - from) * s / steps;
                double t1 = from + (to - from) * (s + 1) / steps;
                vertex(cx + Math.cos(t0) * (r - half), cy + Math.sin(t0) * (r - half), rgb, alpha);
                vertex(cx + Math.cos(t0) * (r + half), cy + Math.sin(t0) * (r + half), rgb, alpha);
                vertex(cx + Math.cos(t1) * (r + half), cy + Math.sin(t1) * (r + half), rgb, alpha);
                vertex(cx + Math.cos(t1) * (r - half), cy + Math.sin(t1) * (r - half), rgb, alpha);
            }
        }

        /** A line that brightens from nothing at its start to its alpha at its end. */
        void line(double x0, double y0, double x1, double y1, double width, int[] rgb, double alpha) {
            double dx = x1 - x0;
            double dy = y1 - y0;
            double length = Math.hypot(dx, dy);
            if (length < 1e-6 || alpha <= 0) {
                return;
            }
            double nx = -dy / length * width / 2;
            double ny = dx / length * width / 2;
            vertex(x0 - nx, y0 - ny, rgb, 0);
            vertex(x0 + nx, y0 + ny, rgb, 0);
            vertex(x1 + nx, y1 + ny, rgb, alpha);
            vertex(x1 - nx, y1 - ny, rgb, alpha);
        }

        void rect(double x0, double y0, double x1, double y1, int[] rgb, double alpha) {
            vertex(x0, y0, rgb, alpha);
            vertex(x0, y1, rgb, alpha);
            vertex(x1, y1, rgb, alpha);
            vertex(x1, y0, rgb, alpha);
        }
    }
}
