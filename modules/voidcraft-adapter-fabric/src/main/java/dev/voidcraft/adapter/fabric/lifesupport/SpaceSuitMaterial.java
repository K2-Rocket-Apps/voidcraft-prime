package dev.voidcraft.adapter.fabric.lifesupport;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * The space suit's armour material (ADR-0107 D3): iron's durability, leather's protection.
 *
 * <p>A pressure suit is not combat armour, and it must not become the best armour in the game by
 * being the armour every spacefarer wears. It is repaired with iron, like its hard parts. Its name
 * is also the worn-texture prefix vanilla resolves in the minecraft namespace, which is why it is
 * {@code voidcraft_space_suit} rather than a namespaced id.
 */
public final class SpaceSuitMaterial implements ArmorMaterial {

    public static final SpaceSuitMaterial INSTANCE = new SpaceSuitMaterial();

    private SpaceSuitMaterial() {
    }

    @Override
    public int getDurabilityForType(ArmorItem.Type type) {
        // Vanilla's per-slot base durabilities times iron's multiplier of 15.
        int base = switch (type) {
            case HELMET -> 11;
            case CHESTPLATE -> 16;
            case LEGGINGS -> 15;
            case BOOTS -> 13;
        };
        return base * 15;
    }

    @Override
    public int getDefenseForType(ArmorItem.Type type) {
        return switch (type) {
            case HELMET -> 1;
            case CHESTPLATE -> 3;
            case LEGGINGS -> 2;
            case BOOTS -> 1;
        };
    }

    @Override
    public int getEnchantmentValue() {
        return 9;
    }

    @Override
    public SoundEvent getEquipSound() {
        return SoundEvents.ARMOR_EQUIP_IRON;
    }

    @Override
    public Ingredient getRepairIngredient() {
        return Ingredient.of(Items.IRON_INGOT);
    }

    @Override
    public String getName() {
        return "voidcraft_space_suit";
    }

    @Override
    public float getToughness() {
        return 0.0f;
    }

    @Override
    public float getKnockbackResistance() {
        return 0.0f;
    }
}
