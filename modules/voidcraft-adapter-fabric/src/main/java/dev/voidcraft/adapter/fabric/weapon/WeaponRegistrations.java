package dev.voidcraft.adapter.fabric.weapon;

import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.component.ComponentGrade;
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

    public static final Block BEAM_MOUNT_BLOCK =
            mount(MapColor.COLOR_RED, 3.5f, 10.0f, ComponentClassStats.beamMount(ComponentGrade.STANDARD));
    public static final Block SPINAL_MOUNT_BLOCK =
            mount(MapColor.COLOR_BLACK, 4.5f, 12.0f, ComponentClassStats.spinalMount(ComponentGrade.STANDARD));

    /**
     * Issue #271's classes. Softer to break for a light mount and harder for a capital one; what
     * each fires is decided by discovery from its id, not by anything on the block.
     */
    public static final Block BEAM_MOUNT_LIGHT_BLOCK =
            mount(MapColor.COLOR_RED, 2.5f, 8.0f, ComponentClassStats.beamMount(ComponentGrade.LIGHT));
    public static final Block BEAM_MOUNT_CAPITAL_BLOCK =
            mount(MapColor.COLOR_RED, 5.0f, 15.0f, ComponentClassStats.beamMount(ComponentGrade.CAPITAL));
    public static final Block BEAM_MOUNT_SUPERCAPITAL_BLOCK =
            mount(MapColor.COLOR_RED, 5.0f, 15.0f, ComponentClassStats.beamMount(ComponentGrade.SUPERCAPITAL));
    public static final Block BEAM_MOUNT_STRATEGIC_BLOCK =
            mount(MapColor.COLOR_RED, 5.0f, 15.0f, ComponentClassStats.beamMount(ComponentGrade.STRATEGIC));
    public static final Block SPINAL_MOUNT_CAPITAL_BLOCK =
            mount(MapColor.COLOR_BLACK, 6.5f, 18.0f, ComponentClassStats.spinalMount(ComponentGrade.CAPITAL));
    public static final Block SPINAL_MOUNT_SUPERCAPITAL_BLOCK =
            mount(MapColor.COLOR_BLACK, 6.5f, 18.0f, ComponentClassStats.spinalMount(ComponentGrade.SUPERCAPITAL));
    public static final Block SPINAL_MOUNT_STRATEGIC_BLOCK =
            mount(MapColor.COLOR_BLACK, 6.5f, 18.0f, ComponentClassStats.spinalMount(ComponentGrade.STRATEGIC));

    /**
     * Issue #272's phaser array, in all three classes. Placed like a turret — its facing is the
     * centre of its arc — and as sturdy as the turret of its class.
     */
    public static final Block PHASER_ARRAY_BLOCK =
            mount(MapColor.COLOR_ORANGE, 3.5f, 10.0f, ComponentClassStats.phaserArray(ComponentGrade.STANDARD));
    public static final Block PHASER_ARRAY_LIGHT_BLOCK =
            mount(MapColor.COLOR_ORANGE, 2.5f, 8.0f, ComponentClassStats.phaserArray(ComponentGrade.LIGHT));
    public static final Block PHASER_ARRAY_CAPITAL_BLOCK =
            mount(MapColor.COLOR_ORANGE, 5.0f, 15.0f, ComponentClassStats.phaserArray(ComponentGrade.CAPITAL));
    public static final Block PHASER_ARRAY_SUPERCAPITAL_BLOCK =
            mount(MapColor.COLOR_ORANGE, 5.0f, 15.0f, ComponentClassStats.phaserArray(ComponentGrade.SUPERCAPITAL));
    public static final Block PHASER_ARRAY_STRATEGIC_BLOCK =
            mount(MapColor.COLOR_ORANGE, 5.0f, 15.0f, ComponentClassStats.phaserArray(ComponentGrade.STRATEGIC));

    /** Nullstar launcher (ADR-0151): sturdier than a phaser, matching its warhead role. */
    public static final Block NULLSTAR_LAUNCHER_BLOCK =
            mount(MapColor.COLOR_PURPLE, 4.0f, 12.0f, ComponentClassStats.nullstarLauncher(ComponentGrade.STANDARD));
    public static final Block NULLSTAR_LAUNCHER_LIGHT_BLOCK =
            mount(MapColor.COLOR_PURPLE, 3.0f, 9.0f, ComponentClassStats.nullstarLauncher(ComponentGrade.LIGHT));
    public static final Block NULLSTAR_LAUNCHER_CAPITAL_BLOCK =
            mount(MapColor.COLOR_PURPLE, 6.0f, 18.0f, ComponentClassStats.nullstarLauncher(ComponentGrade.CAPITAL));
    public static final Block NULLSTAR_LAUNCHER_SUPERCAPITAL_BLOCK =
            mount(MapColor.COLOR_PURPLE, 6.0f, 18.0f,
                    ComponentClassStats.nullstarLauncher(ComponentGrade.SUPERCAPITAL));
    public static final Block NULLSTAR_LAUNCHER_STRATEGIC_BLOCK =
            mount(MapColor.COLOR_PURPLE, 6.0f, 18.0f, ComponentClassStats.nullstarLauncher(ComponentGrade.STRATEGIC));

    /**
     * Flak cannon (Issue #716): a turret on an armoured ring, placed like a phaser array (its facing
     * is the centre of its arc). Its model is not a full cube, so it does not hide its neighbours'
     * faces; its collision is still the whole cell.
     */
    public static final Block FLAK_CANNON_BLOCK = new FlakCannonBlock(
            flakProperties(3.5f, 10.0f), ComponentClassStats.flakCannon(ComponentGrade.STANDARD));
    public static final Block FLAK_CANNON_LIGHT_BLOCK = new FlakCannonBlock(
            flakProperties(2.5f, 8.0f), ComponentClassStats.flakCannon(ComponentGrade.LIGHT));
    public static final Block FLAK_CANNON_CAPITAL_BLOCK = new FlakCannonBlock(
            flakProperties(5.5f, 16.0f), ComponentClassStats.flakCannon(ComponentGrade.CAPITAL));
    public static final Block FLAK_CANNON_SUPERCAPITAL_BLOCK = new FlakCannonBlock(
            flakProperties(5.5f, 16.0f), ComponentClassStats.flakCannon(ComponentGrade.SUPERCAPITAL));
    public static final Block FLAK_CANNON_STRATEGIC_BLOCK = new FlakCannonBlock(
            flakProperties(5.5f, 16.0f), ComponentClassStats.flakCannon(ComponentGrade.STRATEGIC));

    private WeaponRegistrations() {
    }

    /** Registers both mount blocks exactly once at common initialization. */
    public static void registerAll() {
        registerBlock(WeaponIds.BEAM_MOUNT, BEAM_MOUNT_BLOCK);
        registerBlock(WeaponIds.SPINAL_MOUNT, SPINAL_MOUNT_BLOCK);
        registerBlock(WeaponIds.BEAM_MOUNT_LIGHT, BEAM_MOUNT_LIGHT_BLOCK);
        registerBlock(WeaponIds.BEAM_MOUNT_CAPITAL, BEAM_MOUNT_CAPITAL_BLOCK);
        registerBlock(WeaponIds.BEAM_MOUNT_SUPERCAPITAL, BEAM_MOUNT_SUPERCAPITAL_BLOCK);
        registerBlock(WeaponIds.BEAM_MOUNT_STRATEGIC, BEAM_MOUNT_STRATEGIC_BLOCK);
        registerBlock(WeaponIds.SPINAL_MOUNT_CAPITAL, SPINAL_MOUNT_CAPITAL_BLOCK);
        registerBlock(WeaponIds.SPINAL_MOUNT_SUPERCAPITAL, SPINAL_MOUNT_SUPERCAPITAL_BLOCK);
        registerBlock(WeaponIds.SPINAL_MOUNT_STRATEGIC, SPINAL_MOUNT_STRATEGIC_BLOCK);
        registerBlock(WeaponIds.PHASER_ARRAY, PHASER_ARRAY_BLOCK);
        registerBlock(WeaponIds.PHASER_ARRAY_LIGHT, PHASER_ARRAY_LIGHT_BLOCK);
        registerBlock(WeaponIds.PHASER_ARRAY_CAPITAL, PHASER_ARRAY_CAPITAL_BLOCK);
        registerBlock(WeaponIds.PHASER_ARRAY_SUPERCAPITAL, PHASER_ARRAY_SUPERCAPITAL_BLOCK);
        registerBlock(WeaponIds.PHASER_ARRAY_STRATEGIC, PHASER_ARRAY_STRATEGIC_BLOCK);
        registerBlock(WeaponIds.NULLSTAR_LAUNCHER, NULLSTAR_LAUNCHER_BLOCK);
        registerBlock(WeaponIds.NULLSTAR_LAUNCHER_LIGHT, NULLSTAR_LAUNCHER_LIGHT_BLOCK);
        registerBlock(WeaponIds.NULLSTAR_LAUNCHER_CAPITAL, NULLSTAR_LAUNCHER_CAPITAL_BLOCK);
        registerBlock(WeaponIds.NULLSTAR_LAUNCHER_SUPERCAPITAL, NULLSTAR_LAUNCHER_SUPERCAPITAL_BLOCK);
        registerBlock(WeaponIds.NULLSTAR_LAUNCHER_STRATEGIC, NULLSTAR_LAUNCHER_STRATEGIC_BLOCK);
        registerBlock(WeaponIds.FLAK_CANNON, FLAK_CANNON_BLOCK);
        registerBlock(WeaponIds.FLAK_CANNON_LIGHT, FLAK_CANNON_LIGHT_BLOCK);
        registerBlock(WeaponIds.FLAK_CANNON_CAPITAL, FLAK_CANNON_CAPITAL_BLOCK);
        registerBlock(WeaponIds.FLAK_CANNON_SUPERCAPITAL, FLAK_CANNON_SUPERCAPITAL_BLOCK);
        registerBlock(WeaponIds.FLAK_CANNON_STRATEGIC, FLAK_CANNON_STRATEGIC_BLOCK);
        // Issue #716: the turret is drawn by a block entity renderer; the entity itself holds nothing.
        FlakCannonBlockEntity.use(Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, WeaponIds.FLAK_CANNON,
                net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder.create(
                        FlakCannonBlockEntity::new, FLAK_CANNON_LIGHT_BLOCK, FLAK_CANNON_BLOCK,
                        FLAK_CANNON_CAPITAL_BLOCK, FLAK_CANNON_SUPERCAPITAL_BLOCK,
                        FLAK_CANNON_STRATEGIC_BLOCK).build()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(BEAM_MOUNT_BLOCK);
            entries.accept(SPINAL_MOUNT_BLOCK);
            entries.accept(BEAM_MOUNT_LIGHT_BLOCK);
            entries.accept(BEAM_MOUNT_CAPITAL_BLOCK);
            entries.accept(BEAM_MOUNT_SUPERCAPITAL_BLOCK);
            entries.accept(BEAM_MOUNT_STRATEGIC_BLOCK);
            entries.accept(SPINAL_MOUNT_CAPITAL_BLOCK);
            entries.accept(SPINAL_MOUNT_SUPERCAPITAL_BLOCK);
            entries.accept(SPINAL_MOUNT_STRATEGIC_BLOCK);
            entries.accept(PHASER_ARRAY_LIGHT_BLOCK);
            entries.accept(PHASER_ARRAY_BLOCK);
            entries.accept(PHASER_ARRAY_CAPITAL_BLOCK);
            entries.accept(PHASER_ARRAY_SUPERCAPITAL_BLOCK);
            entries.accept(PHASER_ARRAY_STRATEGIC_BLOCK);
            entries.accept(NULLSTAR_LAUNCHER_LIGHT_BLOCK);
            entries.accept(NULLSTAR_LAUNCHER_BLOCK);
            entries.accept(NULLSTAR_LAUNCHER_CAPITAL_BLOCK);
            entries.accept(NULLSTAR_LAUNCHER_SUPERCAPITAL_BLOCK);
            entries.accept(NULLSTAR_LAUNCHER_STRATEGIC_BLOCK);
            entries.accept(FLAK_CANNON_LIGHT_BLOCK);
            entries.accept(FLAK_CANNON_BLOCK);
            entries.accept(FLAK_CANNON_CAPITAL_BLOCK);
            entries.accept(FLAK_CANNON_SUPERCAPITAL_BLOCK);
            entries.accept(FLAK_CANNON_STRATEGIC_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static BlockBehaviour.Properties flakProperties(float strength, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_GRAY)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .noOcclusion()
                .requiresCorrectToolForDrops();
    }

    private static WeaponMountBlock mount(
            MapColor color, float strength, float resistance, ComponentClassTooltip tooltip) {
        return new WeaponMountBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), tooltip);
    }
}
