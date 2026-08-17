package dev.voidcraft.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The client's impact lifetime, coalescing, cap, and accessibility policy — the whole of it, with
 * no game running.
 */
class ShieldImpactEffectsTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();
    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();

    private static ShieldFieldGeometry box() {
        return new ShieldFieldGeometry(
                new ModelPoint(500.0, 70.0, -500.0),
                new ModelVector(10.0, 6.0, 14.0),
                1.0e-6,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    private static ShieldSurfaceAnchor anchor(ShieldRegion region) {
        return ShieldImpactSurface.faceCentre(box(), region, TUNING);
    }

    private static List<ShieldRippleSpec> ripplesOf(
            ShieldImpactEffects effects, long shipId, long tick) {
        return effects.ripples(tick, 0.0).stream()
                .filter(ship -> ship.shipId() == shipId)
                .findFirst()
                .map(ShieldImpactEffects.ShipRipples::ripples)
                .orElse(List.of());
    }

    @Test
    @DisplayName("a committed impact produces one ripple on the region the server chose")
    void oneImpactOneRipple() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.PORT), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 0L);
        assertEquals(1, ripples.size());
        assertEquals(ShieldRegion.PORT, ripples.get(0).region());
        assertTrue(ripples.get(0).radiusMetres()
                <= ripples.get(0).anchor().rippleRadiusCapMetres());
    }

    @Test
    @DisplayName("an effect expires exactly at its tuned lifetime and stops being drawn")
    void effectsExpire() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        assertEquals(1, effects.activeCount(TUNING.lifetimeTicks() - 1));
        assertEquals(0, effects.activeCount(TUNING.lifetimeTicks()));
        assertTrue(effects.ripples(TUNING.lifetimeTicks(), 0.0).isEmpty());
    }

    @Test
    @DisplayName("repeat hits on one region inside the window coalesce and never restart the ripple")
    void repeatHitsCoalesceWithoutRestarting() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.WEAK, false, 0L,
                DEFAULTS);
        int ageAfterFirst = ripplesOf(effects, 7L, 2L).get(0).agePermille();
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.OVERLOAD, false, 2L,
                DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 2L);
        assertEquals(1, ripples.size(), "one region, one ripple");
        assertEquals(ageAfterFirst, ripples.get(0).agePermille(),
                "coalescing raises severity without restarting the animation");
        assertTrue(ripples.get(0).intensity() > 0.0);
    }

    @Test
    @DisplayName("coalescing never lowers a severity a stronger hit already established")
    void coalescingIsMonotonic() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                DEFAULTS);
        double strong = ripplesOf(effects, 7L, 1L).get(0).radiusMetres();
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.WEAK, false, 1L,
                DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 1L);
        assertEquals(1, ripples.size());
        assertTrue(ripples.get(0).collapse(), "a collapse is not downgraded by a later light hit");
        assertTrue(ripples.get(0).radiusMetres() >= strong * 0.99);
    }

    @Test
    @DisplayName("a hit outside the coalesce window restarts the ripple from the beginning")
    void hitsOutsideTheWindowRestart() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.DORSAL), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        long later = TUNING.coalesceWindowTicks() + 1L;
        effects.accept(7L, anchor(ShieldRegion.DORSAL), ShieldImpactSeverity.HEAVY, false, later,
                DEFAULTS);
        assertEquals(0, ripplesOf(effects, 7L, later).get(0).agePermille());
    }

    @Test
    @DisplayName("a ship under fire on every face never exceeds one effect per region")
    void perShipWorkIsBoundedByRegionCount() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        for (int round = 0; round < 50; round++) {
            for (ShieldRegion region : ShieldRegion.values()) {
                effects.accept(7L, anchor(region), ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
            }
        }
        assertEquals(ShieldRegion.values().length, effects.activeCount(0L));
    }

    @Test
    @DisplayName("many ships at once stay inside the total cap, oldest evicted first")
    void totalCapIsEnforced() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        for (int ship = 0; ship < 40; ship++) {
            effects.accept(ship + 1L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY,
                    false, ship, DEFAULTS);
        }
        assertTrue(effects.activeCount(39L) <= TUNING.maxActiveTotal(),
                "active " + effects.activeCount(39L));
        assertTrue(ripplesOf(effects, 1L, 39L).isEmpty(), "the oldest ship's effect was evicted");
        assertFalse(ripplesOf(effects, 40L, 39L).isEmpty(), "the newest survives");
    }

    @Test
    @DisplayName("reduced motion or reduced shake zeroes shake without silencing flash or text")
    void accessibilityDampsShakeOnly() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        AccessibilityConfig reduced = new AccessibilityConfig(true, false, false, 1.0, false, true);
        effects.accept(7L, anchor(ShieldRegion.VENTRAL), ShieldImpactSeverity.COLLAPSE, true, 0L,
                reduced);
        ShieldImpactEffects.BridgeFeedback feedback =
                effects.bridgeFeedback(7L, 0L).orElseThrow();
        assertEquals(0.0, feedback.shakeMagnitude());
        assertTrue(feedback.flashIntensity() > 0.0);
        assertEquals("voidcraft:shields.impact.collapse", feedback.statusKey());
    }

    @Test
    @DisplayName("a colour-safe viewer gets a different colour for the same committed severity")
    void colourSafeViewerGetsADifferentRamp() {
        ShieldImpactEffects defaults = new ShieldImpactEffects(TUNING);
        ShieldImpactEffects safe = new ShieldImpactEffects(TUNING);
        AccessibilityConfig safeConfig =
                new AccessibilityConfig(false, false, false, 1.0, true, true);
        defaults.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.OVERLOAD, false, 0L,
                DEFAULTS);
        safe.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.OVERLOAD, false, 0L,
                safeConfig);
        assertTrue((ripplesOf(defaults, 7L, 0L).get(0).colorArgb() & 0x00FFFFFF)
                        != (ripplesOf(safe, 7L, 0L).get(0).colorArgb() & 0x00FFFFFF),
                "the colour-safe path must actually change the colour");
    }

    @Test
    @DisplayName("a NONE outcome updates nothing visible and raises no cue")
    void noneOutcomeIsSilent() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        Optional<ShieldImpactEffects.ImpactCue> cue = effects.accept(
                7L, anchor(ShieldRegion.STARBOARD), ShieldImpactSeverity.NONE, false, 0L, DEFAULTS);
        assertTrue(cue.isEmpty());
        assertTrue(ripplesOf(effects, 7L, 0L).isEmpty(), "nothing reached the shield, nothing draws");
    }

    @Test
    @DisplayName("a later real hit inside the window still raises a silent NONE effect")
    void noneIsRaisedByALaterRealHit() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.STARBOARD), ShieldImpactSeverity.NONE, false, 0L,
                DEFAULTS);
        effects.accept(7L, anchor(ShieldRegion.STARBOARD), ShieldImpactSeverity.HEAVY, false, 1L,
                DEFAULTS);
        assertEquals(1, ripplesOf(effects, 7L, 1L).size());
    }

    @Test
    @DisplayName("a disconnect clears every effect so a reconnect starts from nothing")
    void clearDropsEverything() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        effects.accept(9L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        effects.clear();
        assertEquals(0, effects.activeCount(0L));
        assertTrue(effects.ripples(0L, 0.0).isEmpty());
    }

    @Test
    @DisplayName("forgetting one unloaded ship leaves the others alone")
    void forgetIsPerShip() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        effects.accept(9L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        effects.forget(7L);
        assertTrue(ripplesOf(effects, 7L, 0L).isEmpty());
        assertEquals(1, ripplesOf(effects, 9L, 0L).size());
    }

    @Test
    @DisplayName("a ripple grows and fades across its lifetime and never passes the face cap")
    void ripplesGrowAndFadeInsideTheCap() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        effects.accept(7L, at, ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        double previousRadius = 0.0;
        double previousIntensity = Double.MAX_VALUE;
        for (long tick = 0; tick < TUNING.lifetimeTicks(); tick++) {
            ShieldRippleSpec spec = ripplesOf(effects, 7L, tick).get(0);
            assertTrue(spec.radiusMetres() >= previousRadius, "radius must not shrink");
            assertTrue(spec.intensity() <= previousIntensity, "intensity must not brighten");
            assertTrue(spec.radiusMetres() <= at.rippleRadiusCapMetres(),
                    "radius " + spec.radiusMetres() + " passed the cap");
            previousRadius = spec.radiusMetres();
            previousIntensity = spec.intensity();
        }
    }

    @Test
    @DisplayName("bridge feedback reports the worst live region, not the most recent one")
    void bridgeFeedbackPicksTheWorstRegion() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                DEFAULTS);
        effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.WEAK, false, 1L,
                DEFAULTS);
        ShieldImpactEffects.BridgeFeedback feedback =
                effects.bridgeFeedback(7L, 1L).orElseThrow();
        assertSame(ShieldImpactSeverity.COLLAPSE, feedback.severity());
        assertEquals(ShieldRegion.FORWARD, feedback.region());
    }
}
