package dev.voidcraft.adapter.fabric.assembly;

import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;

/** Registers the assembly-only utility and its menu. */
public final class AssemblyRegistrations {
    public static final ResourceLocation ID = AssemblyIds.SHIP_ASSEMBLY_CORE;
    public static final Block SHIP_ASSEMBLY_CORE_BLOCK = new AssemblyCoreBlock(
            Block.Properties.of().strength(3, 9).sound(SoundType.METAL));
    public static BlockEntityType<AssemblyCoreEntity> entityType;
    public static MenuType<AssemblyMenu> menuType;
    private AssemblyRegistrations() {}

    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, ID, SHIP_ASSEMBLY_CORE_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, ID, new BlockItem(SHIP_ASSEMBLY_CORE_BLOCK, new Item.Properties()));
        entityType = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, ID,
                FabricBlockEntityTypeBuilder.create(AssemblyCoreEntity::new, SHIP_ASSEMBLY_CORE_BLOCK).build());
        menuType = Registry.register(BuiltInRegistries.MENU, ID, new ExtendedScreenHandlerType<>(AssemblyMenu::client));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(e -> e.accept(SHIP_ASSEMBLY_CORE_BLOCK));
        AssemblyNetwork.register();
    }
}
