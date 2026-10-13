package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.weapon.WeaponFireEvent;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Issue #171's scenario, fought once: two crewed ships, and a fight that resolves.
 *
 * <p>The beats run in the order {@code docs/combat-scenario.md} writes them down, each driven by a
 * crew member pressing a console through the station pipeline, and each recorded from committed
 * authoritative state on the tick it happened. {@link CascadeRun} is the one-shot counterpart for
 * Issue #31; this is the same shape — record, do not re-derive — for a whole engagement.
 *
 * <p>Nothing here reaches past a crew member. The scenario script decides <em>when</em> someone
 * presses a key, as a player would; it never decides what the key does. Where a beat waits — for a
 * scan to deepen, a lock to settle, a capacitor to fill, a round to arrive — it waits on the
 * authoritative state a console would show, with a bound, and a wait that runs out fails loudly
 * rather than letting a later beat pass against a fight that never happened.
 */
final class CascadeEngagement {

    /** How long any single wait may take before the scenario is declared broken. */
    static final int WAIT_BOUND_TICKS = 1_200;

    /** How long the gunner holds the lock before firing, to show it is held rather than merely reached. */
    static final int LOCK_HOLD_TICKS = 60;

    /** How long the pilot holds Forward: ten seconds of the tick. */
    static final int FORWARD_TICKS = 200;

    final CascadeHarness harness;
    final CascadeCombat combat;
    final CascadeCombat.Seat pilot;
    final CascadeCombat.Seat gunner;
    final CascadeCombat.Seat engineer;
    final CascadeCombat.Seat damageControl;
    CascadeCombat.Seat raiderGunner;

    /** Every plan the engine committed, per struck ship, in order. */
    final Map<ShipKey, List<DamagePlan>> plans = new LinkedHashMap<>();

    /** The tick each recorded plan committed on. */
    final Map<DamagePlan, Long> committedAt = new java.util.IdentityHashMap<>();

    /** Every request the engine accepted, in order: who fired, at whom, on whose behalf. */
    final List<dev.voidcraft.model.damage.DamageRequest> accepted = new ArrayList<>();

    // Beat 1 and 2.
    Optional<CommandAcknowledgement> impostorSeat = Optional.empty();
    String impostorRefusal;

    // Beat 3.
    WorldPoint anchorBeforeManeuver;
    WorldPoint anchorAfterForward;
    WorldPoint anchorAfterStop;
    double peakSpeed;
    double speedAfterStop;
    int brakingTicks;

    // Beat 4.
    int firstContactTick = -1;
    int analysedTick = -1;
    final Set<ScanTier> tiersSeen = new LinkedHashSet<>();

    // Beat 5.
    int lockedTick = -1;
    int lockHeldTicks;

    // Beat 6.
    CommandAcknowledgement spinalDrain;
    WeaponFireEvent spinalShot;

    // Beat 7.
    TacticalFirePresets.Press launchPress;
    CommandAcknowledgement launchDrain;
    final List<Double> torpedoRangeTrack = new ArrayList<>();
    ProjectileState torpedoAtLaunch;
    int torpedoImpactTick = -1;

    /** Whether the gunner's seat had the raider plotted before the raider's first tick in the sky. */
    boolean contactPlottedOnArrival;

    /** The cause reference every round the raider fired carries into the damage it does. */
    final java.util.Set<String> raiderRounds = new java.util.LinkedHashSet<>();

    // Beats 8, 9, 10.
    final List<ShieldImpactEvent> raiderShieldImpacts = new ArrayList<>();
    int raiderSolidBefore;
    int raiderSolidAfterFirstVolley;

    // Beat 11.
    CommandAcknowledgement returnLaunchDrain;
    final List<ShieldImpactEvent> resoluteShieldImpacts = new ArrayList<>();

    // Beat 12.
    final Set<ShipAlertKind> resoluteAlertKinds = EnumSet.noneOf(ShipAlertKind.class);
    final Set<AlertSource> bridgeAlertSources = EnumSet.noneOf(AlertSource.class);
    ShipAlertView alertsAfterReturnFire;

