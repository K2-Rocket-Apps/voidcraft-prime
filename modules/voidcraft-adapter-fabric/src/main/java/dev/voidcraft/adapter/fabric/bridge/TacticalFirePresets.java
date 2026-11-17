package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import java.util.Optional;

/**
 * What the Tactical console's fire and launch keys ask for (Issue #235).
 *
 * <p>Until this existed the console built both envelopes itself with one fixed aim, ship-local
 * {@code +Z}, and launched with no target. Both shipped munitions steer by lock, so every console
 * launch was refused as {@code NO_TARGET_FOR_GUIDED_ROUND}, and every mount facing any other way
 * than {@code +Z} was refused as out of arc. The launch button could never succeed.
 *
 * <p>Now each key aims its mount along the axis the mount was built facing — the rule
 * {@code /voidcraftdev fire} applies through the same pipeline (ADR-0055 D2) — and a launch names
 * the seat's current designation as its target. A launch with nothing designated is refused here,
 * by name, before anything is submitted: a round with no target is a round the launcher would
 * refuse anyway, and saying "nothing designated" is the useful half of that refusal.
 *
 * <p>Nothing here decides an outcome. The target is a ship the seat's own knowledge resolved; the
 * launcher, the guidance, the lock quality, and the damage are all still the server pipeline's.
 */
public final class TacticalFirePresets {

    /** The ship has no weapon mount for the fire key to fire. */
    public static final String NO_WEAPON_MOUNT = "NO_WEAPON_MOUNT";
    /** The NULLSTAR key's refusal: the ship carries no Nullstar launcher. */
    public static final String NO_NULLSTAR_MOUNT = "NO_NULLSTAR_MOUNT";
    /** The BARRAGE key's refusal: the ship carries no Capital flak cannon (Issue #716). */
    public static final String NO_BARRAGE_MOUNT = "NO_BARRAGE_MOUNT";
    /** The ship has no launcher mount for the launch key to launch from. */
    public static final String NO_LAUNCHER_MOUNT = "NO_LAUNCHER_MOUNT";
    /** The seat has designated nothing it can still see, so a guided round has nothing to follow. */
    public static final String NO_DESIGNATION = "NO_DESIGNATION";

    private TacticalFirePresets() {
    }

    /** What one key press resolved to: an envelope to submit, or a named refusal. */
    public sealed interface Press permits Submit, Refused {
    }

    /**
     * An envelope body the console submits through the station pipeline.
     *
     * @param kind the command kind
     * @param target the mount the command names
     * @param payload the aim, and for a launch the target
     */
    public record Submit(StationCommandKind kind, CommandTarget target, CommandPayload payload) implements Press {
        public Submit {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(payload, "payload");
        }
    }

    /**
     * A press the console refuses before submitting anything.
     *
     * @param reason one of this class's named reasons
     */
    public record Refused(String reason) implements Press {
        public Refused {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * The fire key: the ship's primary weapon mount, aimed along its own forward.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @return the envelope body, or a named refusal
     */
    public static Press weaponFire(BridgeStatusSource source, ShipKey ship) {
        return weaponFire(source, ship, 1);
    }

    /**
     * One weapon slot's fire key: the mount the console labels {@code W<slot>}, by the readiness
     * report's own numbering, aimed along its own forward.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param slot the slot, 1-based
     * @return the envelope body, or a named refusal
     */
    public static Press weaponFire(BridgeStatusSource source, ShipKey ship, int slot) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Optional<Long> mount = source.weaponMountComponentKey(ship, slot);
        Optional<ModelVector> forward = mount.flatMap(key -> source.mountForward(ship, key));
        if (forward.isEmpty()) {
            return new Refused(NO_WEAPON_MOUNT);
        }
        return new Submit(
                StationCommandKinds.WEAPON_REQUEST_FIRE,
                new CommandTarget.OnComponent(new ComponentKey(mount.orElseThrow())),
                new CommandPayload.WeaponFireRequestPayload(forward.orElseThrow()));
    }

