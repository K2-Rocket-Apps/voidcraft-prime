package dev.voidcraft.domain.combat;

import dev.voidcraft.model.combat.CombatCapability;
import dev.voidcraft.model.combat.CombatStatusCause;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * ADR-0121's rules, as one pure function from what a ship has now and what she has latched to her
 * next {@link ShipCombatRecord}. Nothing here reads a registry or a block: the system hands it
 * readings it took from committed state, which is what lets a unit test state every edge case as a
 * set of readings.
 *
 * <ul>
 *   <li><b>Fielded.</b> A capability counts only once she has had it available at least once, and then
 *       for good: a target drone with no weapons is never mission-killed for having none, and a hull
 *       still being built is not mission-killed by a gun not yet wired.
 *   <li><b>MISSION_KILLED</b> while any fielded capability is unavailable: no weapon or launcher that
 *       can fire or be powered to, no thruster that can be powered, or no network delivering power. It
 *       moves both ways: the moment every fielded capability is available again she is OPERATIONAL
 *       (ADR-0120 D4).
 *   <li><b>DESTROYED</b>, terminal, when every generator she ever carried is destroyed or lost with its
 *       block ({@link DestructionKind#CORE_LOSS}); one that is only inoperative is repairable and does not
 *       count, nor does one her crew took out whole. Or when she has lost at least
 *       {@link #STRUCTURAL_LOSS_PERMILLE}‰ of the most blocks her hull has held, once that is at least
 *       {@link #MIN_PEAK_BLOCKS} ({@link DestructionKind#STRUCTURAL}).
 * </ul>
 */
public final class ShipCombatStatusRules {

    /** The share of her peak block count a hull must lose to be destroyed, in permille. */
    public static final int STRUCTURAL_LOSS_PERMILLE = 500;

    /** The smallest peak block count the structural rule judges; below it a hull is too small to read. */
    public static final int MIN_PEAK_BLOCKS = 64;

    private ShipCombatStatusRules() {
    }

    /**
     * What one capability has now.
     *
     * @param available whether some of its equipment can fight now, or be powered to
     * @param intact whether some of its core equipment is still intact, powered or not
     * @param equipment its core equipment that is lost or unpowered, in the order to report it
     */
    public record Reading(boolean available, boolean intact, List<LostEquipment> equipment) {

        /** Nothing installed and nothing remembered. */
        public static final Reading ABSENT = new Reading(false, false, List.of());

        public Reading {
            equipment = List.copyOf(Objects.requireNonNull(equipment, "equipment"));
            if (available && !intact) {
                throw new IllegalArgumentException("only intact equipment can be available");
            }
        }
    }

    /**
     * Everything one derivation reads.
     *
     * @param previous her record before this derivation
     * @param tick the tick it runs on
     * @param readings each capability's reading; a capability absent from the map has nothing
     * @param generatorsInstalled generators registered on her now, lost or not
     * @param generatorsIntact of those, the ones neither destroyed nor inoperative
     * @param generatorsInoperative of those, the ones inoperative: repairable, so they keep her from core loss
     * @param generatorsWithdrawn generators removed whole since the last derivation (a refit, not a loss),
     *     which no longer count towards the most she has carried
     * @param blocks her hull's block count now, empty when it cannot be counted
     * @param powerPath power components between her generators and her equipment that are lost (a cut
     *     conduit, a destroyed breaker): reported with any capability lost for want of power, since they are
     *     what removed it
     */
    public record Inputs(
            ShipCombatRecord previous,
            long tick,
            Map<CombatCapability, Reading> readings,
            int generatorsInstalled,
            int generatorsIntact,
            int generatorsInoperative,
            int generatorsWithdrawn,
            OptionalInt blocks,
            List<LostEquipment> powerPath) {

        public Inputs {
            Objects.requireNonNull(previous, "previous");
            readings = Map.copyOf(Objects.requireNonNull(readings, "readings"));
            Objects.requireNonNull(blocks, "blocks");
            powerPath = List.copyOf(Objects.requireNonNull(powerPath, "powerPath"));
            if (generatorsInstalled < 0 || generatorsIntact < 0 || generatorsInoperative < 0 || generatorsWithdrawn < 0
                    || generatorsIntact + generatorsInoperative > generatorsInstalled) {
                throw new IllegalArgumentException("generator counts are inconsistent");
            }
        }

        /**
         * Everything one derivation reads, with no power component lost.
         */
        public Inputs(
                ShipCombatRecord previous,
                long tick,
                Map<CombatCapability, Reading> readings,
                int generatorsInstalled,
                int generatorsIntact,
                OptionalInt blocks) {
            this(previous, tick, readings, generatorsInstalled, generatorsIntact, 0, 0, blocks, List.of());
        }

        Reading reading(CombatCapability capability) {
            return readings.getOrDefault(capability, Reading.ABSENT);
        }
    }

    /**
     * One derivation's answer.
     *
     * @param record her record now
     * @param lostToDamage whether every lost capability is lost because no core equipment of it is left
     *     intact, as opposed to intact equipment that no power reaches: a loss to damage is final for
     *     this derivation, a loss of power is held for a grace before it counts
     */
    public record Derived(ShipCombatRecord record, boolean lostToDamage) {

        public Derived {
            Objects.requireNonNull(record, "record");
        }
    }

    /**
     * Derives her record.
     *
     * @param inputs what she has now and what she has latched
     * @return her record now
     */
    public static Derived derive(Inputs inputs) {
        Objects.requireNonNull(inputs, "inputs");
        ShipCombatRecord previous = inputs.previous();
        if (previous.status() == ShipCombatStatus.DESTROYED) {
            return new Derived(previous, true);
        }
        Set<CombatCapability> fielded = EnumSet.noneOf(CombatCapability.class);
        fielded.addAll(previous.fielded());
        for (CombatCapability capability : CombatCapability.values()) {
            if (inputs.reading(capability).available()) {
                fielded.add(capability);
            }
        }
        int generatorsFielded = Math.max(
                Math.max(0, previous.generatorsFielded() - inputs.generatorsWithdrawn()), inputs.generatorsInstalled());
        int peak = Math.max(previous.peakBlocks(), inputs.blocks().orElse(-1));
        int blocks = inputs.blocks().isPresent() ? inputs.blocks().getAsInt()
                : Math.min(previous.cause().blocks(), peak);

        Optional<DestructionKind> destruction = Optional.empty();
        if (generatorsFielded > 0 && inputs.generatorsIntact() == 0 && inputs.generatorsInoperative() == 0) {
            destruction = Optional.of(DestructionKind.CORE_LOSS);
        } else if (inputs.blocks().isPresent() && peak >= MIN_PEAK_BLOCKS
                && (long) (peak - blocks) * 1000L >= (long) peak * STRUCTURAL_LOSS_PERMILLE) {
            destruction = Optional.of(DestructionKind.STRUCTURAL);
        }

        Set<CombatCapability> lost = EnumSet.noneOf(CombatCapability.class);
        boolean lostToDamage = true;
        for (CombatCapability capability : fielded) {
            Reading reading = inputs.reading(capability);
            if (!reading.available()) {
                lost.add(capability);
                lostToDamage &= !reading.intact();
            }
        }

        Map<CombatCapability, List<LostEquipment>> rows = new EnumMap<>(CombatCapability.class);
        if (destruction.filter(DestructionKind.CORE_LOSS::equals).isPresent()) {
            rows.put(CombatCapability.POWER, inputs.reading(CombatCapability.POWER).equipment());
        }
        for (CombatCapability capability : lost) {
            rows.put(capability, inputs.reading(capability).equipment());
        }
        List<LostEquipment> listed = new ArrayList<>();
        boolean unpowered = false;
        for (List<LostEquipment> each : rows.values()) {
            for (LostEquipment row : each) {
                listed.add(row);
                unpowered |= row.loss() == EquipmentLoss.UNPOWERED && row.capability() != CombatCapability.POWER;
            }
        }
        if (unpowered) {
            // Intact equipment lost for want of power: what cut it off is named too.
            for (LostEquipment cut : inputs.powerPath()) {
                if (listed.stream().noneMatch(row -> row.component().equals(cut.component()))) {
                    listed.add(cut);
                }
            }
        }
        List<LostEquipment> equipment = new ArrayList<>();
        int omitted = 0;
        for (LostEquipment row : listed) {
            if (equipment.size() < CombatStatusCause.MAX_EQUIPMENT) {
                equipment.add(row);
            } else {
                omitted++;
            }
        }
        CombatStatusCause cause = new CombatStatusCause(lost, destruction, blocks, peak, equipment, omitted);
        ShipCombatStatus status = cause.status();
        long since = status == previous.status() ? previous.since() : inputs.tick();
        ShipCombatRecord record = new ShipCombatRecord(
                previous.ship(), status, since, cause, fielded, generatorsFielded, peak);
        return new Derived(record, lostToDamage);
    }
}
