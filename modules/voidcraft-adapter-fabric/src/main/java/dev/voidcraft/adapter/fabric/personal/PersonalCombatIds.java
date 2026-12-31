package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.resources.ResourceLocation;

/**
 * Identities for personal combat (ADR-0149): items and blocks, as plain ids. The damage types and the stun-immune
 * tag are {@link PersonalCombatKeys}, the stun effect's id is {@link StunnedMobEffect#ID} and the channels' are in
 * {@link PersonalWeaponPackets}, so that {@code ClientAssetCompletenessTest} can read every id here as an item or
 * block that needs a model, without bootstrapping Minecraft.
 */
public final class PersonalCombatIds {

    /** The phaser pistol. */
    public static final ResourceLocation PHASER_PISTOL = id("phaser_pistol");

    /** The phaser rifle. */
    public static final ResourceLocation PHASER_RIFLE = id("phaser_rifle");

    public static final ResourceLocation ANNIHILATOR = id("annihilator");

    public static final ResourceLocation ANNIHILATOR_PLAYER = id("annihilator_player");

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
