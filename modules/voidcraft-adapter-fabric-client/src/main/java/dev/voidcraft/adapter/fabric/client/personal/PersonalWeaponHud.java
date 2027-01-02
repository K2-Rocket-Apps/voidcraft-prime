package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The holder's phaser readout (ADR-0149): a small glass panel beside the hotbar with the setting, the capacitor, the
 * cell and the heat, a status line for what the server last answered, a hit marker on a confirmed hit on a body, and
 * a cyan veil while the holder is stunned. Everything is read from the stack the server keeps current, integrated to
 * the level's own clock; nothing here is a guess about a shot.
 */
public final class PersonalWeaponHud {

    private static final int WIDTH = 132;
    private static final int HEIGHT = 58;

    private PersonalWeaponHud() {
    }

    /** Registers the HUD. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(PersonalWeaponHud::render);
    }

    private static void render(GuiGraphics graphics, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.options.hideGui) {
            return;
        }
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (PersonalCombatRegistrations.stunned(player)) {
            int pulse = (int) (40 + 30 * Math.sin((client.level.getGameTime() + partialTick) * 0.4));
            graphics.fillGradient(0, 0, width, height, HoloChrome.argb(pulse, 0x4FD8FF),
                    HoloChrome.argb(pulse / 2, 0x0A3A5A));
        }
        ItemStack stack = PhaserItem.weapon(player);
        if (!(stack.getItem() instanceof PhaserItem phaser)) {
            return;
        }
        Font font = client.font;
        PersonalWeaponTuning tuning = phaser.tuning(stack);
        long now = client.level.getGameTime();
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, now), tuning,
                now);
        // Beside the hotbar on the side the weapon is not held, so the panel never covers the weapon in first
        // person; above the hotbar when the window is too narrow for that.
        boolean rightHanded = client.options.mainHand().get() == net.minecraft.world.entity.HumanoidArm.RIGHT;
        int x = rightHanded ? width / 2 - 91 - 35 - WIDTH : width / 2 + 91 + 35;
        int y = height - HEIGHT - 4;
        if (x < 2 || x + WIDTH > width - 2) {
            x = rightHanded ? width / 2 - 91 : width / 2 + 91 - WIDTH;
            y = height - HEIGHT - 44;
        }
        int accent = state.setting() == dev.voidcraft.model.personal.PersonalFireSetting.STUN ? 0x4FD8FF
                : state.setting() == dev.voidcraft.model.personal.PersonalFireSetting.MAXIMUM ? 0xFF6A2A : 0xFFC23A;
        var mode = AnnihilatorRenderer.matches(stack)
                ? dev.voidcraft.adapter.fabric.personal.AxMode.of(stack) : null;
        if (mode != null) {
            accent = mode.rgb();
        }
        HoloChrome.panel(graphics, x, y, WIDTH, HEIGHT, HoloChrome.argb(0xFF, accent));
        Component name = stack.getHoverName();
        graphics.drawString(font, name, x + 6, y + (mode == null ? 4 : 3), 0xFFD8E8F0, false);
        if (mode == null) {
            HoloChrome.pill(graphics, font, x + 6, y + 15, WIDTH - 12,
                    Component.translatable("voidcraft.phaser.setting." + state.setting().key()),
                    HoloChrome.argb(0xFF, accent));
        } else {
            graphics.drawString(font, Component.translatable("voidcraft.ax07.mode." + mode.key()),
                    x + 6, y + 11, HoloChrome.argb(0xFF, accent), false);
        }
        int barWidth = WIDTH - 40;
        if (stack.is(PersonalCombatRegistrations.ANNIHILATOR)) {
            var profile = dev.voidcraft.adapter.fabric.personal.AxSettings.of(stack);
            label(graphics, font, "DEV   /   UNLIMITED", x + 6, y + 27);
            label(graphics, font, "HULL   x" + profile.multiplier(), x + 6, y + 36);
            label(graphics, font, "HEAT", x + 6, y + 46);
            double thermal = Math.min(1, state.heat() / (double) tuning.tripHeat());
            HoloChrome.bar(graphics, x + 32, y + 47, barWidth, 4, (int) Math.round(barWidth * thermal),
                    HoloChrome.argb(0xFF, thermal > .85 ? 0xff642d : accent));
            return;
        }
        int capFill = (int) Math.round(barWidth * (double) state.capacitorMilli() / tuning.capacitorCapacityMilli());
        int cellFill = state.cellInstalled()
                ? (int) Math.round(barWidth * (double) state.cellMilli() / tuning.cellCapacityMilli()) : 0;
        int heatFill = (int) Math.round(barWidth * Math.min(1.0, (double) state.heat() / tuning.tripHeat()));
        label(graphics, font, "CAP", x + 6, y + 28);
        HoloChrome.bar(graphics, x + 32, y + 29, barWidth, 4, capFill, HoloChrome.argb(0xFF, accent));
        label(graphics, font, state.cellInstalled() ? "CELL" : "----", x + 6, y + 37);
        HoloChrome.bar(graphics, x + 32, y + 38, barWidth, 4, cellFill, HoloChrome.argb(0xFF, 0x4FD8FF));
        label(graphics, font, "HEAT", x + 6, y + 46);
        int heatColour = state.tripped() ? 0xFF3A2A : PersonalEnergyMath.warning(state, tuning) ? 0xFF8A2A : 0x8AE07A;
        HoloChrome.bar(graphics, x + 32, y + 47, barWidth, 4, heatFill, HoloChrome.argb(0xFF, heatColour));
        Component status = state.tripped() ? Component.translatable("voidcraft.phaser.refusal.overheated")
                : PersonalWeaponClientState.status();
        if (!status.getString().isEmpty()) {
            int colour = state.tripped() ? 0xFFFF5A3A : PersonalWeaponClientState.statusColour();
            graphics.drawCenteredString(font, status, width / 2, height - 72, colour);
        }
        if (PersonalWeaponClientState.showingHitMarker()) {
            int cx = width / 2;
            int cy = height / 2;
            int colour = 0xFFFFFFFF;
            graphics.fill(cx - 6, cy - 6, cx - 3, cy - 5, colour);
            graphics.fill(cx + 3, cy - 6, cx + 6, cy - 5, colour);
            graphics.fill(cx - 6, cy + 5, cx - 3, cy + 6, colour);
            graphics.fill(cx + 3, cy + 5, cx + 6, cy + 6, colour);
        }
    }

    private static void label(GuiGraphics graphics, Font font, String text, int x, int y) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(0.75f, 0.75f, 1.0f);
        graphics.drawString(font, text, 0, 0, 0xFF9FB8C8, false);
        graphics.pose().popPose();
    }
}
