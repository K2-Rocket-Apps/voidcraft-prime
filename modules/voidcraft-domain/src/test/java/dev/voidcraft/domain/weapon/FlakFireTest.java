package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.FlakShotEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.NoForeignShips;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.FlakTuning;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #716: a flak cannon's fire spends the capacitor and launches a real unguided shell; a Capital
 * Barrage pays for and launches three, staggered, through exactly the refusals one shot meets.
 */
class FlakFireTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);

    private ComponentRegistry registry;
    private ShieldSystem shields;
    private WeaponFireTestShipPorts ports;
    private WeaponRaycastFixture blocks;
    private DamageEngine damage;
    private WeaponSystem weapons;
    private ShipHandle handle;
    private ProjectileRegistry projectiles;
    private OptionalDouble fuseRange = OptionalDouble.empty();
    private final List<ProjectileLaunchEvent> launches = new ArrayList<>();
    private final List<FlakShotEvent> shots = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        blocks = new WeaponRaycastFixture();
        handle = new ShipHandle(blocks.ship().ship(), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                WeaponRaycastFixture.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ports = new WeaponFireTestShipPorts(handle, frame);
        damage = new DamageEngine(
                ports, ports, blocks, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());
        weapons = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE, Optional.empty());
        projectiles = new ProjectileRegistry();
        weapons.useFlakLaunch(new FlakLaunch(projectiles, (firer, dimension, muzzle, heading) -> fuseRange,
                Optional.of(new ProjectileEffectHook() {
                    @Override
                    public void onLaunch(ProjectileLaunchEvent event) {
                        launches.add(event);
                    }

                    @Override
                    public void onFlakShot(FlakShotEvent event) {
                        shots.add(event);
                    }
                })));
    }

    @Test
    void eachGradeFiresOneUnguidedShellWithItsOwnTuning() {
        int[] energy = {150, 300, 600};
        int[] cooldown = {20, 40, 60};
        int[] heat = {24, 50, 90};
        int[] speed = {12, 10, 8};
        int[] range = {150, 200, 300};
        ComponentGrade[] grades = {ComponentGrade.LIGHT, ComponentGrade.STANDARD, ComponentGrade.CAPITAL};
        for (int i = 0; i < grades.length; i++) {
            ComponentRecord mount = registerFlak(grades[i], ready(grades[i]));
            int before = state(mount).capacitorCharge();
            assertTrue(fire(mount).isAvailable(), grades[i] + " fires");
            WeaponState after = state(mount);
            assertEquals(before - energy[i], after.capacitorCharge(), grades[i] + " pays one shell");
            assertEquals(cooldown[i], after.cooldownRemainingTicks());
            assertEquals(heat[i], after.heat());
        }
        assertTrue(resolve(1L).isEmpty(), "no instant ray: the shot is a shell");
        List<ProjectileState> live = projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD);
        assertEquals(3, live.size());
        for (ProjectileState shell : live) {
            ComponentGrade grade = ProjectileTuning.flakGrade(shell.tuning()).orElseThrow();
            int i = grade == ComponentGrade.LIGHT ? 0 : grade == ComponentGrade.STANDARD ? 1 : 2;
            assertEquals(energy[i], shell.tuning().warhead().energy());
            assertEquals(GuidanceMode.UNGUIDED, shell.tuning().guidanceMode());
            assertTrue(shell.target().isEmpty(), "no hidden homing");
            assertEquals(speed[i], shell.velocity().length(), 1e-9, "leaves the barrel at full speed");
            assertEquals(range[i], shell.tuning().propulsion().maxRangeMetres(), "no lock: maximum fuse");
        }
        assertEquals(3, launches.size());
        assertTrue(launches.stream().allMatch(event -> event.kind() == MunitionKind.FLAK));
        assertEquals(3, shots.size());
    }

    @Test
    void shellLeavesTheBarrelTipAlongTheAimAndDoesNotInheritShipMotion() {
        ComponentRecord mount = registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL));
        ModelVector aim = new ModelVector(1, 0.2, 0);
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, mount.key(), aim, 1L, stamp(1L)).orElseThrow();
        resolve(1L);

        ProjectileState shell = projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).get(0);
        ModelPoint cell = mount.placement().cell().centreInModel();
        WorldPoint centre = new WorldPoint(cell.x(), cell.y(), cell.z());
        double length = Math.sqrt(1.04);
        WorldVector heading = new WorldVector(1 / length, 0.2 / length, 0);
        double barrel = FlakTuning.of(ComponentGrade.CAPITAL).barrelLengthMetres();
        assertEquals(centre.x() + heading.x() * barrel, shell.position().x(), 1e-9);
        assertEquals(centre.y() + heading.y() * barrel, shell.position().y(), 1e-9);
        assertEquals(heading.x() * 8, shell.velocity().x(), 1e-9);
        assertEquals(heading.y() * 8, shell.velocity().y(), 1e-9);
    }

    @Test
    void lockedTargetSetsTheFuseDistanceWithinTheClassRange() {
        ComponentRecord mount = registerFlak(ComponentGrade.STANDARD, ready(ComponentGrade.STANDARD));
        fuseRange = OptionalDouble.of(87.4);
        fire(mount).orElseThrow();
        resolve(1L);
        assertEquals(87, projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).get(0)
                .tuning().propulsion().maxRangeMetres());
        assertEquals(87, shots.get(0).fuseMetres());

        ComponentRecord second = registerFlak(ComponentGrade.STANDARD, ready(ComponentGrade.STANDARD));
        fuseRange = OptionalDouble.of(5_000);
        fire(second).orElseThrow();
        resolve(1L);
        assertEquals(200, shots.get(1).fuseMetres(), "clamped to the class's 200 m");
    }

    @Test
    void refusesWhenNotChargedCoolingOrCritical() {
        assertFault(WeaponFaultCode.INSUFFICIENT_CHARGE,
                fire(registerFlak(ComponentGrade.LIGHT, new WeaponState(149, 0, 0, ThermalAlarmLevel.NOMINAL))));
        assertFault(WeaponFaultCode.ON_COOLDOWN, fire(registerFlak(ComponentGrade.LIGHT,
                new WeaponState(300, 0, 3, ThermalAlarmLevel.NOMINAL))));
        assertFault(WeaponFaultCode.OVERHEATED, fire(registerFlak(ComponentGrade.LIGHT,
                new WeaponState(300, 90, 0, ThermalAlarmLevel.CRITICAL))));
        assertFault(WeaponFaultCode.OUT_OF_ARC, weapons.requestFire(WeaponCommandOrigin.SERVER, handle,
                registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL)).key(),
                new ModelVector(0, 1, 0), 1L, stamp(1L)));
        assertTrue(projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).isEmpty());
        assertTrue(shots.isEmpty());
    }

    @Test
    void clientOriginIsRefused() {
        ComponentRecord mount = registerFlak(ComponentGrade.LIGHT, ready(ComponentGrade.LIGHT));
        assertFalse(weapons.requestFire(WeaponCommandOrigin.CLIENT, handle, mount.key(), FORWARD, 1L, stamp(1L))
                .isAvailable());
        assertEquals(300, state(mount).capacitorCharge());
    }

    @Test
    void capitalBarrageCommitsThreeStaggeredShellsAndPaysForAll() {
        ComponentRecord mount = registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL));
        fuseRange = OptionalDouble.of(120);

        assertTrue(barrage(mount, 10L).isAvailable());
        WeaponState after = state(mount);
        assertEquals(0, after.capacitorCharge(), "three 600 EU shells: 1,800 EU");
        assertEquals(360, after.heat(), "four shots' heat");
        assertEquals(150, after.cooldownRemainingTicks(), "two and a half cooldowns");
        assertEquals(ThermalAlarmLevel.WARNING, after.alarmLevel());

        resolve(10L);
        assertEquals(1, liveShells(), "the first shell leaves at once");
        resolve(13L);
        assertEquals(1, liveShells());
        resolve(14L);
        assertEquals(2, liveShells(), "the second four ticks later");
        resolve(18L);
        assertEquals(3, liveShells(), "the third eight ticks later");
        resolve(30L);
        assertEquals(3, liveShells(), "and no fourth");

        assertEquals(List.of(0, 1, 2), shots.stream().map(FlakShotEvent::barrageIndex).toList());
        assertTrue(shots.stream().allMatch(FlakShotEvent::barrage));
        assertEquals(List.of(120, 126, 114), shots.stream().map(FlakShotEvent::fuseMetres).toList());
        long distinctHeadings = shots.stream().map(shot -> shot.velocity()).distinct().count();
        assertEquals(3, distinctHeadings, "slightly offset trajectories");
        for (FlakShotEvent shot : shots) {
            assertEquals(600, projectiles.get(shot.key()).orElseThrow().tuning().warhead().energy(),
                    "every shell carries a real shell's energy");
            WorldVector v = shot.velocity();
            double off = Math.toDegrees(Math.acos(v.x() / v.length()));
            assertTrue(off < 1.5, "inside the volley's spread, was " + off);
        }
    }

    @Test
    void barrageIsRefusedOffCapitalAndWithoutAFullVolleyOfCharge() {
        assertEquals("BARRAGE_REQUIRES_CAPITAL_FLAK", barrage(
                registerFlak(ComponentGrade.STANDARD, ready(ComponentGrade.STANDARD)), 1L)
                .fault().orElseThrow().detail());
        assertEquals("BARRAGE_REQUIRES_CAPITAL_FLAK", barrage(
                registerFlak(ComponentGrade.LIGHT, ready(ComponentGrade.LIGHT)), 1L)
                .fault().orElseThrow().detail());
        ComponentRecord short1 = registerFlak(ComponentGrade.CAPITAL,
                new WeaponState(1_799, 0, 0, ThermalAlarmLevel.NOMINAL));
        assertFault(WeaponFaultCode.INSUFFICIENT_CHARGE, barrage(short1, 1L));
        assertEquals(1_799, state(short1).capacitorCharge(), "a refused volley spends nothing");
        assertTrue(fire(short1).isAvailable(), "but a single shell still fires");
        resolve(1L);
        assertEquals(1, liveShells());
    }

    @Test
    void barrageNeedsItsSpreadInsideTheArc() {
        ComponentRecord mount = registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL));
        double edge = Math.toRadians(54.5);
        ModelVector nearEdge = new ModelVector(Math.cos(edge), Math.sin(edge), 0);
        assertFault(WeaponFaultCode.OUT_OF_ARC, weapons.requestFlakBarrage(
                WeaponCommandOrigin.SERVER, handle, mount.key(), nearEdge, 1L, stamp(1L)));
        assertTrue(weapons.requestFire(WeaponCommandOrigin.SERVER, handle, mount.key(), nearEdge, 1L, stamp(1L))
                .isAvailable(), "a single shell at the same aim is inside the arc");
    }

    @Test
    void sustainedBarragesClimbToCriticalAndAreRefused() {
        WeaponTuning tuning = FlakTuning.barrage(WeaponTuning.capitalFlak());
        WeaponState state = ready(ComponentGrade.CAPITAL);
        int committed = 0;
        for (int volley = 0; volley < 8; volley++) {
            WeaponResult<WeaponState> fired = WeaponPowerHeatMath.fire(state, tuning);
            if (!fired.isAvailable()) {
                assertEquals(WeaponFaultCode.OVERHEATED, fired.fault().orElseThrow().code());
                break;
            }
            committed++;
            state = fired.orElseThrow();
            for (int t = 0; t < tuning.cooldownTicks(); t++) {
                state = WeaponPowerHeatMath.chargeTick(state, WeaponTuning.capitalFlak(), 150).next();
            }
        }
        assertTrue(committed >= 4 && committed < 8, "sustained Barrages are self-limiting, got " + committed);
    }

    @Test
    void unwiredWeaponSystemRefusesFlakFire() {
        WeaponSystem bare = new WeaponSystem(registry,
                new PowerAllocationSystem(registry, new PowerNetworkSystem(registry,
                        new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new)),
                        Optional.empty()),
                damage, ports, blocks, NoForeignShips.INSTANCE, Optional.empty());
        ComponentRecord mount = registerFlak(ComponentGrade.LIGHT, ready(ComponentGrade.LIGHT));
        WeaponResult<Void> refused =
                bare.requestFire(WeaponCommandOrigin.SERVER, handle, mount.key(), FORWARD, 1L, stamp(1L));
        assertEquals("FLAK_UNWIRED", refused.fault().orElseThrow().detail());
        assertEquals(300, state(mount).capacitorCharge());
    }

    @Test
    void mountTypeRoundTripsAndCodecCarriesTheKind() {
        assertEquals("voidcraft:weapon/flak_mount", WeaponTypes.FLAK_MOUNT.toString());
        assertEquals(WeaponTypes.FLAK_MOUNT, WeaponTypes.typeOf(WeaponKind.FLAK));
        assertEquals(Optional.of(WeaponKind.FLAK), WeaponTypes.kindOf(WeaponTypes.FLAK_MOUNT));
        assertTrue(WeaponTypes.isMountType(WeaponTypes.FLAK_MOUNT));
        assertEquals(ComponentGrade.all(), WeaponTypes.FLAK_GRADES);
        WeaponExtensionCodec codec = new WeaponExtensionCodec(WeaponTypes.FLAK_MOUNT);
        WeaponExtension extension = new WeaponExtension(WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, 500,
                new WeaponState(321, 7, 8, ThermalAlarmLevel.WARNING));
        assertEquals(extension, codec.decode(codec.encode(extension), WeaponExtension.SCHEMA_VERSION));
        assertEquals(WeaponKind.NULLSTAR.ordinal() + 1, WeaponKind.FLAK.ordinal(), "appended, never inserted");
        assertEquals(MunitionKind.NULLSTAR.ordinal() + 1, MunitionKind.FLAK.ordinal(), "appended, never inserted");
    }

    @Test
    void aDesignatedTargetInsideTheArcIsFiredAtRatherThanAlongTheFacing() {
        ComponentRecord mount = registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL));
        ModelVector line = new ModelVector(10, 5, 0);
        assertTrue(singleShotThrough(mount, Optional.of(line)).isEmpty());
        resolve(1L);
        assertEquals(0.0, degrees(shellHeading(), line), 1e-6, "the shell flies at the designation");
    }

    @Test
    void aDesignatedTargetOutsideTheArcIsFiredAtAlongTheArcsNearestEdge() {
        ComponentRecord mount = registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL));
        // 90 degrees off a capital cannon's +X facing, so outside its 55 degree arc.
        assertTrue(singleShotThrough(mount, Optional.of(new ModelVector(0, 10, 0))).isEmpty(),
                "a designated target off the arc is fired at, not refused");
        resolve(1L);
        ModelVector heading = shellHeading();
        double arc = WeaponTuning.forKind(WeaponKind.FLAK, ComponentGrade.CAPITAL).arcToleranceMilliDegrees() / 1000.0;
        assertEquals(arc - 0.1, degrees(heading, FORWARD), 1e-6);
        assertTrue(heading.y() > 0.0, "turned toward the target");
    }

    @Test
    void withNothingDesignatedTheShotFollowsThePayloadsLine() {
        ComponentRecord mount = registerFlak(ComponentGrade.LIGHT, ready(ComponentGrade.LIGHT));
        assertTrue(singleShotThrough(mount, Optional.empty()).isEmpty());
        resolve(1L);
        assertEquals(0.0, degrees(shellHeading(), FORWARD), 1e-6);
    }

    @Test
    void aBarrageAtADesignationOffTheArcIsTurnedInsideItsNarrowerArc() {
        ComponentRecord mount = registerFlak(ComponentGrade.CAPITAL, ready(ComponentGrade.CAPITAL));
        ModelVector line = new ModelVector(0, 10, 0);
        ModelVector single = weapons.flakAimToward(mount, line, false);
        ModelVector barrage = weapons.flakAimToward(mount, line, true);
        assertTrue(degrees(barrage, FORWARD) < degrees(single, FORWARD), "a Barrage keeps room for its spread");
        var handler = new dev.voidcraft.domain.station.FlakBarrageHandler(registry, weapons,
                dev.voidcraft.domain.station.FireCommandObserver.NONE, designating(Optional.of(line), mount));
        assertTrue(handler.apply(command(mount, dev.voidcraft.model.station.StationCommandKinds
                .WEAPON_REQUEST_BARRAGE)).isEmpty(), "a Barrage at a designation off the arc fires");
        resolve(1L);
        assertEquals(0.0, degrees(shellHeading(), barrage), 1e-6);
    }

    @Test
    void aimTowardLeavesANonFlakMountsLineAlone() {
        ComponentRecord mount = registerFlak(ComponentGrade.LIGHT, ready(ComponentGrade.LIGHT));
        ModelVector inArc = new ModelVector(1, 0.5, 0);
        assertEquals(0.0, degrees(weapons.flakAimToward(mount, inArc, false), inArc), 1e-9);
    }

    private Optional<dev.voidcraft.model.station.StationFault> singleShotThrough(ComponentRecord mount,
            Optional<ModelVector> designatedLine) {
        var handler = new dev.voidcraft.domain.station.WeaponFireHandler(registry, weapons,
                dev.voidcraft.domain.station.FireCommandObserver.NONE, designating(designatedLine, mount));
        return handler.apply(command(mount, dev.voidcraft.model.station.StationCommandKinds.WEAPON_REQUEST_FIRE));
    }

    /** A seat whose designation lies along {@code line} from the cannon, or nowhere. */
    private dev.voidcraft.domain.firecontrol.SeatAim designating(Optional<ModelVector> line, ComponentRecord mount) {
        ModelPoint cell = mount.placement().cell().centreInModel();
        return (session, ship, tick) -> line.map(each -> new dev.voidcraft.domain.firecontrol.SeatAim.Target(
                cell.plus(each), new ShipKey(blocks.ship().ship().value() + 1),
                new dev.voidcraft.model.sensor.ContactToken(7L)));
    }

    private dev.voidcraft.domain.station.AdmittedCommand command(ComponentRecord mount,
            dev.voidcraft.model.station.StationCommandKind kind) {
        var actor = new dev.voidcraft.model.actor.ActorKey(5L);
        var key = new dev.voidcraft.model.station.SessionKey(5L, 1L);
        var station = new dev.voidcraft.model.station.StationId(3L);
        var role = dev.voidcraft.model.station.StationRoles.TACTICAL;
        var session = new dev.voidcraft.model.station.StationSession(key, actor, handle.ship(), station, role,
                dev.voidcraft.model.station.StationAccessMode.PHYSICAL,
                dev.voidcraft.model.station.SessionState.OPEN, 1L, 1L);
        var lease = new dev.voidcraft.model.station.ControlLease(1L, handle.ship(), station, role, key, actor,
                dev.voidcraft.model.station.ControlSharing.EXCLUSIVE, 1L, 1000L);
        var envelope = new dev.voidcraft.model.station.CommandEnvelope(key, 1L, kind, handle, station,
                new dev.voidcraft.model.station.CommandTarget.OnComponent(mount.key()),
                new dev.voidcraft.model.station.CommandPayload.WeaponFireRequestPayload(FORWARD));
        return new dev.voidcraft.domain.station.AdmittedCommand(envelope, session, lease, stamp(1L));
    }

    private ModelVector shellHeading() {
        WorldVector v = projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).get(0).velocity();
        return new ModelVector(v.x(), v.y(), v.z());
    }

    private static double degrees(ModelVector a, ModelVector b) {
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, a.dot(b) / (a.length() * b.length())))));
    }

    private int liveShells() {
        return projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).size();
    }

    private static void assertFault(WeaponFaultCode code, WeaponResult<Void> result) {
        assertFalse(result.isAvailable());
        assertEquals(code, result.fault().orElseThrow().code());
    }

    private WeaponResult<Void> fire(ComponentRecord mount) {
        return weapons.requestFire(WeaponCommandOrigin.SERVER, handle, mount.key(), FORWARD, 1L, stamp(1L));
    }

    private WeaponResult<Void> barrage(ComponentRecord mount, long tick) {
        return weapons.requestFlakBarrage(WeaponCommandOrigin.SERVER, handle, mount.key(), FORWARD, 1L,
                stamp(tick));
    }

    private List<?> resolve(long tick) {
        shields.bindActiveFrames(ports, ports, stamp(tick));
        damage.beginTick(stamp(tick));
        return weapons.resolveFire(handle, stamp(tick));
    }

    private WeaponState state(ComponentRecord mount) {
        return ((WeaponExtension) registry.get(mount.key(), mount.ship()).orElseThrow()
                .extension().orElseThrow()).state();
    }

    private static WeaponState ready(ComponentGrade grade) {
        WeaponTuning tuning = WeaponTuning.forKind(WeaponKind.FLAK, grade);
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    private int nextCell;

    private ComponentRecord registerFlak(ComponentGrade grade, WeaponState state) {
        WeaponExtension extension = new WeaponExtension(WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, 500, state);
        return registry.registerGraded(
                blocks.ship().ship(),
                WeaponTypes.FLAK_MOUNT,
                grade,
                new ComponentPlacement(new ModelPoint(0, 0, 2 * nextCell++).containingCell(), FORWARD),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp(1L)).orElseThrow();
    }

    private static TickStamp stamp(long tick) {
        return new TickStamp(tick);
    }
}
