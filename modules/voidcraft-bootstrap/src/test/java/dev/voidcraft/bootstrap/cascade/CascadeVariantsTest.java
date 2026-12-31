package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The variants Issue #31 requires, each one the same shot against a ship changed in one way.
 *
 * <p>These exist because the baseline cascade alone cannot tell a working chain from a fixture that
 * would have produced the same end state regardless. If a fully charged shield still let the hull
 * open, or a severed conduit still left the thruster powered, or an obstructed door still reported
 * itself closed, the baseline would pass and be meaningless. Each case below removes exactly one
 * link and asserts that the consequences downstream of it stop — and that the ones upstream of it
 * do not.
 */
class CascadeVariantsTest {

    /** Enough charge to swallow a torpedo's whole warhead outright. */
    private static final double FULL_CHARGE = 4_000.0;

    /**
     * A ship whose one starboard emitter is built to hold that charge.
     *
     * <p>The Issue #21 reference tuning this fixture is built to
     * ({@link CascadeHarness#CANONICAL_SHIELDS}) gives an emitter 96 watt-ticks, so a single-emitter
     * flank cannot absorb a 2 000-energy warhead no matter how long it charges — the baseline run's
     * ledger shows it absorbing exactly 96 and passing the rest on. Reaching 2 000 through that
     * tuning would take twenty-one emitters; building this variant's ship to a heavier emitter
     * instead is the same fact about capacity with none of the incidental wiring, and it is the ship
     * that differs, not the shield code. Everything else — the recharge law, the frequency maths,
     * the impact resolution — is the shipped one.
     */
    private static final ShieldTuning HEAVY_SHIELD = new ShieldTuning(
            (int) FULL_CHARGE, 8, 1500, 25, 30, 2, 1, 60, 120, 200, true,
            40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);

    /** Far from the frequency a round carries, so almost nothing bypasses the region. */
    private static final int MISMATCHED_FREQUENCY_DECI_GHZ = 950;

