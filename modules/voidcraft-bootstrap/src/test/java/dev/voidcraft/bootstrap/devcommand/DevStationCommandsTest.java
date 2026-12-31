package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #107's {@code fire} verb, against the production station pipeline and launcher handler.
 *
 * <p>What these cases establish is the path, not the weapon: a round is launched only because the
 * shipped {@code StationCommandBus} admitted a Tactical seat's envelope and the shipped {@code
 * LauncherFireHandler} applied it, and every refusal carries the name of the stage that made it.
 */
class DevStationCommandsTest {

    private static final BlockCell TACTICAL_CELL = new BlockCell(3, 2, 3);

    private DevCommandFixtureHarness harness;
    private ComponentKey launcher;
    private ComponentKey magazine;

    @BeforeEach
    void setUp() {
        harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());
        launcher = harness.context().registry()
                .byCapability(harness.ship(), LauncherTypes.LAUNCHER_CAPABILITY).get(0).key();
        magazine = harness.context().registry()
                .byCapability(harness.ship(), LauncherTypes.MAGAZINE_CAPABILITY).get(0).key();
    }

    /**
     * The rig's tube is registered clear of its trunk (see {@code DevFixtureRig}), so no allocation
     * ever serves it. These cases establish the path, not the weapon, so the tube is put in the state
     * an allocation that served it would leave; {@code LauncherFireIntegrationTest} drives that power
     * chain itself, through a breaker, and {@link #theRigsIsolatedTubeIsRefusedForWantOfPower} shows
     * what this rig's tube does without it.
     */
    private void tubeServed() {
        var record = harness.context().registry().get(launcher, harness.ship()).orElseThrow();
        var tube = (dev.voidcraft.model.launcher.LauncherExtension) record.extension().orElseThrow();
        harness.context().registry().update(launcher, harness.ship(), record.revision(), record.health(),
                record.operatingState(), java.util.Optional.of(tube.withState(new dev.voidcraft.model.launcher
                        .LauncherState(tube.state().heat(), tube.state().cooldownRemainingTicks(),
                                tube.state().alarmLevel(), true))),
                dev.voidcraft.model.component.ComponentCause.EXPLICIT_MUTATION, harness.currentTick())
                .orElseThrow();
    }

    @Test
    @DisplayName("Issue #239: the rig's isolated tube is served nothing and is refused for want of power")
    void theRigsIsolatedTubeIsRefusedForWantOfPower() {
        bindTactical();
        int roundsBefore = roundsLoaded();
        harness.serveLaunchers();
        assertTrue(fire(launcher, Optional.of(harness.handle())).startsWith("ACCEPTED"));
        harness.advanceTick();
        List<CommandAcknowledgement> drained = drain();
        assertEquals(1, drained.size());
        assertEquals(CommandStatus.REJECTED, drained.get(0).status(), drained.get(0).toString());
        assertEquals(Optional.of(StationFaultCode.INSUFFICIENT_RESOURCE), drained.get(0).reason());
        assertEquals(roundsBefore, roundsLoaded(), "a refused launch spends no round");
    }

    @Test
    @DisplayName("a fire is admitted by the station bus, applied by the launcher handler, and launches a round")
    void aFireTravelsTheProductionPipeline() {
        StationDescriptor tactical = bindTactical();
        tubeServed();
        int roundsBefore = roundsLoaded();

        String submitted = fire(launcher, Optional.of(harness.handle()));
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:launcher.request_launch"), submitted);
        assertTrue(submitted.contains(tactical.id().toString()), "the reply names the seat used: " + submitted);
        assertEquals(roundsBefore, roundsLoaded(), "nothing is spent before the bus drains the command");

        harness.advanceTick();
        List<CommandAcknowledgement> drained = drain();

        assertEquals(1, drained.size());
        assertEquals(CommandStatus.APPLIED, drained.get(0).status(),
                "the shipped handler, not this verb, applied it: " + drained.get(0));
        assertEquals(roundsBefore - 1, roundsLoaded(), "the launcher spent a real round from its magazine");
        assertTrue(harness.context().stationCommands().outcomes().get(0).contains("was APPLIED"),
                harness.context().stationCommands().outcomes().toString());

        harness.resolveLaunches();
        List<ProjectileState> rounds = harness.projectiles().allInDimension(FakeShipWorld.OVERWORLD);
        assertEquals(1, rounds.size(), "P7 spawned the round the command paid for");
        DamageProvenance provenance = rounds.get(0).provenance().orElseThrow();
        assertEquals(harness.actor(), provenance.actor(),
                "the round carries the station principal the handler minted for the seated actor");
        assertEquals(Optional.of(new SessionKey(DevStationCommands.sessionIdOf(harness.ship()), 1L)),
                provenance.stationSession());
        assertTrue(harness.context().stationGateway()
                        .stationOfSession(new SessionKey(DevStationCommands.sessionIdOf(harness.ship()), 1L)).isEmpty(),
                "the developer seat is closed once its command has drained");
    }

    @Test
    @DisplayName("a guided round with no target is refused by the launcher itself, a tick later, and costs nothing")
    void aGuidedLaunchWithoutATargetIsTheLaunchersRefusal() {
        bindTactical();
        tubeServed();
        int roundsBefore = roundsLoaded();

        assertTrue(fire(launcher, Optional.empty()).startsWith("ACCEPTED"),
                "submission reads no ship state, so it cannot know yet");
        harness.advanceTick();
        List<CommandAcknowledgement> drained = drain();

        assertEquals(CommandStatus.REJECTED, drained.get(0).status());
        assertEquals(Optional.of(StationFaultCode.TARGET_UNAVAILABLE), drained.get(0).reason());
        assertEquals(roundsBefore, roundsLoaded());
        assertTrue(harness.context().stationCommands().outcomes().get(0).contains("REJECTED, TARGET_UNAVAILABLE"));
    }

    @Test
    @DisplayName("a mount that does not exist is refused by name before anything reaches the bus")
    void aMissingMountIsRefused() {
        bindTactical();
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> fire(new ComponentKey(987_654L), Optional.of(harness.handle())));
        assertTrue(refused.getMessage().startsWith("refused, MOUNT_NOT_FOUND"), refused.getMessage());
        assertEquals(0, harness.context().stationCommands().pendingCount());
    }

    @Test
    @DisplayName("a component that is not a weapon is refused by name")
    void aNonWeaponIsRefused() {
        bindTactical();
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> fire(magazine, Optional.of(harness.handle())));
        assertTrue(refused.getMessage().startsWith("refused, NOT_A_WEAPON"), refused.getMessage());
    }

    @Test
    @DisplayName("a ship with no station whose role may fire is refused, and the fixture's Helm seat is not borrowed")
    void aShipWithoutFireControlIsRefused() {
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> fire(launcher, Optional.of(harness.handle())));
        assertTrue(refused.getMessage().startsWith("refused, NO_FIRE_CONTROL_STATION"), refused.getMessage());
    }

    @Test
    @DisplayName("an operator already holding the Tactical lease keeps it; the developer seat is refused")
    void aHeldLeaseIsNotTaken() {
        StationDescriptor tactical = bindTactical();
        SessionKey crew = new SessionKey(77L, 1L);
        var gateway = harness.context().stationGateway();
        harness.drainStations();
        gateway.openSession(crew, new ActorKey(77L), harness.handle(), tactical.id(),
                StationAccessMode.SERVER, harness.currentTick()).orElseThrow();
        gateway.acquire(crew, harness.currentTick()).orElseThrow();

        String refused = fire(launcher, Optional.of(harness.handle()));

        assertTrue(refused.startsWith("refused, "), refused);
        assertTrue(refused.contains("an operator holding it keeps it"), refused);
        assertEquals(Optional.of(tactical.id()), gateway.stationOfSession(crew),
                "the crew member's seat is untouched");
        assertEquals(0, harness.context().stationCommands().pendingCount());
    }

    @Test
    @DisplayName("a ship that is not loaded is refused by the ship resolution every dev verb uses")
    void anUnloadedShipIsRefused() {
        bindTactical();
        long id = harness.ship().value();
        harness.ships().suspend(harness.ship());
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> DevShips.resolve(harness.context(), id));
        assertTrue(refused.getMessage().contains("is not usable"), refused.getMessage());
    }

    @Test
    @DisplayName("door is refused by name on a ship with no Damage Control station")
    void doorNeedsADamageControlStation() {
        bindTactical();
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> harness.context().stationCommands().door(harness.context(), harness.handle(),
                        harness.actor(), magazine, DoorControlCommand.OPEN));
        assertTrue(refused.getMessage().startsWith("refused, NO_DAMAGE_CONTROL_STATION"), refused.getMessage());
    }

    @Test
    @DisplayName("door reaches the door handler through a Damage Control seat, which refuses a non-door by name")
    void doorTravelsTheDamageControlPipeline() {
        harness.context().stations().bind(
                harness.ship(), StationRoles.DAMAGE_CONTROL, new BlockCell(4, 2, 4), ControlSharing.SHARED,
                harness.currentTick());
        harness.drainStations();
        String submitted = harness.context().stationCommands().door(
                harness.context(), harness.handle(), harness.actor(), magazine, DoorControlCommand.OPEN);
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:atmosphere.request_door"), submitted);
        assertTrue(submitted.contains("(voidcraft:damage_control) (OPEN)"), submitted);

        harness.advanceTick();
        List<CommandAcknowledgement> drained = drain();
        assertEquals(CommandStatus.REJECTED, drained.get(0).status());
        assertEquals(Optional.of(StationFaultCode.TARGET_UNAVAILABLE), drained.get(0).reason(),
                "the shipped door handler, not the verb, decided that a magazine is not a door");
    }

    @Test
    @DisplayName("a tractor mode is admitted by the bus at the Tactical seat and stored by the shipped handler")
    void aTractorModeTravelsTheProductionPipeline() {
        StationDescriptor tactical = bindTactical();
        ComponentKey emitter = fixtureEmitter();
        harness.drainStations();
        String submitted = harness.context().stationCommands().tractorMode(harness.context(), harness.handle(),
                harness.actor(), emitter, dev.voidcraft.model.tractor.TractorMode.HOLD,
                dev.voidcraft.model.tractor.TractorAim.BORESIGHT);
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:tractor.set_mode"), submitted);
        assertTrue(submitted.contains(tactical.id().toString()), submitted);

        harness.advanceTick();
        List<CommandAcknowledgement> drained = drain();
        assertEquals(CommandStatus.APPLIED, drained.get(0).status(), drained.get(0).toString());
        var view = harness.tractors().emittersOf(harness.ship()).get(0);
        assertEquals(Optional.of(dev.voidcraft.model.tractor.TractorMode.HOLD), view.pendingMode(),
                "the handler stored the desired mode for P7 to resolve");
        List<String> lines = DevInspections.tractor(harness.context(), harness.ship());
        assertTrue(lines.get(1).contains("pending=HOLD/BORESIGHT"), lines.toString());
    }

    @Test
    @DisplayName("a tractor strength is written to the emitter's component by the shipped handler")
    void aTractorStrengthIsApplied() {
        bindTactical();
        ComponentKey emitter = fixtureEmitter();
        harness.drainStations();
        String submitted = harness.context().stationCommands().tractorStrength(
                harness.context(), harness.handle(), harness.actor(), emitter, 400);
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:tractor.set_strength"), submitted);
        harness.advanceTick();
        assertEquals(CommandStatus.APPLIED, drain().get(0).status());
        assertEquals(400, harness.tractors().emittersOf(harness.ship()).get(0).strengthPermille());
    }

    @Test
    @DisplayName("a tow length is written to the emitter's component by the shipped handler, clamped to its class, and"
            + " inspect tractor shows it (ADR-0081)")
    void aTowLengthIsApplied() {
        bindTactical();
        ComponentKey emitter = fixtureEmitter();
        harness.drainStations();
        String submitted = harness.context().stationCommands().tractorLength(
                harness.context(), harness.handle(), harness.actor(), emitter, 30.0);
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:tractor.set_length"), submitted);
        assertTrue(submitted.contains("(tow length 30.0 m)"), submitted);
        harness.advanceTick();
        assertEquals(CommandStatus.APPLIED, drain().get(0).status());
        assertEquals(30.0, harness.tractors().emittersOf(harness.ship()).get(0).towLengthSetting(), 1e-9);
        List<String> lines = DevInspections.tractor(harness.context(), harness.ship());
        assertTrue(lines.get(1).contains("towLength=30.0m"), lines.toString());

        // Shorter than a beam's standoff is clamped up to it by the server, not refused.
        harness.drainStations();
        harness.context().stationCommands().tractorLength(harness.context(), harness.handle(), harness.actor(),
                emitter, 2.0);
        harness.advanceTick();
        assertEquals(CommandStatus.APPLIED, drain().get(0).status());
        assertEquals(dev.voidcraft.model.tractor.TractorBehaviour.DEFAULT.minStandoffMetres(),
                harness.tractors().emittersOf(harness.ship()).get(0).towLengthSetting(), 1e-9);
    }

    @Test
    @DisplayName("a tractor command names a component that is not an emitter: refused before submission")
    void aTractorCommandOnAnotherComponentIsRefused() {
        bindTactical();
        DevCommandException refused = org.junit.jupiter.api.Assertions.assertThrows(DevCommandException.class,
                () -> harness.context().stationCommands().tractorMode(harness.context(), harness.handle(),
                        harness.actor(), launcher, dev.voidcraft.model.tractor.TractorMode.HOLD,
                        dev.voidcraft.model.tractor.TractorAim.BORESIGHT));
        assertTrue(refused.getMessage().contains("NOT_A_TRACTOR_EMITTER"), refused.getMessage());
    }

    @Test
    @DisplayName("Issue #716: a flak cannon fired at a named ship is aimed at its centre, through the same pipeline")
    void aFlakCannonFiredAtAShipIsAimedAtIt() {
        bindTactical();
        ComponentKey cannon = flakCannon();
        String submitted = fire(cannon, Optional.of(harness.handle()));
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:weapon.request_fire"), submitted);
        assertTrue(submitted.contains(", aimed "), "the reply names the line it aimed along: " + submitted);
        harness.advanceTick();
        drain();
        var applied = harness.weaponCommands();
        assertEquals(1, applied.size());
        assertEquals(dev.voidcraft.model.station.StationCommandKinds.WEAPON_REQUEST_FIRE, applied.get(0).kind());
        var aim = ((dev.voidcraft.model.station.CommandPayload.WeaponFireRequestPayload) applied.get(0).payload())
                .aimDirectionModel();
        assertEquals(1.0, aim.length(), 1e-9, "a unit line, as a console sends");
        assertTrue(aim.y() < 0.0, "toward the ship's centre, below a cannon ten cells up: " + aim);
    }

    @Test
    @DisplayName("Issue #716: a Barrage is its own command through the same seat, and only a flak cannon takes one")
    void aBarrageIsItsOwnCommandAndOnlyForAFlakCannon() {
        bindTactical();
        ComponentKey cannon = flakCannon();
        harness.drainStations();
        String submitted = harness.context().stationCommands().barrage(
                harness.context(), harness.handle(), harness.actor(), cannon, Optional.empty());
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:weapon.request_barrage"), submitted);
        assertTrue(submitted.contains("(Barrage)"), submitted);
        harness.advanceTick();
        drain();
        assertEquals(dev.voidcraft.model.station.StationCommandKinds.WEAPON_REQUEST_BARRAGE,
                harness.weaponCommands().get(0).kind(), "a Barrage is its own declared command");
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> harness.context().stationCommands().barrage(
                        harness.context(), harness.handle(), harness.actor(), launcher, Optional.empty()));
        assertTrue(refused.getMessage().startsWith("refused, NOT_A_FLAK_CANNON"), refused.getMessage());
    }

    @Test
    @DisplayName("Issue #716: aim reads the range and the angle off the cannon's facing, and changes nothing")
    void aimReportsWithoutFiring() {
        ComponentKey cannon = flakCannon();
        String answer = harness.context().stationCommands().aim(
                harness.context(), harness.handle(), cannon, harness.handle());
        assertTrue(answer.startsWith("flak aim: component#" + cannon.value() + " (CAPITAL)"), answer);
        assertTrue(answer.contains(" m, ") && answer.contains("deg off its facing"), answer);
        assertTrue(answer.contains("ARC"), answer);
        assertEquals(0, harness.context().stationCommands().pendingCount(), "aim submits nothing");
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> harness.context().stationCommands().aim(
                        harness.context(), harness.handle(), launcher, harness.handle()));
        assertTrue(refused.getMessage().startsWith("refused, NOT_A_FLAK_CANNON"), refused.getMessage());
    }

    /** A capital flak cannon, facing up, ten cells from the ship's centre so its line to it is never degenerate. */
    private ComponentKey flakCannon() {
        var tuning = dev.voidcraft.model.weapon.WeaponTuning.forKind(
                dev.voidcraft.model.weapon.WeaponKind.FLAK, dev.voidcraft.model.component.ComponentGrade.CAPITAL);
        var extension = new dev.voidcraft.model.weapon.WeaponExtension(
                dev.voidcraft.domain.weapon.WeaponTypes.FLAK_MOUNT, dev.voidcraft.model.weapon.WeaponKind.FLAK, 500,
                new dev.voidcraft.model.weapon.WeaponState(tuning.capacitorCapacity(), 0, 0,
                        dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL));
        return harness.context().registry().registerGraded(harness.ship(),
                dev.voidcraft.domain.weapon.WeaponTypes.FLAK_MOUNT,
                dev.voidcraft.model.component.ComponentGrade.CAPITAL,
                new dev.voidcraft.model.component.ComponentPlacement(new BlockCell(13, 12, 13),
                        new dev.voidcraft.model.space.ModelVector(0, 1, 0)),
                dev.voidcraft.model.component.ComponentGrade.CAPITAL.freshHealth(),
                dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL, Optional.of(extension),
                dev.voidcraft.model.component.ComponentCause.FIXTURE, harness.currentTick()).orElseThrow().key();
    }

    private ComponentKey fixtureEmitter() {
        return harness.context().registry()
                .byCapability(harness.ship(), dev.voidcraft.domain.tractor.TractorTypes.TRACTOR_EMITTER).get(0).key();
    }

    private final java.util.List<dev.voidcraft.model.station.SessionKey> offered = new java.util.ArrayList<>();
    private final dev.voidcraft.application.station.CourseKeeping keeping = (pilot, tick) -> offered.add(pilot);

    @Test
    @DisplayName("ADR-0181: a Helm seat stands up as a pilot does, offering its course to the keeper; not Tactical")
    void aHelmSeatOffersItsCourseToTheKeeperBeforeItCloses() {
        harness.context().stations().bind(
                harness.ship(), StationRoles.HELM, new BlockCell(4, 2, 4), ControlSharing.EXCLUSIVE,
                harness.currentTick());
        harness.drainStations();
        String submitted = harness.context().stationCommands().planetTransition(harness.context(), harness.handle(),
                harness.actor(), new dev.voidcraft.model.station.CommandPayload.PlanetTransitionPayload(
                        dev.voidcraft.model.planet.PlanetTransition.Intent.ENTER_ORBIT,
                        new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "sol/earth"), Optional.empty()));
        assertTrue(submitted.startsWith("ACCEPTED voidcraft:nav.planet_transition"), submitted);
        harness.advanceTick();
        drain();
        assertEquals(1, offered.size(), "the Helm seat was offered to the course keeper before it closed");

        offered.clear();
        bindTactical();
        harness.serveLaunchers();
        assertTrue(fire(launcher, Optional.of(harness.handle())).startsWith("ACCEPTED"));
        harness.advanceTick();
        drain();
        assertTrue(offered.isEmpty(), "a Tactical seat has no course to keep");
    }

    private StationDescriptor bindTactical() {
        return harness.context().stations().bind(
                harness.ship(), StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.EXCLUSIVE,
                harness.currentTick());
    }

    private String fire(ComponentKey mount, Optional<ShipHandle> target) {
        harness.drainStations();
        return harness.context().stationCommands().fire(
                harness.context(), harness.handle(), harness.actor(), mount, target);
    }

    private List<CommandAcknowledgement> drain() {
        List<CommandAcknowledgement> drained = harness.drainStations();
        harness.context().stationCommands().report(
                harness.context().stationGateway(), drained, harness.currentTick(), keeping);
        return drained;
    }

    private int roundsLoaded() {
        ComponentRecord record = harness.context().registry().get(magazine, harness.ship()).orElseThrow();
        return ((MagazineExtension) record.extension().orElseThrow()).state().roundsLoaded();
    }
}
