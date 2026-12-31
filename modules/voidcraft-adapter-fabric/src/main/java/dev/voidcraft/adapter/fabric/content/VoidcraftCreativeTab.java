package dev.voidcraft.adapter.fabric.content;

import dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations;
import dev.voidcraft.adapter.fabric.repair.RepairRegistrations;
import java.util.Comparator;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** One discoverable tab for player-facing Voidcraft blocks and items. */
public final class VoidcraftCreativeTab {

    private static final ResourceLocation ID = new ResourceLocation("voidcraft", "main");

    private VoidcraftCreativeTab() {
    }

    /** Called after all item registrations, so the tab includes the complete palette. */
    public static void register() {
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ID,
                FabricItemGroup.builder()
                        .title(Component.translatable("itemGroup.voidcraft.main"))
                        .icon(() -> new ItemStack(RepairRegistrations.HULL_PLATING_BLOCK))
                        .displayItems((context, entries) -> BuiltInRegistries.ITEM.stream()
                                .filter(item -> "voidcraft".equals(
                                        BuiltInRegistries.ITEM.getKey(item).getNamespace()))
                                .filter(item -> item != PersonalCombatRegistrations.ANNIHILATOR)
                                .sorted(Comparator.comparing(item ->
                                        BuiltInRegistries.ITEM.getKey(item).toString()))
                                .forEach(entries::accept))
                        .build());
    }
}
