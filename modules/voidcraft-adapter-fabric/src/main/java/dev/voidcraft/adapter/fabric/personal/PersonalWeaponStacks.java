package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

/**
 * Where a handheld phaser's and an energy cell's authoritative state lives: the item stack's own data (ADR-0149).
 *
 * <p>Only the server writes it (every action that changes it runs on the server thread); a client reads it to draw
 * the HUD and the settings screen. A stack with no data yet is factory fresh: a weapon with a full cell, a cell full.
 * Charge and heat are integrated lazily from the stored tick, so the stack changes only when something happens to it.
 */
public final class PersonalWeaponStacks {

    /** The weapon's tag. */
    public static final String WEAPON_TAG = "voidcraft_phaser";

    /** A cell's tag. */
    public static final String CELL_TAG = "voidcraft_cell";

    private PersonalWeaponStacks() {
    }

    /**
     * @param stack any stack
     * @return the weapon family it is, if it is a phaser
     */
    public static Optional<PersonalWeaponFamily> familyOf(ItemStack stack) {
        return stack.getItem() instanceof PhaserItem phaser ? Optional.of(phaser.family()) : Optional.empty();
    }

    /**
     * @param stack any stack
     * @return the weapon family whose cell it is, if it is a cell
     */
    public static Optional<PersonalWeaponFamily> cellFamilyOf(ItemStack stack) {
        return stack.getItem() instanceof EnergyCellItem cell ? Optional.of(cell.family()) : Optional.empty();
    }

    /**
     * Reads a weapon's state; a stack that has none yet is factory fresh at {@code now}.
     *
     * @param stack a phaser stack
     * @param tuning its family's tuning
     * @param now the server tick
     * @return the state as stored (not integrated)
     */
    public static PersonalWeaponState read(ItemStack stack, PersonalWeaponTuning tuning, long now) {
        CompoundTag tag = stack.getTagElement(WEAPON_TAG);
        if (tag == null) {
            return PersonalWeaponState.factoryFresh(tuning, now);
        }
        boolean cell = tag.getBoolean("cell");
        long cellMilli = cell ? clamp(tag.getLong("cellMilli"), tuning.cellCapacityMilli()) : 0L;
        return new PersonalWeaponState(cell, cellMilli, clamp(tag.getLong("cap"), tuning.capacitorCapacityMilli()),
                Math.max(0, tag.getInt("heat")), tag.getBoolean("tripped"), tag.getLong("cooldown"),
                tag.getLong("last"), PersonalFireSetting.fromWireCode(tag.getInt("setting")));
    }

    /**
     * Writes a weapon's state.
     *
     * @param stack a phaser stack
     * @param state the state
     */
    public static void write(ItemStack stack, PersonalWeaponState state) {
        CompoundTag tag = stack.getOrCreateTagElement(WEAPON_TAG);
        tag.putBoolean("cell", state.cellInstalled());
        tag.putLong("cellMilli", state.cellMilli());
        tag.putLong("cap", state.capacitorMilli());
        tag.putInt("heat", state.heat());
        tag.putBoolean("tripped", state.tripped());
        tag.putLong("cooldown", state.cooldownUntilTick());
        tag.putLong("last", state.lastTick());
        tag.putInt("setting", state.setting().wireCode());
    }

    /**
     * A cell's charge; a cell with no data yet is full.
     *
     * @param stack a cell stack
     * @param tuning the family's tuning
     * @return milli-EU
     */
    public static long cellCharge(ItemStack stack, PersonalWeaponTuning tuning) {
        CompoundTag tag = stack.getTagElement(CELL_TAG);
        return tag == null ? tuning.cellCapacityMilli() : clamp(tag.getLong("milli"), tuning.cellCapacityMilli());
    }

    /**
     * Sets a cell's charge.
     *
     * @param stack a cell stack
     * @param milli milli-EU
     */
    public static void setCellCharge(ItemStack stack, long milli) {
        stack.getOrCreateTagElement(CELL_TAG).putLong("milli", Math.max(0L, milli));
    }

    private static long clamp(long value, long max) {
        return Math.max(0L, Math.min(max, value));
    }
}
