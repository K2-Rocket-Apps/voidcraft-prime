package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EntityType;

/**
 * Registry keys for personal combat (ADR-0149). They are kept apart from {@link PersonalCombatIds}, whose plain
 * ids a test reads without bootstrapping Minecraft; creating a registry key initialises the registries.
 */
public final class PersonalCombatKeys {

    /** A handheld phaser's damage; declared as data in {@code data/voidcraft/damage_type/phaser.json}. */
    public static final ResourceKey<DamageType> PHASER =
            ResourceKey.create(Registries.DAMAGE_TYPE, PersonalCombatIds.id("phaser"));

    /** A ship-mounted energy weapon's damage to a body; {@code data/voidcraft/damage_type/ship_beam.json}. */
    public static final ResourceKey<DamageType> SHIP_BEAM =
            ResourceKey.create(Registries.DAMAGE_TYPE, PersonalCombatIds.id("ship_beam"));

    /** Entity types no stun can incapacitate (bosses); {@code data/voidcraft/tags/entity_types/stun_immune.json}. */
    public static final TagKey<EntityType<?>> STUN_IMMUNE =
            TagKey.create(Registries.ENTITY_TYPE, PersonalCombatIds.id("stun_immune"));

    private PersonalCombatKeys() {
    }
}
