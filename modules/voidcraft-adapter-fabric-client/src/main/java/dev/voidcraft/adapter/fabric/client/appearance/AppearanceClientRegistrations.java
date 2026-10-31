package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceRegistrations;
import dev.voidcraft.model.space.BlockCell;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;

/** Wires the appearance tool's client half: its channel, its panel, its corners and its outline. */
public final class AppearanceClientRegistrations {

    private AppearanceClientRegistrations() {
    }

    /** Registers everything, once at client initialization. */
    public static void registerAll() {
        AppearanceClientNetworking.registerAll();
        AppearanceOutline.registerAll();
        AppearanceRegistrations.installClientHooks(new AppearanceRegistrations.ClientHooks() {
            @Override
            public void openFor(BlockHitResult hit) {
                Minecraft client = Minecraft.getInstance();
                // The use event fires inside the click, before the screen may change; open on the next frame.
                client.tell(() -> client.setScreen(AppearanceScreen.forBlock(hit.getBlockPos())));
            }

            @Override
            public void openArea() {
                Minecraft client = Minecraft.getInstance();
                BlockCell first = AppearanceCorners.first();
                BlockCell second = AppearanceCorners.second();
                if (first == null || second == null) {
                    if (client.player != null) {
                        client.player.displayClientMessage(
                                Component.translatable("voidcraft.appearance.corner.missing"), true);
                    }
                    return;
                }
                client.tell(() -> client.setScreen(AppearanceScreen.forCorners(first)));
            }

            @Override
            public void markCorner(BlockPos pos, boolean second) {
                AppearanceCorners.mark(pos, second);
            }
        });
    }
}
