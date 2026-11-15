package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The USS Bastion spawned through the real service and streamed through the in-process stage: discovery authors
 * every mount, the live shield bank associates her 48 emitters F12/A8/P8/S8/D6/V6 against its own fitted box
 * (blocker B4), and every magazine is associated with a heavy tube, two per tube (blocker B3's association half).
 * Tagged {@code capital}: run it with {@code ./gradlew capitalScenarioTest}.
 */
@Tag("capital")
class SpawnBastionCapitalTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000ba571");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    @Test
    void aBastionIsSpawnedBuiltAndFittedAsPlanned() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()),
                harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun scenario = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000,
                () -> scenario.lifecycle() == ScenarioLifecycle.RUNNING || scenario.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, scenario.lifecycle(), String.valueOf(scenario.failure()));

        List<String> told = spawns.spawn("bastion", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 20_000, () -> spawns.built(number) || spawns.count() == 0);
        String transcript = String.join("\n", stage.announcements());
        assertTrue(spawns.built(number), "the Bastion was built: " + spawns.spawned() + "\n" + transcript);

        ScenarioShip bastion = spawns.ship(number).orElseThrow();
        // Her streamed build holds her still; built, she must be let go or no thrust can move her (won't-fly bug).
        assertTrue(!stage.heldStill().contains(bastion.key()), "the Bastion is still held static after her build");
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        assertEquals(4, read.components(bastion.key(), WeaponTypes.SPINAL_MOUNT).size(), "spinals");
        assertEquals(24, read.components(bastion.key(), WeaponTypes.BEAM_MOUNT).size(), "beams");
        assertEquals(96, read.components(bastion.key(), WeaponTypes.PHASER_ARRAY).size(), "phasers");
        assertEquals(24, read.components(bastion.key(), LauncherTypes.LAUNCHER_MOUNT).size(), "tubes");
        assertEquals(48, read.components(bastion.key(), ShieldEmitterTypes.EMITTER).size(), "shield emitters");

        harness.runUntil(manager, 200, () -> harness.shields.snapshot(bastion.key()).isAvailable());
        var bank = harness.shields.snapshot(bastion.key()).orElseThrow();
        Map<ShieldRegion, Integer> faces = new HashMap<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            faces.put(region, bank.region(region).emitters().size());
        }
        assertEquals(Map.of(ShieldRegion.FORWARD, 12, ShieldRegion.AFT, 8, ShieldRegion.PORT, 8,
                ShieldRegion.STARBOARD, 8, ShieldRegion.DORSAL, 6, ShieldRegion.VENTRAL, 6), faces,
                "the live bank's emitter association (B4)");

        Map<ComponentKey, Integer> fed = new HashMap<>();
        for (ComponentRecord magazine : read.components(bastion.key(), LauncherTypes.MAGAZINE)) {
            ComponentKey tube = magazine.extension().map(MagazineExtension.class::cast).orElseThrow().feedsLauncher()
                    .orElseThrow(() -> new AssertionError("magazine " + magazine.key() + " feeds no tube"));
            fed.merge(tube, 1, Integer::sum);
        }
        assertEquals(24, fed.size(), "every tube is fed");
        assertTrue(fed.values().stream().allMatch(n -> n == 2), "two magazines a tube: " + fed.values());
        spawns.despawn("all");
    }
}
