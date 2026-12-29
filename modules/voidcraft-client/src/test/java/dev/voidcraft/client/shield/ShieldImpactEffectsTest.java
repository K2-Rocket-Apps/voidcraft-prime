package dev.voidcraft.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.bridge.ShieldImpactPresentation;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitEnergyScale;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRippleLayers;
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
        return faceCentre(region, TUNING);
    }

    private static ShieldSurfaceAnchor faceCentre(ShieldRegion region, ShieldFeedbackTuning tuning) {
        return ShieldImpactSurface.faceCentre(box(), region, tuning);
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
    @DisplayName("the band ends exactly at its tuned lifetime; the effect ends after its glow tail")
    void effectsExpire() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        long bandEnd = TUNING.lifetimeTicks();
        int tail = ShieldImpactPresentation.residualGlowTicks(
                ShieldImpactSeverity.HEAVY, TUNING.lifetimeTicks());
        assertTrue(tail > 0, "the fixture must actually have a glow tail to prove anything");
        assertEquals(1, effects.activeCount(bandEnd - 1));
        assertTrue(ripplesOf(effects, 7L, bandEnd - 1).get(0).intensity() > 0.0,
                "the band is still drawn on its last tick");
        assertEquals(1, effects.activeCount(bandEnd), "the glow keeps the effect live");
        assertEquals(0.0, ripplesOf(effects, 7L, bandEnd).get(0).intensity(),
                "the band itself is dark once its lifetime is up");
        assertEquals(1, effects.activeCount(bandEnd + tail - 1));
        assertEquals(0, effects.activeCount(bandEnd + tail));
        assertTrue(effects.ripples(bandEnd + tail, 0.0).isEmpty());
    }

    @Test
    @DisplayName("the lit section flares with the hit, eases while the band is live, then decays "
            + "after the band has gone")
    void residualGlowOutlivesTheBandAndDecays() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.PORT);
        effects.accept(7L, at, ShieldImpactSeverity.OVERLOAD, false, 0L, DEFAULTS);
        long bandEnd = TUNING.lifetimeTicks();
        int tail = ShieldImpactPresentation.residualGlowTicks(
                ShieldImpactSeverity.OVERLOAD, TUNING.lifetimeTicks());
        double held = ripplesOf(effects, 7L, 0L).get(0).layers().glowIntensity();
        assertTrue(held > 0.0, "the glow is present from the first frame");
        double easing = held;
        for (long tick = 1; tick < bandEnd; tick++) {
            double glow = ripplesOf(effects, 7L, tick).get(0).layers().glowIntensity();
            assertTrue(glow < easing, "tick " + tick + ": the section eases while the band crosses it");
            assertTrue(glow >= held * (1.0 - ShieldImpactPresentation.SHELL_EASE) - 1e-12,
                    "tick " + tick + ": but keeps most of its light until the band has gone");
            easing = glow;
        }
        double finalBand = at.rippleRadiusCapMetres()
                * ShieldImpactPresentation.bandReach(ShieldImpactSeverity.OVERLOAD);
        double previous = Double.MAX_VALUE;
        for (long tick = bandEnd; tick < bandEnd + tail; tick++) {
            ShieldRippleSpec spec = ripplesOf(effects, 7L, tick).get(0);
            assertEquals(0.0, spec.intensity(), "tick " + tick + ": the band is gone");
            assertEquals(0.0, spec.layers().coreIntensity(), "tick " + tick + ": the core is gone");
            assertEquals(1000, spec.agePermille(), "tick " + tick + ": the band clock is held");
            assertEquals(finalBand, spec.radiusMetres(), 1e-9,
                    "tick " + tick + ": the glow phase holds the band at its final extent");
            assertTrue(spec.layers().glowIntensity() > 0.0, "tick " + tick + ": still glowing");
            assertTrue(spec.layers().glowIntensity() < previous,
                    "tick " + tick + ": the glow decays monotonically once the band has gone");
            previous = spec.layers().glowIntensity();
        }
        assertTrue(ripplesOf(effects, 7L, bandEnd + tail).isEmpty());
    }

    @Test
    @DisplayName("a heavier hit lives longer: severity changes lifetime, not just brightness and radius")
    void severityChangesLifetime() {
        long weakEnd = lastLiveTick(ShieldImpactSeverity.WEAK);
        long heavyEnd = lastLiveTick(ShieldImpactSeverity.HEAVY);
        long collapseEnd = lastLiveTick(ShieldImpactSeverity.COLLAPSE);
        assertTrue(weakEnd < heavyEnd, "WEAK " + weakEnd + " vs HEAVY " + heavyEnd);
        assertTrue(heavyEnd < collapseEnd, "HEAVY " + heavyEnd + " vs COLLAPSE " + collapseEnd);
        assertTrue(weakEnd >= TUNING.lifetimeTicks(),
                "no drawable severity ends before the band's own tuned lifetime");
    }

    private static long lastLiveTick(ShieldImpactSeverity severity) {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.PORT), severity, false, 0L, DEFAULTS);
        long last = -1L;
        for (long tick = 0; tick < TUNING.lifetimeTicks() * 3L; tick++) {
            if (effects.activeCount(tick) > 0) {
                last = tick;
            }
        }
        return last;
    }

    @Test
    @DisplayName("the core is the hit's flash: brightest at impact, decaying faster than the band")
    void coreFlashesAndDecaysFasterThanTheBand() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
        ShieldRippleSpec start = ripplesOf(effects, 7L, 0L).get(0);
        assertEquals(start.intensity(), start.layers().coreIntensity(), 1e-12,
                "at impact the core is as bright as the band's ceiling");
        assertTrue(start.layers().coreRadiusMetres() < start.layers().glowRadiusMetres(),
                "the core sits inside the region the band will cover");
        assertEquals(at.rippleRadiusCapMetres()
                        * ShieldImpactPresentation.shellReach(ShieldImpactSeverity.HEAVY),
                start.layers().glowRadiusMetres(), 1e-12,
                "the lit section covers the shell's reach, wider than the band it lies under");
        assertTrue(start.layers().glowRadiusMetres() > at.rippleRadiusCapMetres()
                        * ShieldImpactPresentation.bandReach(ShieldImpactSeverity.HEAVY),
                "the band crosses a lit section rather than running off its edge");
        double previousCore = Double.MAX_VALUE;
        for (long tick = 1; tick < TUNING.lifetimeTicks(); tick++) {
            ShieldRippleSpec spec = ripplesOf(effects, 7L, tick).get(0);
            assertTrue(spec.layers().coreIntensity() < spec.intensity(),
                    "tick " + tick + ": the core decays ahead of the band");
            assertTrue(spec.layers().coreIntensity() < previousCore, "tick " + tick);
            assertEquals(start.layers().coreRadiusMetres(), spec.layers().coreRadiusMetres(),
                    "the core does not grow; the band does");
            previousCore = spec.layers().coreIntensity();
        }
    }

    @Test
    @DisplayName("bridge feedback ends with the band; the glow tail does not keep a hit on the HUD")
    void bridgeFeedbackEndsWithTheBand() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                DEFAULTS);
        long bandEnd = TUNING.lifetimeTicks();
        assertTrue(effects.bridgeFeedback(7L, bandEnd - 1).isPresent());
        assertEquals(1, effects.activeCount(bandEnd), "the exterior glow is still live");
        assertTrue(effects.bridgeFeedback(7L, bandEnd).isEmpty(),
                "a status line that outlives the band reports a hit that is no longer landing");
    }

    @Test
    @DisplayName("bridge feedback ignores a region in its glow tail and reports the live one")
    void bridgeFeedbackSkipsGlowOnlyRegions() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                DEFAULTS);
        long later = TUNING.lifetimeTicks();
        effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.WEAK, false, later,
                DEFAULTS);
        ShieldImpactEffects.BridgeFeedback feedback =
                effects.bridgeFeedback(7L, later).orElseThrow();
        assertEquals(ShieldRegion.AFT, feedback.region(),
                "the collapse is in its glow tail; the weak hit is the one still landing");
        assertSame(ShieldImpactSeverity.WEAK, feedback.severity());
    }

    @Test
    @DisplayName("two regions hit in one tick draw two independent patches on their own anchors")
    void simultaneousHitsOnTwoRegionsAreIndependent() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor port = anchor(ShieldRegion.PORT);
        ShieldSurfaceAnchor dorsal = anchor(ShieldRegion.DORSAL);
        effects.accept(7L, port, ShieldImpactSeverity.WEAK, false, 5L, DEFAULTS);
        effects.accept(7L, dorsal, ShieldImpactSeverity.COLLAPSE, true, 5L, DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 6L);
        assertEquals(2, ripples.size());
        ShieldRippleSpec onPort = ripples.stream()
                .filter(spec -> spec.region() == ShieldRegion.PORT).findFirst().orElseThrow();
        ShieldRippleSpec onDorsal = ripples.stream()
                .filter(spec -> spec.region() == ShieldRegion.DORSAL).findFirst().orElseThrow();
        assertEquals(port.point(), onPort.anchor().point());
        assertEquals(dorsal.point(), onDorsal.anchor().point());
        assertTrue(onPort.layers().coreIntensity() < onDorsal.layers().coreIntensity(),
                "each patch carries its own severity");
        assertFalse(onPort.collapse());
        assertTrue(onDorsal.collapse());
    }

    @Test
    @DisplayName("repeat hits inside the window intensify one patch: core and glow rise, nothing restarts")
    void repeatHitsIntensifyOnePatchWithoutRestarting() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.STARBOARD);
        effects.accept(7L, at, ShieldImpactSeverity.WEAK, false, 0L, DEFAULTS);
        ShieldRippleSpec before = ripplesOf(effects, 7L, 2L).get(0);
        effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, 2L, DEFAULTS);
        effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, 3L, DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 3L);
        assertEquals(1, ripples.size(), "one region, one patch, however many hits");
        ShieldRippleSpec after = ripples.get(0);
        assertTrue(after.layers().coreIntensity() > before.layers().coreIntensity(),
                "the core intensifies");
        assertTrue(after.layers().glowIntensity() > before.layers().glowIntensity(),
                "the glow intensifies");
        assertTrue(after.layers().coreRadiusMetres() > before.layers().coreRadiusMetres());
        assertTrue(after.agePermille() > before.agePermille(),
                "the clock kept running from the first hit: no restart, no strobe");
    }

    @Test
    @DisplayName("a reduced-flash viewer gets a damped core and glow, never a full-strength one")
    void reducedFlashDampsCoreAndGlow() {
        AccessibilityConfig flashReduced = new AccessibilityConfig(false, true, false, 1.0, false, true);
        ShieldImpactEffects full = new ShieldImpactEffects(TUNING);
        ShieldImpactEffects damped = new ShieldImpactEffects(TUNING);
        full.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                DEFAULTS);
        damped.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                flashReduced);
        ShieldRippleLayers loud = ripplesOf(full, 7L, 0L).get(0).layers();
        ShieldRippleLayers quiet = ripplesOf(damped, 7L, 0L).get(0).layers();
        assertTrue(quiet.coreIntensity() < loud.coreIntensity());
        assertTrue(quiet.glowIntensity() < loud.glowIntensity());
        assertTrue(quiet.coreIntensity() > 0.0 && quiet.glowIntensity() > 0.0,
                "damped, not dropped");
    }

    @Test
    @DisplayName("a colour-safe viewer's core and glow follow the colour-safe ramp too")
    void colourSafeViewerGetsColourSafeLayers() {
        AccessibilityConfig safeConfig = new AccessibilityConfig(false, false, false, 1.0, true, true);
        ShieldImpactEffects defaults = new ShieldImpactEffects(TUNING);
        ShieldImpactEffects safe = new ShieldImpactEffects(TUNING);
        defaults.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.OVERLOAD, false, 0L,
                DEFAULTS);
        safe.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.OVERLOAD, false, 0L,
                safeConfig);
        ShieldRippleLayers a = ripplesOf(defaults, 7L, 0L).get(0).layers();
        ShieldRippleLayers b = ripplesOf(safe, 7L, 0L).get(0).layers();
        assertTrue((a.coreColorArgb() & 0x00FFFFFF) != (b.coreColorArgb() & 0x00FFFFFF));
        assertTrue((a.glowColorArgb() & 0x00FFFFFF) != (b.glowColorArgb() & 0x00FFFFFF));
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
    @DisplayName("coalescing takes the newer impact's position, so a ripple does not stick")
    void coalescingMovesToTheNewerImpactPoint() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor first = ShieldImpactSurface.anchor(
                box(), ShieldRegion.FORWARD, new ModelPoint(492.0, 66.0, -480.0), TUNING);
        ShieldSurfaceAnchor second = ShieldImpactSurface.anchor(
                box(), ShieldRegion.FORWARD, new ModelPoint(508.0, 74.0, -480.0), TUNING);
        effects.accept(7L, first, ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
        effects.accept(7L, second, ShieldImpactSeverity.HEAVY, false, 1L, DEFAULTS);
        assertEquals(second.point(), ripplesOf(effects, 7L, 1L).get(0).anchor().point(),
                "two hits on opposite corners of one face must not both draw at the first corner");
    }

    @Test
    @DisplayName("a collapse flag survives a later equal-severity impact that does not carry it")
    void collapseFlagIsNeverWalkedBack() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, false, 0L,
                DEFAULTS);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 1L,
                DEFAULTS);
        assertTrue(ripplesOf(effects, 7L, 1L).get(0).collapse(),
                "the impact path and the failure path can both report one collapse; whichever "
                        + "arrives second must not drop the flag");
    }

    @Test
    @DisplayName("a viewer who turns reduced motion on mid-effect is not held to the old setting")
    void accessibilityChangesTakeEffectOnTheNextImpact() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        AccessibilityConfig reduced = new AccessibilityConfig(true, false, true, 1.0, false, true);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        assertTrue(effects.bridgeFeedback(7L, 0L).orElseThrow().shakeMagnitude() > 0.0);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 1L,
                reduced);
        assertEquals(0.0, effects.bridgeFeedback(7L, 1L).orElseThrow().shakeMagnitude());
    }

    @Test
    @DisplayName("reduced motion holds the ripple at its final radius instead of expanding it")
    void reducedMotionStopsTheRippleExpanding() {
        AccessibilityConfig reduced = new AccessibilityConfig(true, false, false, 1.0, false, true);
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 0L,
                reduced);
        double atStart = ripplesOf(effects, 7L, 0L).get(0).radiusMetres();
        double atEnd = ripplesOf(effects, 7L, TUNING.lifetimeTicks() - 1L).get(0).radiusMetres();
        assertEquals(atStart, atEnd, 1.0e-9, "no growth animation for a reduced-motion viewer");
        assertTrue(ripplesOf(effects, 7L, TUNING.lifetimeTicks() - 1L).get(0).intensity()
                        < ripplesOf(effects, 7L, 0L).get(0).intensity(),
                "it still fades, so the effect is dampened rather than dropped");
    }

    @Test
    @DisplayName("continuous fire is absorbed for the whole band and restarts only once it has faded: "
            + "no restart, and so no strobe, mid-band")
    void continuousFireDoesNotStrobe() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        long bandEnd = TUNING.lifetimeTicks();
        int previousAge = -1;
        int restarts = 0;
        for (long tick = 0; tick < bandEnd * 2; tick++) {
            effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, tick, DEFAULTS);
            List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, tick);
            assertEquals(1, ripples.size(), "tick " + tick + ": one region, one patch");
            int age = ripples.get(0).agePermille();
            if (age < previousAge) {
                restarts++;
                assertEquals(bandEnd, tick,
                        "the only restart is the hit that lands after the band has faded");
            }
            previousAge = age;
        }
        assertEquals(1, restarts, "one restart in two band lifetimes of continuous fire");
        assertTrue(previousAge > 0, "and the second band aged normally afterwards");
    }

    @Test
    @DisplayName("the coalesce window slides with the latest hit, not the first")
    void coalesceWindowSlidesWithTheLatestHit() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.AFT);
        long window = TUNING.coalesceWindowTicks();
        effects.accept(7L, at, ShieldImpactSeverity.WEAK, false, 0L, DEFAULTS);
        effects.accept(7L, at, ShieldImpactSeverity.WEAK, false, window, DEFAULTS);
        // Two windows after the first hit, one window after the second: still absorbed.
        effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, 2L * window, DEFAULTS);
        assertEquals((int) Math.round(2.0 * window * 1000.0 / TUNING.lifetimeTicks()),
                ripplesOf(effects, 7L, 2L * window).get(0).agePermille(),
                "the third hit folded into the effect the first one started");
        // A gap longer than the window restarts even though the band is still live.
        long gap = 2L * window + window + 1L;
        effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, gap, DEFAULTS);
        assertEquals(0, ripplesOf(effects, 7L, gap).get(0).agePermille());
    }

    @Test
    @DisplayName("a hit during the glow tail restarts the region: one slot, a new band, the new flag")
    void hitDuringTheGlowTailRestarts() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.PORT);
        effects.accept(7L, at, ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        long inTail = TUNING.lifetimeTicks() + 1L;
        assertEquals(0.0, ripplesOf(effects, 7L, inTail).get(0).intensity(), "in the tail");
        effects.accept(7L, at, ShieldImpactSeverity.WEAK, false, inTail, DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, inTail);
        assertEquals(1, ripples.size());
        assertEquals(1, effects.activeCount(inTail), "still one slot");
        assertEquals(0, ripples.get(0).agePermille(), "a new band");
        assertTrue(ripples.get(0).intensity() > 0.0);
        assertFalse(ripples.get(0).collapse(), "the flag follows the new hit");
    }

    @Test
    @DisplayName("ripples() never throws and never yields an all-dark spec, on any severity, "
            + "viewer, tuning, tick, or partial tick")
    void everyFrameOfEveryEffectIsDrawable() {
        List<AccessibilityConfig> viewers = List.of(
                DEFAULTS,
                new AccessibilityConfig(false, true, false, 1.0, false, true),
                new AccessibilityConfig(true, false, true, 1.0, false, true),
                new AccessibilityConfig(false, false, false, 1.0, true, true));
        List<ShieldFeedbackTuning> tunings = List.of(
                TUNING,
                new ShieldFeedbackTuning(350, 6.0, 1, 0, 6, 24),
                new ShieldFeedbackTuning(350, 6.0, 30, 4, 2, 24),
                new ShieldFeedbackTuning(999, 1000.0, 7, 1, 6, 6));
        for (ShieldFeedbackTuning tuning : tunings) {
            for (AccessibilityConfig viewer : viewers) {
                for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
                    ShieldImpactEffects effects = new ShieldImpactEffects(tuning);
                    ShieldSurfaceAnchor at = faceCentre(ShieldRegion.DORSAL, tuning);
                    effects.accept(7L, at, severity, severity == ShieldImpactSeverity.COLLAPSE,
                            0L, viewer);
                    long horizon = tuning.lifetimeTicks() * 2L + 2L;
                    for (long tick = 0; tick <= horizon; tick++) {
                        for (double partial : new double[] {0.0, 0.5, 1.0}) {
                            for (ShieldImpactEffects.ShipRipples ship
                                    : effects.ripples(tick, partial)) {
                                for (ShieldRippleSpec spec : ship.ripples()) {
                                    assertTrue(spec.intensity() > 0.0
                                                    || spec.layers().drawsAnything(),
                                            tuning + " " + viewer + " " + severity + " tick "
                                                    + tick + " partial " + partial);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("the last frame of the band at a full partial tick is a glow-only frame, and the "
            + "last frame of the tail at a full partial tick is empty")
    void partialTickEdgesOfTheBandAndTail() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 0L,
                DEFAULTS);
        long bandEnd = TUNING.lifetimeTicks();
        int tail = ShieldImpactPresentation.residualGlowTicks(
                ShieldImpactSeverity.HEAVY, TUNING.lifetimeTicks());
        ShieldRippleSpec edge = effects.ripples(bandEnd - 1, 1.0).get(0).ripples().get(0);
        assertEquals(0.0, edge.intensity());
        assertEquals(1000, edge.agePermille());
        assertTrue(edge.layers().glowIntensity() > 0.0);
        assertTrue(effects.ripples(bandEnd + tail - 1, 1.0).isEmpty(),
                "a full partial tick on the tail's last tick has faded the glow entirely");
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
        // All on the same tick, so nothing can expire by lifetime and the only mechanism that can
        // remove an effect is the cap. Spreading these over ticks would let expiry pass the test
        // even if the total cap were deleted outright.
        int ships = TUNING.maxActiveTotal() + 16;
        for (int ship = 1; ship <= ships; ship++) {
            effects.accept(ship, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY,
                    false, 0L, DEFAULTS);
        }
        assertEquals(TUNING.maxActiveTotal(), effects.activeCount(0L));
        assertTrue(ripplesOf(effects, 1L, 0L).isEmpty(),
                "the first ship accepted is evicted, and it has not expired");
        assertFalse(ripplesOf(effects, ships, 0L).isEmpty(), "the newest survives");
    }

    @Test
    @DisplayName("the per-ship cap evicts oldest-first when a server tunes it below six")
    void perShipCapIsEnforcedWhenTunedBelowTheRegionCount() {
        ShieldFeedbackTuning tight = new ShieldFeedbackTuning(350, 6.0, 30, 4, 2, 24);
        ShieldImpactEffects effects = new ShieldImpactEffects(tight);
        ShieldRegion[] order = {ShieldRegion.FORWARD, ShieldRegion.AFT, ShieldRegion.PORT};
        for (int i = 0; i < order.length; i++) {
            effects.accept(7L, faceCentre(order[i], tight), ShieldImpactSeverity.HEAVY, false, i,
                    DEFAULTS);
        }
        assertEquals(2, effects.activeCount(2L));
        List<ShieldRegion> live = ripplesOf(effects, 7L, 2L).stream()
                .map(ShieldRippleSpec::region)
                .toList();
        assertFalse(live.contains(ShieldRegion.FORWARD), "the oldest region was evicted");
        assertTrue(live.contains(ShieldRegion.AFT));
        assertTrue(live.contains(ShieldRegion.PORT));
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
    @DisplayName("a NONE outcome stores nothing, draws nothing, and drives no bridge feedback")
    void noneOutcomeIsCompletelySilent() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        Optional<ShieldImpactEffects.ImpactCue> cue = effects.accept(
                7L, anchor(ShieldRegion.STARBOARD), ShieldImpactSeverity.NONE, false, 0L, DEFAULTS);
        assertTrue(cue.isEmpty());
        assertTrue(ripplesOf(effects, 7L, 0L).isEmpty(), "nothing reached the shield, nothing draws");
        assertEquals(0, effects.activeCount(0L),
                "a fully bypassed hit must not keep a live effect a per-frame hook would wake for");
        assertTrue(effects.bridgeFeedback(7L, 0L).isEmpty(),
                "a 'no effect' status line for a hit that did nothing is fabricated feedback");
    }

    @Test
    @DisplayName("a NONE outcome cannot mask a real hit that follows it inside the window")
    void noneDoesNotSuppressALaterRealHit() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.STARBOARD), ShieldImpactSeverity.NONE, false, 0L,
                DEFAULTS);
        effects.accept(7L, anchor(ShieldRegion.STARBOARD), ShieldImpactSeverity.HEAVY, false, 1L,
                DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 1L);
        assertEquals(1, ripples.size());
        assertEquals(0, ripples.get(0).agePermille(),
                "the real hit starts its own effect rather than inheriting a NONE's age");
        assertEquals(ShieldImpactSeverity.HEAVY,
                effects.bridgeFeedback(7L, 1L).orElseThrow().severity());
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

    // ---- Issue #151: four distinguishable presentations ------------------------------------

    @Test
    @DisplayName("an ordinary hit's cue is ABSORPTION; only the collapsed flag ever reports COLLAPSE")
    void absorptionIsTheDefaultKindAndCollapseIsNeverInferredFromSeverityAlone() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            if (severity == ShieldImpactSeverity.NONE) {
                continue;
            }
            ShieldImpactEffects.ImpactCue cue = effects.accept(
                    7L, anchor(ShieldRegion.PORT), severity, false, 0L, DEFAULTS).orElseThrow();
            assertEquals(ShieldPresentationKind.ABSORPTION, cue.kind(),
                    severity + " with no committed collapse flag must never present as a collapse, "
                            + "even at COLLAPSE severity");
            assertFalse(cue.collapse());
        }
        ShieldImpactEffects.ImpactCue collapseCue = effects.accept(
                7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS)
                .orElseThrow();
        assertEquals(ShieldPresentationKind.COLLAPSE, collapseCue.kind());
        assertTrue(collapseCue.collapse());
    }

    @Test
    @DisplayName("a collapsed region stays visibly down long after its flash and glow tail end, "
            + "but not for ever when nothing more is heard about it")
    void collapsedRegionStaysVisibleUntilTheHoldBound() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L,
                DEFAULTS);
        long flashWindow = TUNING.lifetimeTicks() + ShieldImpactPresentation.residualGlowTicks(
                ShieldImpactSeverity.COLLAPSE, TUNING.lifetimeTicks());
        long lastHeld = flashWindow + ShieldImpactEffects.HELD_MAX_TICKS - 1;
        assertEquals(1, effects.activeCount(lastHeld),
                "the collapsed region must still occupy its slot long after its flash");
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, lastHeld);
        assertEquals(1, ripples.size());
        assertTrue(ripples.get(0).collapse());
        assertTrue(ripples.get(0).intensity() > 0.0 || ripples.get(0).layers().drawsAnything(),
                "the held-dark patch must still draw something, not go fully invisible");
        assertEquals(0, effects.activeCount(lastHeld + 1),
                "with no recovery heard it lets go rather than staying on the hull for good");
    }

    @Test
    @DisplayName("a hit through a face that is down moves the held look to where it landed and "
            + "refreshes the hold, without drawing an absorption")
    void aHitThroughADownedFaceMovesTheHeldLook() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor first = anchor(ShieldRegion.FORWARD);
        effects.accept(7L, first, ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        long later = TUNING.lifetimeTicks() * 4L;
        ShieldSurfaceAnchor elsewhere = new ShieldSurfaceAnchor(
                first.region(), new ModelPoint(first.point().x() + 3.0, first.point().y() - 2.0,
                        first.point().z()),
                first.outward(), first.tangentU(), first.tangentV(), first.halfExtentU(),
                first.halfExtentV(), first.rippleRadiusCapMetres());
        effects.accept(7L, elsewhere, ShieldImpactSeverity.OVERLOAD, false, later, DEFAULTS);
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, later);
        assertEquals(1, ripples.size());
        assertTrue(ripples.get(0).collapse(), "a downed face stays shown as down");
        assertEquals(elsewhere.point(), ripples.get(0).anchor().point(),
                "the held look is where the latest breach is, not where the face first went down");
        assertEquals(1, effects.activeCount(later + ShieldImpactEffects.HELD_MAX_TICKS - 1),
                "the later hit refreshed the hold");
    }

    @Test
    @DisplayName("an absorbed hit on a slot still showing a stale collapse draws as an absorption")
    void anAbsorbedHitReplacesAStaleCollapse() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        long later = TUNING.lifetimeTicks() * 4L;
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.WEAK, false, later, DEFAULTS);
        assertFalse(ripplesOf(effects, 7L, later).get(0).collapse(),
                "a hit the field absorbed says the field is up, whatever the client last heard");
    }

    @Test
    @DisplayName("an absorbed hit on a strained face draws its own ripple, then the strain comes back")
    void anAbsorbedHitOnAStrainedFaceResumesTheStrain() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.STARBOARD);
        effects.acceptOverload(7L, at, true, 0L, DEFAULTS);
        effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, 10L, DEFAULTS);
        ShieldRippleSpec hit = ripplesOf(effects, 7L, 10L).get(0);
        assertTrue(hit.agePermille() < 1000, "the hit's own band is drawn: " + hit);
        long afterRipple = 10L + TUNING.lifetimeTicks() + ShieldImpactPresentation.residualGlowTicks(
                ShieldImpactSeverity.HEAVY, TUNING.lifetimeTicks());
        ShieldRippleSpec resumed = ripplesOf(effects, 7L, afterRipple).get(0);
        assertEquals(1000, resumed.agePermille(), "the strained look is held again");
        effects.acceptOverload(7L, at, false, afterRipple, DEFAULTS);
        assertEquals(0, effects.activeCount(afterRipple), "and a clear still clears it");
    }

    @Test
    @DisplayName("a ship the client cannot place is forgotten after the grace period, and a present "
            + "one is kept")
    void absentShipsAreForgottenAfterTheirGrace() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        effects.accept(8L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        java.util.function.LongPredicate onlyEight = ship -> ship == 8L;
        assertEquals(0, effects.pruneAbsentShips(onlyEight, 10L, 40), "missing, but not for long");
        assertEquals(2, effects.activeCount(10L));
        assertEquals(0, effects.pruneAbsentShips(onlyEight, 49L, 40));
        assertEquals(1, effects.pruneAbsentShips(onlyEight, 50L, 40), "gone for the whole grace");
        assertEquals(1, effects.activeCount(50L));
        assertTrue(ripplesOf(effects, 7L, 50L).isEmpty());
        assertEquals(1, ripplesOf(effects, 8L, 50L).size());
    }

    @Test
    @DisplayName("a recovery replaces the held-collapse patch, fades in, and then clears itself")
    void recoveryFadesInThenClearsOnItsOwn() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        effects.accept(7L, at, ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        long heldTick = TUNING.lifetimeTicks() * 10L;
        assertEquals(1, effects.activeCount(heldTick), "still collapsed and held");

        Optional<ShieldImpactEffects.ImpactCue> recoveryCue =
                effects.acceptRecovery(7L, at, heldTick, DEFAULTS);
        assertTrue(recoveryCue.isPresent());
        assertEquals(ShieldPresentationKind.RECOVERY, recoveryCue.get().kind());
        assertFalse(recoveryCue.get().collapse());

        List<ShieldRippleSpec> justStarted = ripplesOf(effects, 7L, heldTick);
        assertEquals(1, justStarted.size());
        assertFalse(justStarted.get(0).collapse(), "recovery is not a collapse presentation");

        List<ShieldRippleSpec> midFade = ripplesOf(effects, 7L, heldTick + TUNING.lifetimeTicks() / 2);
        assertTrue(midFade.get(0).intensity() > justStarted.get(0).intensity(),
                "the field fades IN: later in the recovery is brighter than its first frame");

        long afterRecovery = heldTick + TUNING.lifetimeTicks() + 1L;
        assertEquals(0, effects.activeCount(afterRecovery),
                "a completed recovery clears itself rather than staying forever");
        assertTrue(effects.ripples(afterRecovery, 0.0).isEmpty());
    }

    @Test
    @DisplayName("a sustained-overload engagement flickers until the server clears it, within the hold "
            + "bound")
    void overloadPersistsUntilExplicitlyCleared() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.STARBOARD);
        Optional<ShieldImpactEffects.ImpactCue> engaged =
                effects.acceptOverload(7L, at, true, 0L, DEFAULTS);
        assertTrue(engaged.isPresent());
        assertEquals(ShieldPresentationKind.OVERLOAD, engaged.get().kind());
        assertFalse(engaged.get().collapse());

        long farLater = ShieldImpactEffects.HELD_MAX_TICKS - 1L;
        assertEquals(1, effects.activeCount(farLater),
                "overload does not expire with the band; it waits for the server's clear");
        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, farLater);
        assertEquals(1, ripples.size());
        assertFalse(ripples.get(0).collapse(), "overload is not a collapse presentation");

        Optional<ShieldImpactEffects.ImpactCue> cleared =
                effects.acceptOverload(7L, at, false, farLater, DEFAULTS);
        assertTrue(cleared.isPresent());
        assertEquals(ShieldPresentationKind.OVERLOAD, cleared.get().kind());
        assertEquals(0, effects.activeCount(farLater), "a cleared overload leaves no live effect");
    }

    @Test
    @DisplayName("the overload flicker's opacity actually varies over time, and never goes fully dark")
    void overloadFlickers() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.acceptOverload(7L, anchor(ShieldRegion.DORSAL), true, 0L, DEFAULTS);
        boolean sawDifferentIntensities = false;
        double first = ripplesOf(effects, 7L, 0L).get(0).intensity();
        for (long tick = 0; tick < 30; tick++) {
            List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, tick);
            assertEquals(1, ripples.size());
            assertTrue(ripples.get(0).intensity() > 0.0, "tick " + tick + ": never fully dark");
            if (Math.abs(ripples.get(0).intensity() - first) > 1e-9) {
                sawDifferentIntensities = true;
            }
        }
        assertTrue(sawDifferentIntensities, "the flicker must actually change intensity over time");
    }

    @Test
    @DisplayName("an ordinary hit landing on an overloaded region keeps the overload look and still "
            + "earns its own audio and status cue; only a collapsing hit overrides it")
    void ordinaryHitOnAnOverloadedRegionKeepsTheOverloadPresentation() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.VENTRAL);
        effects.acceptOverload(7L, at, true, 0L, DEFAULTS);

        Optional<ShieldImpactEffects.ImpactCue> hitCue =
                effects.accept(7L, at, ShieldImpactSeverity.HEAVY, false, 5L, DEFAULTS);
        assertTrue(hitCue.isPresent(), "the hit still earns its own cue");
        assertEquals(ShieldPresentationKind.ABSORPTION, hitCue.get().kind());

        List<ShieldRippleSpec> ripples = ripplesOf(effects, 7L, 5L);
        assertEquals(1, ripples.size());
        assertFalse(ripples.get(0).collapse(), "still the overload patch, not a collapse");
        assertEquals(1, effects.activeCount(TUNING.lifetimeTicks() * 10L),
                "the overload patch is still live long after an ordinary band would have expired");

        // A hit that itself collapses the region does override the overload slot.
        effects.accept(7L, at, ShieldImpactSeverity.COLLAPSE, true, 10L, DEFAULTS);
        assertTrue(ripplesOf(effects, 7L, 10L).get(0).collapse());
    }

    @Test
    @DisplayName("accessibility damping applies to overload and the held-collapse patch too, and "
            + "never silences either of them")
    void accessibilityDampsOverloadAndHeldCollapseWithoutSilencingThem() {
        AccessibilityConfig damped = new AccessibilityConfig(true, true, true, 1.0, false, true);
        ShieldImpactEffects overloadEffects = new ShieldImpactEffects(TUNING);
        overloadEffects.acceptOverload(7L, anchor(ShieldRegion.FORWARD), true, 0L, damped);
        for (long tick = 0; tick < TUNING.lifetimeTicks() * 5L; tick += 7) {
            List<ShieldRippleSpec> ripples = ripplesOf(overloadEffects, 7L, tick);
            assertEquals(1, ripples.size());
            assertTrue(ripples.get(0).intensity() > 0.0, "damped, not dropped, tick " + tick);
        }

        ShieldImpactEffects collapseEffects = new ShieldImpactEffects(TUNING);
        collapseEffects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.COLLAPSE, true, 0L,
                damped);
        long held = TUNING.lifetimeTicks() * 10L;
        List<ShieldRippleSpec> heldRipples = ripplesOf(collapseEffects, 7L, held);
        assertEquals(1, heldRipples.size());
        assertTrue(heldRipples.get(0).intensity() > 0.0, "the held patch stays visible when damped");
    }

    @Test
    @DisplayName("region identity for overload and recovery comes from the server-supplied anchor, "
            + "never re-derived")
    void overloadAndRecoveryKeyOffTheServerSuppliedRegion() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.acceptOverload(7L, anchor(ShieldRegion.PORT), true, 0L, DEFAULTS);
        effects.acceptRecovery(9L, anchor(ShieldRegion.VENTRAL), 0L, DEFAULTS);
        assertEquals(ShieldRegion.PORT, ripplesOf(effects, 7L, 0L).get(0).region());
        assertEquals(ShieldRegion.VENTRAL, ripplesOf(effects, 9L, 0L).get(0).region());
    }

    // ------------------------------------------------------------------ the bubble (ADR-0063 D10)

    private static List<ShieldBubbleSpec> bubblesOf(ShieldImpactEffects effects, long shipId, long tick) {
        return effects.ripples(tick, 0.0).stream()
                .filter(ship -> ship.shipId() == shipId)
                .findFirst()
                .map(ShieldImpactEffects.ShipRipples::bubbles)
                .orElse(List.of());
    }

    @Test
    @DisplayName("an absorbed hit lights part of the bubble from where it landed, spreads, then is gone")
    void anAbsorbedHitLightsPartOfTheBubble() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor hit = anchor(ShieldRegion.PORT);
        effects.accept(7L, hit, ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
        List<ShieldBubbleSpec> first = bubblesOf(effects, 7L, 0L);
        assertEquals(1, first.size());
        ShieldBubbleSpec at0 = first.get(0);
        assertEquals(ShieldBubbleSpec.Kind.IMPACT, at0.kind());
        assertEquals(hit.point(), at0.origin(), "the ring starts where the hit landed");
        assertTrue(at0.reachFraction() < 1.0, "an absorbed hit never lights the whole bubble");
        assertEquals(ShieldImpactPresentation.bubbleReach(ShieldImpactSeverity.HEAVY), at0.reachFraction());
        ShieldBubbleSpec later = bubblesOf(effects, 7L, 6L).get(0);
        assertTrue(later.frontFraction() > at0.frontFraction(), "the ring spreads");
        assertTrue(later.frontFraction() <= later.reachFraction(), "and never past its reach");
        assertTrue(later.intensity() < at0.intensity(), "and fades as it goes");
        assertTrue(bubblesOf(effects, 7L, ShieldImpactPresentation.BUBBLE_IMPACT_TICKS).isEmpty(),
                "the bubble is gone once the impact's window has passed, though the patch may glow on");
    }

    @Test
    @DisplayName("a heavier hit spreads further round the bubble than a glancing one")
    void heavierHitsSpreadFurther() {
        double previous = 0.0;
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            double reach = ShieldImpactPresentation.bubbleReach(severity);
            assertTrue(reach > previous && reach < 1.0, severity + " reaches " + reach);
            previous = reach;
        }
    }

    @Test
    @DisplayName("a collapse flickers the whole bubble in and out from the moment the face fell, then fades")
    void aCollapseFlickersTheWholeBubble() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.WEAK, false, 0L, DEFAULTS);
        long fell = 5L;
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, fell, DEFAULTS);
        int dips = 0;
        double previous = -1.0;
        for (long tick = fell; tick < fell + ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS; tick++) {
            List<ShieldBubbleSpec> bubbles = bubblesOf(effects, 7L, tick);
            assertEquals(1, bubbles.size(), "tick " + tick);
            ShieldBubbleSpec bubble = bubbles.get(0);
            assertEquals(ShieldBubbleSpec.Kind.COLLAPSE, bubble.kind());
            assertEquals(1.0, bubble.reachFraction(), "a collapse is the whole bubble");
            if (previous >= 0.0 && bubble.intensity() < 0.5 * previous) {
                dips++;
            }
            previous = bubble.intensity();
        }
        assertTrue(dips >= 4, "it flickers in and out, not one fade: " + dips + " dips");
        assertEquals(1.0, bubblesOf(effects, 7L, fell).get(0).intensity(), 1e-9,
                "the first flash is at full brightness the tick the face fell, not the tick of the first hit");
        assertTrue(bubblesOf(effects, 7L, fell + ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS).isEmpty(),
                "then it is gone, though the downed patch is still held");
        assertEquals(1, ripplesOf(effects, 7L, fell + ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS).size());
    }

    @Test
    @DisplayName("hits through a downed face do not restart the collapse flicker")
    void hitsThroughADownedFaceDoNotRestartTheFlicker() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.COLLAPSE, true, 0L, DEFAULTS);
        for (long tick = 2; tick < ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS + 20; tick += 3) {
            effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.OVERLOAD, false, tick, DEFAULTS);
        }
        assertTrue(bubblesOf(effects, 7L, ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS + 20).isEmpty(),
                "a face that is already down does not flicker again for every shot through it");
    }

    @Test
    @DisplayName("reduced flash turns the collapse flicker into one steady fade")
    void reducedFlashHasNoFlicker() {
        AccessibilityConfig damped = new AccessibilityConfig(true, true, true, 1.0, false, true);
        assertTrue(damped.flashReduced(), "the fixture must actually reduce flash");
        double previous = Double.MAX_VALUE;
        for (double tick = 0.0; tick < ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS; tick += 0.5) {
            double level = ShieldImpactPresentation.collapseFlicker(tick, damped);
            assertTrue(level <= previous + 1e-12, "no flash at " + tick);
            previous = level;
        }
    }

    @Test
    @DisplayName("a recovery re-forms the bubble outward from the face that came back")
    void aRecoveryReformsTheBubble() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.acceptRecovery(7L, anchor(ShieldRegion.DORSAL), 0L, DEFAULTS);
        assertTrue(bubblesOf(effects, 7L, 0L).isEmpty(), "it starts dark and brightens");
        ShieldBubbleSpec early = bubblesOf(effects, 7L, 4L).get(0);
        ShieldBubbleSpec later = bubblesOf(effects, 7L, 12L).get(0);
        assertEquals(ShieldBubbleSpec.Kind.RECOVERY, early.kind());
        assertEquals(ShieldRegion.DORSAL, early.region());
        assertTrue(later.frontFraction() > early.frontFraction(), "the front travels round the shell");
        assertTrue(bubblesOf(effects, 7L, ShieldImpactPresentation.BUBBLE_RECOVERY_TICKS).isEmpty());
    }

    @Test
    @DisplayName("a strained face breathes a dim glow over itself, part of the way round, with no flash")
    void overloadStrainsTheBubble() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.acceptOverload(7L, anchor(ShieldRegion.STARBOARD), true, 0L, DEFAULTS);
        List<ShieldBubbleSpec> bubbles = bubblesOf(effects, 7L, 3L);
        assertEquals(1, bubbles.size());
        ShieldBubbleSpec strain = bubbles.get(0);
        assertEquals(ShieldBubbleSpec.Kind.STRAIN, strain.kind());
        assertEquals(ShieldRegion.STARBOARD, strain.region());
        assertTrue(strain.reachFraction() < 1.0, "the strained face, not the whole bubble");
        assertTrue(strain.intensity() > 0.0 && strain.intensity() < 0.5, "dim: " + strain.intensity());
        assertEquals(0.0, strain.flare(), "no hit, no flash");
    }

    @Test
    @DisplayName("an absorbed hit flashes where it met the bubble, and the flash dies before the glow")
    void anAbsorbedHitFlashes() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.PORT), ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
        ShieldBubbleSpec first = bubblesOf(effects, 7L, 0L).get(0);
        assertTrue(first.flare() > 0.5, "a hard flash on the tick of the hit: " + first.flare());
        assertTrue(first.hotSpot() > first.intensity(),
                "the hit itself burns brighter than the thin field it lights: " + first.hotSpot() + " against "
                        + first.intensity());
        ShieldBubbleSpec later = bubblesOf(effects, 7L, 8L).get(0);
        assertTrue(later.flare() / first.flare() < later.intensity() / first.intensity(),
                "the flash fades faster than the glow it leaves");
    }

    @Test
    @DisplayName("ADR-0063 D13: an impact that carries no colour lights a blue bubble")
    void anUncolouredImpactIsBlue() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
        assertEquals(ShieldColour.BLUE, effects.colourOf(7L));
        assertEquals(ShieldImpactPalette.bubbleArgb(DEFAULTS, ShieldColour.BLUE),
                bubblesOf(effects, 7L, 0L).get(0).fieldArgb());
    }

    @Test
    @DisplayName("the newest event's colour is the whole bubble's, over every face, and only that ship's")
    void theNewestColourWinsForTheWholeBubble() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false,
                ShieldColour.GREEN, 0L, DEFAULTS);
        effects.accept(9L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false,
                ShieldColour.AMBER, 0L, DEFAULTS);
        effects.accept(7L, anchor(ShieldRegion.AFT), ShieldImpactSeverity.WEAK, false,
                ShieldColour.VIOLET, 1L, DEFAULTS);

        List<ShieldBubbleSpec> seven = bubblesOf(effects, 7L, 1L);
        assertEquals(2, seven.size(), "both faces are lit");
        for (ShieldBubbleSpec bubble : seven) {
            assertEquals(ShieldImpactPalette.bubbleArgb(DEFAULTS, ShieldColour.VIOLET), bubble.fieldArgb(),
                    "the forward glow turns violet too, rather than leaving a two-coloured bubble");
        }
        assertEquals(ShieldImpactPalette.bubbleArgb(DEFAULTS, ShieldColour.AMBER),
                bubblesOf(effects, 9L, 1L).get(0).fieldArgb(), "another ship keeps its own colour");
    }

    @Test
    @DisplayName("a collapse, a recovery and a strain edge draw the bubble in the colour they carry")
    void everyTransitionCarriesItsColour() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.PORT), ShieldImpactSeverity.COLLAPSE, true,
                ShieldColour.AMBER, 0L, DEFAULTS);
        assertEquals(ShieldImpactPalette.bubbleArgb(DEFAULTS, ShieldColour.AMBER),
                firstBubble(effects, 7L, 0L, ShieldImpactPresentation.BUBBLE_COLLAPSE_TICKS).fieldArgb());
        effects.acceptRecovery(7L, anchor(ShieldRegion.PORT), ShieldColour.GREEN, 200L, DEFAULTS);
        assertEquals(ShieldColour.GREEN, effects.colourOf(7L));
        assertEquals(ShieldImpactPalette.bubbleArgb(DEFAULTS, ShieldColour.GREEN),
                firstBubble(effects, 7L, 200L, ShieldImpactPresentation.BUBBLE_RECOVERY_TICKS).fieldArgb());
        effects.acceptOverload(8L, anchor(ShieldRegion.DORSAL), true, ShieldColour.VIOLET, 300L, DEFAULTS);
        assertEquals(ShieldColour.VIOLET, effects.colourOf(8L));
    }

    /** The first bubble a ship shows from {@code from}, through a flicker's dark beats, within {@code window}. */
    private static ShieldBubbleSpec firstBubble(ShieldImpactEffects effects, long shipId, long from, int window) {
        for (long tick = from; tick < from + window; tick++) {
            List<ShieldBubbleSpec> bubbles = bubblesOf(effects, shipId, tick);
            if (!bubbles.isEmpty()) {
                return bubbles.get(0);
            }
        }
        throw new AssertionError("no bubble in " + window + " ticks from " + from);
    }

    @Test
    @DisplayName("a colour-safe viewer sees a ship's chosen colour through the colour-safe table")
    void colourSafeViewersSeeTheSafeBubble() {
        AccessibilityConfig safe = new AccessibilityConfig(false, false, false, 1.0, true, true);
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.HEAVY, false,
                ShieldColour.GREEN, 0L, safe);
        assertEquals(0xFF009E73, bubblesOf(effects, 7L, 0L).get(0).fieldArgb());
    }

    @Test
    @DisplayName("a ship's colour is forgotten with its last effect, so the store stays bounded")
    void aShipsColourGoesWithItsEffects() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.WEAK, false,
                ShieldColour.VIOLET, 0L, DEFAULTS);
        assertEquals(ShieldColour.VIOLET, effects.colourOf(7L));
        effects.ripples(10_000L, 0.0);
        assertEquals(0, effects.activeCount(10_000L));
        assertEquals(ShieldColour.DEFAULT, effects.colourOf(7L));
        effects.accept(7L, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.WEAK, false,
                ShieldColour.AMBER, 10_001L, DEFAULTS);
        effects.forget(7L);
        assertEquals(ShieldColour.DEFAULT, effects.colourOf(7L));
    }

    @Test
    @DisplayName("Issue #716: a flak pepper lights several small patches of the lattice beside the face's own effect")
    void aFlakPepperLightsSeveralPatches() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor face = anchor(ShieldRegion.FORWARD);
        effects.accept(7L, face, ShieldImpactSeverity.HEAVY, false, ShieldColour.DEFAULT, 0L, DEFAULTS);
        java.util.List<ShieldImpactEffects.PepperFlash> flashes = java.util.List.of(
                new ShieldImpactEffects.PepperFlash(face.point(), 0, 0.5),
                new ShieldImpactEffects.PepperFlash(face.point().plus(face.tangentU().scaled(0.8)), 1, 0.4),
                new ShieldImpactEffects.PepperFlash(face.point().plus(face.tangentV().scaled(-0.6)), 3, 0.4));
        effects.acceptPepper(7L, face, flashes, 1.0, ShieldColour.DEFAULT, 0L, DEFAULTS);
        java.util.List<ShieldImpactEffects.ShipRipples> atStart = effects.ripples(1L, 0.5);
        assertEquals(1, atStart.size(), "one ship, its own effect and its pepper together");
        // The face's own bubble plus the two flashes that have fired by now.
        assertEquals(3, atStart.get(0).bubbles().size(), atStart.toString());
        for (var bubble : atStart.get(0).bubbles().subList(1, 3)) {
            assertEquals(ShieldBubbleSpec.Kind.IMPACT, bubble.kind());
            assertTrue(bubble.reachFraction() < 0.15, "a pepper flash lights only a small patch");
        }
        assertEquals(4, effects.ripples(3L, 0.5).get(0).bubbles().size(), "the third flash fires on its tick");
        assertEquals(1, effects.activePeppers(3L));
        assertEquals(0, effects.activePeppers(3L + ShieldImpactEffects.PEPPER_FLASH_TICKS + 1));
    }

    @Test
    @DisplayName("Issue #716: peppers are bounded, and a reduced-flash viewer's are dimmer")
    void peppersAreBoundedAndDamped() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor face = anchor(ShieldRegion.PORT);
        var one = java.util.List.of(new ShieldImpactEffects.PepperFlash(face.point(), 0, 0.5));
        for (int i = 0; i < ShieldImpactEffects.MAX_PEPPERS + 10; i++) {
            effects.acceptPepper(7L, face, one, 1.0, ShieldColour.DEFAULT, 0L, DEFAULTS);
        }
        assertEquals(ShieldImpactEffects.MAX_PEPPERS, effects.activePeppers(0L));
        ShieldImpactEffects calm = new ShieldImpactEffects(TUNING);
        calm.acceptPepper(7L, face, one, 1.0, ShieldColour.DEFAULT, 0L,
                new AccessibilityConfig(false, true, false, 1.0, false, true));
        double reduced = calm.ripples(1L, 0.0).get(0).bubbles().get(0).flare();
        double full = effects.ripples(1L, 0.0).get(0).bubbles().get(0).flare();
        assertTrue(reduced < full, reduced + " < " + full);
    }

    private static ShieldBubbleSpec onlyBubble(ShieldImpactEffects effects, long tick) {
        List<ShieldBubbleSpec> bubbles = bubblesOf(effects, 7L, tick);
        assertEquals(1, bubbles.size(), bubbles.toString());
        return bubbles.get(0);
    }

    private static void hit(ShieldImpactEffects effects, ShieldSurfaceAnchor at, ShieldImpactSeverity severity,
            boolean collapsed, ShieldHitSource source, double absorbed, long tick) {
        effects.accept(7L, at, severity, collapsed, ShieldColour.DEFAULT, source, absorbed, tick, DEFAULTS);
    }

    @Test
    @DisplayName("ADR-0063, 2026-12-28: a hit's bubble names what struck and how hard, on the energy scale")
    void aHitsBubbleNamesWhatStruckAndHowHard() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        hit(effects, anchor(ShieldRegion.PORT), ShieldImpactSeverity.HEAVY, false, ShieldHitSource.TORPEDO,
                2_000.0, 0L);
        ShieldBubbleSpec bubble = onlyBubble(effects, 1L);
        assertEquals(ShieldBubbleSpec.Kind.IMPACT, bubble.kind());
        assertEquals(ShieldHitSource.TORPEDO, bubble.source());
        assertEquals(ShieldHitEnergyScale.of(2_000.0), bubble.energy(), 1e-12);
    }

    @Test
    @DisplayName("the source and energy change nothing the Legacy look already drew")
    void theSourceChangesNothingElseInTheBubble() {
        ShieldImpactEffects named = new ShieldImpactEffects(TUNING);
        ShieldImpactEffects plain = new ShieldImpactEffects(TUNING);
        hit(named, anchor(ShieldRegion.PORT), ShieldImpactSeverity.HEAVY, false, ShieldHitSource.SPINAL, 36_000.0,
                0L);
        plain.accept(7L, anchor(ShieldRegion.PORT), ShieldImpactSeverity.HEAVY, false, ShieldColour.DEFAULT, 0L,
                DEFAULTS);
        for (long tick = 0L; tick < ShieldImpactPresentation.BUBBLE_IMPACT_TICKS; tick += 3L) {
            ShieldBubbleSpec a = onlyBubble(named, tick);
            ShieldBubbleSpec b = onlyBubble(plain, tick);
            assertEquals(new ShieldBubbleSpec(b.kind(), b.region(), b.origin(), b.frontFraction(), b.reachFraction(),
                    b.intensity(), b.flare(), b.hotSpot(), b.originArgb(), b.fieldArgb(), a.source(), a.energy()), a,
                    "tick " + tick);
            assertEquals(ripplesOf(plain, 7L, tick), ripplesOf(named, 7L, tick), "tick " + tick);
        }
    }

    @Test
    @DisplayName("a hit with no named source is OTHER, its energy its intensity")
    void aHitWithNoSourceIsOtherAtItsIntensity() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        effects.accept(7L, anchor(ShieldRegion.PORT), ShieldImpactSeverity.HEAVY, false, 0L, DEFAULTS);
        ShieldBubbleSpec bubble = onlyBubble(effects, 1L);
        assertEquals(ShieldHitSource.OTHER, bubble.source());
        assertEquals(bubble.intensity(), bubble.energy(), 1e-12);
    }

    @Test
    @DisplayName("while a beam strikes a face, a stronger torpedo shows as itself at once")
    void aStrongerNewcomerShowsAsItself() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        hit(effects, at, ShieldImpactSeverity.WEAK, false, ShieldHitSource.BEAM, 250.0, 0L);
        hit(effects, at, ShieldImpactSeverity.WEAK, false, ShieldHitSource.BEAM, 250.0, 1L);
        hit(effects, at, ShieldImpactSeverity.HEAVY, false, ShieldHitSource.TORPEDO, 2_000.0, 2L);
        ShieldBubbleSpec bubble = onlyBubble(effects, 2L);
        assertEquals(ShieldHitSource.TORPEDO, bubble.source());
        assertEquals(ShieldHitEnergyScale.of(2_000.0), bubble.energy(), 1e-12);
    }

    @Test
    @DisplayName("a weaker hit inside the window does not take the face from the strongest one")
    void aWeakerHitInsideTheWindowKeepsTheStrongest() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        hit(effects, at, ShieldImpactSeverity.HEAVY, false, ShieldHitSource.TORPEDO, 2_000.0, 0L);
        hit(effects, at, ShieldImpactSeverity.WEAK, false, ShieldHitSource.BEAM, 250.0, 2L);
        ShieldBubbleSpec bubble = onlyBubble(effects, 2L);
        assertEquals(ShieldHitSource.TORPEDO, bubble.source());
        assertEquals(ShieldHitEnergyScale.of(2_000.0), bubble.energy(), 1e-12);
        // An equal hit is the newer one: the same weapon firing again, or another as hard.
        hit(effects, at, ShieldImpactSeverity.HEAVY, false, ShieldHitSource.MISSILE, 2_000.0, 3L);
        assertEquals(ShieldHitSource.MISSILE, onlyBubble(effects, 3L).source());
    }

    @Test
    @DisplayName("once the strongest hit is older than the window, the fire still landing decides")
    void theStrongestLetsGoOnceItIsOutsideTheWindow() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.FORWARD);
        long window = TUNING.coalesceWindowTicks();
        hit(effects, at, ShieldImpactSeverity.HEAVY, false, ShieldHitSource.TORPEDO, 2_000.0, 0L);
        hit(effects, at, ShieldImpactSeverity.WEAK, false, ShieldHitSource.BEAM, 250.0, window);
        assertEquals(ShieldHitSource.TORPEDO, onlyBubble(effects, window).source(), "still inside the window");
        hit(effects, at, ShieldImpactSeverity.WEAK, false, ShieldHitSource.BEAM, 250.0, window + 1L);
        ShieldBubbleSpec bubble = onlyBubble(effects, window + 1L);
        assertEquals(ShieldHitSource.BEAM, bubble.source());
        assertEquals(ShieldHitEnergyScale.of(250.0), bubble.energy(), 1e-12);
        assertEquals((int) Math.round((window + 1.0) * 1000.0 / TUNING.lifetimeTicks()),
                ripplesOf(effects, 7L, window + 1L).get(0).agePermille(), "the run still did not restart");
    }

    @Test
    @DisplayName("a collapse is drawn as the hit that brought the face down; a recovery and a strain glow as no hit")
    void aCollapseCarriesItsHitAndTheStandingLooksCarryNone() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        hit(effects, anchor(ShieldRegion.FORWARD), ShieldImpactSeverity.COLLAPSE, true, ShieldHitSource.SPINAL,
                12_000.0, 0L);
        ShieldBubbleSpec collapse = onlyBubble(effects, 1L);
        assertEquals(ShieldBubbleSpec.Kind.COLLAPSE, collapse.kind());
        assertEquals(ShieldHitSource.SPINAL, collapse.source());
        assertEquals(ShieldHitEnergyScale.of(12_000.0), collapse.energy(), 1e-12);

        ShieldImpactEffects standing = new ShieldImpactEffects(TUNING);
        standing.acceptRecovery(7L, anchor(ShieldRegion.AFT), ShieldColour.DEFAULT, 0L, DEFAULTS);
        standing.acceptOverload(7L, anchor(ShieldRegion.PORT), true, ShieldColour.DEFAULT, 0L, DEFAULTS);
        List<ShieldBubbleSpec> bubbles = bubblesOf(standing, 7L, 2L);
        assertFalse(bubbles.isEmpty());
        for (ShieldBubbleSpec bubble : bubbles) {
            assertTrue(bubble.kind() == ShieldBubbleSpec.Kind.RECOVERY || bubble.kind() == ShieldBubbleSpec.Kind.STRAIN,
                    bubble.toString());
            assertEquals(ShieldHitSource.OTHER, bubble.source());
            assertEquals(0.0, bubble.energy());
        }
    }

    @Test
    @DisplayName("a hit on a strained face shows as itself, and the strain that comes back carries no hit")
    void aHitOnAStrainedFaceShowsAsItself() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor at = anchor(ShieldRegion.PORT);
        effects.acceptOverload(7L, at, true, ShieldColour.DEFAULT, 0L, DEFAULTS);
        hit(effects, at, ShieldImpactSeverity.WEAK, false, ShieldHitSource.PHASER, 200.0, 1L);
        ShieldBubbleSpec bubble = onlyBubble(effects, 2L);
        assertEquals(ShieldBubbleSpec.Kind.IMPACT, bubble.kind());
        assertEquals(ShieldHitSource.PHASER, bubble.source());
        long after = 1L + TUNING.lifetimeTicks() + 200L;
        for (ShieldBubbleSpec strain : bubblesOf(effects, 7L, after)) {
            assertEquals(ShieldBubbleSpec.Kind.STRAIN, strain.kind());
            assertEquals(ShieldHitSource.OTHER, strain.source());
            assertEquals(0.0, strain.energy());
        }
    }

    @Test
    @DisplayName("a flak pepper is drawn as flak, as hard as the share of the shell its face absorbed")
    void aFlakPepperIsFlakAtItsOwnEnergy() {
        ShieldImpactEffects effects = new ShieldImpactEffects(TUNING);
        ShieldSurfaceAnchor face = anchor(ShieldRegion.FORWARD);
        var flashes = List.of(new ShieldImpactEffects.PepperFlash(face.point(), 0, 0.5),
                new ShieldImpactEffects.PepperFlash(face.point().plus(face.tangentU().scaled(0.8)), 1, 0.4));
        effects.acceptPepper(7L, face, flashes, 0.5, 150.0, ShieldColour.DEFAULT, 0L, DEFAULTS);
        List<ShieldBubbleSpec> bubbles = bubblesOf(effects, 7L, 1L);
        assertEquals(2, bubbles.size());
        for (ShieldBubbleSpec bubble : bubbles) {
            assertEquals(ShieldHitSource.FLAK, bubble.source());
            assertEquals(ShieldHitEnergyScale.of(150.0), bubble.energy(), 1e-12);
        }
        // A pepper from code that knows no energy is still flak, at its own intensity.
        ShieldImpactEffects plain = new ShieldImpactEffects(TUNING);
        plain.acceptPepper(7L, face, flashes, 0.5, ShieldColour.DEFAULT, 0L, DEFAULTS);
        for (ShieldBubbleSpec bubble : bubblesOf(plain, 7L, 1L)) {
            assertEquals(ShieldHitSource.FLAK, bubble.source());
            assertEquals(bubble.intensity(), bubble.energy(), 1e-12);
        }
    }
}
