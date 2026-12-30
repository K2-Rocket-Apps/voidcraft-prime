package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Seat;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.bridge.TacticalFleetAccess;
import dev.voidcraft.bootstrap.devcommand.DevTargeting;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TacticalPlaytestScenarioTest {
    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void fiveContactFormationHasNoDecoyLauncherAndARealObserver() {
        var player = UUID.fromString("00000000-0000-0000-0000-00000000f1ee");
        var crew = UUID.fromString("00000000-0000-0000-0000-00000000f1ef");
        var harness = new ScenarioHarness();
        var stage = new FakeScenarioStage(harness.world);
        var manager = new ScenarioManager(ScenarioCatalog.builtIn(), harness.systems, stage);
        harness.step(null);
        manager.start("tactical-range", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(player),
                OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        String property = "voidcraft.scenario.tactical.escort";
        String previous = System.setProperty(property, crew.toString());
        try {
            harness.runUntil(manager, 10_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED
                    || run.lifecycle().ended());
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));
        ScenarioContext ctx = run.context();
        var read = new ScenarioReadouts(ctx.systems());
        assertEquals(6, ctx.ships().size());
        assertTrue(read.components(ctx.ship("Capital").key(), EwarTypes.DECOY_LAUNCHER).isEmpty());
        var own = ctx.ship(FleetScenario.ENDEAVOUR);
        assertEquals(2, read.components(own.key(), WeaponTypes.PHASER_ARRAY).size());
        for (int x : new int[] {-8, 8}) {
            var location = own.hullOrigin().offset(x, 4, 2);
            assertTrue(read.componentAt(own.key(), WeaponTypes.PHASER_ARRAY, location).isPresent(),
                    "range phaser missing from Endeavour side mount " + x);
        }
        var gunship = ctx.ship(FleetScenario.name(0));
        var gunshipAt = read.world(gunship, gunship.plateCentre()).orElseThrow();
        var ownAt = read.world(own, own.plateCentre()).orElseThrow();
        var horizon = ctx.ship("Capital");
        var broadside = read.world(horizon, horizon.plateCentre()).orElseThrow();
        assertTrue(broadside.x() < ownAt.x() - 600 && broadside.distanceTo(ownAt) < 760,
                "Horizon must occupy the outer contact lane to starboard");
        assertEquals(8, read.components(horizon.key(), WeaponTypes.PHASER_ARRAY).size());
        var boat = ctx.ship(FleetScenario.name(1));
        assertTrue(read.world(boat, boat.plateCentre()).orElseThrow().z() < ownAt.z() - 90,
                "the aft quarter must be covered without crossing the main gun lane");
        assertTrue(gunshipAt.x() > ownAt.x() + 50, "the gunship must leave the scan and firing lanes open");
        assertEquals(1, read.components(own.key(), SensorTypes.STRUCTURAL_SCANNER).size());
        assertTrue(!ctx.systems().sides().sameSide(own.key(), ctx.ship(SandboxScenario.STRAKE).key()));
        var escort = ctx.ship("Escort");
        assertEquals(Optional.of(escort.key()), harness.sides.crewShipOf(ActorKeys.fromUuid(crew)));
        assertEquals(Optional.of(own.key()), harness.sides.crewShipOf(ActorKeys.fromUuid(player)));
        var lead = board(harness, run, own, player, 9_072);
        var wing = board(harness, run, escort, crew, 9_073);
        var access = new TacticalFleetAccess(harness.knowledge, harness.iff, harness.sides, harness.bridgeStatus,
                ctx::now, (ship, id) -> false, Object::toString);
        var strake = ctx.ship(SandboxScenario.STRAKE).key();
        harness.runUntil(manager, 120, () -> access.token(lead, wing.ship()) > 0
                && access.token(wing, lead.ship()) > 0 && access.token(wing, strake) > 0
                && access.token(lead, strake) > 0);
        assertTrue(access.commands(lead, player) && access.commands(wing, crew));
        assertTrue(!access.commands(wing, player));
        assertTrue(access.friendly(lead, wing));
        assertTrue(access.token(lead, wing.ship()) > 0, "flagship lost the escort");
        assertTrue(access.token(lead, horizon.key()) > 0, "the outer ship must be a real sensor contact");
        assertTrue(access.token(lead, boat.key()) > 0, "the stern contact must stay on sensors");
        assertTrue(access.token(wing, lead.ship()) > 0, "escort cannot see the flagship");
        assertEquals(Optional.of(strake), access.hostile(lead, access.token(lead, strake)));
        assertEquals(Optional.of(strake), access.hostile(wing, access.token(wing, strake)));
        var blade = ctx.ship(SandboxScenario.STRAKE);
        var station = ctx.systems().stations().stationsOf(own.key(), StationRoles.TACTICAL).get(0);
        var handle = own.handle(ctx.systems().directory()).orElseThrow();
        long token = access.token(lead, strake);
        var select = new CommandEnvelope(lead.session(), 1L, StationCommandKinds.TARGETING_SELECT, handle,
                station.id(), CommandTarget.NONE,
                new CommandPayload.TargetSelectionPayload(token, OptionalInt.empty()));
        assertEquals(CommandStatus.ACCEPTED, harness.stationGateway.submit(select, ctx.now()).status());
        var id = new ObserverId(lead.session().session());
        var plot = harness.knowledge.knowledgeOf(id).orElseThrow();
        assertTrue(harness.runUntil(manager, 900, () -> plot.of(strake)
                .map(record -> record.tier() == ScanTier.DEEP).orElse(false)) < 900);
        assertTrue(plot.of(strake).orElseThrow().believed().stream()
                .anyMatch(field -> field.field() == dev.voidcraft.model.sensor.KnowledgeField.SHIELD_ASPECT));
        var power = new CommandPayload.TargetSelectionPayload(token, new AimSpec.Salvo(TargetGroup.POWER.bit()));
        var order = new CommandEnvelope(lead.session(), 2L, StationCommandKinds.TARGETING_SELECT, handle,
                station.id(), CommandTarget.NONE, power);
        assertEquals(CommandStatus.ACCEPTED, harness.stationGateway.submit(order, ctx.now()).status());
        harness.runUntil(manager, 10, () -> false);
        var held = harness.targetDesignations.of(id).orElseThrow();
        var solution = harness.targetSolutions.solve(plot.context(), held, ctx.now()).solution().orElseThrow();
        assertTrue(solution.subsystem().isPresent());
        for (var mount : read.components(own.key(), WeaponTypes.PHASER_ARRAY)) {
            assertTrue(read.weaponReady(own.key(), mount.key()), "both arrays need powered branches");
            var weapon = (dev.voidcraft.model.weapon.WeaponExtension) mount.extension().orElseThrow();
            var tuning = dev.voidcraft.model.weapon.WeaponTuning.forKind(weapon.kind(), mount.grade());
            assertTrue(tuning.maxRangeCells() >= 360, "both arrays must reach the range target");
        }
        manager.startStaged("tactical-range");
        var start = read.world(blade, blade.plateCentre()).orElseThrow();
        assertEquals(0, read.shieldTally(strake).hits());
        var fire = TacticalBankButtons.pressFor(TacticalBankButtons.FIRE_ALL_BEARING, own.key()).orElseThrow();
        var press = new CommandEnvelope(lead.session(), 3L, fire.kind(), handle, station.id(),
                fire.target(), fire.payload());
        assertEquals(CommandStatus.ACCEPTED, harness.stationGateway.submit(press, ctx.now()).status());
        assertTrue(harness.runUntil(manager, 12, () -> read.components(own.key(), WeaponTypes.PHASER_ARRAY)
                .stream().noneMatch(mount -> read.weaponReady(own.key(), mount.key()))) < 12,
                "the first volley should discharge both forward arrays");
        assertTrue(harness.runUntil(manager, 240, () -> read.shieldTally(strake).hits() > 0
                && read.world(blade, blade.plateCentre()).orElseThrow().distanceTo(start) > 1) < 240,
                "Strake's pilot did not manoeuvre after the shield took fire");
        manager.stop();
        assertTrue(harness.sides.crewShipOf(ActorKeys.fromUuid(crew)).isEmpty());
    }

    private static Seat board(ScenarioHarness harness, ScenarioRun run, ScenarioShip ship, UUID player, long id) {
        var ctx = run.context();
        var session = new SessionKey(id, 1);
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        harness.stationGateway.openSession(session, ActorKeys.fromUuid(player),
                ship.handle(ctx.systems().directory()).orElseThrow(), station.id(), StationAccessMode.SERVER,
                ctx.now()).orElseThrow();
        harness.stationGateway.acquire(session, ctx.now()).orElseThrow();
        run.monitor(step -> harness.stationGateway.touch(session, step.context().now()));
        return new Seat(ship.key(), session);
    }

    @Test
    void firstContactEarnsDeepFromThePlayersOwnTacticalSeat() {
        var player = UUID.fromString("00000000-0000-0000-0000-00000000f1ee");
        var harness = new ScenarioHarness();
        var stage = new FakeScenarioStage(harness.world);
        var manager = new ScenarioManager(ScenarioCatalog.builtIn(), harness.systems, stage);
        harness.step(null);
        manager.start("tactical", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(player),
                OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 10_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));
        ScenarioContext ctx = run.context();
        var read = new ScenarioReadouts(ctx.systems());
        var own = ctx.ship(FleetScenario.ENDEAVOUR);
        var first = ctx.ship(FleetScenario.name(0));
        var blade = ctx.ship(SandboxScenario.STRAKE);
        assertTrue(!ctx.systems().sides().sameSide(own.key(), blade.key()));
        assertEquals(6, read.components(blade.key(), dev.voidcraft.domain.power.PowerTypes.GENERATOR).size());
        var ally = ctx.ship("Escort");
        var capital = ctx.ship("Capital");
        assertTrue(ctx.systems().sides().sameSide(own.key(), ally.key()));
        assertTrue(ctx.systems().sides().owns(capital.key())
                && !ctx.systems().sides().sameSide(own.key(), capital.key()));
        assertEquals(2, read.components(own.key(), LauncherTypes.MAGAZINE).size());
        assertEquals(2, read.components(own.key(), WeaponTypes.PHASER_ARRAY).size());
        assertTrue(!ctx.ground().isEmpty(), "the overworld engagement still needs pads");
        assertEquals(1, read.components(own.key(), SensorTypes.FIRE_CONTROL_ARRAY).size());
        assertEquals(1, read.components(own.key(), SensorTypes.STRUCTURAL_SCANNER).size());
        assertEquals(1, read.components(capital.key(), EwarTypes.DECOY_LAUNCHER).size());
        assertTrue(read.roundsLoaded(own.key()) > 0);
        for (var magazine : read.components(own.key(), LauncherTypes.MAGAZINE)) {
            var load = (MagazineExtension) magazine.extension().orElseThrow();
            assertEquals(MunitionKind.TORPEDO, load.loadedKind());
            assertTrue(load.feedsLauncher().isPresent());
        }
        for (var type : java.util.List.of(SensorTypes.FIRE_CONTROL_ARRAY, SensorTypes.STRUCTURAL_SCANNER,
                SensorTypes.SURVEY_ARRAY)) {
            assertTrue(read.served(own.key(), read.components(own.key(), type).get(0).key()) > 0, type.toString());
        }
        var session = new SessionKey(9_071L, 1);
        var station = ctx.systems().stations().stationsOf(own.key(), StationRoles.TACTICAL).get(0);
        var actor = ActorKeys.fromUuid(player);
        harness.stationGateway.openSession(session, actor, own.handle(ctx.systems().directory()).orElseThrow(),
                station.id(), StationAccessMode.SERVER, ctx.now()).orElseThrow();
        harness.stationGateway.acquire(session, ctx.now()).orElseThrow();
        // A live console renews its player's lease every tick, even during the scan hold.
        run.monitor(step -> harness.stationGateway.touch(session, step.context().now()));
        harness.runUntil(manager, 65, () -> false);
        // Scan order varies with the additional vessel. Use this observer's echo of the bow gunship.
        assertTrue(ctx.systems().bridge().nextDesignationToken(session, own.key(), StationRoles.TACTICAL).isPresent());
        long token = ctx.systems().knowledge().all().stream()
                .filter(k -> k.context().actor().equals(actor))
                .flatMap(k -> k.of(first.key()).stream()).findFirst().orElseThrow().token().value();
        var handle = own.handle(ctx.systems().directory()).orElseThrow();
        var press = new CommandEnvelope(session, 1L, StationCommandKinds.TARGETING_SELECT, handle, station.id(),
                CommandTarget.NONE, new CommandPayload.TargetSelectionPayload(token, OptionalInt.empty()));
        var ack = harness.stationGateway.submit(press, ctx.now());
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        harness.runUntil(manager, 10, () -> false);
        assertEquals(Optional.of(first.key()), ctx.systems().bridge()
                .designatedTarget(session, own.key(), StationRoles.TACTICAL));
        long ticks = harness.runUntil(manager, 900, () -> ctx.systems().knowledge().all().stream()
                .filter(k -> k.context().actor().equals(actor))
                .anyMatch(k -> k.of(first.key()).map(record -> record.tier() == ScanTier.DEEP).orElse(false)));
        assertTrue(ticks < 900, "Tactical never earned DEEP");
        assertEquals(LockState.LOCKED, ctx.systems().locks().of(new ObserverId(session.session()), first.key())
                .orElseThrow().cycle().state());
        // Keep this crew on the staged target through a full survey/structural sweep cycle.
        // A coarser DEEP observation must reset the decay clock even when fire control was tighter.
        for (int elapsed = 0; elapsed < 450; elapsed++) {
            harness.step(manager);
            assertEquals(LockState.LOCKED, ctx.systems().locks().of(new ObserverId(session.session()), first.key())
                    .orElseThrow().cycle().state(), "lost a stationary powered contact at " + ctx.now());
        }
        var diagnostics = new DevTargeting(harness.knowledge, harness.targetDesignations);
        assertTrue(diagnostics.scan(own.key()).stream().anyMatch(line -> line.contains("tier=DEEP")));
        var power = new CommandPayload.TargetSelectionPayload(token, new AimSpec.Salvo(TargetGroup.POWER.bit()));
        var select = new CommandEnvelope(session, 2L, StationCommandKinds.TARGETING_SELECT, handle, station.id(),
                CommandTarget.NONE, power);
        assertEquals(CommandStatus.ACCEPTED, harness.stationGateway.submit(select, ctx.now()).status());
        harness.runUntil(manager, 8, () -> false);
        var order = diagnostics.targetSet(own.key());
        assertTrue(order.stream().anyMatch(line -> line.contains("POWER")), order.toString());
        assertTrue(diagnostics.targetSet(ally.key()).stream().noneMatch(line -> line.contains("POWER")));
        var start = read.world(capital, capital.plateCentre()).orElseThrow();
        manager.startStaged("tactical");
        var fire = TacticalBankButtons.pressFor(TacticalBankButtons.FIRE_ALL_BEARING, own.key()).orElseThrow();
        var answer = harness.stationGateway.submit(new CommandEnvelope(session, 3L, fire.kind(), handle, station.id(),
                fire.target(), fire.payload()), ctx.now());
        assertEquals(CommandStatus.ACCEPTED, answer.status(), answer.toString());
        harness.runUntil(manager, 900, () -> read.shieldTally(own.key()).hits() > 0);
        assertTrue(read.shieldTally(own.key()).hits() > 0, "incoming fire must reach the shield");
        harness.runUntil(manager, 120, () -> read.shieldTally(first.key()).hits() > 0);
        harness.runUntil(manager, 20, () -> false);
        var decoy = read.components(capital.key(), EwarTypes.DECOY_LAUNCHER).get(0);
        assertEquals(EwarMode.BARRAGE, ((EwarExtension) decoy.extension().orElseThrow()).mode(),
                stage.announcements().toString());
        assertTrue(read.served(capital.key(), decoy.key()) > 0);
        assertTrue(harness.runUntil(manager, 240, () ->
                read.world(capital, capital.plateCentre()).orElseThrow().x() < start.x() - 1) < 240,
                "the enemy patrol crossed at least one metre toward its waypoint");
        assertTrue(read.shieldTally(first.key()).hits() > 0,
                "fire bearing reached the forward ship " + harness.fireResults.salvoOf(session));
        manager.stop();
        assertEquals(0, ctx.systems().sides().ships());
        assertEquals(0, ctx.systems().sides().crew());
    }
}
