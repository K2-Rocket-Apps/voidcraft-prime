package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.weapon.FlakBurstPlan.Lod;
import dev.voidcraft.client.weapon.FlakBurstPlan.Plan;
import dev.voidcraft.client.weapon.FlakBurstPlan.Quality;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.FlakTuning;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #716: the flak burst's layered choreography. */
class FlakBurstPlanTest {

    @Test
    void theSameShellIsTheSameBurstOnEveryClient() {
        Plan a = FlakBurstPlan.plan(ComponentGrade.STANDARD, 42L, Quality.HIGH);
        Plan b = FlakBurstPlan.plan(ComponentGrade.STANDARD, 42L, Quality.HIGH);
        assertEquals(a, b);
        assertNotEquals(a.fragments(), FlakBurstPlan.plan(ComponentGrade.STANDARD, 43L, Quality.HIGH).fragments(),
                "a different shell bursts differently");
    }

    @Test
    void everyClassIsDistinctAndScaledFromItsRealBurstRadius() {
        Plan light = FlakBurstPlan.plan(ComponentGrade.LIGHT, 1L, Quality.HIGH);
        Plan standard = FlakBurstPlan.plan(ComponentGrade.STANDARD, 1L, Quality.HIGH);
        Plan capital = FlakBurstPlan.plan(ComponentGrade.CAPITAL, 1L, Quality.HIGH);
        for (Plan plan : new Plan[] {light, standard, capital}) {
            assertEquals(FlakTuning.of(plan.grade()).burstRadiusCells(), plan.radius(), 1e-9);
            assertEquals(FlakTuning.of(plan.grade()).visualFragments(), plan.chips().size(),
                    "debris follows the tuning's visual fragment count");
        }
        assertTrue(light.size() >= light.radius() && standard.size() >= standard.radius());
        assertTrue(light.size() < standard.size() && standard.size() < capital.size(), "bigger class, bigger burst");
        assertTrue(light.size() / light.radius() > capital.size() / capital.radius(),
                "the smallest class is enlarged most so it still reads at range");
        assertTrue(light.fragments().size() < standard.fragments().size());
        assertTrue(standard.fragments().size() < capital.fragments().size());
        assertEquals(FlakBurstPlan.MAX_FRAGMENTS, capital.fragments().size());
        assertTrue(light.lifetime() < standard.lifetime() && standard.lifetime() < capital.lifetime());
        assertTrue(light.microBursts().size() < capital.microBursts().size());
        assertEquals(2, capital.rings().size(), "a capital throws two shock rings");
        assertEquals(1, light.rings().size());
        assertNotEquals(light.palette(), capital.palette());
    }

    @Test
    void theTwoLargestClassesBurstBiggerThanTheClassBelowWithinTheSameFragmentCap() {
        Plan below = FlakBurstPlan.plan(ComponentGrade.CAPITAL, 1L, Quality.HIGH);
        for (ComponentGrade grade : new ComponentGrade[] {ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC}) {
            Plan plan = FlakBurstPlan.plan(grade, 1L, Quality.HIGH);
            assertTrue(plan.size() > below.size(), grade + " is larger");
            assertTrue(plan.lifetime() > below.lifetime(), grade + " hangs longer");
            assertTrue(plan.coreTicks() > below.coreTicks() && plan.expandTicks() > below.expandTicks());
            assertTrue(plan.lumps().size() > below.lumps().size(), grade + " has a fuller fireball");
            assertTrue(plan.microBursts().size() > below.microBursts().size(), grade + " has more secondary bursts");
            assertTrue(plan.rings().size() > below.rings().size(), grade + " throws another shock ring");
            assertTrue(plan.ringRadius() > below.ringRadius());
            assertEquals(FlakBurstPlan.MAX_FRAGMENTS, plan.fragments().size(), "the cap holds for every class");
            assertNotEquals(below.palette(), plan.palette());
            assertNotEquals(below.palette().ember(), plan.palette().ember(), "its tails and rings are its own colour");
            below = plan;
        }
    }

