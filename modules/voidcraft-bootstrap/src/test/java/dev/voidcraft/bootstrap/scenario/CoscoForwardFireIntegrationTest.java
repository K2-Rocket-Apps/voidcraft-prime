package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The owner's report from aboard the USS Cosco: with the Endeavour in the forward viewscreen, "my weapons
 * don't fire in front". Her main bridge's Tactical console designates a ship dead ahead of her bow and presses
 * FIRE ALL BEARING, exactly the command its key sends, and every bank's answer and every shot's end is read
 * from the fire-result ledger and the weapon system.
 */
@Tag("capital")
class CoscoForwardFireIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f0e1");

    @Test
    void herForwardWeaponsFireAtAShipDeadAhead() {
        CoscoHull hull = CoscoSandbox.plan().join();
        ScenarioHarness harness = new ScenarioHarness(dev.voidcraft.application.damage.UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(CommandShips.COSCO.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip cosco = ctx.ship(CoscoSandbox.COSCO);
        ScenarioShip drone = ctx.ship(SandboxScenario.DRONE);
        BlockRegion bounds = hull.bounds();

        // The Endeavour, 200 m off her bow on the ground: where the forward viewscreen shows her.
        ModelPoint ahead = new ModelPoint(
                cosco.hullOrigin().x() + (bounds.min().x() + bounds.max().x()) / 2.0,
                cosco.hullOrigin().y() + bounds.min().y(),
                cosco.hullOrigin().z() + bounds.max().z() + 200.0);
        WorldPoint origin = read.frame(cosco).orElseThrow().toWorld(ahead);
        List<String> lines = spawns.spawn("endeavour", FakeShipWorld.OVERWORLD,
                new WorldPoint(origin.x(), FakeScenarioStage.SURFACE_Y + 1, origin.z()), 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(lines.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 6_000, () -> spawns.built(number) || spawns.count() == 0);
        assertTrue(spawns.built(number), spawns.spawned() + "\n" + stage.announcements());
        ScenarioShip endeavour = spawns.ship(number).orElseThrow();
        ctx.systems().damage().watch(cosco.key());
        ctx.systems().damage().watch(endeavour.key());

        Map<String, Integer> ends = new TreeMap<>();
        harness.weapons.addShotObserver(shot -> {
            if (shot.source().equals(cosco.key())) {
                ends.merge(shot.end() + shot.struck().map(k -> " ship#" + k.value()).orElse(""), 1, Integer::sum);
            }
        });

        CrewSeat gunner = ctx.crew().seat("Cosco gunner", cosco, StationRoles.TACTICAL, true);
        harness.runUntil(manager, 400, () -> false);
        for (ScenarioShip target : List.of(drone, endeavour)) {
            for (int press = 0; press < 12 && !ctx.crew().designated(gunner).filter(target.key()::equals)
                    .isPresent(); press++) {
                ctx.crew().nextTarget(gunner);
                harness.runUntil(manager, 20, () -> false);
            }
            assertEquals(Optional.of(target.key()), ctx.crew().designated(gunner), target.name() + " designated");
            ends.clear();
            int hitsBefore = read.shieldTally(target.key()).hits();
            var action = ctx.crew().bankKey(gunner, TacticalBankButtons.FIRE_ALL_BEARING);
            harness.runUntil(manager, 10, () -> false);
            SalvoResult salvo = harness.fireResults.salvoOf(gunner.session()).orElseThrow();
            StringBuilder banks = new StringBuilder();
            for (var bank : salvo.banks()) {
                banks.append("\n    ").append(bank.bank()).append(':');
                for (SalvoCount count : SalvoCount.values()) {
                    if (bank.counts().get(count.ordinal()) > 0) {
                        banks.append(' ').append(count).append('=').append(bank.counts().get(count.ordinal()));
                    }
                }
            }
            WorldPoint at = read.frame(target).orElseThrow().worldAnchor();
            ModelPoint inHers = read.frame(cosco).orElseThrow().toModel(at);
            System.out.printf(Locale.ROOT, "FORWARD at %s %s, in her hull (%.0f, %.0f, %.0f) of %s: %s%n"
                            + "  salvo refused=%s fired=%d hit=%d%s%n  shot ends %s; shield hits %d%n",
                    target.name(), at, inHers.x() - cosco.hullOrigin().x(), inHers.y() - cosco.hullOrigin().y(),
                    inHers.z() - cosco.hullOrigin().z(), bounds, action.describe(), salvo.refused(),
                    salvo.total(SalvoCount.FIRED), salvo.total(SalvoCount.HIT), banks, ends,
                    read.shieldTally(target.key()).hits() - hitsBefore);
            // Her bow arrays fire at a ship dead ahead of her and the shots strike it: with a 192 m reach a ship
            // 250 m off her bow was out of range of every energy mount she has (ADR-0095 D8).
            assertTrue(salvo.total(SalvoCount.FIRED) >= 4, target.name() + ": her forward weapons fire" + banks);
            assertTrue(ends.keySet().stream().anyMatch(end -> end.startsWith(
                    WeaponShotObserver.End.FOREIGN_FIELD + " ship#" + target.key().value())
                    || end.startsWith(WeaponShotObserver.End.FOREIGN_HULL + " ship#" + target.key().value())),
                    target.name() + ": and strike it: " + ends);
        }
        // The Endeavour is a ship no claim names, and her shields take every strike (the drone's claim names the
        // player, not this test's scripted gunner, so its strikes are refused at commit).
        assertTrue(read.shieldTally(endeavour.key()).hits() >= 4, read.shieldSummary(endeavour.key()));
    }
}
