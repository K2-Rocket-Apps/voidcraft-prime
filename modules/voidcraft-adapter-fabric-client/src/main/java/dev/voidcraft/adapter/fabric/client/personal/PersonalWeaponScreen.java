package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.personal.PersonalSight;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotProfile;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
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
 * The phaser's settings (ADR-0149): one key a setting the weapon offers, its output in EU, the weapon's capacitor,
 * cell and heat, and its optics (the holographic sight switch and the rifle scope's magnification, ADR-0149
 * Amendment 2). Opened by sneak and right-click, or the rebindable settings key; a click or a number key selects, and
 * the server decides whether it takes. The game keeps running behind it.
 */
public final class PersonalWeaponScreen extends Screen implements FocusSurface {

    private static final int WIDTH = 236;
    private static final int HEIGHT = 154;
    private static final int OPTICS_Y = 110;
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
        ItemStack stack = client.player == null ? ItemStack.EMPTY : PhaserItem.weapon(client.player);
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
            // Small, so five settings' labels fit under their keys at any GUI scale.
            graphics.pose().pushPose();
            graphics.pose().translate(kx + (keyWidth - font.width(detail) * 0.75f) / 2.0f, ky + KEY_HEIGHT + 4, 0);
            graphics.pose().scale(0.75f, 0.75f, 1.0f);
            graphics.drawString(font, detail, 0, 0, setting == state.setting() ? 0xFFFFFFFF : 0xFF7F96A6, false);
            graphics.pose().popPose();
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
        graphics.drawString(font, Component.translatable("voidcraft.phaser.settings.optics"), x + 8,
                y + OPTICS_Y + 5, 0xFF9FB8C8, false);
        int[] holoKey = holoKey(x, y);
        boolean holoHover = inside(mouseX, mouseY, holoKey);
        HoloChrome.key(graphics, font, holoKey[0], holoKey[1], holoKey[2], holoKey[3],
                Component.translatable(PersonalOptics.holoSight() ? "voidcraft.phaser.settings.holo_on"
                        : "voidcraft.phaser.settings.holo_off"), true, holoHover || PersonalOptics.holoSight(),
                0x4FE8FF);
        if (phaser.family() == PersonalWeaponFamily.RIFLE) {
            int[] scopeKey = scopeKey(x, y);
            HoloChrome.key(graphics, font, scopeKey[0], scopeKey[1], scopeKey[2], scopeKey[3],
                    Component.translatable("voidcraft.phaser.settings.scope", PersonalOptics.rifleZoom()), true,
                    inside(mouseX, mouseY, scopeKey), 0x4FE8FF);
        }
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

    private int[] holoKey(int x, int y) {
        return new int[] {x + 64, y + OPTICS_Y, 92, KEY_HEIGHT};
    }

    private int[] scopeKey(int x, int y) {
        return new int[] {x + 160, y + OPTICS_Y, WIDTH - 168, KEY_HEIGHT};
    }

    private static boolean inside(double mouseX, double mouseY, int[] key) {
        return mouseX >= key[0] && mouseX < key[0] + key[2] && mouseY >= key[1] && mouseY < key[1] + key[3];
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Minecraft client = Minecraft.getInstance();
        ItemStack stack = client.player == null ? ItemStack.EMPTY : PhaserItem.weapon(client.player);
        if (button == 0 && stack.getItem() instanceof PhaserItem phaser) {
            int left = (width - WIDTH) / 2;
            int top = (height - HEIGHT) / 2;
            if (inside(mouseX, mouseY, holoKey(left, top))) {
                PersonalOptics.holoSight(!PersonalOptics.holoSight());
                return true;
            }
            if (phaser.family() == PersonalWeaponFamily.RIFLE
                    && inside(mouseX, mouseY, scopeKey(left, top))) {
                int next = PersonalSight.nextZoom(PersonalOptics.rifleZoom(), 1);
                PersonalOptics.rifleZoom(next == PersonalOptics.rifleZoom() ? PersonalSight.RIFLE_ZOOMS.get(0) : next);
                return true;
            }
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
        ItemStack stack = client.player == null ? ItemStack.EMPTY : PhaserItem.weapon(client.player);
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

    @Override
    public void controls(java.util.List<Focus> targets) {
        if (minecraft.player == null || !(minecraft.player.getMainHandItem().getItem() instanceof PhaserItem gun)) {
            return;
        }
        int x = (width - WIDTH) / 2;
        int y = (height - HEIGHT) / 2;
        int count = gun.tuning().settings().size();
        int wide = (WIDTH - 16 - (count - 1) * 4) / Math.max(1, count);
        for (int i = 0; i < count; ++i) {
            targets.add(new Focus(x + 8 + i * (wide + 4), y + 22, wide, KEY_HEIGHT));
        }
        int[] h = holoKey(x, y);
        targets.add(new Focus(h[0], h[1], h[2], h[3]));
        if (gun.family() == PersonalWeaponFamily.RIFLE) {
            int[] s = scopeKey(x, y);
            targets.add(new Focus(s[0], s[1], s[2], s[3]));
        }
    }
}
