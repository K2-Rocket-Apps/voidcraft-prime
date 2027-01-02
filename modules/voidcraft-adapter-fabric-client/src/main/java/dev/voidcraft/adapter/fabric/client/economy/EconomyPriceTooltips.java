package dev.voidcraft.adapter.fabric.client.economy;

import dev.voidcraft.adapter.fabric.economy.EconomyPricePacket;
import dev.voidcraft.model.economy.Credits;
import dev.voidcraft.model.economy.PriceTable;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Shows the server's sell price under every item it buys (ADR-0196). The prices arrive on
 * {@code voidcraft:economy_prices}; they are for reading only, and are forgotten on disconnect.
 */
public final class EconomyPriceTooltips {

    private static volatile Map<String, Long> prices = Map.of();

    private EconomyPriceTooltips() {
    }

    /** Registers the receiver and the tooltip. */
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(EconomyPricePacket.CHANNEL, (client, handler, buf, sender) -> {
            EconomyPricePacket.Prices read = EconomyPricePacket.read(buf);
            client.execute(() -> prices = read.units());
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> prices = Map.of());
        ItemTooltipCallback.EVENT.register((stack, context, lines) -> lines.addAll(lines(stack)));
    }

    /** @return the tooltip lines for a stack, none when the server does not buy it */
    static List<Component> lines(ItemStack stack) {
        if (stack.isEmpty()) {
            return List.of();
        }
        Long units = prices.get(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        if (units == null) {
            return List.of();
        }
        long each = units / PriceTable.UNITS_PER_CENT;
        long all = units * stack.getCount() / PriceTable.UNITS_PER_CENT;
        String text = stack.getCount() > 1 ? "Sells for " + Credits.format(all) + " (" + Credits.format(each)
                + " each)" : "Sells for " + Credits.format(each);
        return List.of(Component.literal(text).withStyle(ChatFormatting.GOLD));
    }
}
