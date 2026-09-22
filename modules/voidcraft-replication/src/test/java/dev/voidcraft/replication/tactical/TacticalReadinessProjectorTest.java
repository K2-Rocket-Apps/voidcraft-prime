package dev.voidcraft.replication.tactical;

import static dev.voidcraft.replication.tactical.TacticalArmamentFixture.FORWARD;
import static dev.voidcraft.replication.tactical.TacticalArmamentFixture.launcherState;
import static dev.voidcraft.replication.tactical.TacticalArmamentFixture.weaponState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: the Tactical readiness report is the fire path's own answer, read ahead of time.
 *
 * <p>The agreement tests are the point of this suite. Each one builds a real mount in a real
 * registry, asks the projector why it would refuse, and then actually asks {@code WeaponSystem} or
 * {@code LauncherSystem} with an aim inside the arc. A readiness report that said "ready" while the
 * pipeline refused — or named a different reason — would be a console that lies to its operator.
 */
class TacticalReadinessProjectorTest {

    private static final WeaponTuning BEAM = WeaponTuning.beamDefaults();
    private static final LauncherTuning MISSILE_RACK = LauncherTuning.missileRackDefaults();
    private static final MagazineTuning MISSILE_MAGAZINE = MagazineTuning.missileMagazineDefaults();
    private static final PointDefenseTuning POINT_DEFENSE = PointDefenseTuning.defaults();
    private static final int STEP = TacticalReadinessProjection.DISPLAY_STEP_PERMILLE;

    private final TacticalReadinessProjector projector = new TacticalReadinessProjector();
    private TacticalArmamentFixture fixture;
    private long nextShip = 1L;

    @BeforeEach
    void setUp() {
        fixture = new TacticalArmamentFixture();
    }