    // Beat 13.
    int starboardThrusterWattsBefore;
    int starboardThrusterWattsAfterHit;
    Optional<ComponentRecord> conduitAfterHit;
    Optional<ActuatorExclusionReason> starboardThrusterExclusion = Optional.empty();
    Optional<ControlAuthoritySnapshot> authorityBeforeHit;
    Optional<ControlAuthoritySnapshot> authorityAfterHit;
    double deck6StarboardPressureBefore;
    double deck6StarboardPressureAfter;
    DecompressionEntityKey highSideCrew;

    // Beat 14.
    RepairTask conduitTask;
    RepairResult repairStart;
    int repairCommittedTick = -1;
    Optional<ComponentRecord> conduitAfterRepair;
    int starboardThrusterWattsAfterRepair;

    // Beat 15.
    final List<CommandAcknowledgement> secondVolleyDrains = new ArrayList<>();

    /** Every spinal shot the gunner fired after the repair, as the fire hook saw it. */
    final List<dev.voidcraft.domain.weapon.WeaponFireEvent> laterSpinalShots = new ArrayList<>();
    int raiderSolidAfterSecondVolley;

    // Beat 16.
    int volleysToDisable;
    int raiderLauncherWattsAtEnd;
    int raiderArrayWattsAtEnd;
    int raiderGenerationServingLauncherAtEnd;
    int raiderEmitterWattsAtEnd;
    boolean raiderContactOfResolutePlottedAtEnd;
    LockState raiderLockAtEnd;
    int raiderGeneratorsOperatingAtEnd;
    TacticalFirePresets.Press raiderLastLaunchPress;
    int raiderRoundsAfterLastPress;
    int ticksFromDisabledToBlind;

    // IFF, across the fight.
    IffRelation resoluteReadsRaiderAtEnd;
    IffRelation raiderReadsResoluteAtEnd;

    /** A tick profile nobody reads: the production path, unmeasured. */
    private static final Consumer<CascadeTickProfile> UNMEASURED = ignored -> { };

    private CascadeEngagement(
            CascadeHarness harness, Consumer<CascadeTickProfile> profile, Consumer<CascadeHarness> attach) {
        this.harness = harness;
        this.combat = harness.combat;
        attach.accept(harness);
        // Every tick of the engagement runs the production path — P0 reconciliation, P1 physics
        // ingest, and the flight driver's solve — whether or not anyone is measuring it. The
        // harness's unprofiled path shortcuts those for Issue #31's older cases; a fight that moved
        // its hull on the shortcut would be asserting Helm off a path no server runs.
        harness.profileEveryTick(UNMEASURED);
        harness.damage.addCommitObserver(new PlanRecorder());
        harness.damage.addSubmitObserver((request, tick) -> accepted.add(request));
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        combat.fitResolute();
        harness.settle();
        harness.run(4);
        // The Deck 6 blast door opened and armed, as Issue #31's cascade does, so the breach meets a
        // door that has to react rather than one that was always shut.
        harness.armBulkhead();
        highSideCrew = harness.stageCrewman(CascadeShip.DECK_6_STARBOARD_SAMPLE, 1L);
        harness.profileEveryTick(profile != null ? profile : UNMEASURED);

        // Beat 1: board. Beat 2: seats and leases.
        pilot = combat.board(CascadeCombat.PILOT, harness.ship, StationRoles.HELM, CascadeCombat.HELM_CONSOLE);
        gunner = combat.board(
                CascadeCombat.GUNNER, harness.ship, StationRoles.TACTICAL, CascadeCombat.TACTICAL_CONSOLE);
        engineer = combat.board(CascadeCombat.ENGINEER, harness.ship, StationRoles.ENGINEERING,
                CascadeCombat.ENGINEERING_CONSOLE);
        damageControl = combat.board(CascadeCombat.DAMAGE_CONTROLLER, harness.ship, StationRoles.DAMAGE_CONTROL,
                CascadeCombat.DAMAGE_CONTROL_CONSOLE);
        combat.takeLease(pilot);
        combat.takeLease(gunner);
        impostorRefusal = impostorAttempt();
        harness.run(2);
    }

