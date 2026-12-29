package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario sandbox} in-process: the Endeavour is built from blocks, every console on her
 * bridge binds to her and is free, her systems come up, a player boards her through the airlock the
 * keeper cycles, and each console key acts on her through the production station pipeline.
 */
class SandboxScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a061");

    @Test
    void theEndeavourIsBuiltFreeOfCrewAndEveryConsoleActsOnHer() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "Endeavour built:", "setup engineer stood down",
                "Board through the starboard airlock", "Bridge, forward: main viewscreen");
        assertFalse(stage.observerGuarded(PLAYER), "a sandbox leaves the player's hands free");

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        ScenarioShip drone = ctx.ship(SandboxScenario.DRONE);
        // The spawn step fit this ship's discovered bay. Repeating it after supply is withdrawn grants nothing.
        var firstFleet = harness.drones.snapshot(endeavour.key()).orElseThrow();
        assertEquals(1, firstFleet.drones().size());
        var home = firstFleet.bays().get(0).site();
        assertEquals(dev.voidcraft.model.drone.DroneBayDesign.ENDEAVOUR, home.design());
        assertEquals(endeavour.local(new dev.voidcraft.model.space.BlockCell(5, 2, -13)), home.dock());
        assertTrue(home.powerConsumer().isPresent());
        assertFalse(harness.drones.fitted(drone.key()));
        var plating = new dev.voidcraft.model.block.BlockTypeId("voidcraft", "hull_plating");
        assertEquals(96, harness.droneCargo.count(endeavour.key(), plating));
        assertEquals(12, harness.droneCargo.withdraw(endeavour.key(), plating, 12));
        harness.drones.install(firstFleet);
        assertTrue(ctx.systems().droneFitter().commission(endeavour,
                endeavour.handle(ctx.systems().directory()).orElseThrow(), PresetDroneBays.ENDEAVOUR));
        assertEquals(84, harness.droneCargo.count(endeavour.key(), plating));
        assertEquals(firstFleet.drones(), harness.drones.snapshot(endeavour.key()).orElseThrow().drones());
        assertTrue(ctx.crew().seats().isEmpty(), "nobody is aboard once setup is done: " + ctx.crew().seats());
        for (StationRole role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN)) {
            assertFalse(ctx.systems().stations().stationsOf(endeavour.key(), role).isEmpty(), role + " bound");
        }
        assertEquals(2, ctx.systems().stations().stationsOf(endeavour.key(), StationRoles.ENGINEERING).size(),
                "one Engineering console on the bridge and one by the warp core");
        // ADR-0136 (the Lumen computer fit-out): her core in engineering is fed and her Computer Station on the
        // bridge is bound, so her computer is OPERATIONAL; the drone nobody crews carries neither. Fed once her plant
        // has settled: her cores start over their caps, and for about a second and a half after they reach them her
        // other loads' start-up takes what the computer would have had (seen 2026-12-28, once her engineer's step
        // waited for the caps to take hold; before, this was read in the surplus of the ramp).
        harness.runUntil(manager, 200, () -> harness.computers.statusOf(endeavour.key()).availability()
                == dev.voidcraft.model.computer.ComputerAvailability.OPERATIONAL);
        ShipComputerFit.assertFitted(harness, endeavour.key(), "the Endeavour", 1, 1);
        ShipComputerFit.assertNone(harness, drone.key(), "the target drone");
        read.reactors(endeavour.key()).values().forEach(status -> {
            assertEquals(SandboxScenario.CORE_CAP_WATTS, status.state().targetWatts());
            assertEquals(ReactorMode.RUNNING, status.state().mode());
        });

        // Her field comes up to full on every face, and every hull camera is fed. Both failed live with
        // two warp cores: the launcher and point defense took all 900 W.
        harness.runUntil(manager, 1_200, () -> allFacesUp(read, endeavour));
        assertTrue(allFacesUp(read, endeavour), read.shieldSummary(endeavour.key()));
        List<dev.voidcraft.model.component.ComponentRecord> cameras = read.components(endeavour.key(),
                dev.voidcraft.domain.viewscreen.HullCameraTypes.HULL_CAMERA);
        assertEquals(EndeavourHull.CAMERAS.size(), cameras.size(), "one camera on each face");
        for (dev.voidcraft.model.component.ComponentRecord camera : cameras) {
            assertTrue(read.served(endeavour.key(), camera.key()) > 0,
                    "the hull camera at " + camera.placement().cell() + " is powered");
        }
        // Issue #716: her dorsal LIGHT flak cannon is discovered off its block, fed off the dorsal trunk,
        // and charges to ready alongside everything else she runs, without starving her field.
        List<dev.voidcraft.model.component.ComponentRecord> flak = read.components(endeavour.key(),
                WeaponTypes.FLAK_MOUNT);
        assertEquals(1, flak.size(), "one flak cannon");
        assertEquals(dev.voidcraft.model.component.ComponentGrade.LIGHT, flak.get(0).grade());
        harness.runUntil(manager, 400, () -> read.weaponReady(endeavour.key(), flak.get(0).key()));
        assertTrue(read.weaponReady(endeavour.key(), flak.get(0).key()),
                "the flak cannon charges: " + read.weaponState(endeavour.key(), flak.get(0).key()));
        assertTrue(allFacesUp(read, endeavour), "her field stays up with the flak cannon charged: "
                + read.shieldSummary(endeavour.key()));

        // ADR-0078: so every one of the viewer's six buttons has a live picture behind it.
        dev.voidcraft.model.viewscreen.ViewerStatus viewer = harness.bridgeStatus.viewerStatus(endeavour.key());
        for (dev.voidcraft.model.viewscreen.ViewerSector sector : dev.voidcraft.model.viewscreen.ViewerSector
                .values()) {
            assertEquals(dev.voidcraft.model.viewscreen.ViewerSectorState.LIVE, viewer.state(sector),
                    sector + ": " + viewer);
        }
        assertEquals(dev.voidcraft.model.viewscreen.ViewerView.FWD, viewer.view(), "she shows ahead by default");

        // The player boards: walking up to the outer door cycles the lock to let them in...
        stage.walk(PLAYER, world(read, endeavour, new ModelPoint(-9.5, 1.0, 4.5)));
        harness.runUntil(manager, 1_200, () -> unlockedTo(read, ctx, endeavour, AirlockSide.EXTERIOR));
        assertTrue(unlockedTo(read, ctx, endeavour, AirlockSide.EXTERIOR),
                "the lock opened to the outside: " + lock(ctx, endeavour) + "\n" + String.join("\n",
                        stage.announcements()));
        // ...and stepping into the lock cycles it through to the ship.
        stage.walk(PLAYER, world(read, endeavour, new ModelPoint(-5.5, 2.0, 4.5)));
        harness.runUntil(manager, 1_600, () -> unlockedTo(read, ctx, endeavour, AirlockSide.INTERIOR));
        assertTrue(unlockedTo(read, ctx, endeavour, AirlockSide.INTERIOR),
                "the lock opened to the ship: " + lock(ctx, endeavour));
        DogfightScenarioIntegrationTest.assertBeats(stage, "Airlock: cycling to the exterior for you",
                "Airlock: cycling to the interior for you");

        // Every console is free: each one's lease can be taken, as a player's right-click takes it.
        CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
        // Tactical is taken as the player's own console takes it: a session in the player's identity,
        // which is the identity the sandbox's damage claims name. A shot from any other identity is
        // refused by the claims, shield impact included.
        dev.voidcraft.model.station.SessionKey tactical = playerAtTactical(harness, ctx, endeavour);
        ctx.crew().seat("player at Engineering", endeavour, StationRoles.ENGINEERING, true);
        ctx.crew().seat("player at Science", endeavour, StationRoles.SCIENCE, true);
        ctx.crew().seat("player at Captain", endeavour, StationRoles.CAPTAIN, true);
        ctx.crew().seat("player at Damage Control", endeavour, StationRoles.DAMAGE_CONTROL, true);
        CrewSeat viewerSeat = ctx.crew().seat("player at the viewer", endeavour, StationRoles.VIEWSCREEN, true);
        ctx.crew().seat("player at the Computer Station", endeavour, StationRoles.COMPUTER, true);

        // The viewer console's AFT button, pressed by its lease holder, turns every screen aboard to the
        // stern camera through the station pipeline (ADR-0078 D3).
        var viewerAck = harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(
                viewerSeat.session(), 1L, dev.voidcraft.model.station.StationCommandKinds.VIEWSCREEN_REQUEST_VIEW,
                endeavour.handle(ctx.systems().directory()).orElseThrow(), viewerSeat.station().id(),
                dev.voidcraft.model.station.CommandTarget.NONE,
                new dev.voidcraft.model.station.CommandPayload.ViewerRequestPayload(
                        dev.voidcraft.model.viewscreen.ViewerRequest.SHOW_AFT)), ctx.now());
        assertEquals(dev.voidcraft.model.station.CommandStatus.ACCEPTED, viewerAck.status(), viewerAck.toString());
        harness.runUntil(manager, 5, () -> harness.bridgeStatus.viewerStatus(endeavour.key()).chosen());
        dev.voidcraft.model.viewscreen.ViewerStatus aft = harness.bridgeStatus.viewerStatus(endeavour.key());
        assertEquals(dev.voidcraft.model.viewscreen.ViewerView.AFT, aft.view(), aft.toString());
        assertTrue(aft.chosen(), aft.toString());
        assertEquals(dev.voidcraft.model.viewscreen.ViewscreenSignalState.LIVE, aft.signal(), aft.toString());

        // Tactical fires the nose turret, and the drone's shield takes it. First, while she still lies
        // where she was built: her turret is fixed along her bow, so once she has flown anywhere the
        // drone is only on its line if her pilot puts it there. LIGHT phaser banks mean W1 may not be
        // the nose beam (slots are by component key); fire the beam's own slot.
        ComponentKey beam = read.components(endeavour.key(), WeaponTypes.BEAM_MOUNT).get(0).key();
        int beamSlot = ArmamentSlots.slotOf(ctx.systems().registry(), endeavour.key(), FireMount.WEAPON, beam);
        assertTrue(beamSlot > 0, "the nose beam is a numbered weapon slot");
        harness.runUntil(manager, 400, () -> read.weaponReady(endeavour.key(), beam));
        int hitsBefore = read.shieldTally(drone.key()).hits();
        fireWeaponSlot(harness, ctx, endeavour, tactical, beamSlot);
        harness.runUntil(manager, 20, () -> read.shieldTally(drone.key()).hits() > hitsBefore);
        assertTrue(read.shieldTally(drone.key()).hits() > hitsBefore,
                "the Endeavour's beam reached the drone's shield: " + read.shieldSummary(drone.key()) + "; mount "
                        + read.weaponState(endeavour.key(), beam) + "; "
                        + read.frame(endeavour).flatMap(endeavour::driftSinceFitted).orElse("?") + "; "
                        + read.frame(drone).flatMap(drone::driftSinceFitted).orElse("?") + "; muzzle "
                        + read.world(endeavour, endeavour.local(EndeavourHull.BEAM)) + " drone face "
                        + read.world(drone, drone.local(new dev.voidcraft.model.space.BlockCell(0, 3, -3))));
        assertEquals(ShieldRegion.AFT, read.shieldTally(drone.key()).last().orElseThrow().region(),
                "the drone's face toward her is its aft face");
        // ADR-0067: the seat that pressed Fire is told, from the committed damage plan, what its shot
        // did: the drone's shield took it on the face toward her.
        harness.runUntil(manager, 5, () -> latestResult(harness, tactical)
                .filter(result -> !result.outcome().interim()).isPresent());
        dev.voidcraft.model.firecontrol.FireResult shot = latestResult(harness, tactical).orElseThrow();
        assertEquals(1L, shot.sequence(), "the result answers the press: " + shot);
        assertEquals(dev.voidcraft.model.firecontrol.FireOutcome.HIT_SHIELD, shot.outcome(), shot.toString());
        assertEquals(Optional.of(ShieldRegion.AFT), shot.face(), shot.toString());
        assertTrue(shot.absorbed() > 0, shot.toString());

        // Designated, the same shot is named as a hit on the designated contact, by the seat's own token.
        harness.runUntil(manager, 200, () -> harness.bridgeStatus
                .nextDesignationToken(tactical, endeavour.key(), StationRoles.TACTICAL).isPresent());
        Optional<Long> token =
                harness.bridgeStatus.nextDesignationToken(tactical, endeavour.key(), StationRoles.TACTICAL);
        assertTrue(token.isPresent(), "her Tactical seat holds a contact on the drone to designate");
        submit(harness, ctx, endeavour, tactical, 2L, dev.voidcraft.model.station.StationCommandKinds.TARGETING_SELECT,
                dev.voidcraft.model.station.CommandTarget.NONE,
                new dev.voidcraft.model.station.CommandPayload.TargetSelectionPayload(
                        token.orElseThrow(), java.util.OptionalInt.empty()));
        harness.runUntil(manager, 400, () -> read.weaponReady(endeavour.key(), beam));
        var press = (dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.Submit)
                dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.weaponFire(ctx.systems().bridge(),
                        endeavour.key(), beamSlot);
        submit(harness, ctx, endeavour, tactical, 3L, press.kind(), press.target(), press.payload());
        harness.runUntil(manager, 10, () -> latestResult(harness, tactical)
                .filter(result -> result.sequence() == 3L && !result.outcome().interim()).isPresent());
        dev.voidcraft.model.firecontrol.FireResult designated = latestResult(harness, tactical).orElseThrow();
        assertEquals(3L, designated.sequence(), designated.toString());
        assertEquals(dev.voidcraft.model.firecontrol.FireTargetRelation.DESIGNATED, designated.relation(),
                "the struck drone is the designated contact: " + designated);
        assertEquals(Optional.of(new dev.voidcraft.model.sensor.ContactToken(token.orElseThrow())),
                designated.contact(), "named by the same token the seat designated");

        // Helm flies her.
        WorldPoint before = read.frame(endeavour).orElseThrow().worldAnchor();
        ctx.crew().helm(helm, HelmManeuvers.FORWARD);
        harness.runUntil(manager, 80, () -> false);
        ctx.crew().helm(helm, HelmManeuvers.ALL_STOP);
        harness.runUntil(manager, 60, () -> false);
        double moved = CombatSteps.distance(before, read.frame(endeavour).orElseThrow().worldAnchor());
        assertTrue(moved > 1.0, "Helm Forward moved her " + moved + " m");

        // Replacing the physical feed gives it a new component identity. Only this cradle adopts the new feed.
        var feedCell = home.feedCell().orElseThrow();
        harness.world.authorBlockChange(endeavour.key(),
                new dev.voidcraft.model.block.BlockMutation.RemoveBlock(feedCell));
        harness.runUntil(manager, 20, () -> harness.registry.get(home.powerConsumer().orElseThrow()).value().isEmpty());
        harness.world.authorBlockChange(endeavour.key(), new dev.voidcraft.model.block.BlockMutation.SetBlock(
                feedCell, PresetDroneBays.FEED));
        harness.runUntil(manager, 20, () -> !harness.drones.snapshot(endeavour.key()).orElseThrow().bays().get(0)
                .site().powerConsumer().equals(home.powerConsumer()));
        var replacement = harness.drones.snapshot(endeavour.key()).orElseThrow().bays().get(0).site().powerConsumer();
        assertTrue(replacement.isPresent() && !replacement.equals(home.powerConsumer()));
        var replacementFeed = harness.registry.get(replacement.orElseThrow()).value().orElseThrow();
        assertEquals(feedCell, replacementFeed.placement().cell());

        manager.stop();
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertEquals(0, stage.padsStanding(), "pads");
        assertEquals(0, stage.liveShips(), "ships");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        assertEquals(0, harness.protection.scoped().size(), "scoped damage claims");
        assertEquals(0, harness.scenarioDamage.size(), "damage watches");
        assertFalse(harness.stationGateway.sessionInContext(helm.session()), "the player's seats are closed");
    }

    private static dev.voidcraft.model.station.SessionKey playerAtTactical(
            ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship) {
        dev.voidcraft.model.station.SessionKey session = new dev.voidcraft.model.station.SessionKey(9_061L, 1);
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        harness.stationGateway.openSession(session, dev.voidcraft.model.actor.ActorKeys.fromUuid(PLAYER),
                ship.handle(ctx.systems().directory()).orElseThrow(), station.id(),
                dev.voidcraft.model.station.StationAccessMode.SERVER, ctx.now()).orElseThrow();
        harness.stationGateway.acquire(session, ctx.now()).orElseThrow();
        return session;
    }

    private static void fireWeaponSlot(ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship,
            dev.voidcraft.model.station.SessionKey session, int slot) {
        var press = (dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.Submit)
                dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.weaponFire(
                        ctx.systems().bridge(), ship.key(), slot);
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(session, 1L,
                press.kind(), ship.handle(ctx.systems().directory()).orElseThrow(), station.id(), press.target(),
                press.payload()), ctx.now());
        assertEquals(dev.voidcraft.model.station.CommandStatus.ACCEPTED, ack.status(), ack.toString());
    }

    private static Optional<dev.voidcraft.model.firecontrol.FireResult> latestResult(
            ScenarioHarness harness, dev.voidcraft.model.station.SessionKey seat) {
        List<dev.voidcraft.model.firecontrol.FireResult> results = harness.fireResults.resultsOf(seat);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(results.size() - 1));
    }

    private static void submit(ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship,
            dev.voidcraft.model.station.SessionKey session, long sequence,
            dev.voidcraft.model.station.StationCommandKind kind, dev.voidcraft.model.station.CommandTarget target,
            dev.voidcraft.model.station.CommandPayload payload) {
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(session, sequence,
                kind, ship.handle(ctx.systems().directory()).orElseThrow(), station.id(), target, payload), ctx.now());
        assertEquals(dev.voidcraft.model.station.CommandStatus.ACCEPTED, ack.status(), ack.toString());
    }

    private static boolean allFacesUp(ScenarioReadouts read, ScenarioShip ship) {
        return read.shields(ship.key()).map(bank -> {
            int up = 0;
            for (ShieldRegionState state : bank.regions().values()) {
                if (!state.emitters().isEmpty() && !state.collapsed() && state.charge() >= 0.99 * state.capacity()) {
                    up++;
                }
            }
            return up == ShieldRegion.values().length;
        }).orElse(false);
    }

    private static WorldPoint world(ScenarioReadouts read, ScenarioShip ship, ModelPoint blueprint) {
        return read.frame(ship).orElseThrow().toWorld(new ModelPoint(ship.hullOrigin().x() + blueprint.x(),
                ship.hullOrigin().y() + blueprint.y(), ship.hullOrigin().z() + blueprint.z()));
    }

    private static Optional<AirlockStatus> lock(ScenarioContext ctx, ScenarioShip ship) {
        return ctx.systems().airlocks().last(ship.key()).flatMap(view -> view.airlocks().stream().findFirst());
    }

    private static boolean unlockedTo(ScenarioReadouts read, ScenarioContext ctx, ScenarioShip ship,
            AirlockSide side) {
        return lock(ctx, ship).map(status -> status.phase() == AirlockPhase.UNLOCKED && status.target() == side)
                .orElse(false);
    }
}
