package dev.voidcraft.adapter.fabric.client.gamepad;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Pad.Tune;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

/** Draws every piece of the controller's interface. Places and sizes are in the screen's own coordinates. */
final class PadArt {

    static final int ACCENT = 0xFF4FE0FF;
    static final int GOLD = 0xFFFFCC5E;
    static final int WHITE = 0xFFF2FCFF;
    static final int SOFT = 0xFFA9DCEB;
    static final int FAINT = 0xFF6F9DAE;

    /** Where the controller's picture has its sticks, its D-pad and its face buttons, in hundredths of its width. */
    private static final float[] LEFT_STICK_HIGH = {-24, -7, -12.5f, 9};
    private static final float[] LEFT_STICK_LOW = {-13, 9, -25, -6.5f};
    private static final float[] RIGHT_STICK = {12.5f, 9, 24, -7};
    /** Each button's place on the picture, by its physical number; the D-pad's are from its own middle. */
    private static final float[][] PLACES = {{0, 6.2f}, {6.2f, 0}, {-6.2f, 0}, {0, -6.2f}, {-27, -18.4f}, {27, -18.4f},
        {-7, -8.5f}, {7, -8.5f}, {0, -11}, {0, 0}, {0, 0}, {0, -4.4f}, {4.4f, 0}, {0, 4.4f}, {-4.4f, 0}, {-27, -25},
        {27, -25}};

    private static final ResourceLocation ICONS = new ResourceLocation("voidcraft", "textures/gui/pad/icons.png");
    private static final ResourceLocation BUTTONS = new ResourceLocation("voidcraft", "textures/gui/pad/buttons.png");
    private static final int CELL = 64;
    private static final int BUTTON_COUNT = 17;
    private static final long START = System.nanoTime();

    private PadArt() {
    }

    /** @return seconds, wrapped so that a shader's float never grows coarse; still for who wants less motion */
    static float time(boolean still) {
        return still ? 0 : (float) ((System.nanoTime() - START) / 1e9 % 3600);
    }

    private static void set(ShaderInstance shader, String name, float... values) {
        var uniform = shader.safeGetUniform(name);
        switch (values.length) {
            case 1 -> uniform.set(values[0]);
            case 2 -> uniform.set(values[0], values[1]);
            case 3 -> uniform.set(values[0], values[1], values[2]);
            default -> uniform.set(values[0], values[1], values[2], values[3]);
        }
    }

    private static boolean piece(GuiGraphics g, PadShaders.Part part, double x, double y, double w, double h,
            Consumer<ShaderInstance> uniforms) {
        ShaderInstance shader = PadShaders.get(part);
        if (shader == null) {
            return false;
        }
        g.flush();
        try {
            set(shader, "Size", (float) w, (float) h);
            set(shader, "Time", time(AccessibilityHolder.get().motionReduced()));
            set(shader, "Accent", .31f, .88f, 1);
            uniforms.accept(shader);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableDepthTest();
            RenderSystem.setShader(() -> shader);
            var matrix = g.pose().last().pose();
            var builder = Tesselator.getInstance().getBuilder();
            builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            builder.vertex(matrix, (float) x, (float) (y + h), 0).uv(0, 1).endVertex();
            builder.vertex(matrix, (float) (x + w), (float) (y + h), 0).uv(1, 1).endVertex();
            builder.vertex(matrix, (float) (x + w), (float) y, 0).uv(1, 0).endVertex();
            builder.vertex(matrix, (float) x, (float) y, 0).uv(0, 0).endVertex();
            BufferUploader.drawWithShader(builder.end());
            return true;
        } catch (RuntimeException | LinkageError failure) {
            PadShaders.failed(part, failure);
            return false;
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();
        }
    }

    /** Dark glass. */
    static void panel(GuiGraphics g, double x, double y, double w, double h, double alpha, double grid) {
        if (!piece(g, PadShaders.Part.PANEL, x, y, w, h, shader -> {
            set(shader, "Alpha", (float) alpha);
            set(shader, "Grid", (float) grid);
        })) {
            g.fill((int) x, (int) y, (int) (x + w), (int) (y + h), (int) (alpha * 255) << 24 | 0x04182A);
            g.renderOutline((int) x, (int) y, (int) w, (int) h, 0xFF2C8CA6);
        }
    }

