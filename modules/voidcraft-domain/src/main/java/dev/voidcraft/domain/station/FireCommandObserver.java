package dev.voidcraft.domain.station;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.launcher.LauncherFault;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponFault;
import java.util.Optional;

/**
 * Told what the weapon and launcher systems answered to one admitted fire or launch command, with
 * the detail {@link WeaponFaultTranslation} and {@link LauncherFaultTranslation} flatten.
 *
 * <p>The station pipeline's acknowledgement carries the ADR-0002 taxonomy, in which a cooldown, an
 * empty capacitor and an overheat are all {@code INSUFFICIENT_RESOURCE}; a gunner acts on each
 * differently, and the fire-result channel (ADR-0064) names each. Called from stage 10 on the game
 * thread, synchronously; it must not mutate weapon, launcher or station state.
 */
@CalledOn(ThreadRole.GAME)
public interface FireCommandObserver {

    /** Observes nothing. */
    FireCommandObserver NONE = new FireCommandObserver() {
        @Override
        public void onWeaponFireCommand(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon,
                Optional<WeaponFault> refusal, TickStamp tick) {
        }

        @Override
        public void onLaunchCommand(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher,
                Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick) {
        }
    };

    /**
     * One fire command reached the weapon system.
     *
     * @param session the seat that sent it
     * @param sequence its sequence
     * @param ship the firing ship
     * @param weapon the mount it named
     * @param refusal the weapon system's refusal, empty when the shot was paid for and queued
     * @param tick the applying tick
     */
    void onWeaponFireCommand(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon,
            Optional<WeaponFault> refusal, TickStamp tick);

    /**
     * One launch command reached the launcher system.
     *
     * @param session the seat that sent it
     * @param sequence its sequence
     * @param ship the launching ship
     * @param launcher the mount it named
     * @param target the target the launch named, if any
     * @param refusal the launcher system's refusal, empty when the round was paid for and queued
     * @param tick the applying tick
     */
    void onLaunchCommand(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher,
            Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick);
}
