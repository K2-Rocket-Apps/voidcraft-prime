package dev.voidcraft.domain.condition;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.condition.SystemFamily;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Per-ship, per-family tallies of installed and impaired components, kept by the registry's own
 * commit events so that ADR-0064's ship condition never walks a ship's components to learn what is
 * damaged.
 *
 * <p>Each committed register, update, removal or ownership transfer moves one component between
 * tallies in constant time. A ship's tally is built once, on the first question asked about it,
 * from the registry's own list, and dropped on every lifecycle transition of that ship: a reload or
 * a restore replaces the registry's records without emitting events, so the next question rebuilds
 * from what is really there. As a guard against any other silent path, a tally whose component count
 * no longer matches the registry's constant-time count is rebuilt rather than trusted.
 *
 * <p>"Impaired" is physical: health below its maximum, or an operating state other than
 * {@link ComponentOperatingState#OPERATIONAL}. In this codebase only damage writes
 * {@link ComponentOperatingState#INOPERATIVE} (a component whose health reached zero without its
 * block going), so an unpowered but intact component is never impaired here — that is the
 * allocation's answer, not this one's.
 */
@CalledOn(ThreadRole.GAME)
public final class ComponentConditionLedger implements ComponentListener, ShipLifecycleListener {

    private final ComponentRegistry registry;
    private final Map<ShipKey, Tally> tallies = new HashMap<>();
    private long rebuilds;

    /**
     * @param registry the registry whose commit events this ledger is subscribed to
     */
    public ComponentConditionLedger(ComponentRegistry registry) {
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
        tallies.remove(transition.after().ship());
        tallies.remove(transition.before().ship());
    }

    /**
     * One ship's families as they stand now.
     *
     * @param ship the ship
     * @return every family the ship has at least one component of
     */
    public Map<SystemFamily, FamilyCondition> families(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Tally tally = tallies.get(ship);
        if (tally == null || tally.total != registry.countOf(ship) || !tally.consistent()) {
            tally = rebuild(ship);
        }
        Map<SystemFamily, FamilyCondition> out = new EnumMap<>(SystemFamily.class);
        for (Map.Entry<SystemFamily, FamilyTally> entry : tally.families.entrySet()) {
            FamilyTally family = entry.getValue();
            if (family.installed > 0) {
                out.put(entry.getKey(), new FamilyCondition(family.installed, family.coreInstalled, family.coreLost,
                        List.copyOf(family.impaired.values())));
            }
        }
        return Map.copyOf(out);
    }

    /**
     * Forgets every ship not in the set.
     *
     * @param active the ships still simulated
     */
    public void retainOnly(java.util.Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        tallies.keySet().removeIf(ship -> !active.contains(ship));
    }

    /** @return how many times a tally was built from the registry's list, for bounded diagnostics */
    public long rebuilds() {
        return rebuilds;
    }

    /** @return ships currently tallied */
    public int trackedShips() {
        return tallies.size();
    }

    private Tally rebuild(ShipKey ship) {
        rebuilds++;
        Tally tally = new Tally();
        tallies.put(ship, tally);
        for (ComponentRecord record : registry.recordsOf(ship)) {
            tally.apply(record, 1);
        }
        return tally;
    }

    private void apply(ComponentRecord record, int sign) {
        Tally tally = tallies.get(record.ship());
        if (tally != null) {
            tally.apply(record, sign);
        }
    }

    /**
     * Whether a record is physically impaired.
     *
     * @param record the record
     * @return true when its health is below maximum or it is not operational
     */
    public static boolean impaired(ComponentRecord record) {
        return record.operatingState() != ComponentOperatingState.OPERATIONAL
                || record.health().current() < record.health().maximum();
    }

    /**
     * Whether a record's function is lost outright.
     *
     * @param state its operating state
     * @return true when destroyed or inoperative
     */
    public static boolean lost(ComponentOperatingState state) {
        return state == ComponentOperatingState.DESTROYED || state == ComponentOperatingState.INOPERATIVE;
    }

    /**
     * One impaired component.
     *
     * @param component its key
     * @param type its type
     * @param cell its ship-local cell
     * @param state its operating state
     * @param core whether it is its family's core equipment
     */
    public record Impaired(
            ComponentKey component, ComponentTypeId type, BlockCell cell, ComponentOperatingState state, boolean core) {

        public Impaired {
            Objects.requireNonNull(component, "component");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(state, "state");
        }

        /** @return whether its function is lost outright */
        public boolean lost() {
            return ComponentConditionLedger.lost(state);
        }
    }

    /**
     * One family on one ship.
     *
     * @param installed components of the family on the ship
     * @param coreInstalled of those, core equipment
     * @param coreLost core equipment destroyed or inoperative
     * @param impaired every impaired component, in key order
     */
    public record FamilyCondition(int installed, int coreInstalled, int coreLost, List<Impaired> impaired) {

        public FamilyCondition {
            impaired = List.copyOf(Objects.requireNonNull(impaired, "impaired"));
            if (installed < 0 || coreInstalled < 0 || coreLost < 0 || coreLost > coreInstalled
                    || coreInstalled > installed || impaired.size() > installed) {
                throw new IllegalArgumentException("family counts are inconsistent");
            }
        }

        /** @return whether the family has core equipment and every piece of it is lost */
        public boolean capabilityLost() {
            return coreInstalled > 0 && coreLost == coreInstalled;
        }

        /** @return how many of its components are lost outright */
        public int lostCount() {
            int lost = 0;
            for (Impaired each : impaired) {
                if (each.lost()) {
                    lost++;
                }
            }
            return lost;
        }
    }

    private static final class Tally {

        private final Map<SystemFamily, FamilyTally> families = new EnumMap<>(SystemFamily.class);
        private int total;

        private boolean consistent() {
            for (FamilyTally family : families.values()) {
                if (!family.consistent()) {
                    return false;
                }
            }
            return total >= 0;
        }

        private void apply(ComponentRecord record, int sign) {
            SystemFamily family = SystemFamily.of(record.typeId());
            boolean core = SystemFamily.core(record.typeId());
            FamilyTally tally = families.computeIfAbsent(family, ignored -> new FamilyTally());
            total += sign;
            tally.installed += sign;
            if (core) {
                tally.coreInstalled += sign;
            }
            if (!impaired(record)) {
                return;
            }
            if (sign > 0) {
                Impaired entry = new Impaired(
                        record.key(), record.typeId(), record.placement().cell(), record.operatingState(), core);
                Impaired previous = tally.impaired.put(record.key().value(), entry);
                if (previous != null && previous.core() && previous.lost()) {
                    tally.coreLost--;
                }
                if (core && entry.lost()) {
                    tally.coreLost++;
                }
            } else {
                Impaired previous = tally.impaired.remove(record.key().value());
                if (previous != null && previous.core() && previous.lost()) {
                    tally.coreLost--;
                }
            }
        }
    }

    private static final class FamilyTally {

        private int installed;
        private int coreInstalled;
        private int coreLost;
        private final TreeMap<Long, Impaired> impaired = new TreeMap<>();

        private boolean consistent() {
            return installed >= 0 && coreInstalled >= 0 && coreLost >= 0 && coreLost <= coreInstalled
                    && coreInstalled <= installed && impaired.size() <= installed;
        }
    }
}
