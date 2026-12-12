package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FlakImpactPlanTest {

    @Test
    @DisplayName("the same hit plans the same pepper on every client")
    void plansAreDeterministic() {
        assertEquals(FlakImpactPlan.shield(ComponentGrade.STANDARD, 42L, 0.8, 6, 4, FlakBurstPlan.Quality.HIGH, false),
                FlakImpactPlan.shield(ComponentGrade.STANDARD, 42L, 0.8, 6, 4, FlakBurstPlan.Quality.HIGH, false));
        assertEquals(FlakImpactPlan.hull(true, ComponentGrade.CAPITAL, 9L, 1.0, FlakBurstPlan.Quality.MEDIUM),
                FlakImpactPlan.hull(true, ComponentGrade.CAPITAL, 9L, 1.0, FlakBurstPlan.Quality.MEDIUM));
    }

    @Test
    @DisplayName("a shield hit is several flashes over the face, first at the anchor, all inside it, with arcs")
    void shieldPepperStaysOnTheFace() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            FlakImpactPlan.Plan plan = FlakImpactPlan.shield(grade, 7L, 1.0, 2.0, 1.5, FlakBurstPlan.Quality.HIGH,
                    false);
            assertTrue(plan.flashes().size() >= 3, grade + " peppers the face: " + plan.flashes());
            assertEquals(0.0, plan.flashes().get(0).u());
            assertEquals(0, plan.flashes().get(0).delay(), "the first flash is the hit itself");
            for (FlakImpactPlan.Flash flash : plan.flashes()) {
                assertTrue(Math.abs(flash.u()) <= 2.0 && Math.abs(flash.v()) <= 1.5, "on the face: " + flash);
            }
            assertEquals(plan.flashes().size() - 1, plan.arcs().size(), "an arc to every later flash");
            assertTrue(plan.sparks().isEmpty() && plan.chips().isEmpty(), "a shield hit throws no hull debris");
        }
        int light = FlakImpactPlan.shield(ComponentGrade.LIGHT, 1L, 1.0, 9, 9, FlakBurstPlan.Quality.HIGH, false)
                .flashes().size();
        int capital = FlakImpactPlan.shield(ComponentGrade.CAPITAL, 1L, 1.0, 9, 9, FlakBurstPlan.Quality.HIGH, false)
                .flashes().size();
        assertTrue(capital > light, "a capital shell peppers more of the face");
    }

    @Test
    @DisplayName("reduced flashes and low quality keep the hits but halve the arcs")
    void reducedFlashesHalveTheArcs() {
        FlakImpactPlan.Plan full = FlakImpactPlan.shield(ComponentGrade.CAPITAL, 3L, 1.0, 9, 9,
                FlakBurstPlan.Quality.HIGH, false);
        FlakImpactPlan.Plan reduced = FlakImpactPlan.shield(ComponentGrade.CAPITAL, 3L, 1.0, 9, 9,
                FlakBurstPlan.Quality.HIGH, true);
        assertEquals(full.flashes(), reduced.flashes());
        assertTrue(reduced.arcs().size() < full.arcs().size());
    }

    @Test
    @DisplayName("heavy armour ricochets with hard white sparks; light plating tears with debris and smoke")
    void heavyAndLightArmourLookDifferent() {
        FlakImpactPlan.Plan heavy = FlakImpactPlan.hull(true, ComponentGrade.STANDARD, 5L, 1.0,
                FlakBurstPlan.Quality.HIGH);
        FlakImpactPlan.Plan light = FlakImpactPlan.hull(false, ComponentGrade.STANDARD, 5L, 1.0,
                FlakBurstPlan.Quality.HIGH);
        assertEquals(FlakImpactPlan.Surface.HULL_HEAVY, heavy.surface());
        assertTrue(!heavy.ricochets().isEmpty() && light.ricochets().isEmpty(), "only armour ricochets");
        assertTrue(light.chips().size() > heavy.chips().size(), "torn plating throws more debris");
        assertTrue(!light.smoke().isEmpty() && heavy.smoke().isEmpty(), "only torn plating smokes");
        assertEquals(FlakImpactPlan.HEAVY_HOT, heavy.sparks().get(0).rgb());
        assertEquals(FlakImpactPlan.LIGHT_HOT, light.sparks().get(0).rgb());
        double heavyOut = heavy.sparks().stream().mapToDouble(FlakImpactPlan.Particle::out).average().orElseThrow();
        double lightOut = light.sparks().stream().mapToDouble(FlakImpactPlan.Particle::out).average().orElseThrow();
        assertTrue(heavyOut < lightOut, "armour sparks skid along the plate, torn plating's fly out of the hole");
        for (FlakImpactPlan.Particle p : heavy.sparks()) {
            assertEquals(1.0, Math.sqrt(p.out() * p.out() + p.side() * p.side() + p.lift() * p.lift()), 1e-9);
        }
    }

    @Test
    @DisplayName("a flash and an arc light up and are gone within the plan's life")
    void flashesAndArcsEnd() {
        FlakImpactPlan.Plan plan = FlakImpactPlan.shield(ComponentGrade.LIGHT, 11L, 0.5, 5, 5,
                FlakBurstPlan.Quality.MEDIUM, false);
        FlakImpactPlan.Flash first = plan.flashes().get(0);
        assertTrue(FlakImpactPlan.flashAlpha(first, 1.0) > 0.9);
        assertEquals(0.0, FlakImpactPlan.flashAlpha(first, FlakImpactPlan.FLASH_TICKS));
        for (FlakImpactPlan.Arc arc : plan.arcs()) {
            assertTrue(arc.start() + arc.life() <= plan.life());
            double[][] path = FlakImpactPlan.arcPath(arc, plan.flashes().get(arc.from()), plan.flashes().get(arc.to()),
                    arc.start());
            assertEquals(plan.flashes().get(arc.to()).u(), path[path.length - 1][0], 1e-9);
        }
        assertTrue(plan.finished(plan.life()));
    }
}
