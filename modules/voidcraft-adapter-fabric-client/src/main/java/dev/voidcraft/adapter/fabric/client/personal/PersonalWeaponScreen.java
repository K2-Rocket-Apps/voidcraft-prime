package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotProfile;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

/**
 * The phaser's settings (ADR-0149): one key a setting the weapon offers, its output in EU, and the weapon's capacitor,
 * cell and heat. Opened by sneak and right-click, or the rebindable settings key; a click or a number key selects, and
 * the server decides whether it takes. The game keeps running behind it.
 */
public final class PersonalWeaponScreen extends Screen {

    private static final int WIDTH = 236;
    private static final int HEIGHT = 128;
    private static final int KEY_HEIGHT = 18;

    public PersonalWeaponScreen() {
        super(Component.translatable("voidcraft.phaser.settings.title"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        ItemStack stack = client.player == null ? ItemStack.EMPTY : client.player.getMainHandItem();
        if (!(stack.getItem() instanceof PhaserItem phaser) || client.level == null) {
            onClose();
            return;
        }
        PersonalWeaponTuning tuning = phaser.tuning();
        long now = client.level.getGameTime();
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, now), tuning,
                now);
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        HoloChrome.panel(graphics, x, y, WIDTH, HEIGHT, HoloChrome.argb(0xFF, 0xFFC23A));
        graphics.drawString(font, Component.translatable(stack.getDescriptionId()), x + 8, y + 6, 0xFFE8F2F8, false);
        graphics.drawString(font, title, x + WIDTH - 8 - font.width(title), y + 6, 0xFF9FB8C8, false);
        List<PersonalFireSetting> settings = tuning.settings();
        int keyWidth = (WIDTH - 16 - (settings.size() - 1) * 4) / settings.size();
        for (int i = 0; i < settings.size(); i++) {
            PersonalFireSetting setting = settings.get(i);
            int kx = x + 8 + i * (keyWidth + 4);
            int ky = y + 22;
            boolean hovered = mouseX >= kx && mouseX < kx + keyWidth && mouseY >= ky && mouseY < ky + KEY_HEIGHT;
            int accent = setting == PersonalFireSetting.STUN ? 0x4FD8FF
                    : setting == PersonalFireSetting.MAXIMUM ? 0xFF6A2A
                    : setting == PersonalFireSetting.CUTTING ? 0xFF7A1E : 0xFFC23A;
            HoloChrome.key(graphics, font, kx, ky, keyWidth, KEY_HEIGHT,
                    Component.translatable("voidcraft.phaser.setting_short." + setting.key()), true,
                    hovered || setting == state.setting(), accent);
            PersonalShotProfile shot = tuning.shot(setting).orElseThrow();
            Component detail = Component.literal((i + 1) + " · " + shot.energyEu() + " EU");
            graphics.drawString(font, detail, kx + (keyWidth - font.width(detail)) / 2, ky + KEY_HEIGHT + 3,
                    setting == state.setting() ? 0xFFFFFFFF : 0xFF7F96A6, false);
        }
        int barWidth = WIDTH - 80;
        row(graphics, x, y + 60, "voidcraft.phaser.settings.capacitor", state.capacitorEu() + " / "
                + tuning.capacitorCapacityEu() + " EU", (int) (barWidth * state.capacitorMilli()
                / tuning.capacitorCapacityMilli()), barWidth, 0xFFC23A);
        row(graphics, x, y + 76, "voidcraft.phaser.settings.cell", state.cellInstalled()
                ? state.cellEu() + " / " + tuning.cellCapacityEu() + " EU" : "--", state.cellInstalled()
                ? (int) (barWidth * state.cellMilli() / tuning.cellCapacityMilli()) : 0, barWidth, 0x4FD8FF);
        row(graphics, x, y + 92, "voidcraft.phaser.settings.heat", state.tripped() ? "TRIP" : state.heat() + "",
                (int) Math.min(barWidth, (long) barWidth * state.heat() / tuning.tripHeat()), barWidth,
                state.tripped() ? 0xFF3A2A : PersonalEnergyMath.warning(state, tuning) ? 0xFF8A2A : 0x8AE07A);
        Component recharge = Component.translatable("voidcraft.phaser.settings.recharge",
                String.format(java.util.Locale.ROOT, "%.1f", tuning.rechargeMilliEuPerTick() * 20.0 / 1000.0));
        graphics.drawString(font, recharge, x + 8, y + HEIGHT - 14, 0xFF7F96A6, false);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void row(GuiGraphics graphics, int x, int y, String key, String value, int filled, int barWidth,
            int colour) {
        graphics.drawString(font, Component.translatable(key), x + 8, y, 0xFF9FB8C8, false);
        HoloChrome.bar(graphics, x + 64, y + 2, barWidth - 40, 5, Math.max(0, Math.min(barWidth - 40,
                filled * (barWidth - 40) / Math.max(1, barWidth))), HoloChrome.argb(0xFF, colour));
        graphics.drawString(font, value, x + WIDTH - 8 - font.width(value), y, 0xFFE8F2F8, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Minecraft client = Minecraft.getInstance();
        ItemStack stack = client.player == null ? ItemStack.EMPTY : client.player.getMainHandItem();
        if (button == 0 && stack.getItem() instanceof PhaserItem phaser) {
            List<PersonalFireSetting> settings = phaser.tuning().settings();
            int keyWidth = (WIDTH - 16 - (settings.size() - 1) * 4) / settings.size();
            int x = (width - WIDTH) / 2;
            int y = (height - HEIGHT) / 2 + 22;
            for (int i = 0; i < settings.size(); i++) {
                int kx = x + 8 + i * (keyWidth + 4);
                if (mouseX >= kx && mouseX < kx + keyWidth && mouseY >= y && mouseY < y + KEY_HEIGHT) {
                    PersonalWeaponClient.select(settings.get(i));
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        Minecraft client = Minecraft.getInstance();
        ItemStack stack = client.player == null ? ItemStack.EMPTY : client.player.getMainHandItem();
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_9 && stack.getItem() instanceof PhaserItem phaser) {
            List<PersonalFireSetting> settings = phaser.tuning().settings();
            int index = key - GLFW.GLFW_KEY_1;
            if (index < settings.size()) {
                PersonalWeaponClient.select(settings.get(index));
                return true;
            }
        }
        return super.keyPressed(key, scanCode, modifiers);
    }
}
