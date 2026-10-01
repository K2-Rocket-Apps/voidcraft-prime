package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Objects;
import java.util.Optional;

/**
 * The Tactical console's bank keys (Issue #272, ADR-0071): which button id asks for which bank
 * fire, torpedo salvo or whole-ship point-defense mode.
 *
 * <p>A vanilla container button click carries one signed byte, and ids 1 to 104 are taken by the
 * consoles' existing keys, so every key here lives in the negative half, which nothing used. The
 * ids are fixed and pinned by {@code TacticalButtonIdTest}: a key's id is its meaning, and the
 * server reads nothing else to decide what a press asked for.
 *
 * <ul>
 *   <li>{@code -1} to {@code -64}: fire weapon slot {@code W1} to {@code W64} as a one-mount bank
 *       fire, so a single array from the mount list is planned, interlocked and aimed exactly as its
 *       bank would be;</li>
 *   <li>{@code -65} to {@code -80}: launch from launcher slot {@code L1} to {@code L16} the same way;</li>
 *   <li>{@code -81} to {@code -104}: fire one of the 24 banks, by {@link WeaponBank#index()};</li>
 *   <li>{@code -105}: fire every energy mount and launch every tube bearing on the seat's target
 *       ({@code FIRE ALL}, ADR-0090);</li>
 *   <li>{@code -106}: launch every tube bearing on it ({@code TORPEDOES});</li>
 *   <li>{@code -107} and {@code -108}: every point-defense mount to automatic, or off;</li>
 *   <li>{@code 109}: fire every phaser strip ({@code PHASERS}, ADR-0090). The byte's negative half is
 *       full — the tractor keys hold {@code -109} to {@code -128} — so this key sits in the positive
 *       half, clear of every role's ids and of the viewer's {@code 110} upward.</li>
 * </ul>
 *
 * <p>Every key but TORPEDOES asks for {@link AimMode#DESIGNATION_OR_BORESIGHT}: the server fires at the
 * seat's own designation when it holds one — each mount that bears on it, each phaser strip from the
 * segment that can hit — and along the mounts' facings when it holds none. TORPEDOES asks for
 * {@link AimMode#DESIGNATION}: a round steers to a target, so with none it launches nothing and says so.
 * Every envelope names the seat's own ship and nothing else — no mount key, no cell, no point — so a key
 * can ask only for what the seat could see on its readiness report, and the bank-fire handler decides
 * everything that follows.
 */
public final class TacticalBankButtons {

    /** How many weapon slots have a mount-list key: {@code -1} to {@code -64}. */
    public static final int WEAPON_MOUNT_KEYS = 64;
    /** How many launcher slots have a mount-list key: {@code -65} to {@code -80}. */
    public static final int LAUNCHER_MOUNT_KEYS = 16;
    /** The id of launcher slot one's key; slot {@code n} is {@code this - (n - 1)}. */
    public static final int LAUNCHER_MOUNT_FIRST = -(WEAPON_MOUNT_KEYS + 1);
    /** The id of bank index zero's key; bank {@code i} is {@code this - i}. */
    public static final int BANK_FIRST = LAUNCHER_MOUNT_FIRST - LAUNCHER_MOUNT_KEYS;
    /** Every energy mount bearing on the seat's target. */
    public static final int FIRE_ALL_BEARING = BANK_FIRST - WeaponBank.COUNT;
    /** Every tube bearing on the seat's target. */
    public static final int TORPEDO_SALVO = FIRE_ALL_BEARING - 1;
    /** Every point-defense mount to {@link PointDefenseMode#AUTO}. */
    public static final int POINT_DEFENSE_AUTO_ALL = TORPEDO_SALVO - 1;
    /** Every point-defense mount to {@link PointDefenseMode#OFF}. */
    public static final int POINT_DEFENSE_OFF_ALL = POINT_DEFENSE_AUTO_ALL - 1;
    /** The lowest id this class answers; everything from here to {@code -1} is a bank key. */
    public static final int LOWEST = POINT_DEFENSE_OFF_ALL;
    /** Every phaser strip: at the seat's target when it has one, along their facings when not. */
    public static final int PHASERS = 109;