    /**
     * Fights the whole engagement.
     *
     * @return the recorded fight
     */
    static CascadeEngagement fought() {
        return fought(null);
    }

    /**
     * Fights the whole engagement with every tick profiled.
     *
     * @param profile receives every tick's profile, from boarding to the outcome
     * @return the recorded fight
     */
    static CascadeEngagement fought(Consumer<CascadeTickProfile> profile) {
        return fought(profile, harness -> { });
    }

    /**
     * Fights the whole engagement with every tick profiled and something attached before it starts.
     *
     * @param profile receives every tick's profile, or null
     * @param attach given the harness before anyone boards, to subscribe to it
     * @return the recorded fight
     */
    static CascadeEngagement fought(Consumer<CascadeTickProfile> profile, Consumer<CascadeHarness> attach) {
        CascadeEngagement fight = new CascadeEngagement(CascadeHarness.engagement(), profile, attach);
        fight.maneuver();
        fight.raiderArrivesAndIsDetected();
        fight.lockOn();
        fight.firstVolley();
        fight.returnFire();
        fight.repairTheConduit();
        fight.keepFighting();
        fight.readIff();
        fight.harness.profileEveryTick(null);
        return fight;
    }

    /**
     * An actor standing on another ship tries to sit at the {@code Resolute}'s Tactical console.
     *
     * <p>The only thing that keeps a boarding party off a bridge is the protocol asking the Ship API
     * where they are, which is exactly the check {@code CascadeClients} waived.
     */
    private String impostorAttempt() {
        dev.voidcraft.model.actor.ActorKey impostor = new dev.voidcraft.model.actor.ActorKey(999L);
        harness.world.placeActor(harness.ship, impostor, new BlockCell(12, 12, 8));
        var result = combat.gateway.openSession(
                new dev.voidcraft.model.station.SessionKey(99_999L, 1L), impostor, harness.handle(),
                gunner.station().id(), dev.voidcraft.model.station.StationAccessMode.PHYSICAL, harness.tick());
        harness.world.removeActor(harness.ship, impostor);
        return result.isAvailable() ? "ADMITTED" : result.fault().orElseThrow().code().name();
    }

    // -----------------------------------------------------------------
    // Beat 3
    // -----------------------------------------------------------------

    private void maneuver() {
        anchorBeforeManeuver = harness.world.frameOf(harness.ship).worldAnchor();
        combat.integrateMotion(true);
        combat.helm(pilot, HelmManeuvers.FORWARD);
        for (int i = 0; i < FORWARD_TICKS; i++) {
            harness.run(1);
            peakSpeed = Math.max(peakSpeed, speed());
        }
        anchorAfterForward = harness.world.frameOf(harness.ship).worldAnchor();
        combat.helm(pilot, HelmManeuvers.BACK);
        while (forwardSpeed() > 0.0 && brakingTicks < WAIT_BOUND_TICKS) {
            harness.run(1);
            brakingTicks++;
        }
        combat.helm(pilot, HelmManeuvers.ALL_STOP);
        harness.run(1);
        speedAfterStop = speed();
        anchorAfterStop = harness.world.frameOf(harness.ship).worldAnchor();
        combat.integrateMotion(false);
    }

    private double speed() {
        WorldVector v = harness.world.state().kinematicsOf(harness.handle()).orElseThrow()
                .linearVelocityMetresPerSecond();
        return Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
    }

    private double forwardSpeed() {
        return harness.world.state().kinematicsOf(harness.handle()).orElseThrow()
                .linearVelocityMetresPerSecond().z();
    }

    // -----------------------------------------------------------------
    // Beats 4 and 5
    // -----------------------------------------------------------------

