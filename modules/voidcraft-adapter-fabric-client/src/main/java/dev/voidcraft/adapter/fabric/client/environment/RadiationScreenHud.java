package dev.voidcraft.adapter.fabric.client.environment;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.environment.EnvironmentLooks;
import dev.voidcraft.contract.environment.EnvironmentLookWire;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Issue #1055: what radiation and a flare look like to the person taking them, on their own screen only.
 *
 * <ul>
 *   <li><b>Radiation</b>: film grain and a sickly edge darkening whose strength follows the dose rate reaching this
 *       player ({@link EnvironmentLooks#grain}): nothing where a body heals, full at the acute line. The grain moves
 *       a few times a second, never faster than {@link EnvironmentLooks#MAX_PULSE_HERTZ}; with reduced flashing it
 *       holds still.</li>
 *   <li><b>Flare</b>: when the star erupts, a soft white surge that fades over two seconds (much weaker with reduced
 *       flashing), and a warm cast while it lasts.</li>
 * </ul>
 *
 * <p>Hidden with the HUD. {@code -Dvoidcraft.environmentVfx=off} draws nothing.
 */
public final class RadiationScreenHud {

    /** Specks of grain at full strength, on a 1080-line screen. */
    private static final int MAX_SPECKS = 900;

    /** Ticks the grain holds one pattern: twenty a second over eight is two and a half a second. */
    private static final int GRAIN_HOLD_TICKS = 8;

    /** Ticks a flare's surge takes to fade. */
    private static final int SURGE_TICKS = 40;

    private static int lastStage;
    private static long surgeTick = Long.MIN_VALUE / 2;

    private RadiationScreenHud() {
    }

    /** Registers the overlay; once, at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(RadiationScreenHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        if (!EnvironmentEffectsRenderer.ENABLED || client.player == null || client.options.hideGui) {
            return;
        }
        EnvironmentLookWire.CrewLook crew = EnvironmentLookClient.crew();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        long tick = EnvironmentLookClient.tick();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        double grain = EnvironmentLooks.grain(crew.doseRateNanoGrayPerSecond());
        if (grain > 0.0) {
            vignette(graphics, width, height, grain);
            specks(graphics, width, height, grain, accessibility.flashReduced() ? 0L : tick / GRAIN_HOLD_TICKS);
        }
        if (crew.flareStage() == 2 && lastStage != 2) {
            surgeTick = tick;
        }
        lastStage = crew.flareStage();
        double age = tick - surgeTick + tickDelta;
        if (age >= 0.0 && age < SURGE_TICKS) {
            double peak = accessibility.flashReduced() ? 0.08 : 0.3;
            int alpha = (int) Math.round(255.0 * peak * (1.0 - age / SURGE_TICKS));
            graphics.fill(0, 0, width, height, alpha << 24 | 0xfff4e0);
        }
        if (crew.flareStage() == 2) {
            int alpha = (int) Math.round(255.0 * 0.06 * Math.min(1.0, crew.flarePeakPermille() / 1_000.0 + 0.3));
            graphics.fill(0, 0, width, height, alpha << 24 | 0xffd080);
        }
    }

    /** A greenish darkening that closes in from the edges as the rate climbs. */
    private static void vignette(GuiGraphics graphics, int width, int height, double grain) {
        int band = (int) Math.round(Math.min(width, height) * (0.12 + 0.18 * grain));
        int edge = (int) Math.round(255.0 * (0.25 + 0.35 * grain)) << 24 | 0x0c1a08;
        int clear = 0x000c1a08;
        graphics.fillGradient(0, 0, width, band, edge, clear);
        graphics.fillGradient(0, height - band, width, height, clear, edge);
        // Vertical gradients only: the side bands are drawn as steps.
        int steps = 8;
        for (int i = 0; i < steps; i++) {
            double fade = 1.0 - (double) i / steps;
            int alpha = (int) Math.round((edge >>> 24) * fade);
            int x0 = band * i / steps;
            int x1 = band * (i + 1) / steps;
            int colour = alpha << 24 | 0x0c1a08;
            graphics.fill(x0, 0, x1, height, colour);
            graphics.fill(width - x1, 0, width - x0, height, colour);
        }
    }

    /** Pale specks scattered over the screen, one pattern per hold. */
    private static void specks(GuiGraphics graphics, int width, int height, double grain, long pattern) {
        int count = (int) Math.round(MAX_SPECKS * grain * (height / 1_080.0 + 0.25));
        long seed = pattern * 0x9E3779B97F4A7C15L + 0x2545F4914F6CDD1DL;
        for (int i = 0; i < count; i++) {
            seed ^= seed << 13;
            seed ^= seed >>> 7;
            seed ^= seed << 17;
            int x = (int) Math.floorMod(seed, (long) width);
            int y = (int) Math.floorMod(seed >>> 20, (long) height);
            int size = (seed & 0x30) == 0 ? 2 : 1;
            int alpha = (int) (40 + (seed >>> 40 & 0x7f) * grain);
            graphics.fill(x, y, x + size, y + size, Math.min(255, alpha) << 24 | 0xd8f0d0);
        }
    }
}
