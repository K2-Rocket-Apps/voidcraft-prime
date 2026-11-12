package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.AirlockModule;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CrewDoorSystem;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * {@code scenario sandbox ship cosco} and {@code ship tempest} in-process, end to end: the whole USS Cosco, and
 * the whole USS Tempest (Issue #337) — every block her
 * generator emits — is streamed into a ship through the production block commit, discovery authors
 * every component her blocks declare and binds both her bridges' consoles, the atmosphere mirror and
 * both topologies catch up with her, her damage controllers put every interior door on its automatic
 * policy through the Damage Control door key, nobody is left aboard, a crew member walking up to one of
 * her interior doors has it open for them and shut behind them, and a player walking up to one of her
 * airlocks is cycled in by the keeper.
 *
 * <p>Tagged {@code capital}: it runs in {@code ./gradlew capitalScenarioTest} with its own 4 GB heap,
 * not on every build. Her plan is made before the run starts, as a server has made it by the time
 * its survey has found room; the wait for it is the only step this does not exercise.
 */
@Tag("capital")
class SandboxCoscoIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0c0");

    /** Interior doors a hull has at least: the Cosco's thousands, the Tempest's hundreds. */
    private static int minInteriorDoors(HullProfile profile) {
        return switch (profile) {
            case COSCO -> 2_000;
            case TEMPEST -> 400;
        };
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theCapitalHullIsStreamedFittedOpenedAndBoarded(HullProfile profile) {
        long planStart = System.nanoTime();
        CoscoHull hull = CoscoSandbox.plan(profile).join();
        double planSeconds = (System.nanoTime() - planStart) / 1e9;

        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        long start = System.nanoTime();
        List<String> started = manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(profile.id())));
        assertTrue(started.stream().anyMatch(line -> line.startsWith("Your ship: " + profile.shipKey())),
                started.toString());
        ScenarioRun run = manager.active().orElseThrow();
        int ticks = harness.runUntil(manager, 20_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        double seconds = (System.nanoTime() - start) / 1e9;
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        System.out.println(String.format(Locale.ROOT, "%s SANDBOX planned in %.1f s; RUNNING after %d ticks,"
                + " %.1f s wall, heap %d MB", profile.shipKey(), planSeconds, ticks, seconds,
                (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20));
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, profile.shipKey() + " planned",
                profile.shipKey() + " built:", profile.shipKey() + " settled", "interior doors automatic",
                "bus A and bus B run apart", "The " + profile.shipKey() + " is yours",
                "Main bridge: deck 1,", "Tour: bridge at ", "tactical console ", "; battle bridge at ",
                "; engineering at ", "; shuttle bay at ", "; corridor at ", "; turbolift at ");

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip cosco = ctx.ship(profile.shipKey());
        ShipKey ship = cosco.key();

        // Issue #340: a hull whose drydock clamps hold her is not let go after her build, so she stands where it
        // left her until something pushes her; the Cosco is let go and left to settle.
        assertEquals(profile.clampedOnDrydock(), stage.heldStill().contains(ship), "held on her drydock clamps");
        if (profile.clampedOnDrydock()) {
            DogfightScenarioIntegrationTest.assertBeats(stage, profile.shipKey() + " held level on her drydock clamps");
        }
        // Whichever way a capital hull came to rest, the scenario hands her over inside the level tolerance, and a
        // hull outside it fails here: the pose is read from the Ship API's frame, as the live script reads it.
        RestPose handedOver = read.restPose(cosco).orElseThrow(() -> new AssertionError("no pose for " + ship));
        assertTrue(handedOver.isLevel(), profile.shipKey() + " is handed over " + handedOver + ", over the "
                + RestPose.LEVEL_TOLERANCE_DEGREES + " deg a level rest is allowed");
        // ...and a hull so held stands over her six pylons, not on them (they stop CLAMP_CLEARANCE_BLOCKS short of her
        // plating), so the thrust that frees her lifts her clear; the Cosco's reach her plating, as they always did.
        BlockCell origin = ctx.requireSite().cell(0, 1, 0);
        int clearance = profile.clampedOnDrydock() ? CoscoSandbox.CLAMP_CLEARANCE_BLOCKS : 0;
        for (CoscoHull.SupportColumn column : hull.supportColumns()) {
            int x = origin.x() + column.top().x();
            int z = origin.z() + column.top().z();
            var pylon = stage.padsLaid().stream()
                    .filter(pad -> pad.region().min().x() == x && pad.region().max().x() == x
                            && pad.region().min().z() == z && pad.region().max().z() == z)
                    .findFirst().orElseThrow(() -> new AssertionError("no pylon at " + x + ", " + z));
            assertEquals(origin.y() + column.top().y() - clearance, pylon.region().max().y(),
                    profile + " " + column.bearing() + " pylon's top, " + clearance + " blocks short of her plating");
            assertEquals(origin.y(), pylon.region().min().y(), "the pylon stands on the pad");
        }

        // Every block she is made of was committed, exactly as her generator emits it, above the fake
        // stage's 7 x 7 stone plate (her hull-relative y = 0, where she has no blocks of her own)...
        Map<BlockCell, dev.voidcraft.model.block.BlockTypeId> placed = harness.world.placedBlocks(ship);
        long[] mismatched = new long[1];
        for (var section : hull.sections()) {
            hull.fillSection(section, (x, y, z, type, facing) -> {
                if (!type.equals(placed.get(cosco.local(new BlockCell(x, y, z))))) {
                    mismatched[0]++;
                }
            });
        }
        assertEquals(0L, mismatched[0], "every block of hers is in her shipyard as emitted");
        assertEquals(hull.blockCount() + 49, placed.size(), "her blocks, and the plate she was assembled from");
        // ...and discovery authored every component they declare.
        Map<ComponentTypeId, Long> authored = ctx.systems().registry().recordsOf(ship).stream()
                .collect(Collectors.groupingBy(ComponentRecord::typeId, Collectors.counting()));
        for (Map.Entry<ComponentTypeId, Long> wanted : hull.componentCounts().entrySet()) {
            assertEquals(wanted.getValue(), authored.getOrDefault(wanted.getKey(), 0L),
                    wanted.getKey() + ": " + authored);
        }

        // Both bridges bound every console, and nobody is aboard.
        for (StationRole role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN,
                StationRoles.COMPUTER)) {
            assertTrue(ctx.systems().stations().stationsOf(ship, role).size() >= 2,
                    role + " on both bridges: " + ctx.systems().stations().stationsOf(ship, role));
        }
        assertTrue(ctx.crew().seats().isEmpty(), "nobody is aboard once setup is done: " + ctx.crew().seats());
        // ADR-0136 (the Lumen computer fit-out): both cores in her Computer Core room are served, one on each bus,
        // with her buses run apart by her engineer, and a Computer Station is bound on each bridge.
        ShipComputerFit.assertFitted(harness, ship, profile.toString(), 2, 2);

        // Every interior door rests shut on its automatic policy; her airlocks' doors stay shut.
        int automatic = 0;
        ComponentRecord walkedTo = null;
        BlockCell standing = null;
        Map<BlockCell, dev.voidcraft.model.block.BlockTypeId> blocks = harness.world.placedBlocks(ship);
        int airlockDoorsShut = 0;
        List<BlockCell> lockDoors = new java.util.ArrayList<>();
        for (AirlockModule lock : hull.layout().airlocks()) {
            lock.outerDoor().forEach(cell -> lockDoors.add(cosco.local(cell)));
            lock.innerDoor().forEach(cell -> lockDoors.add(cosco.local(cell)));
        }
        int interior = 0;
        for (ComponentRecord door : read.components(ship, AtmosphereTypes.DOOR)) {
            DoorExtension state = door.extension().map(DoorExtension.class::cast).orElseThrow();
            BlockCell c = door.placement().cell();
            BlockCell h = new BlockCell(c.x() - cosco.hullOrigin().x(), c.y() - cosco.hullOrigin().y(),
                    c.z() - cosco.hullOrigin().z());
            if (lockDoors.contains(c)) {
                airlockDoorsShut += state.open() ? 0 : 1;
            } else if (hull.layout().hullDoors().stream().noneMatch(great -> great.contains(h))) {
                interior++;
                automatic += !state.open() && state.controlMode() == DoorControlMode.AUTOMATIC ? 1 : 0;
                if (walkedTo == null && blocks.get(new BlockCell(c.x(), c.y() - 1, c.z())) != null
                        && !AtmosphereTypes.DOOR.equals(read.componentAt(ship, AtmosphereTypes.DOOR,
                                new BlockCell(c.x(), c.y() - 1, c.z())).map(ComponentRecord::typeId).orElse(null))) {
                    // The lowest leaf of a doorway, with deck under it: stand on the deck beside it.
                    for (int[] side : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        BlockCell beside = new BlockCell(c.x() + side[0], c.y(), c.z() + side[1]);
                        if (blocks.get(beside) == null && blocks.get(new BlockCell(beside.x(), beside.y() - 1,
                                beside.z())) != null) {
                            walkedTo = door;
                            standing = beside;
                            break;
                        }
                    }
                }
            }
        }
        assertTrue(interior > minInteriorDoors(profile), interior + " interior doors");
        assertEquals(interior, automatic, "every interior door is automatic, and shut until somebody walks up");
        assertEquals(lockDoors.size(), airlockDoorsShut, "every airlock door is shut");
        assertTrue(read.starved(ship).isEmpty(), "no engine or thruster is starved: " + starvation(ctx, ship));

        // A crew member walks up to one of them (ADR-0049 D8): its doorway opens for them, on its automatic
        // policy still, and shuts once they have gone. With nobody aboard, not one of her doors was looked at.
        assertEquals(0, harness.crewDoorsExamined.getOrDefault(ship, 0), "nobody aboard: no door looked at");
        assertTrue(walkedTo != null, "an interior door with deck beside it");
        ComponentKey leaf = walkedTo.key();
        BlockCell leafCell = walkedTo.placement().cell();
        Optional<ComponentKey> upper = read.componentAt(ship, AtmosphereTypes.DOOR,
                new BlockCell(leafCell.x(), leafCell.y() + 1, leafCell.z())).map(ComponentRecord::key);
        harness.crewAboard.put(ship, List.of(new CrewDoorSystem.Crew(PLAYER,
                new ModelPoint(standing.x() + 0.5, standing.y(), standing.z() + 0.5))));
        int openedAfter = harness.runUntil(manager, 40, () -> doorOf(ctx, ship, leaf).open());
        assertTrue(doorOf(ctx, ship, leaf).open(), "it opened for the crew member beside it at " + standing + ": "
                + harness.doorNotices + " " + doorOf(ctx, ship, leaf));
        assertEquals(DoorControlMode.AUTOMATIC, doorOf(ctx, ship, leaf).controlMode(), "and is still automatic");
        upper.ifPresent(key -> assertTrue(doorOf(ctx, ship, key).open(), "the leaf above it opened with it"));
        int examined = harness.crewDoorsExamined.getOrDefault(ship, 0);
        assertTrue(examined > 0 && examined <= 64, "the doors round one crew member were looked at: " + examined);
        harness.crewAboard.clear();
        int shutAfter = harness.runUntil(manager, CrewDoorSystem.CLOSE_DELAY_TICKS + CrewDoorSystem.RETRY_TICKS * 4,
                () -> !doorOf(ctx, ship, leaf).open());
        System.out.println("COSCO DOORS a crew member at " + standing + " had the door open after " + openedAfter
                + " ticks, looking at " + examined + " door entries a tick; it shut " + shutAfter
                + " ticks after they left");
        assertTrue(!doorOf(ctx, ship, leaf).open(), "it shut behind them: " + doorOf(ctx, ship, leaf));
        upper.ifPresent(key -> assertTrue(!doorOf(ctx, ship, key).open(), "the leaf above it too"));
        assertEquals(DoorControlMode.AUTOMATIC, doorOf(ctx, ship, leaf).controlMode());

        // Her engineer opened every cross-tie: bus A and bus B run apart, each a network with generation,
        // and every open tie stands alone.
        List<ComponentRecord> ties = read.components(ship, PowerTypes.BREAKER);
        assertTrue(ties.size() >= hull.layout().zones().size(), ties.size() + " cross-ties");
        for (ComponentRecord tie : ties) {
            assertTrue(!((PowerLinkExtension) tie.extension().orElseThrow()).closed(), "open: " + tie);
        }
        var power = ctx.systems().power().published(ship).orElseThrow();
        List<dev.voidcraft.model.power.PowerNetworkAggregates> buses = power.aggregates().values().stream()
                .filter(a -> a.nodeCount() > a.breakerCount()).toList();
        assertEquals(2, buses.size(), "two buses: " + buses);
        buses.forEach(bus -> assertTrue(bus.generationCapacity() > 0, "each bus has generation: " + bus));
        assertEquals(ties.size(), power.aggregates().size() - 2, "every other network is one open cross-tie");

        // The production association fed every magazine from the tube the plan put it beside: the nearest.
        List<BlockCell> tubes = hull.systemBlocks(CoscoBlocks.Block.LAUNCHER).stream()
                .map(b -> cosco.local(b.cell())).toList();
        Map<ComponentKey, BlockCell> tubeAt = new java.util.HashMap<>();
        read.components(ship, LauncherTypes.LAUNCHER_MOUNT).forEach(r -> tubeAt.put(r.key(), r.placement().cell()));
        List<ComponentRecord> magazines = read.components(ship, LauncherTypes.MAGAZINE);
        // Two beside every tube her plan lays: fore, aft, and since ADR-0090 D8 her flanks, top and belly too.
        assertEquals(2 * tubes.size(), magazines.size(), "two magazines for each of her " + tubes.size() + " tubes");
        for (ComponentRecord magazine : magazines) {
            BlockCell at = magazine.placement().cell();
            BlockCell nearest = tubes.stream().min(java.util.Comparator.comparingLong(t -> distanceSquared(at, t)))
                    .orElseThrow();
            ComponentKey fed = ((MagazineExtension) magazine.extension().orElseThrow()).feedsLauncher()
                    .orElseThrow(() -> new AssertionError("the magazine at " + at + " feeds nothing"));
            assertEquals(nearest, tubeAt.get(fed), "the magazine at " + at + " feeds the tube beside it");
        }

        // A player walking up to her starboard rim airlock is let in, and stepping into it is cycled through.
        AirlockModule starboard = hull.layout().airlocks().stream()
                .filter(lock -> lock.name().startsWith("Starboard rim")).findFirst().orElseThrow();
        ComponentKey controller = read.componentAt(ship, AtmosphereTypes.AIRLOCK_CONTROLLER,
                cosco.local(starboard.controller())).orElseThrow().key();
        stage.walk(PLAYER, read.world(cosco, cosco.local(starboard.padStanding())).orElseThrow());
        harness.runUntil(manager, 1_600, () -> unlockedTo(ctx, ship, controller, AirlockSide.EXTERIOR));
        assertTrue(unlockedTo(ctx, ship, controller, AirlockSide.EXTERIOR),
                "the lock opened to the outside: " + lock(ctx, ship, controller) + "\n"
                        + String.join("\n", stage.announcements()));
        stage.walk(PLAYER, read.world(cosco, cosco.local(starboard.lock().get(0))).orElseThrow());
        harness.runUntil(manager, 1_600, () -> unlockedTo(ctx, ship, controller, AirlockSide.INTERIOR));
        assertTrue(unlockedTo(ctx, ship, controller, AirlockSide.INTERIOR),
                "the lock opened to the ship: " + lock(ctx, ship, controller));
        DogfightScenarioIntegrationTest.assertBeats(stage,
                "Airlock: cycling to the exterior for you at the Starboard rim airlock",
                "Airlock: cycling to the interior for you at the Starboard rim airlock");

        // Issue #340: the first thrust published for a hull her clamps hold lets her go. Nobody is aboard, so a pilot
        // is seated at her Helm and presses Up.
        if (profile.clampedOnDrydock()) {
            CrewSeat pilot = ctx.crew().seat("clamp pilot", cosco, StationRoles.HELM, true);
            ctx.crew().helm(pilot, dev.voidcraft.adapter.fabric.bridge.HelmManeuvers.UP);
            harness.runUntil(manager, 200, () -> !stage.heldStill().contains(ship));
            assertFalse(stage.heldStill().contains(ship), "the first thrust published for her let her go");
            ctx.crew().release(pilot, ctx.now());
        }

        manager.stop();
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertEquals(0, stage.padsStanding(), "pads and pylons");
        assertEquals(0, stage.liveShips(), "ships");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        assertEquals(0, harness.protection.scoped().size(), "scoped damage claims");
    }

    private static DoorExtension doorOf(ScenarioContext ctx, ShipKey ship, ComponentKey door) {
        return ctx.systems().registry().get(door, ship).orElseThrow().extension().map(DoorExtension.class::cast)
                .orElseThrow();
    }

    private static long distanceSquared(BlockCell a, BlockCell b) {
        long dx = a.x() - b.x();
        long dy = a.y() - b.y();
        long dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static Optional<AirlockStatus> lock(ScenarioContext ctx, ShipKey ship, ComponentKey controller) {
        return ctx.systems().airlocks().last(ship).flatMap(view -> view.airlocks().stream()
                .filter(status -> status.controller().equals(controller)).findFirst());
    }

    private static boolean unlockedTo(ScenarioContext ctx, ShipKey ship, ComponentKey controller, AirlockSide side) {
        return lock(ctx, ship, controller).map(status -> status.phase() == AirlockPhase.UNLOCKED
                && status.target() == side).orElse(false);
    }

    /** Why her starved actuators are starved: a few shares, and every network's flow. */
    private static String starvation(ScenarioContext ctx, ShipKey ship) {
        var starved = new ScenarioReadouts(ctx.systems()).starved(ship);
        if (starved.isEmpty()) {
            return "none";
        }
        StringBuilder out = new StringBuilder(starved.size() + " starved");
        ctx.systems().allocation().last(ship).ifPresent(view -> {
            Map<Object, Long> reasons = starved.stream().map(key -> view.attached().get(key))
                    .collect(Collectors.groupingBy(share -> share == null ? "unattached" : share.reason(),
                            Collectors.counting()));
            out.append(", by reason ").append(reasons);
            starved.stream().limit(5).forEach(key -> out.append("; ").append(key).append(' ')
                    .append(view.attached().get(key)));
            view.flows().values().stream().filter(flow -> flow.generation() + flow.consumption() > 0)
                    .forEach(flow -> out.append("; ").append(flow));
            out.append("; degrade ").append(view.degrade()).append(", isolated demand ")
                    .append(view.isolatedDemand());
        });
        return out.toString();
    }
}