    private void raiderArrivesAndIsDetected() {
        combat.sailRaider();
        raiderGunner = combat.board(CascadeCombat.RAIDER_GUNNER, harness.attacker, StationRoles.TACTICAL,
                CascadeRaider.TACTICAL_CONSOLE_CELL);
        combat.takeLease(raiderGunner);
        raiderSolidBefore = raiderSolidCells();
        // Read before the first tick the raider is in the sky: the gunner cannot already know it.
        contactPlottedOnArrival = gunnerContact().map(held -> held.state().plotted()).orElse(false);
        int start = (int) harness.tick().tick();
        for (int i = 0; i < WAIT_BOUND_TICKS && analysedTick < 0; i++) {
            harness.run(1);
            Optional<ContactRecord> contact = gunnerContact();
            contact.ifPresent(held -> tiersSeen.add(held.tier()));
            if (firstContactTick < 0 && contact.map(held -> held.state().plotted()).orElse(false)) {
                firstContactTick = (int) harness.tick().tick() - start;
            }
            if (contact.map(held -> held.tier() == ScanTier.DEEP).orElse(false)) {
                analysedTick = (int) harness.tick().tick() - start;
            }
        }
    }

    private void lockOn() {
        combat.designateNext(gunner).orElseThrow(() -> new IllegalStateException(
                "the gunner holds no designatable contact"));
        // The raider's gunner is doing the same, on their own seat, at the same time.
        combat.designateNext(raiderGunner).orElseThrow(() -> new IllegalStateException(
                "the raider's gunner holds no designatable contact"));
        int start = (int) harness.tick().tick();
        for (int i = 0; i < WAIT_BOUND_TICKS && lockedTick < 0; i++) {
            harness.run(1);
            if (lockState(gunner, harness.attacker) == LockState.LOCKED) {
                lockedTick = (int) harness.tick().tick() - start;
            }
        }
        for (int i = 0; i < LOCK_HOLD_TICKS; i++) {
            harness.run(1);
            if (lockState(gunner, harness.attacker) == LockState.LOCKED) {
                lockHeldTicks++;
            }
        }
    }

    // -----------------------------------------------------------------
    // Beats 6 to 10
    // -----------------------------------------------------------------

    private void firstVolley() {
        waitForCharge(combat.resoluteBeam);
        int shotsBefore = harness.weaponFireEvents.size();
        int impactsBefore = combat.shieldImpacts.size();
        combat.fireBeam(gunner);
        harness.run(1);
        spinalDrain = drainOfLastPress();
        spinalShot = harness.weaponFireEvents.stream().skip(shotsBefore)
                .filter(event -> event.ship().equals(harness.ship)).findFirst().orElse(null);
        recordShieldImpactsSince(impactsBefore);

        waitForLauncher(combat.resoluteLauncher, harness.ship);
        int impactsBeforeTorpedo = combat.shieldImpacts.size();
        launchPress = combat.launch(gunner);
        harness.run(1);
        launchDrain = drainOfLastPress();
        harness.run(1);
        torpedoAtLaunch = harness.projectiles.ownedByShip(harness.ship).stream().findFirst().orElse(null);
        int start = (int) harness.tick().tick();
        for (int i = 0; i < WAIT_BOUND_TICKS && torpedoImpactTick < 0; i++) {
            Optional<ProjectileState> round = harness.projectiles.ownedByShip(harness.ship).stream().findFirst();
            round.ifPresent(state -> torpedoRangeTrack.add(distance(state.position(), raiderAnchor())));
            harness.run(1);
            if (harness.projectiles.ownedByShip(harness.ship).isEmpty()) {
                torpedoImpactTick = (int) harness.tick().tick() - start;
            }
        }
        recordShieldImpactsSince(impactsBeforeTorpedo);
        raiderSolidAfterFirstVolley = raiderSolidCells();
    }

    // -----------------------------------------------------------------
    // Beats 11 to 13
    // -----------------------------------------------------------------

