package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpHazards.Kind;
import dev.voidcraft.domain.warp.WarpHazards.Planned;
import dev.voidcraft.domain.warp.WarpHazards.Spec;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D7: a transit's hazards are planned from its id, capped, and each fires once as she crosses. */
class WarpHazardHookTest {

    private static final String LANE = "voidcraft:lane/sol-centauri";

    private static Spec spec(String id, Kind kind, int magnitude, OptionalInt at) {
        return new Spec(id, LANE, kind, magnitude, at);
    }

    @Test
    void aPlanIsAPureFunctionOfTheTransitAndTheSpecs() {
        List<Spec> specs = List.of(spec("shake", Kind.TURBULENCE, 200_000, OptionalInt.empty()),
                spec("mud", Kind.DRAG, 50, OptionalInt.empty()),
                new Spec("elsewhere", "voidcraft:lane/sol-barnard", Kind.INTERDICTION, 0, OptionalInt.of(500)));
        List<Planned> once = WarpHazards.plan(77, LANE, 0, specs);
        assertEquals(once, WarpHazards.plan(77, LANE, 0, specs), "a restart replays the same plan");
        assertEquals(2, once.size(), "only this lane's hazards");
        for (Planned hazard : once) {
            assertTrue(hazard.atPermille() >= WarpHazards.EARLIEST && hazard.atPermille() <= WarpHazards.LATEST);
        }
        assertTrue(once.get(0).atPermille() <= once.get(1).atPermille(), "nearest first");
    }

    @Test
    void aFixedFractionIsKeptAndAResumedTransitMeetsOnlyWhatIsAhead() {
        List<Spec> specs = List.of(spec("gate", Kind.INTERDICTION, 0, OptionalInt.of(300)),
                spec("reveal", Kind.DISCLOSE, 0, OptionalInt.of(700)));
        assertEquals(List.of(300, 700), WarpHazards.plan(1, LANE, 0, specs).stream().map(Planned::atPermille)
                .toList());
        assertEquals(List.of(700), WarpHazards.plan(1, LANE, 300, specs).stream().map(Planned::atPermille)
                .toList(), "a hazard at or behind her start is not met again");
    }

    @Test
    void noMoreThanEightATransit() {
        List<Spec> specs = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            specs.add(spec("h" + i, Kind.TURBULENCE, 1, OptionalInt.empty()));
        }
        assertEquals(WarpHazards.MAX_PER_TRANSIT, WarpHazards.plan(5, LANE, 0, specs).size());
    }

    @Test
    void eachHazardFiresOnceAsSheCrossesIt() {
        List<Planned> plan = WarpHazards.plan(1, LANE, 0, List.of(spec("a", Kind.DRAG, 10, OptionalInt.of(250)),
                spec("b", Kind.TURBULENCE, 5, OptionalInt.of(600))));
        int fired = 0;
        int before = 0;
        for (int now = 0; now <= 1000; now += 7) {
            fired += WarpHazards.crossed(plan, before, now).size();
            before = now;
        }
        fired += WarpHazards.crossed(plan, before, 1000).size();
        assertEquals(2, fired);
        assertEquals(List.of(), WarpHazards.crossed(plan, 600, 600), "standing still fires nothing");
    }

    @Test
    void aBadSpecIsRefusedByName() {
        assertThrows(IllegalArgumentException.class, () -> spec("x", Kind.DRAG, 0, OptionalInt.empty()));
        assertThrows(IllegalArgumentException.class, () -> spec("x", Kind.DRAG, 500, OptionalInt.empty()));
        assertThrows(IllegalArgumentException.class, () -> spec("x", Kind.INTERDICTION, 3, OptionalInt.empty()));
        assertThrows(IllegalArgumentException.class, () -> spec("x", Kind.DISCLOSE, 0, OptionalInt.of(50)));
        assertThrows(IllegalArgumentException.class, () -> new Spec("x", "not a key", Kind.DISCLOSE, 0,
                OptionalInt.empty()));
    }
}
