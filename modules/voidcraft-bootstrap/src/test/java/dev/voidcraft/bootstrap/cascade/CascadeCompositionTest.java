package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #121: the acceptance gate has to exercise the decisions production makes, not lookalikes.
 *
 * <p>An independent review of Issue #31's cascade found two outcome-deciding stand-ins that
 * {@code ADR-0037} Decision D1 did not name and the verification record did not count: the
 * fixture handed {@code DamageEngine} {@code ProtectionPolicy.ALLOW_ALL} and {@code
 * ProjectileSystem} a provider that answered {@link LockQuality#FULL} for every query. Production
 * composes {@code DamageProtectionPolicies.configured} and {@code KnowledgeLockQualityProvider}.
 * The sixty-one in-process cases could therefore commit a hit that the live composition would
 * refuse outright, on guidance no crew had earned.
 *
 * <p>The protection half was fixed by Issue #120. This class is the guard that keeps both halves
 * fixed. Every case below asserts a <em>behaviour</em> rather than a type, because a type check
 * passes the moment somebody writes a second lookalike, and because the behaviours here are
 * exactly the ones a lookalike cannot reproduce: a constant-quality provider cannot refuse a
 * target nobody has detected, and an allow-all policy cannot refuse an unclaimed hull.
 */
class CascadeCompositionTest {

    /**
     * The seeded defect, run side by side with the real thing on the same world and the same tick.
     *
     * <p>Both providers are asked the identical question about the identical ship: a hull a
     * hundred and fifty metres away that nobody aboard the firing boat has ever detected.
     * Production answers {@link LockQuality#NONE} — no crew, no contact, no solution, no lock,
     * nothing to guide by. The stand-in Issue #121 removed answers {@link LockQuality#FULL}.
     *
     * <p>The question is put to {@link CascadeHarness#guidanceProvider}, which is the instance
     * {@code ProjectileSystem} was constructed with rather than a second reference that happens to
     * agree with it. A draft of this case read the harness's concrete {@code
     * KnowledgeLockQualityProvider} field instead, and review found that reinstating the stand-in
     * in the constructor call left this case green — it was asserting something true of a provider
     * the round need not be using. Asking the argument is what makes "put the stand-in back and
     * this fails" a fact rather than an intention.
     */
    @Test
    @DisplayName("the fixture refuses to guide a round at a hull nobody has detected")
    void aConstantQualityLookalikeCannotPassThisGate() {
        CascadeHarness harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
        harness.leaveTorpedoBoatUncrewed();
        harness.positionTorpedoBoat(CascadeShip.IMPACT_ARMOUR_CELL);
        harness.settle();
        harness.run(32);

        assertTrue(harness.torpedoContact().isEmpty(),
                "an uncrewed boat must hold no contact at all");
        assertEquals(LockQuality.NONE, harness.torpedoGuidance().quality(),
                "the production provider must offer a round nothing to steer by");

        LockQuality lookalike = CascadeHarness.fullLockProvider()
                .query(harness.attackerHandle(), new TargetRef(harness.ship), harness.tick())
                .quality();
        assertEquals(LockQuality.FULL, lookalike,
                "the removed stand-in is what this gate exists to reject");
        assertNotEquals(lookalike, harness.torpedoGuidance().quality(),
                "and the two must not be able to agree, or the gate proves nothing");
    }

    /**
     * The other direction: the same boat, crewed, earns the shot through the shipped path.
     *
     * <p>Detection first, then a firing solution the production service is willing to resolve,
     * then a designation into the registry {@code TargetSelectionHandler} writes to, then
     * acquisition against the shipped {@code LockTuning}. A gate that only asserted the refusal
     * above would pass on a build where knowledge never produced anything at all.
     */
    @Test
    @DisplayName("a crewed boat earns a held lock through detection, solution and acquisition")
    void aCrewedBoatEarnsItsGuidance() {
        CascadeHarness harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
        harness.positionTorpedoBoat(CascadeShip.IMPACT_ARMOUR_CELL);
        harness.settle();
        harness.acquireTorpedoLock();

        assertTrue(harness.torpedoContact().isPresent(),
                "the boat's own array must have produced the contact");
        assertEquals(LockState.LOCKED, harness.torpedoLock().orElseThrow().cycle().state(),
                "and the seat must be holding a lock rather than still acquiring one");
        assertTrue(harness.torpedoGuidance().quality().partsPerThousand() > 0,
                "so a round fired now has something to steer by");
        WorldPoint believed = harness.torpedoGuidance().believedPosition().orElseThrow();
        WorldPoint truth = harness.world.frameOf(harness.ship).worldAnchor();
        assertNotEquals(truth, believed,
                "and steers at what the crew believes rather than at the truth: " + believed);
    }

    /**
     * The array is load-bearing, not decoration.
     *
     * <p>{@code SensorPowerPort.ofAllocation} reads the watts the allocator actually delivered, so
     * an array on a hull the power network is not serving is silent. Taking the boat's own
     * generator out of the world is the cheapest way to prove the sweep is reading that starboard
     * rather than assuming every array runs.
     *
     * <p>Losing the array does not erase what the crew already knew, and the case asserts the
     * mechanism that actually runs rather than the one that reads more tidily. A draft of this
     * javadoc said the contact "ages out"; review traced it and the contact is still held, at
     * {@code BETTER}, when guidance reaches zero. What drives it there is the lock: with no sweep
     * to refresh the solution, confidence decays and the cycle goes {@code LOCKED → DEGRADED →
     * BROKEN}, and a broken lock guides nothing. Both halves are asserted, because "guidance went
     * to NONE" on its own would also be satisfied by the observer being retired or the provider
     * throwing.
     */
    @Test
    @DisplayName("an unpowered array stops refreshing the contact, and guidance ages out with it")
    void guidanceDependsOnTheBoatsOwnPower() {
        CascadeHarness harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
        harness.positionTorpedoBoat(CascadeShip.IMPACT_ARMOUR_CELL);
        harness.settle();
        harness.acquireTorpedoLock();
        assertTrue(harness.torpedoContact().isPresent(), "the crewed boat starts with a contact");
        int guidanceWhilePowered = harness.torpedoGuidance().quality().partsPerThousand();
        assertTrue(guidanceWhilePowered > 0, "and with something to steer by");

        harness.killBoatGenerator();
        harness.run(64);
        // Demand first: boatDeliveredWatts answers zero both for a shed array and for one the
        // allocation view has stopped carrying at all, so without this the assertion below would
        // be satisfied by the array simply vanishing.
        assertTrue(harness.boatDemandedWatts(harness.boatArray) > 0,
                "the array must still be asking for watts, or served=0 means nothing");
        assertEquals(0, harness.boatDeliveredWatts(harness.boatArray),
                "and must be served none of them once its generator is gone");

        boolean guidanceLost = false;
        for (int pass = 0; pass < 16 && !guidanceLost; pass++) {
            harness.run(32);
            guidanceLost = harness.torpedoGuidance().quality().equals(LockQuality.NONE);
        }
        assertTrue(guidanceLost,
                "a solution nothing refreshes must decay until a round has nothing to steer by, "
                        + "and guidance was still "
                        + harness.torpedoGuidance().quality().partsPerThousand());
        assertEquals(LockState.BROKEN, harness.torpedoLock().orElseThrow().cycle().state(),
                "and the lock, not the contact, is what got it there");
        assertTrue(harness.torpedoContact().isPresent(),
                "the crew still hold the contact they earned; losing the array is not amnesia");
    }

    /**
     * Issue #121's protection half, asserted where it matters: in the cascade itself.
     *
     * <p>Issue #120 composed the configured policy here, and #120's own suite proves the policy's
     * decisions. What this case proves is that the <em>acceptance fixture</em> is subject to them:
     * the same boat fires the same round down the same bearing holding the same lock, and the only
     * thing that changes is which actor the server's claim file names. Nothing commits, and
     * nothing downstream of a commit is published either.
     */
    @Test
    @DisplayName("a hit the server does not authorise commits nothing and publishes nothing")
    void aDeniedHitLeavesNoTrace() {
        CascadeRun run = CascadeRun.unprotected();

        assertTrue(run.launched(), "the launcher must still accept the order");
        // The positive control, and the case is worth little without it: every assertion below is
        // an absence, and a round that never arrived would satisfy all of them. ProjectileSystem's
        // own effect hook separates the two — onImpact fires where the round reached a hull, which
        // is the moment the policy then refuses.
        assertEquals(1, run.harness.projectileImpacts(),
                "the round must have reached the hull for the refusal to be about the refusal");
        assertEquals(0, run.harness.projectileMisses(), "and must not have missed instead");
        assertTrue(run.committedPlans.isEmpty(),
                "but no damage plan may commit: " + run.committedPlans);
        assertTrue(run.impact().isEmpty(),
                "and no shield impact may be published for a hit that was refused");
        assertTrue(run.solid(CascadeShip.IMPACT_ARMOUR_CELL), "the armour must be untouched");
        assertTrue(run.solid(CascadeShip.CRITICAL_CONDUIT_CELL), "the conduit must be untouched");
        assertEquals(run.topologyVersionBefore(), run.topologyVersionAfter(),
                "the compartment topology must not have moved");
        assertEquals(run.powerVersionBefore(), run.powerVersionAfter(),
                "nor the power graph");
        assertEquals(8, run.harness.deliveredWatts(run.harness.starboardThruster),
                "the starboard thruster must still be fully served");
        assertFalse(run.decompressionSourceSeen(), "and nothing may have decompressed");
        assertFalse(run.atmosphereAlertSeen(), "nor may the bridge have been told it did");
    }

    /**
     * Issue #121's entitlement half, in the same shape.
     *
     * <p>The boat stands off the bearing rather than on it, so the round arrives only if it can
     * turn — and it can only turn as far as its guidance quality lets it. A crewed boat's round
     * comes home; the identical shot from a boat with nobody at its console flies past and commits
     * nothing. Before this pair, the canonical run was aimed so exactly that a round with no
     * guidance at all coasted into the hull, which is precisely why a constant-quality stand-in
     * could decide an outcome here without the gate noticing.
     */
    @Test
    @DisplayName("off the bearing, only a crew that earned the lock lands the round")
    void entitlementIsTheDifferenceBetweenAHitAndAMiss() {
        CascadeRun guided = CascadeRun.offBearing(true);
        assertEquals(1, guided.harness.projectileImpacts(),
                "a round guided by a held lock must reach the hull");
        assertFalse(guided.committedPlans.isEmpty(), "and must commit its damage");

        CascadeRun unguided = CascadeRun.offBearing(false);
        // The miss, witnessed rather than inferred. CascadeRun.detonated() is literally "a plan
        // committed", so asserting it alongside committedPlans.isEmpty() would be the same fact
        // twice and would not distinguish a round that flew past from one the server refused --
        // a refused round still reaches the hull and still fires onImpact, as the case above
        // asserts. It is still airborne rather than spent: a torpedo's range budget is 2 000 m and
        // the flight window is 240 ticks at 8 m a tick, so a round that does not arrive is simply
        // still going when the run ends.
        assertEquals(0, unguided.harness.projectileImpacts(),
                "the same round with nothing to steer by must reach no hull at all");
        assertEquals(0, unguided.harness.projectileMisses(), "and must not have spent its range");
        assertEquals(1, unguided.harness.roundsStillInFlight(),
                "it is past the target and still flying");
        assertTrue(unguided.committedPlans.isEmpty(),
                "so nothing commits: " + unguided.committedPlans);
        assertTrue(unguided.impact().isEmpty(), "no shield impact is published");
        assertTrue(unguided.solid(CascadeShip.IMPACT_ARMOUR_CELL), "the armour is untouched");
        assertEquals(unguided.topologyVersionBefore(), unguided.topologyVersionAfter(),
                "and the compartment topology has not moved");
    }
}