    private void returnFire() {
        starboardThrusterWattsBefore = harness.deliveredWatts(harness.starboardThruster);
        deck6StarboardPressureBefore = harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE);
        // The pilot asks for Forward again, so the allocator is answering a real demand when the
        // starboard thruster stops being fed — the same reason Issue #31's cascade flies forward.
        combat.helm(pilot, HelmManeuvers.FORWARD);
        harness.run(2);
        authorityBeforeHit = harness.authority();
        waitForLauncher(combat.raiderLauncher, harness.attacker);
        int impactsBefore = combat.shieldImpacts.size();
        combat.launch(raiderGunner);
        harness.run(1);
        returnLaunchDrain = drainOfLastPress();
        harness.projectiles.ownedByShip(harness.attacker)
                .forEach(round -> raiderRounds.add("projectile:" + round.key()));
        for (int i = 0; i < WAIT_BOUND_TICKS
                && combat.shieldImpacts.stream().skip(impactsBefore)
                        .noneMatch(event -> event.ship().equals(harness.ship)); i++) {
            harness.run(1);
            collectAlerts();
        }
        // Let the breach vent and the power graph and allocator settle on the consequence.
        for (int i = 0; i < 40; i++) {
            harness.run(1);
            collectAlerts();
        }
        combat.shieldImpacts.stream().skip(impactsBefore)
                .filter(event -> event.ship().equals(harness.ship))
                .forEach(resoluteShieldImpacts::add);
        alertsAfterReturnFire = combat.shipAlerts.view(harness.ship, harness.tick());
        starboardThrusterWattsAfterHit = harness.deliveredWatts(harness.starboardThruster);
        conduitAfterHit = harness.powerComponentAt(CascadeShip.CRITICAL_CONDUIT_CELL);
        starboardThrusterExclusion = harness.exclusionOf(harness.starboardThruster);
        authorityAfterHit = harness.authority();
        deck6StarboardPressureAfter = harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE);
        combat.helm(pilot, HelmManeuvers.ALL_STOP);
        harness.run(1);
    }

    private void collectAlerts() {
        combat.shipAlerts.view(harness.ship, harness.tick()).alerts()
                .forEach(alert -> resoluteAlertKinds.add(alert.kind()));
        harness.alerts.view(harness.ship).alerts().forEach(alert -> bridgeAlertSources.add(alert.source()));
    }

    // -----------------------------------------------------------------
    // Beat 14
    // -----------------------------------------------------------------

    private void repairTheConduit() {
        conduitTask = combat.repairs.tasks(harness.handle()).stream()
                .filter(task -> task.kind() == RepairKind.CONDUIT)
                .filter(task -> cellOf(task).equals(CascadeShip.CRITICAL_CONDUIT_CELL))
                .findFirst().orElse(null);
        if (conduitTask == null) {
            return;
        }
        // The damage controller leaves the bridge for Deck 6, which is what Issue #33 means by
        // damage control sometimes requiring it, and carries what the task's recipe asks for.
        combat.walk(CascadeCombat.DAMAGE_CONTROLLER, harness.ship, CascadeShip.CRITICAL_CONDUIT_CELL.offset(1, 0, 0));
        combat.kit.stock(conduitTask.recipe().material().type(), conduitTask.recipe().material().count());
        repairStart = combat.startRepair(CascadeCombat.DAMAGE_CONTROLLER, conduitTask);
        for (int i = 0; i < WAIT_BOUND_TICKS && repairCommittedTick < 0; i++) {
            harness.run(1);
            if (combat.repairs.resultOf(repairStart.key()).map(result -> result.status()
                    == dev.voidcraft.model.repair.RepairStatus.COMPLETED).orElse(false)) {
                repairCommittedTick = i;
            }
        }
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.run(20);
        conduitAfterRepair = harness.powerComponentAt(CascadeShip.CRITICAL_CONDUIT_CELL);
        combat.helm(pilot, HelmManeuvers.FORWARD);
        harness.run(4);
        starboardThrusterWattsAfterRepair = harness.deliveredWatts(harness.starboardThruster);
        combat.helm(pilot, HelmManeuvers.ALL_STOP);
        harness.run(1);
        combat.walk(CascadeCombat.DAMAGE_CONTROLLER, harness.ship, CascadeCombat.DAMAGE_CONTROL_CONSOLE);
    }

    private static BlockCell cellOf(RepairTask task) {
        if (task.target() instanceof dev.voidcraft.model.repair.RepairTarget.Component component) {
            return component.cell();
        }
        return ((dev.voidcraft.model.repair.RepairTarget.Block) task.target()).cell();
    }

    // -----------------------------------------------------------------
    // Beats 15 and 16
    // -----------------------------------------------------------------

    private void keepFighting() {
        int volleys = 0;
        while (volleys < 3 && !raiderDisabled()) {
            volleys++;
            waitForCharge(combat.resoluteBeam);
            int shotsBefore = harness.weaponFireEvents.size();
            combat.fireBeam(gunner);
            harness.run(1);
            secondVolleyDrains.add(drainOfLastPress());
            harness.weaponFireEvents.stream().skip(shotsBefore)
                    .filter(event -> event.ship().equals(harness.ship))
                    .forEach(laterSpinalShots::add);
            if (combat.designatedTargetOf(gunner).isEmpty()) {
                combat.designateNext(gunner);
                harness.run(2);
            }
            if (waitForLauncher(combat.resoluteLauncher, harness.ship)) {
                combat.launch(gunner);
                harness.run(1);
                secondVolleyDrains.add(drainOfLastPress());
                for (int i = 0; i < WAIT_BOUND_TICKS && !harness.projectiles.ownedByShip(harness.ship).isEmpty(); i++) {
                    harness.run(1);
                }
            }
            harness.run(20);
            if (volleys == 1) {
                raiderSolidAfterSecondVolley = raiderSolidCells();
            }
        }
        volleysToDisable = volleys;
        harness.run(20);
        raiderLauncherWattsAtEnd = harness.boatDeliveredWatts(combat.raiderLauncher);
        raiderArrayWattsAtEnd = harness.boatDeliveredWatts(combat.raiderArray);
        raiderEmitterWattsAtEnd = harness.boatDeliveredWatts(combat.raiderEmitter);
        raiderGenerationServingLauncherAtEnd = raiderGenerationServing(combat.raiderLauncher);
        // With its array unpowered, the raider's crew stops being told where the Resolute is. Their
        // contact ages out of the plot, and with it the designation their Launch key needs.
        for (int i = 0; i < WAIT_BOUND_TICKS && raiderSeesResolute(); i++) {
            harness.run(1);
            ticksFromDisabledToBlind++;
        }
        raiderContactOfResolutePlottedAtEnd = raiderSeesResolute();
        raiderLockAtEnd = lockState(raiderGunner, harness.ship);
        raiderGeneratorsOperatingAtEnd = (int) harness.registry.recordsOf(harness.attacker).stream()
                .filter(record -> record.typeId().equals(dev.voidcraft.domain.power.PowerTypes.GENERATOR))
                .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                .count();
        // The raider's gunner presses Launch once more. What the console answers is the outcome.
        int roundsBefore = harness.projectiles.ownedByShip(harness.attacker).size();
        raiderLastLaunchPress = combat.launch(raiderGunner);
        harness.run(2);
        raiderRoundsAfterLastPress = harness.projectiles.ownedByShip(harness.attacker).size() - roundsBefore;
    }

    private boolean raiderSeesResolute() {
        return harness.knowledge.knowledgeOf(observerOf(raiderGunner))
                .flatMap(held -> held.of(harness.ship))
                .map(contact -> contact.state().plotted())
                .orElse(false);
    }

    /**
     * Whether the raider can no longer fight: its launcher and its array are both served nothing.
     *
     * <p>Read from the raider's own committed allocation, the same view its crew's consoles are
     * drawn from — not from a health total nothing else reads.
     */
    boolean raiderDisabled() {
        return harness.boatDeliveredWatts(combat.raiderLauncher) == 0
                && harness.boatDeliveredWatts(combat.raiderArray) == 0
                && raiderGenerationServing(combat.raiderLauncher) == 0;
    }

    private int raiderGenerationServing(ComponentKey component) {
        return harness.allocation.last(harness.attacker)
                .flatMap(view -> harness.power.published(harness.attacker)
                        .map(published -> published.networkOf()
                                .get(dev.voidcraft.model.power.PowerNodeId.ofComponent(component)))
                        .flatMap(network -> Optional.ofNullable(network).map(view.flows()::get)))
                .map(flow -> flow.generation())
                .orElse(0);
    }

    private void readIff() {
        harness.iff.refresh(harness.tick());
        resoluteReadsRaiderAtEnd = harness.iff.assess(harness.attacker, harness.ship);
        raiderReadsResoluteAtEnd = harness.iff.assess(harness.ship, harness.attacker);
    }

    // -----------------------------------------------------------------
    // Reading the fight
    // -----------------------------------------------------------------

    Optional<ContactRecord> gunnerContact() {
        return harness.knowledge.knowledgeOf(observerOf(gunner)).flatMap(held -> held.of(harness.attacker));
    }

    LockState lockState(CascadeCombat.Seat seat, ShipKey target) {
        return harness.lockRegistry.of(observerOf(seat), target)
                .map(LockRecord::cycle).map(cycle -> cycle.state()).orElse(LockState.UNLOCKED);
    }

    static ObserverId observerOf(CascadeCombat.Seat seat) {
        return new ObserverId(seat.session().session());
    }

    int raiderSolidCells() {
        int solid = 0;
        for (BlockCell cell : CascadeRaider.blocks().keySet()) {
            if (harness.world.blocks().sample(harness.attackerHandle(), cell).orElseThrow().solid()) {
                solid++;
            }
        }
        return solid;
    }

    WorldPoint raiderAnchor() {
        return harness.world.frameOf(harness.attacker).worldAnchor();
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private void recordShieldImpactsSince(int index) {
        combat.shieldImpacts.stream().skip(index)
                .filter(event -> event.ship().equals(harness.attacker))
                .forEach(raiderShieldImpacts::add);
    }

    /**
     * The drain answer to exactly the envelope the last console press submitted, or null.
     *
     * <p>Keyed by that envelope's session and sequence rather than by "the newest of this kind", so
     * a press the console refused before it reached the bus can never be credited with an earlier
     * press's answer.
     */
    private CommandAcknowledgement drainOfLastPress() {
        Optional<CommandAcknowledgement> submitted = combat.lastSubmission;
        if (submitted.isEmpty()) {
            return null;
        }
        CommandAcknowledgement submission = submitted.orElseThrow();
        return combat.drained.stream()
                .filter(ack -> ack.session().equals(submission.session())
                        && ack.sequence() == submission.sequence())
                .reduce((first, second) -> second)
                .orElse(null);
    }

    private void waitForCharge(ComponentKey weapon) {
        for (int i = 0; i < WAIT_BOUND_TICKS; i++) {
            WeaponExtension extension = (WeaponExtension) harness.registry.get(weapon, harness.ship)
                    .orElseThrow().extension().orElseThrow();
            var tuning = dev.voidcraft.model.weapon.WeaponTuning.forKind(extension.kind());
            if (extension.state().capacitorCharge() >= tuning.shotEnergyCost()
                    && extension.state().cooldownRemainingTicks() == 0
                    && extension.state().alarmLevel() == dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL) {
                return;
            }
            harness.run(1);
        }
        throw new AssertionError("the mount " + weapon + " never charged, cooled and cleared its alarm within "
                + WAIT_BOUND_TICKS + " ticks");
    }

    /** Waits for a tube to be off cooldown with a round in its magazine; false when it never is. */
    private boolean waitForLauncher(ComponentKey launcher, ShipKey ship) {
        for (int i = 0; i < WAIT_BOUND_TICKS; i++) {
            var record = harness.registry.get(launcher, ship);
            if (!record.isAvailable()
                    || record.orElseThrow().operatingState() == ComponentOperatingState.DESTROYED) {
                return false;
            }
            var extension = (dev.voidcraft.model.launcher.LauncherExtension) record.orElseThrow()
                    .extension().orElseThrow();
            // What the console reads as ARMED: off its cycle, and served its launch power (Issue #239).
            if (extension.state().cooldownRemainingTicks() == 0 && extension.state().powered()) {
                return true;
            }
            harness.run(1);
        }
        return false;
    }

    /** Captures every plan the real engine commits, keyed by the ship it struck. */
    private final class PlanRecorder implements DamageCommitObserver {

        @Override
        public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
            plans.computeIfAbsent(plan.ship().ship(), key -> new ArrayList<>()).add(plan);
            committedAt.put(plan, tick.tick());
        }
    }
}
