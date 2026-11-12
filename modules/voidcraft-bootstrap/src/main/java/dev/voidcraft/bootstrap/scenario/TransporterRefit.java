package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The non-destructive transporter refit of a ship built before ADR-0157 (plan section 18.5). It takes, from her
 * class's current blueprint, every transporter block, transporter console and conduit cell, and plans to place each
 * one only where she now has air or plain structure (deck, plating, armour, wall panel or a light). A cell that already
 * holds what the blueprint names is left alone; any other block is a conflict, and a plan with a conflict is refused
 * whole, so a player's change is never overwritten.
 */
public final class TransporterRefit {

    /** What the refit may build over. */
    private static final Set<String> PLAIN = Set.of("hull_plating", "hull_plate", "belt_armor", "wall_panel",
            "light_strip", "hull_marking", "hull_marking_light");

    private TransporterRefit() {
    }

    /**
     * What a refit would do.
     *
     * @param mutations the blocks to set, empty when refused or nothing is needed
     * @param conflicts each cell that holds something the refit may not replace, with what
     * @param unchanged how many cells already held what the blueprint names
     */
    public record Plan(List<BlockMutation> mutations, List<String> conflicts, int unchanged) {

        public Plan {
            mutations = List.copyOf(mutations);
            conflicts = List.copyOf(conflicts);
        }

        /** @return whether the refit may be committed */
        public boolean allowed() {
            return conflicts.isEmpty();
        }
    }

    /**
     * @param shipClass {@code endeavour}, {@code strake} or {@code bastion}
     * @return that class's current blueprint
     */
    public static Blueprint blueprintOf(String shipClass) {
        return switch (Objects.requireNonNull(shipClass, "shipClass").toLowerCase(Locale.ROOT)) {
            case "endeavour" -> EndeavourHull.blueprint();
            case "strake" -> StrakeHull.blueprint();
            case "bastion" -> BastionHull.build().ship;
            default -> throw new IllegalArgumentException("expected endeavour, strake or bastion, got " + shipClass);
        };
    }

    /**
     * @param blueprint the class's current blueprint
     * @param origin the ship-local cell her blueprint's origin is at
     * @param current what each ship-local cell holds now, empty for air
     * @return the plan
     */
    public static Plan plan(Blueprint blueprint, BlockCell origin, Function<BlockCell, Optional<BlockTypeId>> current) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(current, "current");
        List<BlockMutation> mutations = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        int unchanged = 0;
        for (Map.Entry<BlockCell, Blueprint.Placement> entry : blueprint.blocks().entrySet()) {
            BlockTypeId type = entry.getValue().type();
            if (!refitted(type)) {
                continue;
            }
            BlockCell local = entry.getKey();
            BlockCell cell = new BlockCell(origin.x() + local.x(), origin.y() + local.y(), origin.z() + local.z());
            Optional<BlockTypeId> now = current.apply(cell);
            if (now.isPresent() && now.orElseThrow().equals(type)) {
                unchanged++;
                continue;
            }
            if (now.isPresent() && !PLAIN.contains(now.orElseThrow().path())) {
                conflicts.add(cell + " holds " + now.orElseThrow() + ", not " + type);
                continue;
            }
            mutations.add(entry.getValue().facing()
                    .map(facing -> BlockMutation.SetBlock.oriented(cell, type, facing))
                    .orElse(new BlockMutation.SetBlock(cell, type)));
        }
        return new Plan(conflicts.isEmpty() ? mutations : List.of(), conflicts, unchanged);
    }

    private static boolean refitted(BlockTypeId type) {
        return type.equals(TransporterTypes.PAD_BLOCK) || type.equals(TransporterTypes.EMITTER_BLOCK)
                || type.equals(TransporterTypes.CORE_BLOCK) || type.equals(TransporterTypes.CORE_LIGHT_BLOCK)
                || type.equals(TransporterTypes.CORE_CAPITAL_BLOCK) || type.equals(TransporterTypes.BUFFER_BLOCK)
                || type.equals(TransporterTypes.BUFFER_CAPITAL_BLOCK)
                || type.equals(ScenarioHulls.TRANSPORTER_CONSOLE)
                || type.path().equals("power_conduit");
    }
}
