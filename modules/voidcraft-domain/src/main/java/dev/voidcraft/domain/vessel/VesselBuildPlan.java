package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A template cut into the plans a spawner commits (ADR-0111 D5): whole 16-cell sections, keel up, grouped into plans
 * of at most {@value #MAX_PLAN_MUTATIONS} mutations.
 *
 * <p>Pure and deterministic: the same template and plate centre always give equal lists, so a build that was
 * interrupted and begun again commits exactly the same blocks.
 */
public final class VesselBuildPlan {

    /** The most mutations one plan holds, which is also the size of one full 16x16x16 section. */
    public static final int MAX_PLAN_MUTATIONS = 4_096;

    private static final int SECTION = 16;

    private VesselBuildPlan() {
    }

    private record SectionKey(int sy, int sz, int sx) {
    }

    /**
     * @param turned the template, already turned to the declared bow
     * @param plateCentre the shipyard cell of the assembled plate's centre block
     * @return the plans in commit order, none larger than {@value #MAX_PLAN_MUTATIONS}; see
     *     {@link #of(VesselTemplate, BlockCell, int)}
     */
    public static List<List<BlockMutation>> of(VesselTemplate turned, BlockCell plateCentre) {
        return of(turned, plateCentre, MAX_PLAN_MUTATIONS);
    }

    /**
     * @param turned the template, already turned to the declared bow
     * @param plateCentre the shipyard cell of the assembled plate's centre block
     * @param maxPerPlan the most mutations one plan may hold, from 1 to {@value #MAX_PLAN_MUTATIONS}: the spawner's
     *     per-tick budget, so that no plan is larger than what a tick may commit
     * @return the plans in commit order, none larger than {@code maxPerPlan}; the plate cells the template empties
     *     come first, then sections bottom up, then along {@code z}, then along {@code x}; every cell appears once, and
     *     a section larger than a plan is cut, in the same order, across plans
     */
    public static List<List<BlockMutation>> of(VesselTemplate turned, BlockCell plateCentre, int maxPerPlan) {
        Objects.requireNonNull(turned, "turned");
        Objects.requireNonNull(plateCentre, "plateCentre");
        if (maxPerPlan < 1 || maxPerPlan > MAX_PLAN_MUTATIONS) {
            throw new IllegalArgumentException("maxPerPlan must be in [1, " + MAX_PLAN_MUTATIONS + "], got "
                    + maxPerPlan);
        }
        List<List<BlockMutation>> groups = new ArrayList<>();
        if (!turned.plateRemovals().isEmpty()) {
            List<BlockMutation> removals = new ArrayList<>();
            for (BlockCell cell : turned.plateRemovals()) {
                removals.add(new BlockMutation.RemoveBlock(shifted(plateCentre, cell)));
            }
            groups.add(removals);
        }
        Map<SectionKey, List<BlockMutation>> sections = new LinkedHashMap<>();
        for (VesselTemplate.Block block : turned.blocks()) {
            BlockCell c = block.cell();
            SectionKey key = new SectionKey(Math.floorDiv(c.y(), SECTION), Math.floorDiv(c.z(), SECTION),
                    Math.floorDiv(c.x(), SECTION));
            sections.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(new BlockMutation.SetBlock(shifted(plateCentre, c), block.type(), block.facing()));
        }
        sections.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparingInt(SectionKey::sy)
                        .thenComparingInt(SectionKey::sz).thenComparingInt(SectionKey::sx)))
                .forEach(entry -> groups.add(entry.getValue()));
        List<List<BlockMutation>> plans = new ArrayList<>();
        List<BlockMutation> current = new ArrayList<>();
        for (List<BlockMutation> group : groups) {
            if (!current.isEmpty() && current.size() + group.size() > maxPerPlan) {
                plans.add(List.copyOf(current));
                current = new ArrayList<>();
            }
            for (BlockMutation mutation : group) {
                if (current.size() == maxPerPlan) {
                    plans.add(List.copyOf(current));
                    current = new ArrayList<>();
                }
                current.add(mutation);
            }
        }
        if (!current.isEmpty()) {
            plans.add(List.copyOf(current));
        }
        return List.copyOf(plans);
    }

    private static BlockCell shifted(BlockCell origin, BlockCell relative) {
        return new BlockCell(origin.x() + relative.x(), origin.y() + relative.y(), origin.z() + relative.z());
    }
}
