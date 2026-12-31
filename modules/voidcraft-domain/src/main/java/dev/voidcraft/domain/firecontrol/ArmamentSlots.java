package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.weapon.WeaponExtension;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The one numbering of a hull's weapon mounts and launchers, shared by every reader of it.
 *
 * <p>The Tactical console labels its rows W1, W2, L1 from the readiness report, and its Fire and
 * Launch keys name "slot 1". Before this class the report numbered mounts in the registry's
 * insertion order and the keys fired whichever record a capability index happened to return first,
 * so on a hull with more than one mount the key could fire a different mount from the one the
 * console labelled W1 — and insertion order itself is not stable across a restart, since a reload
 * re-discovers a hull in whatever order its blocks are read.
 *
 * <p>Slots are therefore ordered by {@link ComponentKey} value: a key is persisted with its mount and
 * never reused, so a mount keeps its slot across restarts, and a mount added later sorts after the
 * ones already there. Only a record carrying the mount's own extension is numbered, which is exactly
 * the set the readiness report can describe and the fire path can fire.
 */
public final class ArmamentSlots {

    private static final Comparator<ComponentRecord> BY_KEY =
            Comparator.comparingLong(record -> record.key().value());

    private ArmamentSlots() {
    }

    /**
     * A hull's weapon mounts in slot order: element 0 is W1.
     *
     * @param components the registry
     * @param ship the hull
     * @return the mounts, in slot order
     */
    public static List<ComponentRecord> weapons(ComponentRegistry components, ShipKey ship) {
        return ordered(components, ship, FireMount.WEAPON);
    }

    /**
     * A hull's launchers in slot order: element 0 is L1.
     *
     * @param components the registry
     * @param ship the hull
     * @return the launchers, in slot order
     */
    public static List<ComponentRecord> launchers(ComponentRegistry components, ShipKey ship) {
        return ordered(components, ship, FireMount.LAUNCHER);
    }

    /**
     * The mount in one slot.
     *
     * @param components the registry
     * @param ship the hull
     * @param mount which kind
     * @param slot the slot, 1 for W1 or L1
     * @return the mount's key, empty when the hull has no such slot
     */
    public static Optional<ComponentKey> keyOf(ComponentRegistry components, ShipKey ship, FireMount mount, int slot) {
        if (slot == 1) {
            // W1 and L1 are what every Tactical console's face reads each tick: the least key, without the sort.
            return first(components, ship, mount);
        }
        List<ComponentRecord> ordered = ordered(components, ship, mount);
        return slot >= 1 && slot <= ordered.size()
                ? Optional.of(ordered.get(slot - 1).key())
                : Optional.empty();
    }

    /**
     * The slot one mount occupies.
     *
     * @param components the registry
     * @param ship the hull
     * @param mount which kind
     * @param key the mount
     * @return its slot, 1-based, or 0 when it is not a numbered mount of that kind on that hull
     */
    public static int slotOf(ComponentRegistry components, ShipKey ship, FireMount mount, ComponentKey key) {
        Objects.requireNonNull(key, "key");
        List<ComponentRecord> ordered = ordered(components, ship, mount);
        for (int index = 0; index < ordered.size(); index++) {
            if (ordered.get(index).key().equals(key)) {
                return index + 1;
            }
        }
        return 0;
    }

    private static Optional<ComponentKey> first(ComponentRegistry components, ShipKey ship, FireMount mount) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mount, "mount");
        ComponentRecord least = null;
        for (ComponentRecord record : components.byCapability(ship, mount == FireMount.WEAPON
                ? WeaponTypes.WEAPON_MOUNT : LauncherTypes.LAUNCHER_CAPABILITY)) {
            Object extension = record.extension().orElse(null);
            boolean numbered = mount == FireMount.WEAPON
                    ? extension instanceof WeaponExtension : extension instanceof LauncherExtension;
            if (numbered && (least == null || BY_KEY.compare(record, least) < 0)) {
                least = record;
            }
        }
        return Optional.ofNullable(least).map(ComponentRecord::key);
    }

    private static List<ComponentRecord> ordered(ComponentRegistry components, ShipKey ship, FireMount mount) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mount, "mount");
        List<ComponentRecord> numbered = new ArrayList<>();
        if (mount == FireMount.WEAPON) {
            for (ComponentRecord record : components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
                if (record.extension().orElse(null) instanceof WeaponExtension) {
                    numbered.add(record);
                }
            }
        } else {
            for (ComponentRecord record : components.byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY)) {
                if (record.extension().orElse(null) instanceof LauncherExtension) {
                    numbered.add(record);
                }
            }
        }
        numbered.sort(BY_KEY);
        return numbered;
    }
}
