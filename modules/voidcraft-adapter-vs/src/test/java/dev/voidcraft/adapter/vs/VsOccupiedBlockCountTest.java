package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.Test;

class VsOccupiedBlockCountTest {
    private static final AABBi BASTION = new AABBi(-40, 0, -95, 40, 40, 95);

    @Test
    void completeLegacyBastionQualifiesFromActualResidentSectionsWithoutAMarkerOrBuildHint() throws Exception {
        Map<Section, Integer> blocks = bastionSections();
        var count = VsOccupiedBlockCount.read(BASTION, true, Integer.MAX_VALUE,
                (x, y, z) -> blocks.getOrDefault(new Section(x, y, z), 0));
        assertEquals(203_415, count.occupied());
        assertTrue(count.complete());
        assertFalse(VsCapitalAerodynamics.applies(BASTION), "the old bound-only rule missed this real hull");
        var state = new VsCapitalDragState("legacy Bastion", false, 100);
        var controller = new VsDisabledDragQueueTest.ShapedController();
        state.prepare(count.occupied());
        assertTrue(state.protect(BASTION, () -> controller, () -> 0));
        assertEquals(List.of("disableDrag", "disableLift", "disableRotDrag"), controller.calls);
    }

    @Test
    void actualPartialBastionCanQualifyFromItsResidentLowerBoundAndRetryWhenMoreArrives() throws Exception {
        Map<Section, Integer> blocks = bastionSections();
        var initial = VsOccupiedBlockCount.read(BASTION, false, Integer.MAX_VALUE,
                (x, y, z) -> z < -3 ? blocks.getOrDefault(new Section(x, y, z), 0) : -1);
        assertTrue(initial.occupied() > 0 && initial.occupied() < 150_000);
        assertFalse(initial.complete());
        var state = new VsCapitalDragState("partial legacy Bastion", false, 100);
        state.prepare(initial.occupied());
        assertFalse(state.protect(BASTION, () -> { throw new AssertionError("no known qualification yet"); }, () -> 0));
        var later = VsOccupiedBlockCount.read(BASTION, false, Integer.MAX_VALUE,
                (x, y, z) -> z < 4 ? blocks.getOrDefault(new Section(x, y, z), 0) : -1);
        assertTrue(later.occupied() >= 150_000 && later.occupied() < 203_415);
        assertFalse(later.complete(), "the exact read is still unavailable, even though the lower bound qualifies");
        state.prepare(later.occupied());
        var controller = new VsDisabledDragQueueTest.ShapedController();
        assertTrue(state.protect(BASTION, () -> controller, () -> 0));
    }

    @Test
    void missingSectionsGiveALowerBoundAndNeverACompleteExactCount() {
        var box = new AABBi(0, 0, 0, 32, 16, 16);
        var partial = VsOccupiedBlockCount.read(box, false, Integer.MAX_VALUE,
                (x, y, z) -> x == 0 ? 4_096 : -1);
        assertEquals(4_096, partial.occupied());
        assertFalse(partial.complete());
        var complete = VsOccupiedBlockCount.read(box, true, Integer.MAX_VALUE, (x, y, z) -> 4_096);
        assertEquals(8_192, complete.occupied());
        assertTrue(complete.complete());
        assertFalse(VsOccupiedBlockCount.read(box, false, Integer.MAX_VALUE, (x, y, z) -> 4_096).complete(),
                "an active column outside the current bound is still missing");
    }

    @Test
    void countWorkIsBoundedAndAResidentLowerBoundCanQualifyBeforeFullResidency() {
        AtomicInteger reads = new AtomicInteger();
        var huge = new AABBi(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertFalse(VsOccupiedBlockCount.fits(huge));
        var truncated = VsOccupiedBlockCount.read(huge, false, Integer.MAX_VALUE,
                (x, y, z) -> { reads.incrementAndGet(); return 0; });
        assertEquals(512, reads.get());
        assertFalse(truncated.complete());
        assertTrue(VsOccupiedBlockCount.fits(BASTION));
        var enough = VsOccupiedBlockCount.read(BASTION, false, 150_000, (x, y, z) -> 4_096);
        assertTrue(enough.occupied() >= 150_000);
        assertFalse(enough.complete());
        assertTrue(VsCapitalAerodynamics.applies(BASTION, enough.occupied()));
    }

    @Test
    void incompleteCacheRetriesOnlyChangedResidencyWhileCompleteSmallHullWaitsForChange() {
        var cache = new VsOccupiedBlockCount.Cache();
        Object first = new Object();
        Object second = new Object();
        assertTrue(cache.begin(BASTION, Arrays.asList(first, null), false));
        cache.finish(new VsOccupiedBlockCount.Result(70_000, false));
        assertTrue(cache.needsRead(BASTION), "missing data is not cached as a small hull");
        assertFalse(cache.begin(new AABBi(BASTION), Arrays.asList(first, null), false),
                "unchanged missing chunks cause no repeated voxel scan");
        assertTrue(cache.begin(BASTION, List.of(first, second), true), "newly resident data is retried");
        cache.finish(new VsOccupiedBlockCount.Result(103_688, true));
        assertFalse(cache.needsRead(BASTION), "the existing 100k probe keeps its cached small classification");
        cache.changed();
        assertTrue(cache.needsRead(BASTION));
        assertTrue(cache.begin(BASTION, List.of(first, second), true), "same-bound construction is re-counted");
        cache.finish(new VsOccupiedBlockCount.Result(140_000, true));
        cache.forget();
        assertTrue(cache.needsRead(BASTION));
        assertTrue(cache.begin(BASTION, List.of(first, second), true), "unload released old chunk identities");
    }

    private record Section(int x, int y, int z) { }

    private static Map<Section, Integer> bastionSections() throws Exception {
        var resource = VsOccupiedBlockCountTest.class.getResourceAsStream("bastion-occupied-sections.csv");
        assertTrue(resource != null, "the actual generator's section-count fixture is required");
        Map<Section, Integer> result = new HashMap<>();
        try (var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            for (String line : reader.lines().toList()) {
                if (line.startsWith("#") || line.startsWith("sectionX") || line.isBlank()) { continue; }
                String[] fields = line.split(",");
                result.put(new Section(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]),
                        Integer.parseInt(fields[2])), Integer.parseInt(fields[3]));
            }
        }
        assertEquals(174, result.size());
        return result;
    }
}
