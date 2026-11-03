package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EntityType;

/** Identities for personal combat (ADR-0149): damage types, the stun effect, items, blocks and channels. */
public final class PersonalCombatIds {

    /** A handheld phaser's damage; declared as data in {@code data/voidcraft/damage_type/phaser.json}. */
    public static final ResourceKey<DamageType> PHASER = ResourceKey.create(Registries.DAMAGE_TYPE, id("phaser"));

    /** A ship-mounted energy weapon's damage to a body; {@code data/voidcraft/damage_type/ship_beam.json}. */
    public static final ResourceKey<DamageType> SHIP_BEAM =
            ResourceKey.create(Registries.DAMAGE_TYPE, id("ship_beam"));

    /** Entity types no stun can incapacitate (bosses); {@code data/voidcraft/tags/entity_types/stun_immune.json}. */
    public static final TagKey<EntityType<?>> STUN_IMMUNE = TagKey.create(Registries.ENTITY_TYPE, id("stun_immune"));

    /** The stun effect. */
    public static final ResourceLocation STUNNED = id("stunned");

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

    /** Client to server: fire, cut, select a setting, swap a cell. */
    public static final ResourceLocation ACTION_CHANNEL = id("personal_weapon_action");

    /** Server to clients: a resolved handheld shot. */
    public static final ResourceLocation SHOT_CHANNEL = id("personal_weapon_shot");

    /** Server to the holder: the weapon's state and the last refusal. */
    public static final ResourceLocation STATUS_CHANNEL = id("personal_weapon_status");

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
