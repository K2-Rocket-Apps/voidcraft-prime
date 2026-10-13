package dev.voidcraft.domain.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271's launcher classes against the real {@link LauncherSystem}: a light launcher is a
 * missile rack and nothing else, a capital launcher's torpedo is the heavy torpedo, and a class
 * that cannot fire the round it is fed is refused before anything is spent.
 */
class LauncherClassTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private ComponentRegistry registry;
    private LauncherSystem launchers;
    private ShipKey ship;
    private ShipHandle handle;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        LauncherTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        ShipFrame frame = new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ship = new ShipKey(1L);
        handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipStatePort state = new ShipStatePort() {
            @Override
            public ShipResult<ShipFrame> frameOf(ShipHandle ignored) {
                return ShipResult.of(frame);
            }

            @Override
            public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ignored) {
                throw new UnsupportedOperationException("not needed");
            }
        };
        launchers = new LauncherSystem(registry, allocation, new ProjectileRegistry(), state);
    }

    @Test
    @DisplayName("a light missile rack launches a standard missile")
    void lightRackLaunchesMissiles() {
        ComponentRecord rack = launcher(ComponentGrade.LIGHT, MunitionKind.MISSILE, 0);
        magazine(ComponentGrade.LIGHT, rack.key(), MunitionKind.MISSILE, 1);

        assertTrue(launch(rack).isAvailable());
        ProjectileState round = launchers.resolveLaunches(handle, new TickStamp(1L)).get(0).orElseThrow();
        assertEquals(ProjectileTuning.missileDefaults(), round.tuning());
    }

    @Test
    @DisplayName("a capital tube's torpedo is the heavy torpedo; a standard tube's is the torpedo it always was")
    void capitalTubeLaunchesHeavyTorpedoes() {
        ComponentRecord capital = launcher(ComponentGrade.CAPITAL, MunitionKind.TORPEDO, 0);
        magazine(ComponentGrade.CAPITAL, capital.key(), MunitionKind.TORPEDO, 1);
        ComponentRecord standard = launcher(ComponentGrade.STANDARD, MunitionKind.TORPEDO, 4);
        magazine(ComponentGrade.STANDARD, standard.key(), MunitionKind.TORPEDO, 5);

        assertTrue(launch(capital).isAvailable());
        assertTrue(launch(standard).isAvailable());
        var spawned = launchers.resolveLaunches(handle, new TickStamp(1L));
        assertEquals(ProjectileTuning.heavyTorpedoDefaults(), spawned.get(0).orElseThrow().tuning());
        assertEquals(ProjectileTuning.torpedoDefaults(), spawned.get(1).orElseThrow().tuning());
    }

    @Test
    @DisplayName("a light launcher chambered for torpedoes is refused and spends nothing")
    void lightTorpedoTubeIsRefused() {
        ComponentRecord rack = launcher(ComponentGrade.LIGHT, MunitionKind.TORPEDO, 0);
        ComponentRecord feed = magazine(ComponentGrade.LIGHT, rack.key(), MunitionKind.TORPEDO, 1);

        LauncherResult<Void> refused = launch(rack);

        assertEquals(LauncherFaultCode.MUNITION_UNSUPPORTED, refused.fault().orElseThrow().code());
        assertEquals(rack.revision(), registry.get(rack.key()).orElseThrow().revision(), "no heat was committed");
        assertEquals(feed.revision(), registry.get(feed.key()).orElseThrow().revision(), "no round was consumed");
    }

    @Test
    @DisplayName("a capital tube hand-fed missiles is refused before either component is touched")
    void capitalTubeFedMissilesIsRefused() {
        ComponentRecord tube = launcher(ComponentGrade.CAPITAL, MunitionKind.TORPEDO, 0);
        ComponentRecord feed = magazine(ComponentGrade.CAPITAL, tube.key(), MunitionKind.MISSILE, 1);

        LauncherResult<Void> refused = launch(tube);

        assertEquals(LauncherFaultCode.MUNITION_UNSUPPORTED, refused.fault().orElseThrow().code());
        assertEquals(tube.revision(), registry.get(tube.key()).orElseThrow().revision());
        assertEquals(feed.revision(), registry.get(feed.key()).orElseThrow().revision());
    }

    @Test
    @DisplayName("a standard launcher still launches whatever its magazine holds, as it did before classes")
    void standardLauncherIsUnchanged() {
        ComponentRecord tube = launcher(ComponentGrade.STANDARD, MunitionKind.TORPEDO, 0);
        magazine(ComponentGrade.STANDARD, tube.key(), MunitionKind.MISSILE, 1);
        assertTrue(launch(tube).isAvailable());
        assertEquals(ProjectileTuning.missileDefaults(),
                launchers.resolveLaunches(handle, new TickStamp(1L)).get(0).orElseThrow().tuning());
    }

    @Test
    @DisplayName("a magazine associates only with a launcher of its own class; a stale cross-class link is replaced")
    void magazineAssociationRequiresEqualClasses() {
        ComponentRecord light = launcher(ComponentGrade.LIGHT, MunitionKind.MISSILE, 10);
        ComponentRecord standard = launcher(ComponentGrade.STANDARD, MunitionKind.TORPEDO, 1);
        ComponentRecord capital = launcher(ComponentGrade.CAPITAL, MunitionKind.TORPEDO, 30);

        assertTrue(LauncherMagazineAssociationSystem.compatible(record(ComponentGrade.LIGHT), light));
        assertFalse(LauncherMagazineAssociationSystem.compatible(record(ComponentGrade.LIGHT), standard));
        assertFalse(LauncherMagazineAssociationSystem.compatible(record(ComponentGrade.STANDARD), capital));
        assertTrue(LauncherMagazineAssociationSystem.compatible(record(ComponentGrade.STANDARD), standard));

        // A light magazine sits right beside the standard launcher and still feeds the light one.
        ComponentRecord lightMagazine = magazine(ComponentGrade.LIGHT, standard.key(), MunitionKind.MISSILE, 0);
        ComponentRecord unwired = registry.registerGraded(ship, LauncherTypes.MAGAZINE, ComponentGrade.CAPITAL,
                placement(2), ComponentGrade.CAPITAL.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.empty(), MunitionKind.TORPEDO,
                        new MagazineState(6, 0, MunitionKind.TORPEDO))), ComponentCause.FIXTURE, new TickStamp(0L))
                .orElseThrow();
        LauncherMagazineAssociationSystem association = new LauncherMagazineAssociationSystem(registry);
        // Association reacts to physically placed components; poke it with a registration event.
        association.onComponentEvent(new dev.voidcraft.model.component.ComponentEvent.Registered(
                physical(lightMagazine), new TickStamp(0L), ComponentCause.DISCOVERY));
        association.reconcile(handle, new TickStamp(1L));

        assertEquals(Optional.of(light.key()), feeds(lightMagazine.key()),
                "a cross-class link is stale and the nearest same-class launcher replaces it");
        assertEquals(Optional.of(capital.key()), feeds(unwired.key()), "the capital magazine finds the capital tube");
    }

    private static ComponentRecord record(ComponentGrade grade) {
        return new ComponentRecord(new ComponentKey(999L), new ShipKey(1L), LauncherTypes.MAGAZINE,
                dev.voidcraft.model.component.ComponentOrigin.PHYSICAL, placement(0), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, new dev.voidcraft.model.component.ComponentRevision(1L),
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.empty(), MunitionKind.TORPEDO,
                        new MagazineState(1, 0, MunitionKind.TORPEDO))), new TickStamp(0L), ComponentCause.FIXTURE,
                grade);
    }

    private static ComponentRecord physical(ComponentRecord explicit) {
        return new ComponentRecord(explicit.key(), explicit.ship(), explicit.typeId(),
                dev.voidcraft.model.component.ComponentOrigin.PHYSICAL, explicit.placement(), explicit.health(),
                explicit.operatingState(), explicit.revision(), explicit.extension(), explicit.changedAt(),
                explicit.lastCause(), explicit.grade());
    }

    private Optional<ComponentKey> feeds(ComponentKey magazine) {
        return ((MagazineExtension) registry.get(magazine).orElseThrow().extension().orElseThrow()).feedsLauncher();
    }

    private LauncherResult<Void> launch(ComponentRecord launcher) {
        return launchers.requestLaunch(LauncherCommandOrigin.SERVER, handle, launcher.key(),
                Optional.of(new TargetRef(new ShipKey(99L))), FORWARD, 1L, new TickStamp(1L));
    }

    private static ComponentPlacement placement(int y) {
        return new ComponentPlacement(new BlockCell(0, y, 0), FORWARD);
    }

    private ComponentRecord launcher(ComponentGrade grade, MunitionKind chambered, int y) {
        return registry.registerGraded(ship, LauncherTypes.LAUNCHER_MOUNT, grade, placement(y), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, chambered,
                        new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true))),
                ComponentCause.FIXTURE, new TickStamp(0L)).orElseThrow();
    }

    private ComponentRecord magazine(ComponentGrade grade, ComponentKey feeds, MunitionKind loaded, int y) {
        return registry.registerGraded(ship, LauncherTypes.MAGAZINE, grade, placement(y), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(feeds), loaded,
                        new MagazineState(2, 0, loaded))),
                ComponentCause.FIXTURE, new TickStamp(0L)).orElseThrow();
    }
}