    /**
     * The NULLSTAR key (ADR-0151): one fire request for each Nullstar launcher on the ship, each aimed
     * along its own forward, in weapon-slot order. It is the only console key that launches a Nullstar:
     * Nullstar mounts belong to no bank, so FIRE ALL, the bank keys and ENGAGE ALL never name one. The
     * weapon system still decides every launch: its EU charge and cooldown, one round in flight per
     * launcher, the ship's lock for guidance, and a clear line out of its own hull.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @return one envelope body per mount, or a single named refusal when the ship carries none
     */
    public static java.util.List<Press> nullstarLaunch(BridgeStatusSource source, ShipKey ship) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        java.util.List<Press> presses = new java.util.ArrayList<>();
        for (long mount : source.nullstarMountComponentKeys(ship)) {
            source.mountForward(ship, mount).ifPresent(forward -> presses.add(new Submit(
                    StationCommandKinds.WEAPON_REQUEST_FIRE,
                    new CommandTarget.OnComponent(new ComponentKey(mount)),
                    new CommandPayload.WeaponFireRequestPayload(forward))));
        }
        return presses.isEmpty() ? java.util.List.of(new Refused(NO_NULLSTAR_MOUNT)) : java.util.List.copyOf(presses);
    }

    /**
     * The BARRAGE key (Issue #716): one Barrage request for each Capital flak cannon on the ship, each with its own
     * forward as the boresight (the server aims it at the seat's designation when it holds one). It is the only
     * console key that asks for a Barrage: FIRE ALL, the bank keys and ENGAGE ALL fire a flak cannon's single shot
     * and never this. The weapon system still decides every Barrage: its triple charge, heat and cooldown, the arc
     * and the own-hull interlock.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @return one envelope body per cannon, or a single named refusal when the ship carries none
     */
    public static java.util.List<Press> flakBarrage(BridgeStatusSource source, ShipKey ship) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        java.util.List<Press> presses = new java.util.ArrayList<>();
        for (long mount : source.capitalFlakMountComponentKeys(ship)) {
            source.mountForward(ship, mount).ifPresent(forward -> presses.add(new Submit(
                    StationCommandKinds.WEAPON_REQUEST_BARRAGE,
                    new CommandTarget.OnComponent(new ComponentKey(mount)),
                    new CommandPayload.WeaponFireRequestPayload(forward))));
        }
        return presses.isEmpty() ? java.util.List.of(new Refused(NO_BARRAGE_MOUNT)) : java.util.List.copyOf(presses);
    }

    /**
     * The launch key: the ship's primary launcher, aimed along its own forward, at the seat's
     * designation.
     *
     * @param source the server's bridge status
     * @param session the seat's session
     * @param ship the ship the console is on
     * @param role the seat's role
     * @return the envelope body, or a named refusal
     */
    public static Press launch(BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role) {
        return launch(source, session, ship, role, 1);
    }

    /**
     * One launcher slot's launch key: the launcher the console labels {@code L<slot>}.
     *
     * @param source the server's bridge status
     * @param session the seat's session
     * @param ship the ship the console is on
     * @param role the seat's role
     * @param slot the slot, 1-based
     * @return the envelope body, or a named refusal
     */
    public static Press launch(
            BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role, int slot) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Optional<Long> mount = source.launcherMountComponentKey(ship, slot);
        Optional<ModelVector> forward = mount.flatMap(key -> source.mountForward(ship, key));
        if (forward.isEmpty()) {
            return new Refused(NO_LAUNCHER_MOUNT);
        }
        Optional<ShipKey> designated = source.designatedTarget(session, ship, role);
        if (designated.isEmpty()) {
            return new Refused(NO_DESIGNATION);
        }
        return new Submit(
                StationCommandKinds.LAUNCHER_REQUEST_LAUNCH,
                new CommandTarget.OnComponent(new ComponentKey(mount.orElseThrow())),
                new CommandPayload.LauncherFireRequestPayload(
                        Optional.of(new TargetRef(designated.orElseThrow())), forward.orElseThrow()));
    }
}
