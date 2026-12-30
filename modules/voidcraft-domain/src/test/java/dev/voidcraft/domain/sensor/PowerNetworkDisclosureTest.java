package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PowerNetworkDisclosureTest {
    private static final ShipKey TARGET = SweepFixtures.TARGET_SHIP;
    private static final ShipKey OWN = SweepFixtures.OBSERVER_SHIP;
    private final SweepFixtures.World scene = new SweepFixtures.World();
    private final PowerNetworkSystem power = new PowerNetworkSystem(scene.registry,
            new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
    private final ObserverContext seat = SweepFixtures.observer(2L, OWN, SweepFixtures.tactical());
    private final TargetSolutionService solutions =
            new TargetSolutionService(scene.ledger, scene.discovered, TargetSolutionTuning.DEFAULT);

    @Test
    void onlyPublishedVisibleNodesAreOrderedAndACutKeepsItsLabelButInvalidatesTheOldVersion() {
        powerUp();
        node(PowerTypes.STORAGE, 0, 30);
        ComponentRecord cable = node(PowerTypes.CONDUIT, 1, 0);
        node(PowerTypes.GENERATOR, 2, 80);
        node(PowerTypes.GENERATOR, 6, 80);
        var sweep = startSurvey();
        run(sweep, 10, 410);
        assertTrue(readings().isEmpty(), "pending graphs cannot disclose a manufactured network");
        publish();
        run(sweep, 410, 510);
        assertEquals(2, readings().size());
        ObserverContext peer = SweepFixtures.observer(5L, OWN, SweepFixtures.science());
        scene.ledger.register(peer);
        scene.ledger.share(new TickStamp(510L), 10);
        ContactRecord shared = scene.ledger.knowledgeOf(peer.id()).orElseThrow().of(TARGET).orElseThrow();
        assertTrue(shared.believed().stream().noneMatch(field -> field.field() == KnowledgeField.POWER_TOPOLOGY),
                "a peer cannot inherit another observer's network selection labels");
        PowerNetworkReading first = readings().get(0);
        assertEquals(0b1011, first.members(), "storage, adjacent generator, conduit");
        TickStamp now = new TickStamp(510);
        AimSpec.Salvo aim = AimSpec.Salvo.network(first.index(), first.version(), true, false);
        assertEquals(aim, AimSpec.decode(aim.kind(), aim.argument()));
        TargetDesignation designation = TargetDesignation.of(contact().token(), aim, now);
        assertEquals(List.of(SubsystemClass.POWER_PLANT, SubsystemClass.POWER_STORAGE, SubsystemClass.POWER),
                solutions.systemEntries(seat, designation, now).stream().map(entry -> entry.subsystemClass()).toList());
        assertFalse(solutions.solve(seat, designation, new TickStamp(4000)).resolved());
        scene.registry.remove(cable.key(), TARGET, cable.revision(), ComponentCause.FIXTURE, now).orElseThrow();
        run(sweep, 510, 580);
        assertTrue(readings().isEmpty(), "no selectable stale network while recomputing a cut");
        assertFalse(solutions.solve(seat, designation, new TickStamp(580)).resolved());
        publish();
        run(sweep, 580, 620);
        PowerNetworkReading after = readings().get(0);
        assertEquals(first.index(), after.index());
        assertEquals(0b0011, after.members(), "both pieces retain the order label");
        assertTrue(after.version() > first.version());
        assertFalse(solutions.solve(seat, designation, new TickStamp(620)).resolved());
        assertTrue(solutions.solve(seat, designation.withAim(AimSpec.Salvo.network(
                after.index(), after.version(), false, false)), new TickStamp(620)).resolved());
    }

    @Test
    void legacyCountsAndMalformedOrUnversionedPicksCannotNameANetwork() {
        assertTrue(PowerNetworkReading.decode(new DisclosedValue.Exact(64)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> AimSpec.Salvo.network(1, 0, false, false));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.Salvo.network(9, 1, false, false));
        assertThrows(IllegalArgumentException.class, () -> AimSpec.decode(5, -1));
    }

    @Test
    void extraReactorsBelongOnlyToTheirPublishedNetworkAndAnOldOrderCannotSurviveACut() {
        powerUp();
        for (int i = 0; i < 23; i++) {
            node(PowerTypes.GENERATOR, i, 80);
        }
        var cable = node(PowerTypes.CONDUIT, 23, 0);
        node(PowerTypes.STORAGE, 24, 30);
        var sweep = startSurvey();
        publish();
        run(sweep, 10, 510);
        var bus = readings().get(0);
        var now = new TickStamp(510);
        var aim = AimSpec.Salvo.network(bus.index(), bus.version(), false, false);
        var order = TargetDesignation.of(contact().token(), aim, now);
        var members = solutions.systemEntries(seat, order, now);
        assertEquals(24, members.size());
        var observation = contact().lastObserved();
        var extra = scene.discovered.detailOf(seat.id(), TARGET, observation);
        assertFalse(extra.cells().isEmpty());
        var peer = SweepFixtures.observer(5L, OWN, SweepFixtures.tactical());
        assertEquals(0, scene.discovered.networkOf(peer.id(), TARGET, observation, extra.cells().get(0)));
        scene.registry.remove(cable.key(), TARGET, cable.revision(), ComponentCause.FIXTURE, now).orElseThrow();
        publish();
        run(sweep, 510, 630);
        assertTrue(solutions.systemEntries(seat, order, new TickStamp(630)).isEmpty());
        var changed = readings().get(0);
        assertTrue(changed.version() > bus.version());
        assertEquals(bus.members(), changed.members());
        var fresh = order.withAim(AimSpec.Salvo.network(changed.index(), changed.version(), false, false));
        assertEquals(23, solutions.systemEntries(seat, fresh, new TickStamp(630)).size());
    }

    private void powerUp() {
        scene.registry.addListener(power);
        ShipHandle a = new ShipHandle(TARGET, ShipEpoch.INITIAL);
        ShipHandle b = new ShipHandle(TARGET, a.epoch().next());
        ShipHandle c = new ShipHandle(TARGET, b.epoch().next());
        power.onLifecycleTransition(new ShipLifecycleTransition(a, b, ShipLifecycleState.UNTRACKED,
                ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1L)));
        power.onLifecycleTransition(new ShipLifecycleTransition(b, c, ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(2L)));
    }

    private SensorSweep startSurvey() {
        SweepFixtures.surveyArray(scene.registry, OWN, SensorMode.ACTIVE);
        scene.world.at(OWN, WorldPoint.ORIGIN);
        scene.world.present(SweepFixtures.candidate(TARGET, new WorldPoint(0, 0, -200), EmissionProfile.SILENT));
        scene.ledger.register(seat);
        ComponentTruthContributor truth =
                new ComponentTruthContributor(scene.registry, SubsystemCatalog.builtIn(), power);
        return new SensorSweep(scene.ledger, scene.suites, scene.world,
                new PhysicalTruthAssembler(List.of(truth)), truth, scene.discovered, scene.spoof,
                SensorEnvironment.CLEAR, SensorSweepBudget.DEFAULT, ScanThresholds.DEFAULT, EmissionTuning.DEFAULT);
    }

    private void publish() {
        for (int i = 0; i < 20 && (!power.computed(TARGET) || power.dirty(TARGET)); i++) {
            power.pumpTopology();
        }
        assertFalse(power.dirty(TARGET));
    }

    private ComponentRecord node(ComponentTypeId type, int x, int watts) {
        return SweepFixtures.install(scene.registry, TARGET, type, new BlockCell(x, 0, 0),
                new ModelVector(0, 1, 0), new ComponentHealth(100, 100),
                Optional.of(new PowerLinkExtension(type, watts, 16, true)));
    }

    private void run(SensorSweep sweep, int start, int end) {
        for (int i = start; i < end; i++) {
            sweep.tick(new TickStamp(i));
        }
    }

    private ContactRecord contact() {
        return scene.ledger.knowledgeOf(seat.id()).orElseThrow().of(TARGET).orElseThrow();
    }

    private List<PowerNetworkReading> readings() {
        return contact().believed().stream().filter(field -> field.field() == KnowledgeField.POWER_TOPOLOGY)
                .map(field -> PowerNetworkReading.decode(field.value()).orElseThrow()).toList();
    }
}
