package dev.voidcraft.model.combat;

import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Why a ship has the status she has: the immutable cause record of Issue #312.
 *
 * <p>It names which capabilities are lost, which rule destroyed her when one did, the hull's block
 * counts the structural rule read, and the core equipment the losses came from with the damage
 * provenance that removed each, bounded at {@link #MAX_EQUIPMENT} entries with the rest counted.
 *
 * @param lost the capabilities lost; empty exactly for an operational ship that is not destroyed
 * @param destruction the rule that destroyed her, empty unless she is destroyed
 * @param blocks her hull's block count when last counted, or {@code -1} when it could not be counted
 * @param peakBlocks the most blocks her hull has held, or {@code -1} when never counted
 * @param equipment the lost core equipment, at most {@link #MAX_EQUIPMENT}
 * @param equipmentOmitted how many further pieces were lost and not listed
 */
public record CombatStatusCause(
        Set<CombatCapability> lost,
        Optional<DestructionKind> destruction,
        int blocks,
        int peakBlocks,
        List<LostEquipment> equipment,
        int equipmentOmitted) {

    /** The most pieces of lost equipment one cause lists by name. */
    public static final int MAX_EQUIPMENT = 16;

    /** Nothing lost. */
    public static final CombatStatusCause NONE =
            new CombatStatusCause(Set.of(), Optional.empty(), -1, -1, List.of(), 0);

    public CombatStatusCause {
        Objects.requireNonNull(lost, "lost");
        lost = lost.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(lost));
        Objects.requireNonNull(destruction, "destruction");
        equipment = List.copyOf(Objects.requireNonNull(equipment, "equipment"));
        if (equipment.size() > MAX_EQUIPMENT || equipmentOmitted < 0) {
            throw new IllegalArgumentException("lost equipment is bounded and its overflow counted");
        }
        if (blocks < -1 || peakBlocks < -1 || (peakBlocks >= 0 && blocks > peakBlocks)) {
            throw new IllegalArgumentException("block counts are inconsistent: " + blocks + " of " + peakBlocks);
        }
    }

    /**
     * One line for logs, scenario beats and developer inspection: what is lost, why, and from what.
     *
     * @return the description
     */
    public String describe() {
        StringBuilder out = new StringBuilder();
        destruction.ifPresent(kind -> out.append(kind == DestructionKind.CORE_LOSS
                ? "every generator lost" : "hull broken: " + blocks + " of " + peakBlocks + " blocks left"));
        if (!lost.isEmpty()) {
            if (out.length() > 0) {
                out.append("; ");
            }
            List<String> names = new java.util.ArrayList<>();
            for (CombatCapability capability : CombatCapability.values()) {
                if (lost.contains(capability)) {
                    names.add(capability.name().toLowerCase(java.util.Locale.ROOT));
                }
            }
            out.append(String.join(", ", names)).append(" lost");
        }
        if (out.length() == 0) {
            return "nothing lost";
        }
        for (int index = 0; index < equipment.size(); index++) {
            LostEquipment each = equipment.get(index);
            out.append(index == 0 ? ": " : ", ").append(each.type().path()).append(' ').append(each.component())
                    .append(' ').append(each.loss());
            each.struck().ifPresent(strike -> {
                if (strike.collision()) {
                    // Issue #680: a crash names what she hit, never a "by" that reads as someone's fire.
                    out.append(" in a collision with ")
                            .append(strike.sourceShip().map(ShipKey::toString).orElse("terrain"));
                } else {
                    strike.sourceShip().ifPresent(ship -> out.append(" by ").append(ship));
                }
            });
        }
        if (equipmentOmitted > 0) {
            out.append(" and ").append(equipmentOmitted).append(" more");
        }
        return out.toString();
    }

    /**
     * The status this cause amounts to.
     *
     * @return destroyed when a rule destroyed her, mission-killed when anything is lost, else operational
     */
    public ShipCombatStatus status() {
        if (destruction.isPresent()) {
            return ShipCombatStatus.DESTROYED;
        }
        return lost.isEmpty() ? ShipCombatStatus.OPERATIONAL : ShipCombatStatus.MISSION_KILLED;
    }
}
