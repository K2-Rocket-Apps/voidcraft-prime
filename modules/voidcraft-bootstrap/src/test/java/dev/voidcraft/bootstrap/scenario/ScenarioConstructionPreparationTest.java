package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScenarioConstructionPreparationTest {
    @Test
    void refusedPreparationRetainsOneMaterializedHullAndCommitsOnlyAfterAcceptance() throws Exception {
        var harness = new ScenarioHarness();
        var stage = new FakeScenarioStage(harness.world);
        var admitted = new AtomicBoolean();
        var generated = new AtomicInteger();
        var origins = new AtomicInteger();
        var commits = new AtomicInteger();
        List<Long> workloads = new ArrayList<>();
        ShipBlockPort observed = (ShipBlockPort) Proxy.newProxyInstance(ShipBlockPort.class.getClassLoader(),
                new Class<?>[] {ShipBlockPort.class}, (proxy, method, args) -> {
                    if (method.getName().equals("prepareConstruction")) {
                        workloads.add((Long) args[1]);
                        return admitted.get();
                    }
                    if (method.getName().equals("commit")) {
                        assertTrue(admitted.get(), "no hull section may commit before workload preparation");
                        commits.incrementAndGet();
                    }
                    return method.invoke(harness.world.blocks(), args);
                });
        ScenarioSystems systems = withBlocks(harness.systems, observed);
        var definition = new ScenarioDefinition() {
            @Override public String id() { return "prepared-build"; }
            @Override public String title() { return "Prepared build"; }
            @Override public String summary() { return "Real streamed construction preparation"; }
            @Override public ArenaPlan arena() { return new ArenaPlan(-60, 60, -120, 120, 64); }
            @Override public boolean guardsArena() { return false; }
            @Override public List<ScenarioStep> script(ScenarioRun run) {
                List<ScenarioStep> steps = new ArrayList<>();
                steps.add(ScenarioBuild.survey());
                steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "build-pad", r -> {
                    BlockCell cell = r.context().requireSite().cell(0, 0, 0);
                    return BlockRegion.between(new BlockCell(cell.x() - 4, cell.y(), cell.z() - 4),
                            new BlockCell(cell.x() + 4, cell.y(), cell.z() + 4));
                }));
                steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, "Prepared Bastion",
                        r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> {
                            origins.incrementAndGet();
                            return ship.plateCentre();
                        }, (r, ship) -> {
                            generated.incrementAndGet();
                            return BastionHull.blueprint().asSource();
                        }, ScenarioBuild.fitted(List.of())));
                return steps;
            }
        };
        var manager = new ScenarioManager(new ScenarioRegistry().register(definition), systems, stage);
        harness.step(null);
        manager.start(definition.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.empty(), OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 1_000, () -> !workloads.isEmpty() || run.lifecycle().ended());
        assertTrue(!workloads.isEmpty(), () -> run.failure() + "\n" + stage.announcements());
        for (int i = 0; i < 8; i++) { harness.step(manager); }
        assertEquals(1, generated.get(), "a refused advisory must not regenerate 203415 blocks each tick");
        assertEquals(1, origins.get(), "the materialized hull keeps the same origin during retries");
        assertEquals(0, commits.get());
        assertTrue(workloads.size() >= 8);
        assertTrue(workloads.stream().allMatch(count -> count == 203_415L));
        admitted.set(true);
        harness.runUntil(manager, 1_000, () -> commits.get() > 0 || run.lifecycle().ended());
        assertTrue(commits.get() > 0, () -> run.failure() + "\n" + stage.announcements());
        assertEquals(1, generated.get());
        assertEquals(1, origins.get());
        assertTrue(workloads.stream().allMatch(count -> count == 203_415L));
        manager.stop();
    }

    /** The same systems, with every block a scenario commits or reads going through another port. */
    static ScenarioSystems withBlocks(ScenarioSystems source, ShipBlockPort blocks) throws Exception {
        var components = ScenarioSystems.class.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            values[i] = components[i].getName().equals("blocks") ? blocks : components[i].getAccessor().invoke(source);
        }
        return ScenarioSystems.class.getDeclaredConstructor(types).newInstance(values);
    }
}
