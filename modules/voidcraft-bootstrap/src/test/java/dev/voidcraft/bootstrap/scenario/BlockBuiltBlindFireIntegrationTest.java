package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRoles;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The player's report, in process: two ships built block by block — no scenario, no fixture, no
 * claim of any kind — one with a beam mount, power and a Tactical console, the other in front of it
 * with a powered shield or none; nothing designated and nothing locked. A blind Fire press through
 * the real station pipeline must strike the other ship's shield where the beam meets it, drain the
 * face by what it absorbed, collapse it with enough shots, then damage the hull behind it; and the
 * seat must be told each of those, from authoritative state, by ADR-0067's fire-result ledger.
 *
 * <p>It also pins the root cause the live report came from: under Issue #23's original policy an
 * unclaimed player-built ship could not be damaged at all, and nothing said so. That policy is still
 * selectable, and a shot under it is now answered {@code NOT_AUTHORISED}.
 */
class BlockBuiltBlindFireIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f1e5");
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final BlockCell BEAM = new BlockCell(0, 1, 3);
    private static final BlockCell EMITTER = new BlockCell(0, 3, -3);

    private int plates;
    private long sequence;

    @Test
    void aBlindShotDrainsAChargedFaceCollapsesItThenDamagesTheHullBehind() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey attacker = attacker(harness, BlockFacing.SOUTH);
        ShipKey defender = defender(harness, true);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> faceCharged(read, defender) && beamReady(read, attacker));
        assertTrue(faceCharged(read, defender), "the defender's aft face charges: " + read.shieldSummary(defender));
        assertTrue(beamReady(read, attacker), "the attacker's beam charges");
        SessionKey seat = seatAtTactical(harness, attacker);
        int blocksBefore = solidBlocks(harness, defender);

        // One blind shot: nothing designated, nothing locked.
        double chargeBefore = aft(read, defender).charge();
        FireResult first = fire(harness, read, attacker, seat);
        assertEquals(FireOutcome.HIT_SHIELD, first.outcome(), "the seat is told the shield was struck: " + first);
        assertEquals(Optional.of(ShieldRegion.AFT), first.face(), first.toString());
        assertTrue(first.absorbed() > 0, first.toString());
        assertEquals(FireTargetRelation.UNIDENTIFIED, first.relation(),
                "no sensors, no designation: the struck ship is named by no contact");
        double drained = chargeBefore - aft(read, defender).charge();
        assertTrue(drained >= first.absorbed() - 10.0,
                "the face lost what the seat was told it absorbed (" + first.absorbed() + "), less a few ticks'"
                        + " recharge: it lost " + drained);
        assertEquals(blocksBefore, solidBlocks(harness, defender), "the face held, so the hull is untouched");

        // Keep firing: the face collapses, and the shots after that reach the hull.
        boolean collapsed = false;
        FireResult hull = null;
        for (int shot = 0; shot < 40 && hull == null; shot++) {
            FireResult result = fire(harness, read, attacker, seat);
            collapsed |= result.faceCollapsed() || aft(read, defender).collapsed();
            if (result.outcome() == FireOutcome.HIT_HULL) {
                hull = result;
            } else {
                assertEquals(FireOutcome.HIT_SHIELD, result.outcome(), result.toString());
            }
        }
        assertTrue(collapsed, "the face collapsed: " + read.shieldSummary(defender));
        assertTrue(hull != null, "a shot after the collapse reached the hull");
        assertTrue(hull.blocksDamaged() + hull.blocksDestroyed() + hull.componentsHit() > 0, hull.toString());
        harness.runUntil(null, 2, () -> false);
        assertTrue(solidBlocks(harness, defender) < blocksBefore || hull.blocksDestroyed() == 0,
                "a destroyed block is gone from the defender");
    }

    @Test
    void aBrokenEmittersFieldHoldsWhileItDecaysAndThenTheShotsReachTheHull() {
        // Live, the first shot after the defender's emitter block was broken was answered HIT SHIELD.
        // That is ADR-0021 D2: a face that loses its last emitter keeps a residual field that decays,
        // and the seat is told truthfully what it struck while it lasts.
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey attacker = attacker(harness, BlockFacing.SOUTH);
        ShipKey defender = defender(harness, true);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> faceCharged(read, defender) && beamReady(read, attacker));
        SessionKey seat = seatAtTactical(harness, attacker);

        BlockCell centre = centreOf(harness, defender);
        harness.world.authorBlockChange(defender, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(
                centre.offset(EMITTER.x(), EMITTER.y(), EMITTER.z())));
        harness.runUntil(null, 2, () -> false);
        assertTrue(aft(read, defender).emitters().isEmpty(), "the broken emitter left its face: "
                + read.shieldSummary(defender));
        double residual = aft(read, defender).charge();
        assertTrue(residual > 0.0, "the field does not vanish the tick its emitter does");
        FireResult held = fire(harness, read, attacker, seat);
        assertEquals(FireOutcome.HIT_SHIELD, held.outcome(), "the residual field still holds: " + held);

        harness.runUntil(null, 2_400, () -> aft(read, defender).charge() <= 0.0);
        assertEquals(0.0, aft(read, defender).charge(), "with nothing projecting it, the field decays away");
        // The wait outlasted the idle seat; the gunner sits back down.
        FireResult result = fire(harness, read, attacker, seatAtTactical(harness, attacker, 2));
        assertEquals(FireOutcome.HIT_HULL, result.outcome(), "and then the shots reach the hull: " + result);
        assertEquals(Optional.empty(), result.face(), result.toString());
    }

    @Test
    void aBlindShotAtAnUnshieldedShipDamagesItsHullDirectly() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey attacker = attacker(harness, BlockFacing.SOUTH);
        ShipKey defender = defender(harness, false);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> beamReady(read, attacker));
        SessionKey seat = seatAtTactical(harness, attacker);
        FireResult result = fire(harness, read, attacker, seat);
        assertEquals(FireOutcome.HIT_HULL, result.outcome(), result.toString());
        assertEquals(Optional.empty(), result.face(), "no shield stood in the way: " + result);
        assertTrue(result.blocksDamaged() + result.blocksDestroyed() > 0, result.toString());
    }

    @Test
    void underTheProtectedPolicyTheShotIsAnsweredNotAuthorisedAndChangesNothing() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.PROTECTED);
        ShipKey attacker = attacker(harness, BlockFacing.SOUTH);
        ShipKey defender = defender(harness, true);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> faceCharged(read, defender) && beamReady(read, attacker));
        SessionKey seat = seatAtTactical(harness, attacker);
        double chargeBefore = aft(read, defender).charge();
        int blocksBefore = solidBlocks(harness, defender);
        FireResult result = fire(harness, read, attacker, seat);
        assertEquals(FireOutcome.NOT_AUTHORISED, result.outcome(),
                "the shot struck a ship nobody may damage, and the seat is told so: " + result);
        assertTrue(aft(read, defender).charge() >= chargeBefore - 1e-6, "no shield impact was committed");
        assertEquals(blocksBefore, solidBlocks(harness, defender));
    }

    @Test
    void aMountFacingIntoItsOwnShipIsToldItHitItsOwnHull() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey attacker = attacker(harness, BlockFacing.NORTH);
        defender(harness, false);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> beamReady(read, attacker));
        SessionKey seat = seatAtTactical(harness, attacker);
        FireResult result = fire(harness, read, attacker, seat);
        assertEquals(FireOutcome.HIT_OWN_HULL, result.outcome(),
                "the beam faces back over her own conduit run and console: " + result);
        assertEquals(FireTargetRelation.NONE, result.relation());
    }

    @Test
    void aMountFacingAwayMissesAndSaysWhichWayItFaces() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey attacker = attacker(harness, BlockFacing.EAST);
        defender(harness, false);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 1_200, () -> beamReady(read, attacker));
        SessionKey seat = seatAtTactical(harness, attacker);
        FireResult result = fire(harness, read, attacker, seat);
        assertEquals(FireOutcome.MISS, result.outcome(), result.toString());
        assertEquals(Optional.of(ShieldRegion.PORT), result.mountFacing(),
                "the mount faces her port side (+X, ADR-0062), not her bow");
        assertEquals(128, result.maxRangeMetres());

        // And a second press straight after is refused for the cooldown, by name, with its time.
        press(harness, attacker, seat, TacticalFirePresets.weaponFire(harness.bridgeStatus, attacker, 1));
        FireResult refused = settle(harness, seat);
        assertEquals(FireOutcome.REFUSED, refused.outcome(), refused.toString());
        assertEquals(Optional.of(FireRefusal.COOLDOWN), refused.refusal());
        assertTrue(refused.cooldownSeconds() >= 1, refused.toString());
    }

    @Test
    void aSlotTheShipDoesNotHaveIsRefusedAsNoMountBeforeAnythingIsSubmitted() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey attacker = attacker(harness, BlockFacing.SOUTH);
        harness.runUntil(null, 200, () -> false);
        assertTrue(TacticalFirePresets.weaponFire(harness.bridgeStatus, attacker, 2)
                instanceof TacticalFirePresets.Refused, "W2 does not exist on a one-mount ship");
        assertTrue(TacticalFirePresets.weaponFire(harness.bridgeStatus, attacker, 1)
                instanceof TacticalFirePresets.Submit, "W1 is the mount the readiness report labels W1");
    }

    // ------------------------------------------------------------------------------ building

    /** A stone plate with two generators, a conduit run, a beam mount and a Tactical console. */
    private ShipKey attacker(ScenarioHarness harness, BlockFacing beamFacing) {
        ShipKey ship = plate(harness, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 40.5, 0.5));
        BlockCell centre = centreOf(harness, ship);
        place(harness, ship, centre, new BlockCell(-2, 1, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(2, 1, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
        for (int x = -1; x <= 1; x++) {
            place(harness, ship, centre, new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ship, centre, new BlockCell(0, 1, 1), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(0, 1, 2), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, BEAM, WeaponTypes.BEAM_MOUNT_BLOCK, beamFacing);
        place(harness, ship, centre, new BlockCell(0, 1, -2), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        return ship;
    }

    /**
     * A stone block 40 m off the attacker's bow, its face toward her the {@code -Z} one, with an
     * emitter on that face fed from two generators on its roof — or no emitter at all.
     */
    private ShipKey defender(ScenarioHarness harness, boolean shielded) {
        ShipKey ship = plate(harness, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 40.5, 40.5));
        BlockCell centre = centreOf(harness, ship);
        for (int x = -3; x <= 3; x++) {
            for (int y = 1; y <= 5; y++) {
                for (int z = -2; z <= 3; z++) {
                    place(harness, ship, centre, new BlockCell(x, y, z), STONE, BlockFacing.NORTH);
                }
            }
        }
        if (shielded) {
            place(harness, ship, centre, new BlockCell(-3, 6, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
            place(harness, ship, centre, new BlockCell(3, 6, 0), PowerTypes.GENERATOR_BLOCK, BlockFacing.NORTH);
            for (int x = -2; x <= 2; x++) {
                place(harness, ship, centre, new BlockCell(x, 6, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            }
            for (int z = -3; z <= -1; z++) {
                place(harness, ship, centre, new BlockCell(0, 6, z), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            }
            place(harness, ship, centre, new BlockCell(0, 5, -3), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            place(harness, ship, centre, new BlockCell(0, 4, -3), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            place(harness, ship, centre, EMITTER, ShieldEmitterTypes.EMITTER_BLOCK, BlockFacing.NORTH);
        }
        return ship;
    }

    /** A 7 x 7 stone plate, as the engine's assembler leaves one: its own far model region, unclaimed. */
    private ShipKey plate(ScenarioHarness harness, WorldPoint at) {
        plates++;
        BlockCell centre = new BlockCell(4_096 * plates, 128, 4_096 * plates);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), at, Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63));
        ShipKey ship = harness.world.addShip(frame, new MassProperties(49 * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        centres.put(ship, centre);
        return ship;
    }

    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();

    private BlockCell centreOf(ScenarioHarness harness, ShipKey ship) {
        return centres.get(ship);
    }

    private static void place(ScenarioHarness harness, ShipKey ship, BlockCell centre, BlockCell local,
            BlockTypeId type, BlockFacing facing) {
        harness.world.placeOriented(ship, centre.offset(local.x(), local.y(), local.z()), type, facing);
    }

    // ------------------------------------------------------------------------------- firing

    /** A seat in the player's identity at the ship's Tactical console, as a right-click takes one. */
    private static SessionKey seatAtTactical(ScenarioHarness harness, ShipKey ship) {
        return seatAtTactical(harness, ship, 1);
    }

    private static SessionKey seatAtTactical(ScenarioHarness harness, ShipKey ship, int generation) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, StationRoles.TACTICAL).isEmpty());
        var station = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
        SessionKey session = new SessionKey(7_331L, generation);
        harness.stationGateway.openSession(session, ActorKeys.fromUuid(PLAYER), harness.world.handleOf(ship),
                station.id(), StationAccessMode.SERVER, harness.tick()).orElseThrow();
        harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        return session;
    }

    private FireResult fire(ScenarioHarness harness, ScenarioReadouts read, ShipKey ship, SessionKey seat) {
        ComponentKey beam = read.components(ship, WeaponTypes.BEAM_MOUNT).get(0).key();
        harness.runUntil(null, 400, () -> read.weaponReady(ship, beam));
        press(harness, ship, seat, TacticalFirePresets.weaponFire(harness.bridgeStatus, ship, 1));
        return settle(harness, seat);
    }

    private void press(ScenarioHarness harness, ShipKey ship, SessionKey seat, TacticalFirePresets.Press press) {
        TacticalFirePresets.Submit submit = (TacticalFirePresets.Submit) press;
        var station = harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, submit.kind(),
                harness.world.handleOf(ship), station.id(), submit.target(), submit.payload()), harness.tick());
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
    }

    /** Steps until this press's result is final, and returns it. */
    private FireResult settle(ScenarioHarness harness, SessionKey seat) {
        long pressed = sequence;
        harness.runUntil(null, 60, () -> latest(harness, seat)
                .filter(result -> result.sequence() == pressed && !result.outcome().interim())
                .isPresent());
        FireResult result = latest(harness, seat).orElseThrow();
        assertEquals(pressed, result.sequence(), "the result answers this press: " + result);
        assertFalse(result.outcome().interim(), result.toString());
        return result;
    }

    private static Optional<FireResult> latest(ScenarioHarness harness, SessionKey seat) {
        List<FireResult> results = harness.fireResults.resultsOf(seat);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(results.size() - 1));
    }

    // ------------------------------------------------------------------------------ reading

    private static boolean beamReady(ScenarioReadouts read, ShipKey ship) {
        return !read.components(ship, WeaponTypes.BEAM_MOUNT).isEmpty()
                && read.weaponReady(ship, read.components(ship, WeaponTypes.BEAM_MOUNT).get(0).key());
    }

    private static boolean faceCharged(ScenarioReadouts read, ShipKey ship) {
        return read.region(ship, ShieldRegion.AFT)
                .map(state -> !state.emitters().isEmpty() && state.charge() >= 0.99 * state.capacity()
                        && state.capacity() > 0)
                .orElse(false);
    }

    private static ShieldRegionState aft(ScenarioReadouts read, ShipKey ship) {
        return read.region(ship, ShieldRegion.AFT).orElseThrow();
    }

    private static int solidBlocks(ScenarioHarness harness, ShipKey ship) {
        var extent = harness.world.blocks().extentOf(harness.world.handleOf(ship)).orElseThrow();
        int solid = 0;
        for (var sample : harness.world.blocks().sampleRegion(harness.world.handleOf(ship), extent).orElseThrow()) {
            if (sample.solid()) {
                solid++;
            }
        }
        return solid;
    }
}
