package dev.voidcraft.adapter.fabric.personal;

import com.mojang.brigadier.CommandDispatcher;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.Objects;
import java.util.function.BiPredicate;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers personal combat (ADR-0149): the stun effect, the two phasers and their cells, the armory rack with its
 * block entity and menu, the action channel, and the rule that a stunned player can do nothing with their hands.
 */
public final class PersonalCombatRegistrations {

    /** The stun effect. */
    public static final MobEffect STUNNED = new StunnedMobEffect();

    /** The phaser pistol. */
    public static final PhaserItem PHASER_PISTOL = new PhaserItem(PersonalWeaponFamily.PISTOL,
            new FabricItemSettings().stacksTo(1).rarity(Rarity.UNCOMMON));

    /** The phaser rifle. */
    public static final PhaserItem PHASER_RIFLE = new PhaserItem(PersonalWeaponFamily.RIFLE,
            new FabricItemSettings().stacksTo(1).rarity(Rarity.RARE));

    /** Developer weapon. Absent from creative tabs and gated independently on the server. */
    public static final PhaserItem ANNIHILATOR = new PhaserItem(PersonalWeaponFamily.RIFLE,
            new FabricItemSettings().stacksTo(1).rarity(Rarity.EPIC));

    /** The field version shares the rig and uses the normal rifle's power pack. */
    public static final PhaserItem ANNIHILATOR_PLAYER = new PhaserItem(PersonalWeaponFamily.RIFLE,
            new FabricItemSettings().stacksTo(1).rarity(Rarity.RARE));

    public static boolean isAnnihilator(ItemStack stack) {
        return stack.is(ANNIHILATOR_PLAYER) || stack.is(ANNIHILATOR);
    }

    /** The pistol's cell. */
    public static final EnergyCellItem PISTOL_CELL = new EnergyCellItem(PersonalWeaponFamily.PISTOL,
            new FabricItemSettings().stacksTo(1));

    /** The rifle's power pack. */
    public static final EnergyCellItem RIFLE_CELL = new EnergyCellItem(PersonalWeaponFamily.RIFLE,
            new FabricItemSettings().stacksTo(1));