    /** Round the control the cursor is on. */
    static void frame(GuiGraphics g, double x, double y, double w, double h, double pressed) {
        double margin = 9;
        if (!piece(g, PadShaders.Part.FRAME, x - margin, y - margin, w + 2 * margin, h + 2 * margin, shader -> {
            set(shader, "Margin", (float) margin);
            set(shader, "Pressed", (float) pressed);
            set(shader, "Alpha", 1);
        })) {
            g.renderOutline((int) x - 1, (int) y - 1, (int) w + 2, (int) h + 2, pressed > .5 ? GOLD : ACCENT);
        }
    }

    /** The pointer itself. */
    static void cursor(GuiGraphics g, double x, double y, double snap, double pressed, boolean framed) {
        double size = 24;
        if (!piece(g, PadShaders.Part.CURSOR, x - size / 2, y - size / 2, size, size, shader -> {
            set(shader, "Snap", (float) snap);
            set(shader, "Framed", framed ? 1 : 0);
            set(shader, "Pressed", (float) pressed);
        })) {
            g.fill((int) x - 4, (int) y, (int) x + 5, (int) y + 1, WHITE);
            g.fill((int) x, (int) y - 4, (int) x + 1, (int) y + 5, WHITE);
        }
    }

    /** A wheel's glass, without its words. */
    static void wheel(GuiGraphics g, double x, double y, double radius, double open, double[] lit, double pointer,
            double push, double hold) {
        double size = radius * 2 / .9;
        if (!piece(g, PadShaders.Part.WHEEL, x - size / 2, y - size / 2, size, size, shader -> {
            set(shader, "Open", (float) open);
            set(shader, "Hold", (float) hold);
            set(shader, "Pointer", (float) pointer);
            set(shader, "Push", (float) push);
            set(shader, "LitA", (float) lit[0], (float) lit[1], (float) lit[2], (float) lit[3]);
            set(shader, "LitB", (float) lit[4], (float) lit[5], (float) lit[6], (float) lit[7]);
        })) {
            g.fill((int) (x - radius), (int) (y - radius), (int) (x + radius), (int) (y + radius), 0xDF041225);
            for (int i = 0; i < lit.length; i++) {
                if (lit[i] > .5) {
                    double a = i * Math.PI / 4;
                    int cx = (int) (x + Math.sin(a) * radius * .68);
                    int cy = (int) (y - Math.cos(a) * radius * .68);
                    g.fill(cx - 24, cy - 18, cx + 24, cy + 18, 0xFF0D6C85);
                }
            }
        }
    }

    /** The player's controller, as it is being used now. */
    static void body(GuiGraphics g, double x, double y, double w, Layout layout, Sample now, int hot) {
        double h = w * .72;
        float[] left = layout == Layout.PS ? LEFT_STICK_LOW : LEFT_STICK_HIGH;
        if (!piece(g, PadShaders.Part.BODY, x, y, w, h, shader -> {
            set(shader, "Sticks", (float) now.lx(), (float) now.ly(), (float) now.rx(), (float) now.ry());
            set(shader, "Pulls", (float) Math.abs(now.lt()), (float) Math.abs(now.rt()));
            String[] names = {"DownA", "DownB", "DownC", "DownD"};
            for (int i = 0; i < names.length; i++) {
                set(shader, names[i], down(now, i * 4), down(now, i * 4 + 1), down(now, i * 4 + 2),
                        down(now, i * 4 + 3));
            }
            set(shader, "Hot", hot);
            set(shader, "Left", left);
            set(shader, "Right", RIGHT_STICK);
        })) {
            panel(g, x, y, w, h, .8, 0);
        }
    }

    private static float down(Sample now, int button) {
        return now.down(button) ? 1 : 0;
    }

    /** @return where a button is on {@link #body}, in hundredths of its width from its middle */
    static float[] place(Layout layout, int button) {
        float[] left = layout == Layout.PS ? LEFT_STICK_LOW : LEFT_STICK_HIGH;
        float[] own = PLACES[button];
        if (button < 4) {
            return new float[] {RIGHT_STICK[2] + own[0], RIGHT_STICK[3] + own[1]};
        } else if (button == 9) {
            return new float[] {left[0], left[1]};
        } else if (button == 10) {
            return new float[] {RIGHT_STICK[0], RIGHT_STICK[1]};
        } else if (button >= 11 && button <= 14) {
            return new float[] {left[2] + own[0], left[3] + own[1]};
        }
        return own;
    }

