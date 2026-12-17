package dev.voidcraft.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.audio.CombatAudio.HullVantage;
import dev.voidcraft.client.audio.CombatCueProfile;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.collision.CollisionSoundPlan.Material;
import dev.voidcraft.client.collision.CollisionSoundPlan.Planned;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.collision.CollisionCue.Against;
import dev.voidcraft.model.collision.CollisionCue.Band;
import dev.voidcraft.model.collision.CollisionCue.Fracture;
import dev.voidcraft.model.collision.CollisionCue.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Issue #684: the collision cue table, by kind, band, what was met, material and vantage. */
final class CollisionSoundPlanTest {

    private static final AccessibilityConfig CONFIG = AccessibilityConfig.defaults();

    private static Planned plan(Kind kind, Band band, Against against, Material material, HullVantage vantage) {
        return CollisionSoundPlan.plan(kind, band, against, material, vantage, CONFIG, 1.0);
    }

    private static List<CombatCue> cues(Planned planned) {
        return planned.all().stream().map(CuePlay::cue).toList();
    }

    @Test
    void machineryAndStoneBreakWithTheirOwnSounds() {
        for (var fracture : List.of(Fracture.STONE, Fracture.MACHINERY)) {
            var material = Material.of(fracture);
            var expected = fracture == Fracture.STONE ? CombatCue.COLLISION_ROCK_BREAK
                    : CombatCue.COLLISION_MACHINE_BREAK;
            assertTrue(cues(plan(Kind.CRUSH, Band.HEAVY, Against.SHIP, material, HullVantage.OUTSIDE))
                    .contains(expected));
            assertFalse(cues(plan(Kind.CONTACT_CUE, Band.HEAVY, Against.SHIP, material, HullVantage.OUTSIDE))
                    .contains(expected));
        }
        assertEquals(Material.ARMOR, Material.of(Fracture.ARMOR));
        assertEquals(Material.GLASS, Material.of(Fracture.GLASS));
    }

    @Test
    void exteriorVacuumStopsAirborneSoundAndOcclusionMufflesButKeepsHullConduction() {
        assertEquals(0, CollisionSoundPlan.transmission(HullVantage.OUTSIDE, true, false));
        assertEquals(1, CollisionSoundPlan.transmission(HullVantage.OUTSIDE, false, false));
        assertTrue(CollisionSoundPlan.transmission(HullVantage.OUTSIDE, false, true) < 1);
        for (var aboard : List.of(HullVantage.ABOARD_NEAR, HullVantage.ABOARD_FAR)) {
            assertTrue(CollisionSoundPlan.transmission(aboard, true, true) > 0);
        }
    }