    // ---------------------------------------------------------------------------------------
    // Entitlement
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("a seat without WEAPONS is told nothing, however armed its hull is")
    void seatWithoutWeaponsReceivesNothing() {
        ShipKey armed = newShip();
        ComponentRecord beam = fixture.weapon(armed, WeaponKind.BEAM, readyBeam());
        ComponentRecord rack = fixture.launcher(armed, MunitionKind.MISSILE, readyLauncher());
        fixture.magazine(armed, rack.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        fixture.pointDefense(armed, PointDefenseState.initial());
        Optional<PowerAllocationView> allocation = Optional.of(allocation(armed, Map.of(
                beam.key(), new PowerConsumerShare(200, 200, PowerPriority.NORMAL, PowerShedReason.NONE))));

        assertEquals(Optional.empty(), projector.project(fixture.components, allocation, armed, false));
        assertEquals(Optional.empty(), projector.project(fixture.components, Optional.empty(), armed, false));
        // The same seat on an unarmed hull gets the identical nothing: no field of the answer
        // depends on the hull, so the refusal itself cannot disclose that it is armed.
        assertEquals(
                projector.project(fixture.components, Optional.empty(), newShip(), false),
                projector.project(fixture.components, allocation, armed, false));
        assertTrue(projector.project(fixture.components, allocation, armed, true).isPresent(),
                "the same hull must be reported once the seat holds WEAPONS");
    }

    @Test
    @DisplayName("an unarmed hull reports the empty report, not nothing")
    void unarmedHullReportsUnarmed() {
        assertEquals(
                Optional.of(TacticalReadinessProjection.unarmed()),
                projector.project(fixture.components, Optional.empty(), newShip(), true));
    }

    // ---------------------------------------------------------------------------------------
    // Energy weapons
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("a charged, cool, cycled beam mount is ready: no blocking reason")
    void readyBeamHasNoBlockingReason() {
        WeaponMountReadiness row = onlyWeapon(WeaponKind.BEAM, readyBeam());

        assertEquals(Optional.empty(), row.blocking());
        assertTrue(row.ready());
        assertEquals(1, row.slot());
        assertEquals(WeaponKind.BEAM, row.kind());
        assertEquals(1000, row.capacitorPermille());
        assertEquals(BEAM.shotEnergyCost() * 1000 / BEAM.capacitorCapacity(), row.shotPermille());
        assertEquals(PowerFeed.IDLE, row.power(), "a full capacitor asks for nothing");
        assertEquals(0, row.cooldownSeconds());
    }

    @Test
    @DisplayName("a mount below one shot's charge reports INSUFFICIENT_CHARGE")
    void chargingMountReportsInsufficientCharge() {
        WeaponMountReadiness row = onlyWeapon(
                WeaponKind.BEAM, weaponState(BEAM.shotEnergyCost() - 1, 0, 0, ThermalAlarmLevel.NOMINAL));

        assertEquals(Optional.of(WeaponFaultCode.INSUFFICIENT_CHARGE), row.blocking());
        assertFalse(row.ready());
    }

    @Test
    @DisplayName("a mount on cooldown reports ON_COOLDOWN with the countdown rounded up to whole seconds")
    void cooldownRoundsUpToWholeSeconds() {
        WeaponMountReadiness oneTick = onlyWeapon(WeaponKind.BEAM, weaponState(1000, 0, 1, ThermalAlarmLevel.NOMINAL));
        assertEquals(Optional.of(WeaponFaultCode.ON_COOLDOWN), oneTick.blocking());
        assertEquals(1, oneTick.cooldownSeconds(), "one tick from ready must never read as ready");

        WeaponMountReadiness exact = onlyWeapon(WeaponKind.BEAM, weaponState(1000, 0, 20, ThermalAlarmLevel.NOMINAL));
        assertEquals(1, exact.cooldownSeconds());

        WeaponMountReadiness over = onlyWeapon(WeaponKind.BEAM, weaponState(1000, 0, 21, ThermalAlarmLevel.NOMINAL));
        assertEquals(Optional.of(WeaponFaultCode.ON_COOLDOWN), over.blocking());
        assertEquals(2, over.cooldownSeconds());
    }

    @Test
    @DisplayName("a mount past its tripping heat reports OVERHEATED")
    void overheatedMountReportsOverheated() {
        WeaponMountReadiness row = onlyWeapon(
                WeaponKind.BEAM, weaponState(1000, BEAM.trippingHeat() + 5, 0, ThermalAlarmLevel.CRITICAL));

        assertEquals(Optional.of(WeaponFaultCode.OVERHEATED), row.blocking());
        assertEquals(ThermalAlarmLevel.CRITICAL, row.alarm());
    }

    @Test
    @DisplayName("a destroyed mount reports INOPERATIVE and draws no power even with a share on record")
    void destroyedMountIsInoperativeAndIdle() {
        ShipKey ship = newShip();
        ComponentRecord mount = fixture.destroy(fixture.weapon(
                ship, WeaponKind.BEAM, weaponState(0, 0, 0, ThermalAlarmLevel.NOMINAL)));
        PowerAllocationView view = allocation(ship, Map.of(
                mount.key(), new PowerConsumerShare(200, 200, PowerPriority.NORMAL, PowerShedReason.NONE)));

        WeaponMountReadiness row = report(ship, Optional.of(view)).weapons().get(0);

        assertEquals(Optional.of(WeaponFaultCode.INOPERATIVE), row.blocking());
        assertEquals(PowerFeed.IDLE, row.power());
    }

    @Test
    @DisplayName("each predicted weapon refusal is exactly what WeaponSystem.requestFire answers")
    void weaponPredictionAgreesWithRequestFire() {
        assertWeaponAgreement("ready", readyBeam(), false);
        assertWeaponAgreement("on cooldown", weaponState(1000, 0, 7, ThermalAlarmLevel.NOMINAL), false);
        assertWeaponAgreement("insufficient charge", weaponState(10, 0, 0, ThermalAlarmLevel.NOMINAL), false);
        assertWeaponAgreement("overheated", weaponState(1000, 90, 0, ThermalAlarmLevel.CRITICAL), false);
        assertWeaponAgreement("damaging heat", weaponState(1000, 120, 0, ThermalAlarmLevel.DAMAGING), false);
        assertWeaponAgreement(
                "cooldown outranks empty capacitor", weaponState(0, 0, 3, ThermalAlarmLevel.NOMINAL), false);
        assertWeaponAgreement("destroyed", readyBeam(), true);
    }

    // ---------------------------------------------------------------------------------------
    // Launchers and magazines
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("a launcher reports its magazine's rounds, capacity, and reload countdown")
    void launcherReportsItsMagazine() {
        ShipKey ship = newShip();
        ComponentRecord rack = fixture.launcher(ship, MunitionKind.MISSILE, readyLauncher());
        fixture.magazine(ship, rack.key(), new MagazineState(5, 25, MunitionKind.MISSILE));

        LauncherReadiness row = report(ship, Optional.empty()).launchers().get(0);

        assertEquals(1, row.slot());
        assertEquals(MunitionKind.MISSILE, row.chambered());
        assertEquals(Optional.empty(), row.blocking());
        MagazineReadiness magazine = row.magazine().orElseThrow();
        assertEquals(MunitionKind.MISSILE, magazine.loadedKind());
        assertEquals(5, magazine.rounds());
        assertEquals(MISSILE_MAGAZINE.capacity(), magazine.capacity());
        assertEquals(2, magazine.reloadSeconds(), "25 ticks is two whole seconds, rounded up");
        assertTrue(magazine.operational());
    }

    @Test
    @DisplayName("a magazine below capacity with no countdown running is a whole round away, and a full one is not")
    void idleMagazineReloadCountdown() {
        ShipKey ship = newShip();
        ComponentRecord partial = fixture.launcher(ship, MunitionKind.MISSILE, readyLauncher());
        fixture.magazine(ship, partial.key(), new MagazineState(5, 0, MunitionKind.MISSILE));
        ComponentRecord full = fixture.launcher(ship, MunitionKind.MISSILE, readyLauncher());
        fixture.magazine(ship, full.key(), new MagazineState(MISSILE_MAGAZINE.capacity(), 0, MunitionKind.MISSILE));

        List<LauncherReadiness> rows = report(ship, Optional.empty()).launchers();

        int wholeRound = (MISSILE_MAGAZINE.reloadTicksPerRound() + 19) / 20;
        assertEquals(wholeRound, rows.get(0).magazine().orElseThrow().reloadSeconds());
        assertEquals(0, rows.get(1).magazine().orElseThrow().reloadSeconds());
        assertEquals(2, rows.get(1).slot());
    }

    @Test
    @DisplayName("a launcher with no magazine wired reports LAUNCHER_UNKNOWN and carries no magazine")
    void unwiredLauncherIsLauncherUnknown() {
        ShipKey ship = newShip();
        fixture.launcher(ship, MunitionKind.MISSILE, readyLauncher());

        LauncherReadiness row = report(ship, Optional.empty()).launchers().get(0);

        assertEquals(Optional.of(LauncherFaultCode.LAUNCHER_UNKNOWN), row.blocking());
        assertEquals(Optional.empty(), row.magazine());
    }

    @Test
    @DisplayName("each predicted launcher refusal is exactly what LauncherSystem.requestLaunch answers")
    void launcherPredictionAgreesWithRequestLaunch() {
        assertLauncherAgreement("ready", readyLauncher(), Optional.of(3), false, false);
        assertLauncherAgreement("magazine empty", readyLauncher(), Optional.of(0), false, false);
        assertLauncherAgreement("no magazine", readyLauncher(), Optional.empty(), false, false);
        assertLauncherAgreement(
                "on cooldown", launcherState(0, 9, ThermalAlarmLevel.NOMINAL), Optional.of(3), false, false);
        assertLauncherAgreement(
                "cooldown outranks empty magazine",
                launcherState(0, 9, ThermalAlarmLevel.NOMINAL), Optional.of(0), false, false);
        assertLauncherAgreement(
                "overheated", launcherState(90, 0, ThermalAlarmLevel.CRITICAL), Optional.of(3), false, false);
        assertLauncherAgreement("destroyed magazine", readyLauncher(), Optional.of(3), true, false);
        assertLauncherAgreement("destroyed launcher", readyLauncher(), Optional.of(3), false, true);
    }

    // ---------------------------------------------------------------------------------------
    // Point defense
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("a point-defense mount switched OFF asks for nothing and is not engaging")
    void pointDefenseOffIsIdle() {
        ShipKey ship = newShip();
        fixture.pointDefense(ship, new PointDefenseState(0, 5, ThermalAlarmLevel.NOMINAL, PointDefenseMode.OFF));

        PointDefenseMountReadiness row = report(ship, Optional.empty()).pointDefense().get(0);

        assertEquals(PointDefenseMode.OFF, row.mode());
        assertEquals(PowerFeed.IDLE, row.power());
        assertTrue(row.operational());
    }

    @Test
    @DisplayName("a point-defense mount inside its cooldown is engaging; one out of it is not")
    void pointDefenseEngagingFollowsCooldown() {
        ShipKey ship = newShip();
        ComponentRecord firing = fixture.pointDefense(
                ship, new PointDefenseState(0, 5, ThermalAlarmLevel.NOMINAL, PointDefenseMode.AUTO));
        fixture.pointDefense(ship, new PointDefenseState(0, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.AUTO));
        fixture.destroy(fixture.pointDefense(
                ship, new PointDefenseState(0, 5, ThermalAlarmLevel.NOMINAL, PointDefenseMode.AUTO)));
        PowerAllocationView view = allocation(ship, Map.of(firing.key(), new PowerConsumerShare(
                POINT_DEFENSE.engagementPowerWatts(), POINT_DEFENSE.engagementPowerWatts(),
                PowerPriority.HIGH, PowerShedReason.NONE)));

        List<PointDefenseMountReadiness> rows = report(ship, Optional.of(view)).pointDefense();

        assertTrue(rows.get(0).engaging());
        assertEquals(PowerFeed.FED, rows.get(0).power());
        assertFalse(rows.get(1).engaging());
        assertEquals(PowerFeed.IDLE, rows.get(1).power(),
                "no share means nothing was reserved this tick; whether it is served is next tick's answer");
        assertFalse(rows.get(2).operational());
        assertFalse(rows.get(2).engaging(), "a wreck is not engaging whatever its stale cooldown says");
        assertEquals(PowerFeed.IDLE, rows.get(2).power());
    }

    // ---------------------------------------------------------------------------------------
    // Power
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("power reads FED, SHORT, UNFED or IDLE from the committed share alone")
    void powerFeedMapping() {
        ShipKey ship = newShip();
        WeaponState charging = weaponState(0, 0, 0, ThermalAlarmLevel.NOMINAL);
        ComponentRecord fed = fixture.weapon(ship, WeaponKind.BEAM, charging);
        ComponentRecord shorted = fixture.weapon(ship, WeaponKind.BEAM, charging);
        ComponentRecord isolated = fixture.weapon(ship, WeaponKind.BEAM, charging);
        fixture.weapon(ship, WeaponKind.BEAM, readyBeam());
        ComponentRecord fullButServed = fixture.weapon(ship, WeaponKind.BEAM, readyBeam());
        int demand = BEAM.chargeRateWattsPerTick();
        PowerAllocationView view = allocation(ship, Map.of(
                fed.key(), new PowerConsumerShare(demand, demand, PowerPriority.NORMAL, PowerShedReason.NONE),
                shorted.key(), new PowerConsumerShare(demand, demand / 4, PowerPriority.LOW, PowerShedReason.PRIORITY),
                isolated.key(), new PowerConsumerShare(demand, 0, PowerPriority.HIGH, PowerShedReason.ISOLATED),
                fullButServed.key(), new PowerConsumerShare(
                        demand, demand, PowerPriority.NORMAL, PowerShedReason.NONE)));

        List<WeaponMountReadiness> rows = report(ship, Optional.of(view)).weapons();

        assertEquals(PowerFeed.FED, rows.get(0).power(), "served equals demand");
        assertEquals(PowerFeed.SHORT, rows.get(1).power(), "served below demand");
        assertEquals(PowerFeed.UNFED, rows.get(2).power(), "served nothing because no network reaches it");
        assertEquals(PowerFeed.IDLE, rows.get(3).power(), "no demand and no share");
        assertEquals(PowerFeed.FED, rows.get(4).power(),
                "the committed share is authoritative even once the charge it bought filled the capacitor");
        assertEquals(PowerFeed.IDLE,
                report(ship, Optional.empty()).weapons().get(0).power(),
                "with no allocation at all there is no share to report");
    }

    @Test
    @DisplayName("a zero or priority-shed share is never mistaken for a cut conduit")
    void onlyIsolationIsUnfed() {
        ComponentKey key = new ComponentKey(77L);
        ShipKey ship = new ShipKey(9L);
        assertEquals(PowerFeed.IDLE, TacticalReadinessProjector.powerOf(key, Optional.of(allocation(ship, Map.of(
                key, new PowerConsumerShare(0, 0, PowerPriority.NORMAL, PowerShedReason.NONE))))));
        assertEquals(PowerFeed.SHORT, TacticalReadinessProjector.powerOf(key, Optional.of(allocation(ship, Map.of(
                key, new PowerConsumerShare(200, 0, PowerPriority.LOW, PowerShedReason.PRIORITY))))));
        assertEquals(PowerFeed.SHORT, TacticalReadinessProjector.powerOf(key, Optional.of(allocation(ship, Map.of(
                key, new PowerConsumerShare(200, 0, PowerPriority.HIGH, PowerShedReason.DEGRADED))))));
        assertEquals(PowerFeed.UNFED, TacticalReadinessProjector.powerOf(key, Optional.of(allocation(ship, Map.of(
                key, new PowerConsumerShare(200, 0, PowerPriority.HIGH, PowerShedReason.ISOLATED))))));
    }

    // ---------------------------------------------------------------------------------------
    // Ordering, bounds and quantisation
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("slots start at one and follow the registry's own capability order")
    void slotsFollowCapabilityOrder() {
        ShipKey ship = newShip();
        fixture.weapon(ship, WeaponKind.SPINAL, WeaponState.initial());
        fixture.weapon(ship, WeaponKind.BEAM, WeaponState.initial());
        fixture.weapon(ship, WeaponKind.SPINAL, WeaponState.initial());

        List<WeaponMountReadiness> rows = report(ship, Optional.empty()).weapons();
        List<ComponentRecord> order = fixture.components.byCapability(ship, WeaponTypes.WEAPON_MOUNT);

        assertEquals(3, rows.size());
        for (int index = 0; index < rows.size(); index++) {
            assertEquals(index + 1, rows.get(index).slot());
            WeaponKind registered = ((WeaponExtension) order.get(index).extension().orElseThrow()).kind();
            assertEquals(registered, rows.get(index).kind());
        }
    }

    @Test
    @DisplayName("a hull with more mounts than a report carries counts the excess instead of growing")
    void excessMountsAreCountedNotCarried() {
        ShipKey ship = newShip();
        int excess = 3;
        for (int index = 0; index < TacticalReadinessProjection.MAXIMUM_WEAPONS + excess; index++) {
            fixture.weapon(ship, WeaponKind.BEAM, readyBeam());
        }
        for (int index = 0; index < TacticalReadinessProjection.MAXIMUM_LAUNCHERS + 1; index++) {
            fixture.launcher(ship, MunitionKind.MISSILE, readyLauncher());
        }

        TacticalReadinessProjection report = report(ship, Optional.empty());

        assertEquals(TacticalReadinessProjection.MAXIMUM_WEAPONS, report.weapons().size());
        assertEquals(excess, report.omittedWeapons());
        assertEquals(1, report.weapons().get(0).slot());
        assertEquals(TacticalReadinessProjection.MAXIMUM_WEAPONS,
                report.weapons().get(TacticalReadinessProjection.MAXIMUM_WEAPONS - 1).slot());
        assertEquals(TacticalReadinessProjection.MAXIMUM_LAUNCHERS, report.launchers().size());
        assertEquals(1, report.omittedLaunchers());
        assertEquals(0, report.omittedPointDefense());
    }

    @Test
    @DisplayName("heat and capacitor charge are floored onto the display step, and a full reading stays full")
    void heatAndChargeAreQuantised() {
        ShipKey ship = newShip();
        fixture.weapon(ship, WeaponKind.BEAM, weaponState(349, 79, 0, ThermalAlarmLevel.WARNING));
        fixture.weapon(ship, WeaponKind.BEAM, weaponState(999, BEAM.trippingHeat() + 5, 0, ThermalAlarmLevel.CRITICAL));
        fixture.weapon(ship, WeaponKind.BEAM, weaponState(1000, 1000, 0, ThermalAlarmLevel.DAMAGING));
        fixture.weapon(ship, WeaponKind.BEAM, weaponState(1, 1, 0, ThermalAlarmLevel.NOMINAL));

        List<WeaponMountReadiness> rows = report(ship, Optional.empty()).weapons();

        assertEquals(300, rows.get(0).capacitorPermille(), "349 permille floors to 300");
        assertEquals(950, rows.get(0).heatPermille(), "79 of 80 is 987 permille, floored to 950");
        assertEquals(950, rows.get(1).capacitorPermille(), "999 of 1000 is not shown as full");
        assertEquals(1050, rows.get(1).heatPermille(), "85 of 80 is 1062 permille, floored to 1050");
        assertEquals(1000, rows.get(2).capacitorPermille());
        assertEquals(TacticalReadinessProjection.MAXIMUM_HEAT_PERMILLE, rows.get(2).heatPermille(),
                "heat saturates at its ceiling rather than overflowing the record");
        assertEquals(0, rows.get(3).capacitorPermille());
        assertEquals(0, rows.get(3).heatPermille());
        for (WeaponMountReadiness row : rows) {
            assertEquals(0, row.capacitorPermille() % STEP);
            assertEquals(0, row.heatPermille() % STEP);
        }
    }

    @Test
    @DisplayName("launcher and point-defense heat ride the same display step")
    void launcherAndPointDefenseHeatAreQuantised() {
        ShipKey ship = newShip();
        fixture.launcher(ship, MunitionKind.MISSILE,
                launcherState(MISSILE_RACK.warningHeat() + 7, 0, ThermalAlarmLevel.WARNING));
        fixture.pointDefense(ship, new PointDefenseState(
                POINT_DEFENSE.trippingHeat() / 3, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.AUTO));

        TacticalReadinessProjection report = report(ship, Optional.empty());

        int launcherHeat = report.launchers().get(0).heatPermille();
        int pointDefenseHeat = report.pointDefense().get(0).heatPermille();
        assertEquals(0, launcherHeat % STEP);
        assertEquals(0, pointDefenseHeat % STEP);
        assertEquals(700, launcherHeat, "57 of 80 is 712 permille, floored to 700");
        assertEquals(300, pointDefenseHeat, "a third of the tripping heat is 330 permille, floored to 300");
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /**
     * Projects a single-mount hull, then fires it for real and requires the same answer.
     *
     * <p>The fire request runs after the projection because a successful request commits the shot.
     */
    private void assertWeaponAgreement(String scenario, WeaponState state, boolean destroyed) {
        ShipKey ship = newShip();
        ComponentRecord mount = fixture.weapon(ship, WeaponKind.BEAM, state);
        if (destroyed) {
            mount = fixture.destroy(mount);
        }

        Optional<WeaponFaultCode> predicted = report(ship, Optional.empty()).weapons().get(0).blocking();
        WeaponResult<Void> actual = fixture.weapons.requestFire(
                WeaponCommandOrigin.SERVER, new ShipHandle(ship, ShipEpoch.INITIAL), mount.key(),
                FORWARD, 1L, fixture.tick());

        assertEquals(actual.fault().map(fault -> fault.code()), predicted,
                scenario + ": the console and requestFire must give one answer");
    }

    /**
     * Projects a single-launcher hull, then launches it for real — aimed in arc, target designated —
     * and requires the same answer.
     */
    private void assertLauncherAgreement(
            String scenario,
            LauncherState state,
            Optional<Integer> rounds,
            boolean magazineDestroyed,
            boolean launcherDestroyed) {
        ShipKey ship = newShip();
        ComponentRecord rack = fixture.launcher(ship, MunitionKind.MISSILE, state);
        if (rounds.isPresent()) {
            ComponentRecord magazine = fixture.magazine(
                    ship, rack.key(), new MagazineState(rounds.get(), 0, MunitionKind.MISSILE));
            if (magazineDestroyed) {
                fixture.destroy(magazine);
            }
        }
        if (launcherDestroyed) {
            rack = fixture.destroy(rack);
        }

        LauncherReadiness row = report(ship, Optional.empty()).launchers().get(0);
        LauncherResult<Void> actual = fixture.launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, new ShipHandle(ship, ShipEpoch.INITIAL), rack.key(),
                Optional.of(new TargetRef(new ShipKey(9_999L))), FORWARD, 1L, fixture.tick());

        assertEquals(actual.fault().map(fault -> fault.code()), row.blocking(),
                scenario + ": the console and requestLaunch must give one answer");
        assertEquals(rounds.isPresent(), row.magazine().isPresent(), scenario);
    }

    private WeaponMountReadiness onlyWeapon(WeaponKind kind, WeaponState state) {
        ShipKey ship = newShip();
        fixture.weapon(ship, kind, state);
        List<WeaponMountReadiness> rows = report(ship, Optional.empty()).weapons();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private TacticalReadinessProjection report(ShipKey ship, Optional<PowerAllocationView> allocation) {
        return projector.project(fixture.components, allocation, ship, true).orElseThrow();
    }

    private ShipKey newShip() {
        return new ShipKey(nextShip++);
    }

    private static PowerAllocationView allocation(ShipKey ship, Map<ComponentKey, PowerConsumerShare> attached) {
        return new PowerAllocationView(
                ship, 0L, PowerDegradeReason.NONE, Map.of(), Map.of(), attached, Map.of(), 0);
    }

    private static WeaponState readyBeam() {
        return weaponState(BEAM.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    private static LauncherState readyLauncher() {
        return launcherState(0, 0, ThermalAlarmLevel.NOMINAL);
    }
}
