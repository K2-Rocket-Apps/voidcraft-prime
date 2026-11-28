package dev.voidcraft.adapter.fabric.shield;

import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.model.component.ComponentGrade;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers Issue #131's placeable shield emitter block.
 *
 * <p>Until this existed, every emitter in the repository came from the {@code /voidcraftdev}
 * fixture rig, which authors the component directly and assigns its region by a hard-coded loop
 * index — so no player could build a shield array whose face-by-face coverage was their own
 * choice. ADR-0010 D1 anticipated exactly this — "a later gameplay issue registers its block rule
 * together with the real type it implements" — and the rule lives beside the type in
 * {@code ShieldDiscoveryRules}.
 *
 * <p>An emitter a player places helps the face of the hull it is on, whichever way it is turned; one a hull generator
 * built, or one from a world saved before {@link ShieldEmitterBlock} remembered who placed it, still serves the region
 * its ship-local position implies against the ship's own field geometry (ADR-0048 and its Amendment 1).
 * Ratings match {@code ProductionMaterialCatalog}'s existing {@code ship_system}
 * profile, the same one Issue #130's thruster and main-engine blocks use.
 */
public final class ShieldRegistrations {

    /**
     * No emissive or state-driven appearance: the non-goals are explicit that shield visual
     * effect work beyond rendering the block is ADR-0023's, already merged, and out of scope
     * here. A plain {@link Block}, matching {@code ThrusterBlock}'s own precedent of carrying no
     * block-level visual state at all and leaving dynamic presentation to a server-authoritative
     * broadcast pipeline should a later issue want one.
     */
    public static final Block SHIELD_EMITTER_BLOCK =
            emitter(MapColor.COLOR_CYAN, 3.0f, 9.0f, ComponentGrade.STANDARD);

    /**
     * Issue #271's classes: a light emitter adds half a standard emitter's capacity, recharge and
     * cooling and cannot overcharge; a capital one adds four times.
     */
    public static final Block SHIELD_EMITTER_LIGHT_BLOCK =
            emitter(MapColor.COLOR_CYAN, 2.25f, 7.0f, ComponentGrade.LIGHT);
    public static final Block SHIELD_EMITTER_CAPITAL_BLOCK =
            emitter(MapColor.COLOR_CYAN, 4.5f, 13.5f, ComponentGrade.CAPITAL);
    public static final Block SHIELD_EMITTER_SUPERCAPITAL_BLOCK =
            emitter(MapColor.COLOR_CYAN, 4.5f, 13.5f, ComponentGrade.SUPERCAPITAL);
    public static final Block SHIELD_EMITTER_STRATEGIC_BLOCK =
            emitter(MapColor.COLOR_CYAN, 4.5f, 13.5f, ComponentGrade.STRATEGIC);

    private ShieldRegistrations() {
    }

    /** Registers the emitter block exactly once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, ShieldIds.SHIELD_EMITTER, SHIELD_EMITTER_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, ShieldIds.SHIELD_EMITTER,
                new BlockItem(SHIELD_EMITTER_BLOCK, new FabricItemSettings()));
        registerClassVariant(ShieldIds.SHIELD_EMITTER_LIGHT, SHIELD_EMITTER_LIGHT_BLOCK);
        registerClassVariant(ShieldIds.SHIELD_EMITTER_CAPITAL, SHIELD_EMITTER_CAPITAL_BLOCK);
        registerClassVariant(ShieldIds.SHIELD_EMITTER_SUPERCAPITAL, SHIELD_EMITTER_SUPERCAPITAL_BLOCK);
        registerClassVariant(ShieldIds.SHIELD_EMITTER_STRATEGIC, SHIELD_EMITTER_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(SHIELD_EMITTER_BLOCK);
            entries.accept(SHIELD_EMITTER_LIGHT_BLOCK);
            entries.accept(SHIELD_EMITTER_CAPITAL_BLOCK);
            entries.accept(SHIELD_EMITTER_SUPERCAPITAL_BLOCK);
            entries.accept(SHIELD_EMITTER_STRATEGIC_BLOCK);
        });
    }

    private static void registerClassVariant(net.minecraft.resources.ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block emitter(MapColor color, float strength, float resistance, ComponentGrade grade) {
        return new ShieldEmitterBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), ComponentClassStats.shieldEmitter(grade));
    }
}