    /** The armory rack. */
    public static final Block ARMORY_RACK_BLOCK = new ArmoryRackBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.METAL)
            .strength(3.0f, 9.0f)
            .sound(SoundType.METAL)
            .lightLevel(state -> 4)
            .noOcclusion()
            .requiresCorrectToolForDrops());

    private static BlockEntityType<ArmoryRackBlockEntity> rackBlockEntityType;
    private static MenuType<ArmoryRackMenu> rackMenuType;
    private static final BiPredicate<Player, ArmoryRackBlockEntity> DEFAULT_REACH =
            (player, rack) -> !rack.isRemoved() && rack.getLevel() != null
                    && rack.getLevel().getBlockEntity(rack.getBlockPos()) == rack;
    private static volatile BiPredicate<Player, ArmoryRackBlockEntity> reach = DEFAULT_REACH;
    private static boolean registered;

    private PersonalCombatRegistrations() {
    }

    /** Match the shared admin root and also guard the grant independently. */
    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("voidcraft")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("annihilator").requires(source -> source.hasPermission(4))
                        .executes(context -> {
                            var source = context.getSource();
                            var player = source.getPlayerOrException();
                            var inventory = player.getInventory();
                            if (inventory.getFreeSlot() < 0 || !inventory.add(new ItemStack(ANNIHILATOR))) {
                                source.sendFailure(Component.translatable("voidcraft.ax07.full"));
                                return 0;
                            }
                            player.inventoryMenu.broadcastChanges();
                            source.sendSuccess(() -> Component.translatable("voidcraft.ax07.dev_given"), false);
                            return 1;
                        })));
    }

    /** Registers everything, once. */
    public static synchronized void registerAll() {
        if (registered) {
            return;
        }
        registered = true;
        Registry.register(BuiltInRegistries.MOB_EFFECT, StunnedMobEffect.ID, STUNNED);
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.PHASER_PISTOL, PHASER_PISTOL);
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.PHASER_RIFLE, PHASER_RIFLE);
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.ANNIHILATOR, ANNIHILATOR);
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.ANNIHILATOR_PLAYER, ANNIHILATOR_PLAYER);
        for (AxMode mode : AxMode.values()) {
            for (String cue : java.util.List.of("charge", "fire", "impact", "switch", "cool")) {
                var id = PersonalCombatIds.id("ax07." + mode.key() + "." + cue);
                Registry.register(BuiltInRegistries.SOUND_EVENT, id,
                        net.minecraft.sounds.SoundEvent.createVariableRangeEvent(id));
            }
        }
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.PISTOL_CELL, PISTOL_CELL);
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.RIFLE_CELL, RIFLE_CELL);
        Registry.register(BuiltInRegistries.BLOCK, PersonalCombatIds.ARMORY_RACK, ARMORY_RACK_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.ARMORY_RACK,
                new BlockItem(ARMORY_RACK_BLOCK, new FabricItemSettings()));
        rackBlockEntityType = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, PersonalCombatIds.ARMORY_RACK,
                FabricBlockEntityTypeBuilder.create(ArmoryRackBlockEntity::new, ARMORY_RACK_BLOCK).build());
        rackMenuType = Registry.register(BuiltInRegistries.MENU, PersonalCombatIds.ARMORY_RACK,
                new ExtendedScreenHandlerType<>(ArmoryRackMenu::client));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.COMBAT).register(entries -> {
            entries.accept(PHASER_PISTOL);
            entries.accept(PHASER_RIFLE);
            entries.accept(ANNIHILATOR_PLAYER);
            entries.accept(PISTOL_CELL);
            entries.accept(RIFLE_CELL);
        });
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(entries -> entries.accept(ARMORY_RACK_BLOCK));
        registerStunRules();
        PersonalWeaponServer.register();
        AegisServer.register();
    }

    /**
     * A stunned body cannot use its hands: no attack, no use, no breaking or placing. Both sides ask, so the client
     * does not predict an action the server will refuse.
     */
    private static void registerStunRules() {
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                stunned(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
                stunned(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseBlockCallback.EVENT.register((player, level, hand, hit) ->
                stunned(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                stunned(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseItemCallback.EVENT.register((player, level, hand) ->
                stunned(player) ? InteractionResultHolder.fail(player.getItemInHand(hand))
                        : InteractionResultHolder.pass(ItemStack.EMPTY));
    }

    /**
     * @param player a player
     * @return true while they are stunned
     */
    public static boolean stunned(Player player) {
        return player.hasEffect(STUNNED);
    }

    /**
     * Installs how far a player may be from a rack and keep its menu open; the composition root installs a
     * ship-aware test, because a ship's blocks stand in her shipyard, far from where she is drawn.
     *
     * @param rule the rule
     */
    public static void installReach(BiPredicate<Player, ArmoryRackBlockEntity> rule) {
        reach = Objects.requireNonNull(rule, "rule");
    }

    /** Forgets the server run's reach rule, so a stopped server's ships are not consulted by the next one. */
    public static void resetReach() {
        reach = DEFAULT_REACH;
    }

    static boolean withinReach(Player player, ArmoryRackBlockEntity rack) {
        return reach.test(player, rack);
    }

    /**
     * @param family a family
     * @return its cell item
     */
    public static Item cellFor(PersonalWeaponFamily family) {
        return family == PersonalWeaponFamily.RIFLE ? RIFLE_CELL : PISTOL_CELL;
    }

    /** @return the rack's block entity type */
    public static BlockEntityType<ArmoryRackBlockEntity> rackBlockEntityType() {
        return Objects.requireNonNull(rackBlockEntityType, "registerAll has not run");
    }

    /** @return the rack's menu type */
    public static MenuType<ArmoryRackMenu> rackMenuType() {
        return Objects.requireNonNull(rackMenuType, "registerAll has not run");
    }
}
