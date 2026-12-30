package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.personal.AxMode;
import dev.voidcraft.adapter.fabric.personal.AxSettings;
import dev.voidcraft.model.personal.AxProfile;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** An operator edits a draft. The live stack only changes after server validation. */
final class AxSettingsScreen extends Screen {
    private static final String[] NAMES = {"Mode", "Ship multiplier", "Beam diameter", "Ray depth", "Fan angle",
            "Blast radius", "Charge ticks", "Firing ticks", "Light %", "Particles", "Cells / tick", "Shake %"};
    private static final String[] PRESETS = {"Light", "Subsystem", "Catastrophic", "Max stress"};
    private int[] values;

    AxSettingsScreen(ItemStack stack) {
        super(Component.literal("AX-07   /   Operator setup"));
        values = AxSettings.of(stack).encode();
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float partial) {
        renderBackground(g);
        int cx = width / 2;
        int top = height / 2 - 111;
        g.fill(cx - 159, top - 4, cx + 159, top + 223, 0xf307111c);
        g.fill(cx - 158, top - 5, cx + 158, top - 3, 0xff000000 | AxMode.values()[values[0]].rgb());
        g.drawString(font, title, cx - 151, top + 3, 0xffe6f3ff);
        g.drawString(font, "SERVER LIMITS", cx + 74, top + 3, 0xff8fa6b9);
        super.render(g, x, y, partial);
    }

    private void button(int x, int y, int w, String name, Runnable press) {
        addRenderableWidget(Button.builder(Component.literal(name), b -> press.run()).bounds(x, y, w, 18).build());
    }

    @Override
    protected void init() {
        int left = width / 2 - 152;
        int top = height / 2 - 111;
        for (int i = 0; i < 4; i++) {
            int n = i;
            button(left + 76 * i, top + 17, 74, PRESETS[i], () -> {
                values = AxProfile.preset(n, values[0]).encode();
                rebuildWidgets();
            });
        }
        for (int i = 0; i < AxProfile.SIZE; i++) {
            int index = i;
            int x = left + i % 2 * 153;
            int y = top + 40 + 22 * (i / 2);
            if (i == 0) {
                button(x, y, 149, AxMode.values()[values[0]].name().replace('_', ' '), () -> {
                    values[0] = (values[0] + 1) % 4;
                    rebuildWidgets();
                });
                continue;
            }
            int min = AxProfile.min(i);
            int range = AxProfile.max(i) - min;
            double v = (values[i] - min) / (double) range;
            var slider = new AbstractSliderButton(x, y, 149, 18, label(i), i == 1 ? Math.pow(v, .25) : v) {
                @Override
                protected void updateMessage() {
                    setMessage(label(index));
                }

                @Override
                protected void applyValue() {
                    values[index] = min + (int) Math.round(range * (index == 1 ? Math.pow(value, 4) : value));
                }
            };
            addRenderableWidget(slider);
        }
        button(left, top + 177, 302, "Apply to held AX-07", () -> {
            var buf = PacketByteBufs.create();
            AxSettings.write(buf, AxProfile.decode(values));
            ClientPlayNetworking.send(AxSettings.CHANNEL, buf);
            onClose();
        });
        button(left, top + 198, 302, "Cancel", this::onClose);
    }

    private Component label(int i) {
        String value = i == 2 ? (values[i] / 10.0) + " m" : i == 6 && values[i] == 0 ? "Instant"
                : String.valueOf(values[i]);
        return Component.literal(NAMES[i] + "  " + value);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
