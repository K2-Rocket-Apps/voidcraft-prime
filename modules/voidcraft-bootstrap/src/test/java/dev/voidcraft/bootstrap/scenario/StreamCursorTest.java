package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** A streamed build's plans hold the hull's blocks in its own order, and each section is generated only once. */
class StreamCursorTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");

    @Test
    void everySectionIsFilledOnceAndThePlansKeepTheHullsOrder() {
        for (long seed = 1; seed <= 6; seed++) {
            Random random = new Random(seed);
            List<Integer> sizes = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                sizes.add(1 + random.nextInt(random.nextBoolean() ? 30 : 400));
            }
            for (int limit : new int[] {7, 64, 250, 1000}) {
                CountingHull hull = new CountingHull(sizes);
                BlockCell origin = new BlockCell(100, 64, -100);
                List<BlockCell> expected = hull.everyCell(origin);
                hull.fills.clear();

                ScenarioBuild.StreamCursor cursor = new ScenarioBuild.StreamCursor();
                cursor.start(hull);
                List<BlockCell> streamed = new ArrayList<>();
                int plans = 0;
                while (cursor.hasNext()) {
                    List<BlockMutation> plan = cursor.peekPlan(origin, limit);
                    assertTrue(plan.size() <= limit, "seed " + seed + " limit " + limit + ": " + plan.size());
                    assertTrue(!plan.isEmpty(), "seed " + seed + " limit " + limit + ": an empty plan");
                    for (BlockMutation mutation : plan) {
                        streamed.add(((BlockMutation.SetBlock) mutation).cell());
                    }
                    cursor.accept(plan.size(), 0L);
                    plans++;
                    assertTrue(plans < 100_000, "the stream does not end");
                }
                assertEquals(expected, streamed, "seed " + seed + " limit " + limit);
                for (Map.Entry<HullSource.SectionKey, Integer> fill : hull.fills.entrySet()) {
                    assertEquals(1, fill.getValue(), "seed " + seed + " limit " + limit + ": section "
                            + fill.getKey() + " was generated " + fill.getValue() + " times");
                }
                assertEquals(sizes.size(), hull.fills.size(), "seed " + seed + " limit " + limit);
            }
        }
    }

    @Test
    void aSecondStartGeneratesItsHullAfresh() {
        CountingHull first = new CountingHull(List.of(5, 9, 3));
        CountingHull second = new CountingHull(List.of(5, 9, 3));
        BlockCell origin = new BlockCell(0, 0, 0);
        ScenarioBuild.StreamCursor cursor = new ScenarioBuild.StreamCursor();
        cursor.start(first);
        cursor.peekPlan(origin, 10);
        cursor.start(second);
        List<BlockMutation> plan = cursor.peekPlan(origin, 10);
        assertEquals(5, plan.size());
        assertEquals(1, second.fills.getOrDefault(new HullSource.SectionKey(0, 0, 0), 0));
    }

    /** Sections in a row along x, each holding the given number of plates. */
    private static final class CountingHull implements HullSource {

        private final List<Integer> sizes;
        final Map<SectionKey, Integer> fills = new HashMap<>();

        CountingHull(List<Integer> sizes) {
            this.sizes = sizes;
        }

        List<BlockCell> everyCell(BlockCell origin) {
            List<BlockCell> cells = new ArrayList<>();
            for (SectionKey section : sections()) {
                fillSection(section, (x, y, z, type, facing) -> cells.add(
                        new BlockCell(origin.x() + x, origin.y() + y, origin.z() + z)));
            }
            return cells;
        }

        @Override
        public BlockRegion bounds() {
            return BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(sizes.size() * SECTION - 1, 15, 15));
        }

        @Override
        public List<SectionKey> sections() {
            List<SectionKey> sections = new ArrayList<>();
            for (int i = 0; i < sizes.size(); i++) {
                sections.add(new SectionKey(i, 0, 0));
            }
            return sections;
        }

        @Override
        public void fillSection(SectionKey section, Sink sink) {
            fills.merge(section, 1, Integer::sum);
            int count = sizes.get(section.x());
            for (int n = 0; n < count; n++) {
                sink.place(section.x() * SECTION + n % SECTION, n / (SECTION * SECTION), n / SECTION % SECTION,
                        PLATE, Optional.empty());
            }
        }

        @Override
        public long blockCount() {
            return sizes.stream().mapToLong(Integer::longValue).sum();
        }
    }
}
