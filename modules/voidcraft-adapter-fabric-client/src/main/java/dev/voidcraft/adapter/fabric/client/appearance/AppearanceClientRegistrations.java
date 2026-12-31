package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceRegistrations;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.space.PlacedBlocks;
import dev.voidcraft.model.space.BlockCell;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/** Wires the appearance tool's client half: its channel, its panel, its corners and its outline. */
public final class AppearanceClientRegistrations {

    private AppearanceClientRegistrations() {
    }

    private static boolean supported(Minecraft client, Level level) {
        if (!(level instanceof PlacedBlocks.Aboard)) {
            return level == client.level;
        }
        if (client.player != null) {
            client.player.displayClientMessage(Component.translatable("voidcraft.appearance.private_level"), true);
        }
        return false;
    }

    /** Registers everything, once at client initialization. */
    public static void registerAll() {
        AppearanceClientNetworking.registerAll();
        AppearanceOutline.registerAll();
        AppearanceRegistrations.installClientHooks(new AppearanceRegistrations.ClientHooks() {
            @Override
            public Level storage(Level level, BlockHitResult hit) {
                return ClientBlock.hit(level, hit).level();
            }

            @Override
            public void openFor(Level level, BlockHitResult hit) {
                Minecraft client = Minecraft.getInstance();
                // The use event fires inside the click, before the screen may change; open on the next frame.
                ClientBlock block = ClientBlock.hit(level, hit);
                Level host = client.level;
                long visit = AppearanceClientNetworking.visit();
                client.tell(() -> {
                    if (AppearanceClientNetworking.current(visit) && host == client.level
                            && block.current(host) && supported(client, block.level())) {
                        client.setScreen(AppearanceScreen.forBlock(block));
                    }
                });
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
                Level level = AppearanceCorners.level();
                long visit = AppearanceClientNetworking.visit();
                client.tell(() -> {
                    if (AppearanceClientNetworking.current(visit) && level != null
                            && level == AppearanceCorners.level() && supported(client, level)
                            && first.equals(AppearanceCorners.first()) && second.equals(AppearanceCorners.second())) {
                        client.setScreen(AppearanceScreen.forCorners(level, first));
                    }
                });
            }

            @Override
            public void markCorner(Level level, BlockPos pos, boolean second) {
                Minecraft client = Minecraft.getInstance();
                ClientBlock block = client.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(pos)
                        ? ClientBlock.hit(level, hit) : new ClientBlock(level, pos);
                if (block.current(client.level) && supported(client, block.level())) {
                    AppearanceCorners.mark(block.level(), block.pos(), second);
                }
            }
        });
    }
}