    /** A stick's dead zone, where it is pushed, and what the game gets. */
    static void stick(GuiGraphics g, double x, double y, double size, double[] raw, double outX, double outY,
            Tune tune) {
        if (!piece(g, PadShaders.Part.STICK, x, y, size, size, shader -> {
            set(shader, "Raw", (float) raw[0], (float) raw[1]);
            set(shader, "Out", (float) outX, (float) outY);
            set(shader, "Inner", (float) tune.inner());
            set(shader, "Outer", (float) tune.outer());
        })) {
            g.renderOutline((int) x, (int) y, (int) size, (int) size, ACCENT);
            int cx = (int) (x + size / 2 * (1 + raw[0]));
            int cy = (int) (y + size / 2 * (1 + raw[1]));
            g.fill(cx - 2, cy - 2, cx + 3, cy + 3, WHITE);
        }
    }

    static void icon(GuiGraphics g, PadIcon icon, double x, double y, double size, int color) {
        sheet(g, ICONS, icon.ordinal() % PadIcon.ACROSS, icon.ordinal() / PadIcon.ACROSS, PadIcon.ACROSS,
                PadIcon.ROWS, x, y, size, color);
    }

    static void button(GuiGraphics g, Layout layout, int button, double x, double y, double size) {
        button(g, layout, button, x, y, size, 1);
    }

    static void button(GuiGraphics g, Layout layout, int button, double x, double y, double size, double alpha) {
        sheet(g, BUTTONS, button, layout.ordinal(), BUTTON_COUNT, Layout.values().length, x, y, size,
                (int) Math.round(255 * Math.max(0, Math.min(1, alpha))) << 24 | 0xFFFFFF);
    }

    private static void sheet(GuiGraphics g, ResourceLocation texture, int column, int row, int across, int rows,
            double x, double y, double size, int color) {
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor((color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f,
                (color >>> 24) / 255f);
        g.pose().pushPose();
        g.pose().translate(x - size / 2, y - size / 2, 0);
        g.pose().scale((float) (size / CELL), (float) (size / CELL), 1);
        g.blit(texture, 0, 0, CELL, CELL, column * CELL, row * CELL, CELL, CELL, across * CELL, rows * CELL);
        g.pose().popPose();
        RenderSystem.setShaderColor(1, 1, 1, 1);
    }

    /** Centred words, smaller where they would not fit, in up to two lines. */
    static void words(GuiGraphics g, Font font, Component text, double x, double y, double width, double scale,
            int color) {
        var lines = font.split(text, (int) Math.max(8, width / scale));
        double least = scale;
        if (lines.size() > 2) {
            least = scale * .8;
            lines = font.split(text, (int) Math.max(8, width / least));
        }
        int count = Math.min(2, lines.size());
        double top = y - count * 9 * least / 2;
        for (int i = 0; i < count; i++) {
            line(g, font, lines.get(i), x, top + i * 9 * least, least, color);
        }
    }

    /** One line, smaller where it would not fit: from {@code x} on, round it, or up to it, as {@code side} says. */
    static void fitted(GuiGraphics g, Font font, Component text, double x, double y, double room, int side,
            int color) {
        int wide = Math.max(1, font.width(text));
        double scale = Math.max(.5, Math.min(1, room / wide));
        double w = wide * scale;
        g.pose().pushPose();
        g.pose().translate(side < 0 ? x : side > 0 ? x - w : x - w / 2, y + 4 * (1 - scale), 0);
        g.pose().scale((float) scale, (float) scale, 1);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    private static void line(GuiGraphics g, Font font, FormattedCharSequence text, double x, double y, double scale,
            int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale((float) scale, (float) scale, 1);
        g.drawString(font, text, -font.width(text) / 2, 0, color, true);
        g.pose().popPose();
    }

    /** One line of hints on glass, centred at the foot of the screen, smaller where it would not fit. */
    static void hints(GuiGraphics g, Font font, Component text, int width, int height) {
        int wide = font.width(text);
        double scale = Math.min(1, (width - 24.0) / Math.max(1, wide));
        double w = wide * scale + 18;
        panel(g, width / 2.0 - w / 2, height - 18, w, 16, .72, 0);
        line(g, font, text.getVisualOrderText(), width / 2.0, height - 10 - 4 * scale, scale, WHITE);
    }
}