    @Test
    void qualityThinsTheBurstWithoutLosingItsBrightLayers() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            Plan low = FlakBurstPlan.plan(grade, 9L, Quality.LOW);
            Plan medium = FlakBurstPlan.plan(grade, 9L, Quality.MEDIUM);
            Plan high = FlakBurstPlan.plan(grade, 9L, Quality.HIGH);
            assertTrue(low.fragments().size() < medium.fragments().size());
            assertTrue(medium.fragments().size() < high.fragments().size());
            assertEquals(0, low.chips().size(), "no debris on low");
            assertTrue(low.microBursts().size() <= 1);
            assertTrue(low.lumps().size() >= 3, "the fireball always has a shape");
            assertTrue(low.fragments().size() >= 8, "the starburst always reads as one");
            assertTrue(!low.puffs().isEmpty() && !low.rings().isEmpty());
        }
        assertEquals(8, Quality.fromImpactSequences(8).maxBursts());
        assertEquals(Quality.MEDIUM, Quality.fromImpactSequences(16));
        assertEquals(Quality.HIGH, Quality.fromImpactSequences(24));
    }

    @Test
    void theStarburstIsThreeDimensionalAndUnitDirected() {
        Plan plan = FlakBurstPlan.plan(ComponentGrade.CAPITAL, 77L, Quality.HIGH);
        double minY = 1;
        double maxY = -1;
        for (FlakBurstPlan.Mover f : plan.fragments()) {
            assertEquals(1.0, Math.sqrt(f.dx() * f.dx() + f.dy() * f.dy() + f.dz() * f.dz()), 1e-9);
            minY = Math.min(minY, f.dy());
            maxY = Math.max(maxY, f.dy());
            assertTrue(f.distance(f.life()) < f.speed() * f.life(), "drag slows every fragment");
        }
        assertTrue(minY < -0.5 && maxY > 0.5, "fragments fly up and down, not in a flat disc");
    }

    @Test
    void layersPlayInOrderAndEverythingIsGoneByTheLifetime() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            Plan plan = FlakBurstPlan.plan(grade, 5L, Quality.HIGH);
            assertEquals(1.0, FlakBurstPlan.coreAlpha(plan, 0.0), 1e-9);
            assertEquals(0.0, FlakBurstPlan.coreAlpha(plan, plan.coreTicks()), 1e-9);
            assertTrue(FlakBurstPlan.ringRadius(plan, plan.ringTicks()) > FlakBurstPlan.ringRadius(plan, 1.0));
            assertTrue(FlakBurstPlan.fireballSize(plan, plan.expandTicks()) > FlakBurstPlan.fireballSize(plan, 0.0));
            assertEquals(0.0, FlakBurstPlan.fireballAlpha(plan, plan.expandTicks() * 1.6), 1e-9);
            for (FlakBurstPlan.Point puff : plan.puffs()) {
                assertTrue(puff.delay() >= plan.coreTicks(), "the haze gathers after the flash");
            }
            assertEquals(0.0, FlakBurstPlan.ringAlpha(plan, plan.ringTicks()), 1e-9);
            for (FlakBurstPlan.Point puff : plan.puffs()) {
                assertTrue(puff.delay() + puff.life() <= plan.lifetime());
            }
            for (FlakBurstPlan.Mover chip : plan.chips()) {
                assertTrue(chip.life() <= plan.lifetime());
            }
            for (FlakBurstPlan.Mover ember : plan.embers()) {
                assertTrue(ember.life() <= plan.lifetime());
            }
            for (FlakBurstPlan.Point lump : plan.lumps()) {
                assertTrue(lump.delay() + lump.life() <= plan.lifetime());
            }
            assertTrue(plan.finished(plan.lifetime()));
            assertTrue(!plan.finished(plan.lifetime() - 1));
        }
    }

    @Test
    void theFireballCoolsFromWhiteThroughFire() {
        Plan plan = FlakBurstPlan.plan(ComponentGrade.STANDARD, 3L, Quality.HIGH);
        assertEquals(plan.palette().core(), FlakBurstPlan.lumpColour(plan, 0.0));
        assertEquals(plan.palette().fire(), FlakBurstPlan.lumpColour(plan, 0.5));
        int late = FlakBurstPlan.lumpColour(plan, 1.0);
        assertTrue(((late >> 16) & 0xFF) < ((plan.palette().fire() >> 16) & 0xFF), "it darkens toward smoke");
    }

    @Test
    void distanceThinsDetailAndKeepsFarBurstsVisible() {
        assertEquals(Lod.NEAR, Lod.of(10));
        assertEquals(Lod.MID, Lod.of(100));
        assertEquals(Lod.FAR, Lod.of(250));
        assertTrue(Lod.NEAR.drawsSmallDetail() && !Lod.MID.drawsSmallDetail());
        assertTrue(!Lod.FAR.drawsMicroBursts());
        assertEquals(1, Lod.FAR.maxPuffs());
        assertTrue(Lod.FAR.fragmentStride() > Lod.MID.fragmentStride());
        assertEquals(9.0, FlakBurstPlan.visibleSize(1.0, 300.0), 1e-9);
        assertEquals(5.0, FlakBurstPlan.visibleSize(5.0, 10.0), 1e-9);
    }

    @Test
    void shellLooksGrowWithClassAndTheTracerNeverOutrunsTheFlight() {
        FlakShellLook light = FlakShellLook.of(ComponentGrade.LIGHT);
        FlakShellLook capital = FlakShellLook.of(ComponentGrade.CAPITAL);
        assertTrue(light.tracerLength() < capital.tracerLength());
        assertTrue(light.bodyLength() < capital.bodyLength());
        assertTrue(capital.sideJets() && !light.sideJets());
        assertTrue(light.muzzleGlow() < capital.muzzleGlow());
        assertEquals(2.0, capital.tracerFor(2.0), 1e-9);
        assertEquals(capital.tracerLength(), capital.tracerFor(500.0), 1e-9);
        assertEquals(1.0, capital.flash(0.0), 1e-9);
        assertEquals(0.0, capital.flash(capital.flashTicks()), 1e-9);
        assertEquals(0.0, capital.smoke(0.5), 1e-9, "smoke follows the flash");
        assertTrue(capital.smoke(2.0) > 0.0);
    }

    @Test
    void everyClassHasAShellAndMuzzleFlashOfItsOwnBiggerThanTheClassBelow() {
        FlakShellLook below = null;
        Set<Integer> tails = new HashSet<>();
        for (ComponentGrade grade : ComponentGrade.values()) {
            FlakShellLook look = FlakShellLook.of(grade);
            assertEquals(grade, look.grade(), "the look is the class's own");
            assertTrue(tails.add(look.tailRgb()), grade + " leaves a tracer of its own colour");
            if (below != null) {
                assertTrue(look.bodyLength() > below.bodyLength() && look.bodyRadius() > below.bodyRadius(),
                        grade + " fires a bigger shell");
                assertTrue(look.tracerLength() > below.tracerLength() && look.tracerWidth() > below.tracerWidth());
                assertTrue(look.haloSize() > below.haloSize());
                assertTrue(look.flashLength() > below.flashLength() && look.flashWidth() > below.flashWidth(),
                        grade + " has a bigger flash");
                assertTrue(look.flashPetals() > below.flashPetals() && look.flashTicks() > below.flashTicks());
                assertTrue(look.smokeTicks() > below.smokeTicks() && look.muzzleGlow() > below.muzzleGlow());
            }
            below = look;
        }
        assertTrue(FlakShellLook.of(ComponentGrade.SUPERCAPITAL).sideJets()
                && FlakShellLook.of(ComponentGrade.STRATEGIC).sideJets(), "both have a muzzle brake");
    }

    @Test
    void theBigClassesMuzzleFlameKeepsItsOwnColour() {
        // The flame is three crossed sheets of light added together, so a pale one is a plain white blot.
        Set<Integer> flames = new HashSet<>();
        for (ComponentGrade grade : new ComponentGrade[] {ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC}) {
            int flame = FlakShellLook.of(grade).colours().flame();
            int weakest = Math.min(flame >> 16 & 0xFF, Math.min(flame >> 8 & 0xFF, flame & 0xFF));
            int strongest = Math.max(flame >> 16 & 0xFF, Math.max(flame >> 8 & 0xFF, flame & 0xFF));
            assertTrue(3 * weakest <= 0x80, grade + "'s flame adds up to white: " + Integer.toHexString(flame));
            assertTrue(3 * strongest >= 0xFF, grade + "'s flame is bright: " + Integer.toHexString(flame));
            assertTrue(flames.add(flame));
        }
    }
}
