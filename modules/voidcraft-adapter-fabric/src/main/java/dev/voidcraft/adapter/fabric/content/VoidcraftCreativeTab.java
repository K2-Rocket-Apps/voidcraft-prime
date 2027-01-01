package dev.voidcraft.adapter.fabric.content;

import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import dev.voidcraft.adapter.fabric.repair.RepairRegistrations;
import java.util.Comparator;
import java.util.Set;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** One discoverable tab for player-facing Voidcraft blocks and items. */
public final class VoidcraftCreativeTab {

    private static final ResourceLocation ID = new ResourceLocation("voidcraft", "main");

    /**
     * Voidcraft items kept out of the tab on purpose: the operator-only Annihilator (PR #1077), which players
     * get as the rifle-powered {@code annihilator_player} instead. The tab and Issue #134's real-client check
     * both read this set; {@code VoidcraftCreativeTabTest} names its contents exactly.
     */
    public static final Set<ResourceLocation> WITHHELD = Set.of(PersonalCombatIds.ANNIHILATOR);

    private VoidcraftCreativeTab() {
    }

    /**
     * @param id an item's registry id, or null
     * @return whether the tab shows that item: every {@code voidcraft:} item but the {@link #WITHHELD} ones
     */
    public static boolean shows(ResourceLocation id) {
        return id != null && "voidcraft".equals(id.getNamespace()) && !WITHHELD.contains(id);
    }

    /** Called after all item registrations, so the tab includes the complete palette. */
    public static void register() {
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ID,
                FabricItemGroup.builder()
                        .title(Component.translatable("itemGroup.voidcraft.main"))
                        .icon(() -> new ItemStack(RepairRegistrations.HULL_PLATING_BLOCK))
                        .displayItems((context, entries) -> BuiltInRegistries.ITEM.stream()
                                .filter(item -> shows(BuiltInRegistries.ITEM.getKey(item)))
                                .sorted(Comparator.comparing(item ->
                                        BuiltInRegistries.ITEM.getKey(item).toString()))
                                .forEach(entries::accept))
                        .build());
    }
}
