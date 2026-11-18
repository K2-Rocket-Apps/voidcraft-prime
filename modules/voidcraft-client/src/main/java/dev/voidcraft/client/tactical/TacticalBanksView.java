package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.WeaponBank;
import java.util.List;
import java.util.Objects;

/**
 * Everything the Tactical console's Banks page shows (Issue #272, ADR-0071), already decided by
 * {@link TacticalBanksPresentation} from the seat's own projections.
 *
 * @param target the designated target and the lock on it, one or two lines
 * @param targetState how the target line reads: {@link ConsoleState#SELECTED} when a designation is
 *     held, {@link ConsoleState#DISABLED} when there is none
 * @param targetKnown whether the server solved the seat's designation, so bearings mean something
 * @param banks one row per weapon bank the hull has, in bank order
 * @param banksEmpty what the bank table says when it has no rows: no report yet, or no banks
 * @param mounts the mount rows the readiness report carried, bearing ones first
 * @param omittedMounts mounts the report counted but did not carry
 * @param fireAllBearing the FIRE ALL key: everything that bears, tubes included, or with no target every
 *     energy mount along its facing (ADR-0090)
 * @param torpedoSalvo the TORPEDOES key
 * @param phasers the PHASERS key: every phaser strip, at the target or along its facing
 * @param pointDefense the two whole-ship point-defense keys
 * @param salvo what the server made of the seat's last bank fire
 * @param barrage the BARRAGE key (Issue #716): a Capital Barrage from every Capital flak cannon, live when one is
 *     ready; no other key on the page asks for a Barrage
 */
public record TacticalBanksView(
        List<ConsoleText> target,
        ConsoleState targetState,
        boolean targetKnown,
        List<BankRow> banks,
        ConsoleText banksEmpty,
        List<MountRow> mounts,
        int omittedMounts,
        Command fireAllBearing,
        Command torpedoSalvo,
        Command phasers,
        Command pointDefense,
        TacticalReading salvo,
        Command barrage) {

    public TacticalBanksView {
        target = List.copyOf(Objects.requireNonNull(target, "target"));
        Objects.requireNonNull(targetState, "targetState");
        banks = List.copyOf(Objects.requireNonNull(banks, "banks"));
        Objects.requireNonNull(banksEmpty, "banksEmpty");
        mounts = List.copyOf(Objects.requireNonNull(mounts, "mounts"));
        Objects.requireNonNull(fireAllBearing, "fireAllBearing");
        Objects.requireNonNull(torpedoSalvo, "torpedoSalvo");
        Objects.requireNonNull(phasers, "phasers");
        Objects.requireNonNull(pointDefense, "pointDefense");
        Objects.requireNonNull(salvo, "salvo");
        Objects.requireNonNull(barrage, "barrage");
        if (target.isEmpty()) {
            throw new IllegalArgumentException("the target header always says something, if only NO TARGET");
        }
        if (omittedMounts < 0) {
            throw new IllegalArgumentException("omittedMounts must not be negative");
        }
    }

    /**
     * One key: whether pressing it could fire anything now, and what its tooltip says.
     *
     * @param enabled whether the key is live
     * @param tooltip what the key does, or why it is not live
     */
    public record Command(boolean enabled, ConsoleText tooltip) {

        public Command {
            Objects.requireNonNull(tooltip, "tooltip");
        }
    }

    /**
     * One bank's row.
     *
     * @param bank the bank
     * @param glyph the class glyph of its largest mount
     * @param name the bank's name, sector then family
     * @param ready ready mounts over mounts
     * @param bearing mounts bearing on the target, or a dash with none
     * @param status one word for the bank: READY, NOT BEARING, or why it is holding
     * @param fire the bank's own FIRE key
     */
    public record BankRow(
            WeaponBank bank,
            ConsoleText glyph,
            ConsoleText name,
            TacticalReading ready,
            TacticalReading bearing,
            TacticalReading status,
            Command fire) {

        public BankRow {
            Objects.requireNonNull(bank, "bank");
            Objects.requireNonNull(glyph, "glyph");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(ready, "ready");
            Objects.requireNonNull(bearing, "bearing");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(fire, "fire");
        }
    }

    /**
     * One mount's row on the mount list.
     *
     * @param mount which numbering
     * @param slot the console's slot number for it
     * @param name its class glyph, slot and kind
     * @param status its own status word
     * @param bearing whether it bears on the target
     * @param fire its own FIRE key
     */
    public record MountRow(
            FireMount mount, int slot, ConsoleText name, TacticalReading status, boolean bearing, Command fire) {

        public MountRow {
            Objects.requireNonNull(mount, "mount");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(fire, "fire");
            if (slot < 1) {
                throw new IllegalArgumentException("a slot starts at 1");
            }
        }
    }
}
