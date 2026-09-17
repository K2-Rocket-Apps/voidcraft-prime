package dev.voidcraft.adapter.fabric.ewar;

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
 * Registers Issue #36's two placeable emitters.
 *
 * <p>Until this existed, both emitter types could only be installed through the {@code
 * /voidcraftdev} fixture rig, which meant no player could ever build one. ADR-0010 D1 anticipated
 * exactly this — "a later gameplay issue registers its block rule together with the real type it
 * implements" — and the rule lives beside the type in {@code EwarDiscoveryRules}.
 *
 * <p>Plain blocks rather than block entities, matching Issue #33's conduits. An emitter's whole
 * state — mode, heat, cooldown — lives in the component registry and the emitter runtime, keyed by
 * the component the discovery pass authored. A block entity would be a second home for state that
 * already has one, and the first thing to disagree with it.
 *
 * <p>Sturdier than a cable and softer than hull plating. An emitter is delicate equipment bolted to
 * a hull, and its being easier to shoot off than the armour around it is the point: a jammer is
 * something an attacker wants gone, and a ship that could not lose one would never have to defend
 * it.
 */
public final class EwarRegistrations {

    public static final Block JAMMER_ARRAY_BLOCK = block(MapColor.COLOR_PURPLE, 3.0f, 9.0f);
    public static final Block DECOY_LAUNCHER_BLOCK = block(MapColor.COLOR_MAGENTA, 3.0f, 9.0f);

    private EwarRegistrations() {
    }

    /** Registers both emitters exactly once at common initialization. */
    public static void registerAll() {
        registerBlock(EwarIds.JAMMER_ARRAY, JAMMER_ARRAY_BLOCK);
        registerBlock(EwarIds.DECOY_LAUNCHER, DECOY_LAUNCHER_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(JAMMER_ARRAY_BLOCK);
            entries.accept(DECOY_LAUNCHER_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block block(MapColor color, float strength, float resistance) {
        return new Block(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops());
    }
}
