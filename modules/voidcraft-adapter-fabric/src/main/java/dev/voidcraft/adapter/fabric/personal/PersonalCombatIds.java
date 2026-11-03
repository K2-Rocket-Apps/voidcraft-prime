package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EntityType;

/**
 * Identities for personal combat (ADR-0149): damage types, items and blocks. The stun effect's id is
 * {@link StunnedMobEffect#ID} and the channels' are in {@link PersonalWeaponPackets}, so that
 * {@code ClientAssetCompletenessTest} can read every id here as an item or block that needs a model.
 */
public final class PersonalCombatIds {

    /** A handheld phaser's damage; declared as data in {@code data/voidcraft/damage_type/phaser.json}. */
    public static final ResourceKey<DamageType> PHASER = ResourceKey.create(Registries.DAMAGE_TYPE, id("phaser"));

    /** A ship-mounted energy weapon's damage to a body; {@code data/voidcraft/damage_type/ship_beam.json}. */
    public static final ResourceKey<DamageType> SHIP_BEAM =
            ResourceKey.create(Registries.DAMAGE_TYPE, id("ship_beam"));

    /** Entity types no stun can incapacitate (bosses); {@code data/voidcraft/tags/entity_types/stun_immune.json}. */
    public static final TagKey<EntityType<?>> STUN_IMMUNE = TagKey.create(Registries.ENTITY_TYPE, id("stun_immune"));

    /** The phaser pistol. */
    public static final ResourceLocation PHASER_PISTOL = id("phaser_pistol");

    /** The phaser rifle. */
    public static final ResourceLocation PHASER_RIFLE = id("phaser_rifle");

    /** The pistol's energy cell. */
    public static final ResourceLocation PISTOL_CELL = id("phaser_cell");

    /** The rifle's power pack. */
    public static final ResourceLocation RIFLE_CELL = id("phaser_power_pack");

    /** The armory charging rack. */
    public static final ResourceLocation ARMORY_RACK = id("phaser_armory");

    private PersonalCombatIds() {
    }

    /**
     * @param path a path in the {@code voidcraft} namespace
     * @return the id
     */
    public static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