    private TacticalBankButtons() {
    }

    /**
     * The mount-list key that fires one weapon slot.
     *
     * @param slot the slot, 1 to {@value #WEAPON_MOUNT_KEYS}
     * @return its id
     */
    public static int weaponMount(int slot) {
        requireSlot(slot, WEAPON_MOUNT_KEYS);
        return -slot;
    }

    /**
     * The mount-list key that launches from one launcher slot.
     *
     * @param slot the slot, 1 to {@value #LAUNCHER_MOUNT_KEYS}
     * @return its id
     */
    public static int launcherMount(int slot) {
        requireSlot(slot, LAUNCHER_MOUNT_KEYS);
        return LAUNCHER_MOUNT_FIRST - (slot - 1);
    }

    /**
     * The key that fires one bank.
     *
     * @param bank the bank
     * @return its id
     */
    public static int bank(WeaponBank bank) {
        return BANK_FIRST - Objects.requireNonNull(bank, "bank").index();
    }

    /**
     * What a key names, when it is one of these.
     *
     * @param buttonId the pressed id
     * @return the selector, empty for any other id and for the point-defense keys
     */
    public static Optional<BankSelector> selectorOf(int buttonId) {
        if (buttonId <= -1 && buttonId >= -WEAPON_MOUNT_KEYS) {
            return Optional.of(new BankSelector.Mount(FireMount.WEAPON, -buttonId));
        }
        if (buttonId <= LAUNCHER_MOUNT_FIRST && buttonId > BANK_FIRST) {
            return Optional.of(new BankSelector.Mount(FireMount.LAUNCHER, LAUNCHER_MOUNT_FIRST - buttonId + 1));
        }
        if (buttonId <= BANK_FIRST && buttonId > FIRE_ALL_BEARING) {
            return Optional.of(new BankSelector.Bank(WeaponBank.ofIndex(BANK_FIRST - buttonId)));
        }
        if (buttonId == FIRE_ALL_BEARING) {
            return Optional.of(BankSelector.ALL_BEARING);
        }
        if (buttonId == TORPEDO_SALVO) {
            return Optional.of(new BankSelector.Family(BankFamily.LAUNCHER));
        }
        if (buttonId == PHASERS) {
            return Optional.of(new BankSelector.Family(BankFamily.PHASER));
        }
        return Optional.empty();
    }

    /**
     * The envelope body one key press asks for.
     *
     * @param buttonId the pressed id
     * @param ship the seat's own ship, the only ship any of these commands may name
     * @return the envelope body, empty when the id is not one of these keys
     */
    public static Optional<TacticalFirePresets.Submit> pressFor(int buttonId, ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        CommandTarget onShip = new CommandTarget.OnShip(ship);
        if (buttonId == POINT_DEFENSE_AUTO_ALL || buttonId == POINT_DEFENSE_OFF_ALL) {
            PointDefenseMode mode = buttonId == POINT_DEFENSE_AUTO_ALL ? PointDefenseMode.AUTO : PointDefenseMode.OFF;
            return Optional.of(new TacticalFirePresets.Submit(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL, onShip,
                    new CommandPayload.PointDefenseModeRequestPayload(mode)));
        }
        return selectorOf(buttonId).map(selector -> new TacticalFirePresets.Submit(
                StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, onShip,
                new CommandPayload.BankFirePayload(selector, aimOf(selector))));
    }

    /** A torpedo salvo needs a target to steer to; every other key fires at one when there is one. */
    private static AimMode aimOf(BankSelector selector) {
        return selector instanceof BankSelector.Family family && family.family() == BankFamily.LAUNCHER
                ? AimMode.DESIGNATION
                : AimMode.DESIGNATION_OR_BORESIGHT;
    }

    private static void requireSlot(int slot, int keys) {
        if (slot < 1 || slot > keys) {
            throw new IllegalArgumentException("a mount-list key covers slots 1.." + keys + ", got " + slot);
        }
    }
}
