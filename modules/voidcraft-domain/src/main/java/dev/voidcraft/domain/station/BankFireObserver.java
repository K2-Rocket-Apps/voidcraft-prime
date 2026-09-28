package dev.voidcraft.domain.station;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherFault;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponFault;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Told what one bank fire decided for every mount it named (Issue #272, ADR-0071): the planner's
 * refusals, then the weapon and launcher systems' own answer to each shot it fired, with the detail
 * their fault codes carry. Called from stage 10 on the game thread, synchronously; it must not mutate
 * weapon, launcher or station state.
 */
@CalledOn(ThreadRole.GAME)
public interface BankFireObserver {

    /** Observes nothing. */
    BankFireObserver NONE = new BankFireObserver() {
        @Override
        public void onBankFirePlanned(SessionKey session, long sequence, ShipKey ship, BankSelector selector,
                List<Planned> refusals, TickStamp tick) {
        }

        @Override
        public void onBankFireRefused(SessionKey session, long sequence, ShipKey ship,
                Optional<BankSelector> selector, FireRefusal refusal, TickStamp tick) {
        }

        @Override
        public void onBankWeaponShot(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon,
                WeaponBank bank, Optional<WeaponFault> refusal, TickStamp tick) {
        }

        @Override
        public void onBankLaunch(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher,
                WeaponBank bank, Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick) {
        }
    };

    /**
     * One mount the planner did not fire.
     *
     * @param mount the mount
     * @param numbering which of the console's numberings it is slotted in
     * @param bank its bank
     * @param refusal why
     */
    record Planned(ComponentKey mount, FireMount numbering, WeaponBank bank, FireRefusal refusal) {
        public Planned {
            Objects.requireNonNull(mount, "mount");
            Objects.requireNonNull(numbering, "numbering");
            Objects.requireNonNull(bank, "bank");
            Objects.requireNonNull(refusal, "refusal");
        }
    }

    /**
     * A bank fire was planned: a new salvo for this seat begins, with every mount the planner refused.
     *
     * @param session the seat
     * @param sequence the command's sequence
     * @param ship the firing ship
     * @param selector what the press named
     * @param refusals the mounts the planner did not fire
     * @param tick the applying tick
     */
    void onBankFirePlanned(SessionKey session, long sequence, ShipKey ship, BankSelector selector,
            List<Planned> refusals, TickStamp tick);

    /**
     * A bank fire fired nothing because it named nothing it could consider: no such mount, or the
     * pipeline refused the command before any handler read it.
     *
     * @param session the seat
     * @param sequence the command's sequence
     * @param ship the firing ship
     * @param selector what the press named, when known
     * @param refusal why
     * @param tick the tick
     */
    void onBankFireRefused(SessionKey session, long sequence, ShipKey ship, Optional<BankSelector> selector,
            FireRefusal refusal, TickStamp tick);

    /**
     * One energy-weapon shot of a bank fire reached the weapon system.
     *
     * @param session the seat
     * @param sequence the command's sequence
     * @param ship the firing ship
     * @param weapon the mount
     * @param bank its bank
     * @param refusal the weapon system's refusal, empty when the shot was paid for and queued
     * @param tick the applying tick
     */
    void onBankWeaponShot(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon, WeaponBank bank,
            Optional<WeaponFault> refusal, TickStamp tick);

    /**
     * One launch of a bank fire reached the launcher system.
     *
     * @param session the seat
     * @param sequence the command's sequence
     * @param ship the launching ship
     * @param launcher the mount
     * @param bank its bank
     * @param target the round's target
     * @param refusal the launcher system's refusal, empty when the round was paid for and queued
     * @param tick the applying tick
     */
    void onBankLaunch(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher, WeaponBank bank,
            Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick);
}