    @Test
    void eachCrushBandHasItsOwnImpact() {
        assertEquals(List.of(CombatCue.COLLISION_BUMP),
                cues(plan(Kind.CRUSH, Band.LIGHT, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.COLLISION_IMPACT_MODERATE),
                cues(plan(Kind.CRUSH, Band.MODERATE, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.COLLISION_IMPACT_HEAVY, CombatCue.COLLISION_CRUSH),
                cues(plan(Kind.CRUSH, Band.HEAVY, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.COLLISION_IMPACT_SEVERE, CombatCue.COLLISION_CRUSH),
                cues(plan(Kind.CRUSH, Band.SEVERE, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)));
    }

    @Test
    void strikingACliffSidewaysDoesNotSoundLikeALanding() {
        assertEquals(List.of(CombatCue.COLLISION_IMPACT_HEAVY, CombatCue.COLLISION_CRUSH),
                cues(CollisionSoundPlan.plan(Kind.CRUSH, Band.HEAVY, Against.GROUND, Material.ARMOR,
                        HullVantage.OUTSIDE, CONFIG, 1, 0)));
    }

    @Test
    void theGroundAddsALandingThud() {
        assertEquals(List.of(CombatCue.COLLISION_LANDING_THUD),
                cues(plan(Kind.CRUSH, Band.LIGHT, Against.GROUND, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.COLLISION_IMPACT_HEAVY, CombatCue.COLLISION_CRUSH,
                CombatCue.COLLISION_LANDING_THUD),
                cues(plan(Kind.CRUSH, Band.HEAVY, Against.GROUND, Material.PLATING, HullVantage.OUTSIDE)));
    }

    @Test
    void armourRingsLowAndGlassHigh() {
        float armour = plan(Kind.CRUSH, Band.MODERATE, Against.SHIP, Material.ARMOR, HullVantage.OUTSIDE)
                .atAnchor().get(0).pitch();
        float plating = plan(Kind.CRUSH, Band.MODERATE, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)
                .atAnchor().get(0).pitch();
        float glass = plan(Kind.CRUSH, Band.MODERATE, Against.SHIP, Material.GLASS, HullVantage.OUTSIDE)
                .atAnchor().get(0).pitch();
        assertTrue(armour < plating && plating < glass, armour + " " + plating + " " + glass);
        // An energy cue keeps its pitch whatever it struck.
        assertEquals(1.0f, plan(Kind.SHIELD_CONTACT, Band.HEAVY, Against.SHIP, Material.ARMOR, HullVantage.OUTSIDE)
                .atAnchor().get(0).pitch());
    }

    @Test
    void theOtherKindsHaveTheirOwnCue() {
        assertEquals(List.of(CombatCue.COLLISION_GEAR_FAILURE),
                cues(plan(Kind.GEAR_FAILURE, Band.HEAVY, Against.GROUND, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.STRUCTURAL_GROAN),
                cues(plan(Kind.STRUCTURAL_LOAD, Band.LIGHT, Against.GROUND, Material.PLATING,
                        HullVantage.ABOARD_NEAR)));
        assertEquals(List.of(CombatCue.COLLISION_BUMP),
                cues(plan(Kind.CONTACT_CUE, Band.LIGHT, Against.GROUND, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.COLLISION_SHIELD_CRACKLE),
                cues(plan(Kind.SHIELD_CONTACT, Band.LIGHT, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.COLLISION_FIELD_THRUM),
                cues(plan(Kind.FIELD_ABSORB, Band.LIGHT, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE)));
        assertEquals(List.of(CombatCue.DECOMPRESSION),
                cues(plan(Kind.BREACH, Band.MODERATE, Against.SHIP, Material.PLATING, HullVantage.ABOARD_NEAR)));
        Planned scrape = plan(Kind.SCRAPE, Band.MODERATE, Against.GROUND, Material.PLATING, HullVantage.OUTSIDE);
        assertEquals(List.of(CombatCue.COLLISION_SCRAPE_START), cues(scrape));
        assertTrue(scrape.scrape());
        assertTrue(scrape.scrapeVolume() > 0);
        assertFalse(plan(Kind.CRUSH, Band.HEAVY, Against.SHIP, Material.PLATING, HullVantage.OUTSIDE).scrape());
    }

    @Test
    void aboardItIsStructureBorne() {
        Planned near = plan(Kind.CRUSH, Band.MODERATE, Against.SHIP, Material.PLATING, HullVantage.ABOARD_NEAR);
        assertEquals(0.8f, near.atAnchor().get(0).pitch(), 1e-6);
        Planned far = plan(Kind.CRUSH, Band.SEVERE, Against.SHIP, Material.ARMOR, HullVantage.ABOARD_FAR);
        assertTrue(far.atAnchor().isEmpty());
        assertTrue(cues(far).contains(CombatCue.STRUCTURAL_GROAN));
        for (CuePlay play : far.toViewer()) {
            assertTrue(play.pitch() >= CombatCueProfile.oneShot(play.cue()).minPitch() - 1e-6, play.toString());
        }
        assertFalse(cues(plan(Kind.CRUSH, Band.SEVERE, Against.SHIP, Material.ARMOR, HullVantage.OUTSIDE))
                .contains(CombatCue.STRUCTURAL_GROAN));
    }

    @Test
    void neverBelowTheBudgetedPitch() {
        for (Kind kind : Kind.values()) {
            for (Band band : Band.values()) {
                for (Material material : Material.values()) {
                    for (HullVantage vantage : HullVantage.values()) {
                        for (Against against : Against.values()) {
                            for (CuePlay play : plan(kind, band, against, material, vantage).all()) {
                                assertTrue(play.pitch() >= CombatCueProfile.oneShot(play.cue()).minPitch() - 1e-6,
                                        kind + " " + band + " " + material + " " + vantage + " " + play);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void silencedListenersHearNothing() {
        assertTrue(CollisionSoundPlan.plan(Kind.CRUSH, Band.SEVERE, Against.GROUND, Material.PLATING,
                HullVantage.ABOARD_FAR, CONFIG, 0.0).all().isEmpty());
        AccessibilityConfig muted = new AccessibilityConfig(false, false, false, 0.0, false, true);
        Planned scrape = CollisionSoundPlan.plan(Kind.SCRAPE, Band.SEVERE, Against.GROUND, Material.PLATING,
                HullVantage.OUTSIDE, muted, 1.0);
        assertTrue(scrape.all().isEmpty());
        assertEquals(0.0f, scrape.scrapeVolume());
    }
}