    @Test
    @DisplayName("a fully charged, badly matched shield absorbs the whole warhead and nothing cascades")
    void aFullyChargedShieldStopsTheChainAtItsFirstLink() {
        CascadeRun run = CascadeRun.armed(
                CascadeShip.FRAME_ANCHOR, HEAVY_SHIELD, CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> harness.setStarboardShield(FULL_CHARGE, MISMATCHED_FREQUENCY_DECI_GHZ));

        assertTrue(run.detonated(), "the round must still reach and detonate against the shield");
        EnergyAccount energy = run.energy();
        assertEquals(0, energy.residual(),
                "a charged, mismatched region must leave nothing for the hull: " + energy);

        assertTrue(run.solid(CascadeShip.IMPACT_ARMOUR_CELL), "the armour must be untouched");
        assertTrue(run.solid(CascadeShip.CRITICAL_CONDUIT_CELL), "the conduit must be untouched");
        assertEquals(8, run.harness.deliveredWatts(run.harness.starboardThruster),
                "and the starboard thruster must still be fully served");
        assertTrue(run.harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE) > 90_000.0,
                "Deck 6 starboard must still be holding its air");
        assertFalse(run.decompressionSourceSeen(), "and nothing must have decompressed at all");
    }

    /**
     * Since the harness has the game's shield lookup (ADR-0108 Amendment 2), the round meets the charged face on
     * the bubble and goes off there, whatever its frequency: a round's bubble contact asks only whether the face is
     * up and holds charge. The matched frequency still lets about half of it slip past the face, but the face stays
     * up, and the owner's rule carries a round's leftover to the hull only through a face it collapses. So what slips
     * past is spent at the skin, a metre or two off this hull, as it was in the game before the rule: it opens the
     * outer armour and not the plating behind it. Whether a matched round that leaves the face up should also carry
     * through is the owner's to choose; until then this pins what the game does.
     */
    @Test
    @DisplayName("a frequency-matched round slips past a full face that stays up, and goes off at its skin")
    void frequencyMatchedEnergyBypassesEvenAFullyChargedRegion() {
        CascadeRun run = CascadeRun.armed(
                CascadeShip.FRAME_ANCHOR, HEAVY_SHIELD, CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> harness.setStarboardShield(
                        FULL_CHARGE, CascadeHarness.neutralFrequencyDeciGhz()));

        // Same charge as the case above, and the only difference is that the region is modulated to
        // the frequency the round carries. That is the whole point of Issue #22's frequency warfare:
        // charge is not a wall, and a matched attacker gets past it.
        EnergyAccount energy = run.energy();
        assertTrue(energy.bypassed() > 0,
                "a matched round must skip past the region rather than be absorbed by it: " + energy);
        assertTrue(energy.residual() > 0, "and must leave real energy beyond the face: " + energy);
        assertTrue(energy.shieldAbsorbed() > 0,
                "the region must still have taken the share that did not bypass it: " + energy);
        assertFalse(run.impact().orElseThrow().collapsed(),
                "a heavy face at full charge takes that share and stays up");

        assertFalse(run.solid(CascadeShip.IMPACT_ARMOUR_CELL),
                "so the armour opens despite a region that could have absorbed the whole warhead");
        assertTrue(run.solid(CascadeShip.IMPACT_PLATING_CELL),
                "but the round went off at the skin of a face it left up, so the plating layer behind the armour"
                        + " is out of its reach (ADR-0108 Amendment 2 leaves this case as it was)");
    }

    @Test
    @DisplayName("a hit that misses every conduit breaches the hull and leaves the power graph alone")
    void aBreachThatMissesTheConduitLeavesPowerIntact() {
        CascadeRun run = CascadeRun.armed(
                CascadeShip.DECK_4_ANCHOR, CascadeHarness.CANONICAL_SHIELDS,
                CascadeShip.CONDUIT_FREE_IMPACT_CELL, harness -> { });

        assertFalse(run.solid(CascadeShip.CONDUIT_FREE_IMPACT_CELL),
                "the flank must still open where it was struck");
        assertTrue(run.decompressionSourceSeen(),
                "and the compartment behind it must still vent");
        assertTrue(run.harness.pressureAt(CascadeShip.DECK_4_SAMPLE) < 50_000.0,
                "Deck 4 must be the room that lost its air, was "
                        + run.harness.pressureAt(CascadeShip.DECK_4_SAMPLE));

        assertEquals(run.powerVersionBefore(), run.powerVersionAfter(),
                "but a breach that severs nothing must not republish the power graph");
        assertEquals(8, run.harness.deliveredWatts(run.harness.starboardThruster),
                "and the starboard thruster must keep every watt it had");
    }

    @Test
    @DisplayName("a second feed keeps the forward run powered through the same severed conduit")
    void anAlternateRouteKeepsTheThrusterPowered() {
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL,
                CascadeVariantsTest::layAlternateRoute);

        assertFalse(run.solid(CascadeShip.CRITICAL_CONDUIT_CELL),
                "the same conduit must still be destroyed");
        assertEquals(8, run.harness.deliveredWatts(run.harness.starboardThruster),
                "but a second path must keep the thruster served");
        // Against Deck 1's generation rather than against the top of the starboard trunk, whose fate
        // depends on exactly where the blast lands. Issue #121 composed the production lock
        // provider in place of a constant-quality stand-in, and a round guided by a crew's
        // believed position landed one cell forward of one guided by the truth, which put
        // TRUNK_TOP_CELL inside the blast; Issue #174 fixed the flooring quantiser behind that
        // shift and the footprint moved back onto the aim cell, so it is outside the blast again.
        // Naming the generator instead says what this variant always meant — the forward run is still
        // fed rather than isolated — about a cell five decks from any blast, so it is indifferent
        // to both moves and to the next one.
        // Presence first: networkOf answers empty both for a destroyed block and for a node the
        // published view does not carry, so two empties would satisfy the equality below while
        // proving nothing at all.
        assertTrue(run.harness.networkOf(CascadeShip.DECK_1_GENERATOR_CELL).isPresent(),
                "Deck 1's generation must be on a network");
        assertEquals(
                run.harness.networkOf(CascadeShip.DECK_1_GENERATOR_CELL),
                run.harness.networkOf(CascadeShip.DOWNSTREAM_CONDUIT_CELL),
                "and the forward run must still share the network its generation sits on");
        assertTrue(run.harness.exclusionOf(run.harness.starboardThruster).isEmpty(),
                "so the allocator must not exclude the thruster at all");
    }

    @Test
    @DisplayName("an unpowered bulkhead stays where it is and says so")
    void anUnpoweredBulkheadCannotClose() {
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> harness.removeBlock(CascadeShip.BULKHEAD_FEED_CELL));

        assertTrue(run.decompressionSourceSeen(), "the breach must still open");
        assertFalse(run.bulkheadClosedAfter(),
                "a door with no motor watts must not move");
        assertTrue(run.harness.door().open(),
                "and its committed extension must still record it open");
        assertTrue(run.taskKindsSeen().contains(
                dev.voidcraft.model.atmosphere.DamageControlTaskKind.RESTORE_BULKHEAD_POWER),
                "crew must be told to restore its power; kinds seen were " + run.taskKindsSeen());
    }

    @Test
    @DisplayName("an obstructed bulkhead refuses to close and publishes that as the reason")
    void anObstructedBulkheadRefusesToClose() {
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> harness.entities.obstruct(CascadeShip.BULKHEAD_CELL, true));

        assertTrue(run.decompressionSourceSeen(), "the breach must still open");
        assertFalse(run.bulkheadClosedAfter(), "an obstructed door must not close on something");
        assertTrue(run.bulkheadOutcomesSeen().contains(BulkheadOutcome.OBSTRUCTED),
                "and must publish obstruction as the reason; outcomes were "
                        + run.bulkheadOutcomesSeen());
        assertTrue(run.taskKindsSeen().contains(
                dev.voidcraft.model.atmosphere.DamageControlTaskKind.CLEAR_BULKHEAD),
                "crew must be told to clear it; kinds seen were " + run.taskKindsSeen());
    }

    @Test
    @DisplayName("a thruster already dead before the shot is excluded for that reason, not for power")
    void anAlreadyDamagedThrusterKeepsItsOwnCause() {
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> harness.disable(harness.starboardThruster));

        assertEquals(ActuatorExclusionReason.INOPERATIVE,
                run.harness.exclusionOf(run.harness.starboardThruster).orElse(null),
                "a thruster that was already dead must not be relabelled as power-starved by a "
                        + "later cut to the conduit that used to feed it");
        assertEquals(3, run.harness.authority().orElseThrow().feasibleCount(),
                "Helm must report the same reduced authority either way");
        assertNotEquals(0, run.harness.deliveredWatts(run.harness.portThruster),
                "and the rest of the ship must be unaffected");
    }

    /**
     * Lays the second feed the baseline ship deliberately lacks: a run up the Deck 5 branch and
     * into the forward end of Deck 6 starboard, so the compartment is fed from both ends.
     */
    private static void layAlternateRoute(CascadeHarness harness) {
        for (int z = 4; z <= 6; z++) {
            harness.placeBlock(new BlockCell(6, 9, z), PowerTypes.CONDUIT_BLOCK);
        }
        harness.placeBlock(new BlockCell(5, 9, 6), PowerTypes.CONDUIT_BLOCK);
        harness.placeBlock(new BlockCell(4, 9, 6), PowerTypes.CONDUIT_BLOCK);
        harness.placeBlock(new BlockCell(3, 9, 6), PowerTypes.CONDUIT_BLOCK);
        harness.placeBlock(new BlockCell(2, 10, 6), PowerTypes.CONDUIT_BLOCK);
        harness.placeBlock(new BlockCell(2, 9, 6), PowerTypes.CONDUIT_BLOCK);
    }
}
