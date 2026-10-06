package dev.voidcraft.adapter.fabric.lifesupport;

import java.util.Optional;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;

/** ADR-0107's space suit: four armour pieces, and the vacuum damage type the suit protects from. */
public final class SpaceSuitRegistrations {

    public static final ResourceLocation HELMET_ID = id("space_helmet");
    public static final ResourceLocation SUIT_ID = id("space_suit");
    public static final ResourceLocation LEGGINGS_ID = id("space_leggings");
    public static final ResourceLocation BOOTS_ID = id("space_boots");

    public static final SpaceSuitItem HELMET = piece(ArmorItem.Type.HELMET);
    public static final SpaceSuitItem SUIT = piece(ArmorItem.Type.CHESTPLATE);
    public static final SpaceSuitItem LEGGINGS = piece(ArmorItem.Type.LEGGINGS);
    public static final SpaceSuitItem BOOTS = piece(ArmorItem.Type.BOOTS);

    /** Vacuum exposure; declared as data in data/voidcraft/damage_type/vacuum.json. */
    public static final ResourceKey<DamageType> VACUUM = ResourceKey.create(Registries.DAMAGE_TYPE, id("vacuum"));

    private SpaceSuitRegistrations() {
    }

    public static void registerAll() {
        Registry.register(BuiltInRegistries.ITEM, HELMET_ID, HELMET);
        Registry.register(BuiltInRegistries.ITEM, SUIT_ID, SUIT);
        Registry.register(BuiltInRegistries.ITEM, LEGGINGS_ID, LEGGINGS);
        Registry.register(BuiltInRegistries.ITEM, BOOTS_ID, BOOTS);
    }

    /**
     * @param player a player
     * @return whether all four suit pieces are worn: a suit missing a piece is not sealed
     */
    public static boolean isSealed(Player player) {
        return player.getItemBySlot(EquipmentSlot.HEAD).is(HELMET)
                && player.getItemBySlot(EquipmentSlot.CHEST).is(SUIT)
                && player.getItemBySlot(EquipmentSlot.LEGS).is(LEGGINGS)
                && player.getItemBySlot(EquipmentSlot.FEET).is(BOOTS);
    }

    /**
     * @param player a player
     * @return the worn suit chest piece, which carries the tank, if any
     */
    public static Optional<ItemStack> wornTank(Player player) {
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        return chest.is(SUIT) ? Optional.of(chest) : Optional.empty();
    }

    /**
     * Tells a player in vacuum why they are being hurt, on the action bar.
     *
     * @param player the player
     * @param sealed whether their suit is sealed, in which case it is the tank that is empty
     */
    public static void warnNoAir(ServerPlayer player, boolean sealed) {
        player.displayClientMessage(Component.translatable(
                sealed ? "voidcraft.space.tank_empty" : "voidcraft.space.suit_unsealed"), true);
    }

    private static SpaceSuitItem piece(ArmorItem.Type type) {
        return new SpaceSuitItem(type, new FabricItemSettings().stacksTo(1));
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
