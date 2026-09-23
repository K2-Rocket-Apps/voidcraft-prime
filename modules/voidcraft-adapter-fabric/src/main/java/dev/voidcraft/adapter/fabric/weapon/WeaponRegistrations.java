package dev.voidcraft.adapter.fabric.weapon;

import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers Issue #132's two placeable weapon mount blocks.
 *
 * <p>Until this existed, every weapon in the repository came from the {@code /voidcraftdev}
 * fixture rig, which authors components directly — so no player could arm a ship by hand. ADR-0010
 * D1 anticipated exactly this, and the rule lives beside the type in {@code WeaponDiscoveryRules}.
 *
 * <p>Sturdier than the emitters, matching the fact a mount carries a capacitor and heat sink a
 * shield emitter does not; a spinal mount is heavier still, matching its role as the ship's main
 * gun.
 */
public final class WeaponRegistrations {

    public static final Block BEAM_MOUNT_BLOCK = mount(MapColor.COLOR_RED, 3.5f, 10.0f);
    public static final Block SPINAL_MOUNT_BLOCK = mount(MapColor.COLOR_BLACK, 4.5f, 12.0f);

    private WeaponRegistrations() {
    }

    /** Registers both mount blocks exactly once at common initialization. */
    public static void registerAll() {
        registerBlock(WeaponIds.BEAM_MOUNT, BEAM_MOUNT_BLOCK);
        registerBlock(WeaponIds.SPINAL_MOUNT, SPINAL_MOUNT_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(BEAM_MOUNT_BLOCK);
            entries.accept(SPINAL_MOUNT_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static WeaponMountBlock mount(MapColor color, float strength, float resistance) {
        return new WeaponMountBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops());
    }
}
