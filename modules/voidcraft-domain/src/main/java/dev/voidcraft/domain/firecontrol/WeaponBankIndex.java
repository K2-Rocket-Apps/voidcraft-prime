package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Every armed ship's weapon banks — which of its mounts point out of which face, per family — kept
 * by the component registry's own commit events (Issue #272, ADR-0071).
 *
 * <p>A bank fire, the readiness report and the Tactical console all ask "which mounts are the port
 * phasers". Answering that by walking a ship's mounts on each question would be a whole-ship scan
 * per press; AGENTS.md prohibits it and a capital hull with sixty mounts would feel it. So each
 * committed register, update, removal or ownership transfer moves one mount between banks in
 * logarithmic time, and a question is a map lookup. A mount's bank comes from its record alone: its
 * type decides its family ({@link BankFamily}) and its placed forward its sector
 * ({@link BankSector#of}), so a rotation or relocation that re-authors the forward moves it.
 *
 * <p>Like {@code ComponentConditionLedger}, a ship's index is built once from the registry's own list,
 * on the first question asked about it, and dropped on every lifecycle transition of that ship: a
 * reload or restore replaces the registry's records without emitting events, so the next question
 * rebuilds from what is really there. As a guard against any other silent path, an index whose
 * component count no longer matches the registry's constant-time count is rebuilt rather than trusted.
 *
 * <p>Within a bank, mounts are ordered by {@link ComponentKey} value — the order
 * {@link ArmamentSlots} numbers them in — so a bank lists W3 before W12 on every question and after a
 * restart. Single-threaded by contract: the server game thread owns an instance.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponBankIndex implements ComponentListener, ShipLifecycleListener {

    private final ComponentRegistry registry;
    private final Map<ShipKey, Banks> ships = new HashMap<>();
    private long rebuilds;

    /**
     * @param registry the registry whose commit events this index is subscribed to
     */
    public WeaponBankIndex(ComponentRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Registered registered) {
            apply(registered.record(), 1);
        } else if (event instanceof ComponentEvent.Removed removed) {
            apply(removed.record(), -1);
        } else if (event instanceof ComponentEvent.Updated updated) {
            apply(updated.before(), -1);
            apply(updated.after(), 1);
        } else if (event instanceof ComponentEvent.OwnershipTransferred moved) {
            apply(moved.before(), -1);
            apply(moved.after(), 1);
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ships.remove(transition.after().ship());
        ships.remove(transition.before().ship());
    }

    /**
     * The bank one component belongs to, from its record alone.
     *
     * @param record any component record
     * @return its bank, empty when it is not a weapon mount or launcher
     */
    public static Optional<WeaponBank> bankOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        Optional<BankFamily> family = familyOf(record);
        if (family.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new WeaponBank(family.orElseThrow(), BankSector.of(record.placement().forward())));
    }

    /**
     * The bank a mount is <em>planned</em> in when a press names it: its own bank, or for a flak cannon (which is in
     * none, {@link #bankOf}) the beam family's bank on its face. The bank only labels the planner's candidate and the
     * salvo's per-bank tally; no bank fire ever names it, so the flak cannon is fired by FIRE ALL, ENGAGE ALL and
     * its own mount-list key and by nothing else (Issue #716).
     *
     * @param record any component record
     * @return its planning bank, empty when it is not a weapon mount or launcher
     */
    public static Optional<WeaponBank> firingBankOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        Optional<WeaponBank> bank = bankOf(record);
        if (bank.isPresent() || !record.typeId().equals(WeaponTypes.FLAK_MOUNT)) {
            return bank;
        }
        return Optional.of(new WeaponBank(
                BankFamily.of(WeaponKind.FLAK), BankSector.of(record.placement().forward())));
    }

    /**
     * Every flak cannon on one ship, in slot order. They belong to no bank ({@link #bankOf}); FIRE ALL and ENGAGE
     * ALL ask for them here (Issue #716).
     *
     * @param ship the ship
     * @return their keys
     */
    public List<ComponentKey> flakMountsOf(ShipKey ship) {
        return List.copyOf(banks(ship).flak);
    }

    /** @return this ship's Nullstar launchers, in component-key order */
    public List<ComponentKey> nullstarMountsOf(ShipKey ship) {
        return List.copyOf(banks(ship).nullstar);
    }

    private static Optional<BankFamily> familyOf(ComponentRecord record) {
        if (record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
            return Optional.of(BankFamily.LAUNCHER);
        }
        // ADR-0151 Task 7: Nullstar mounts are fireable from the mount list, but must not join the
        // spinal bank (that would dual-fire). BankFamily.NULLSTAR is deferred ? appending a family
        // grows WeaponBank.COUNT past the Tactical button-id budget (-109..-128 are tractor keys).
        // Issue #716: a flak cannon is in no bank, so a beam-bank or face-bank fire never launches a shell. It is
        // still fired: FIRE ALL and ENGAGE ALL name it through flakMountsOf, and its mount-list key fires it as a
        // candidate whose bank is firingBankOf.
        if (record.typeId().equals(WeaponTypes.NULLSTAR_MOUNT) || record.typeId().equals(WeaponTypes.FLAK_MOUNT)) {
            return Optional.empty();
        }
        Optional<WeaponKind> kind = WeaponTypes.kindOf(record.typeId());
        return kind.map(BankFamily::of);
    }

    /**
     * One bank's mounts on one ship, in slot order.
     *
     * @param ship the ship
     * @param bank the bank
     * @return its mounts' keys, empty when it has none
     */
    public List<ComponentKey> mountsOf(ShipKey ship, WeaponBank bank) {
        Objects.requireNonNull(bank, "bank");
        TreeSet<ComponentKey> keys = banks(ship).byBank.get(bank);
        return keys == null ? List.of() : List.copyOf(keys);
    }

    /**
     * One family's mounts on one ship, on every face, in slot order.
     *
     * @param ship the ship
     * @param family the family
     * @return their keys
     */
    public List<ComponentKey> mountsOf(ShipKey ship, BankFamily family) {
        Objects.requireNonNull(family, "family");
        TreeSet<ComponentKey> keys = new TreeSet<>(BY_VALUE);
        for (Map.Entry<WeaponBank, TreeSet<ComponentKey>> entry : banks(ship).byBank.entrySet()) {
            if (entry.getKey().family() == family) {
                keys.addAll(entry.getValue());
            }
        }
        return List.copyOf(keys);
    }

    /**
     * Every energy-weapon mount on one ship — every family but the launchers — in slot order.
     *
     * @param ship the ship
     * @return their keys
     */
    public List<ComponentKey> energyMountsOf(ShipKey ship) {
        TreeSet<ComponentKey> keys = new TreeSet<>(BY_VALUE);
        for (Map.Entry<WeaponBank, TreeSet<ComponentKey>> entry : banks(ship).byBank.entrySet()) {
            if (entry.getKey().family() != BankFamily.LAUNCHER) {
                keys.addAll(entry.getValue());
            }
        }
        return List.copyOf(keys);
    }

    /**
     * How many mounts each non-empty bank on one ship holds.
     *
     * @param ship the ship
     * @return the counts, by bank
     */
    public Map<WeaponBank, Integer> counts(ShipKey ship) {
        Map<WeaponBank, Integer> counts = new HashMap<>();
        banks(ship).byBank.forEach((bank, keys) -> {
            if (!keys.isEmpty()) {
                counts.put(bank, keys.size());
            }
        });
        return Map.copyOf(counts);
    }

    /**
     * Forgets every ship not in the set.
     *
     * @param active the ships still simulated
     */
    public void retainOnly(Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        ships.keySet().removeIf(ship -> !active.contains(ship));
    }

    /** @return how many times an index was built from the registry's list, for bounded diagnostics */
    public long rebuilds() {
        return rebuilds;
    }

    /** @return ships currently indexed */
    public int trackedShips() {
        return ships.size();
    }

    private Banks banks(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Banks banks = ships.get(ship);
        if (banks == null || banks.total != registry.countOf(ship)) {
            banks = rebuild(ship);
        }
        return banks;
    }

    private Banks rebuild(ShipKey ship) {
        rebuilds++;
        Banks banks = new Banks();
        ships.put(ship, banks);
        for (ComponentRecord record : registry.recordsOf(ship)) {
            banks.apply(record, 1);
        }
        return banks;
    }

    private void apply(ComponentRecord record, int sign) {
        Banks banks = ships.get(record.ship());
        if (banks != null) {
            banks.apply(record, sign);
        }
    }

    private static final java.util.Comparator<ComponentKey> BY_VALUE =
            java.util.Comparator.comparingLong(ComponentKey::value);

    /** One ship's banks, and how many of its components the index has seen. */
    private static final class Banks {
        private final Map<WeaponBank, TreeSet<ComponentKey>> byBank = new HashMap<>();
        private final TreeSet<ComponentKey> flak = new TreeSet<>(BY_VALUE);
        private final TreeSet<ComponentKey> nullstar = new TreeSet<>(BY_VALUE);
        private int total;

        void apply(ComponentRecord record, int sign) {
            total += sign;
            if (record.typeId().equals(WeaponTypes.NULLSTAR_MOUNT)) {
                if (sign > 0) {
                    nullstar.add(record.key());
                } else {
                    nullstar.remove(record.key());
                }
                return;
            }
            if (record.typeId().equals(WeaponTypes.FLAK_MOUNT)) {
                if (sign > 0) {
                    flak.add(record.key());
                } else {
                    flak.remove(record.key());
                }
                return;
            }
            Optional<WeaponBank> bank = bankOf(record);
            if (bank.isEmpty()) {
                return;
            }
            if (sign > 0) {
                byBank.computeIfAbsent(bank.orElseThrow(), ignored -> new TreeSet<>(BY_VALUE)).add(record.key());
            } else {
                TreeSet<ComponentKey> keys = byBank.get(bank.orElseThrow());
                if (keys != null) {
                    keys.remove(record.key());
                    if (keys.isEmpty()) {
                        byBank.remove(bank.orElseThrow());
                    }
                }
            }
        }
    }

    /**
     * The mounts one list of keys names, in the same order, dropping any the registry no longer
     * holds for that ship.
     *
     * @param registry the registry
     * @param ship the ship
     * @param keys the keys
     * @return their live records
     */
    static List<ComponentRecord> recordsOf(ComponentRegistry registry, ShipKey ship, List<ComponentKey> keys) {
        List<ComponentRecord> records = new ArrayList<>(keys.size());
        for (ComponentKey key : keys) {
            registry.get(key, ship).value().ifPresent(records::add);
        }
        return records;
    }
}
