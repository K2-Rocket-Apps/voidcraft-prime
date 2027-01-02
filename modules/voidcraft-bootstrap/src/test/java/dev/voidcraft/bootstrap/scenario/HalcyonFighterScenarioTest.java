package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.fighter.FighterWing;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The fighter scenario from the command to the stop, and that it flies its own ship and no other (ADR-0196). */
class HalcyonFighterScenarioTest {

    private static final UUID PLAYER = new UUID(7, 7);

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    @DisplayName("one command puts the player in a Halcyon in space that flies as a fighter; stop gives both back")
    void fromTheCommandToTheStop() {
        FighterWing wing = new FighterWing();
        List<UUID> sat = new ArrayList<>();
        List<ShipKey> released = new ArrayList<>();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(
                new HalcyonFighterScenario(wing, sat::add, ship -> {
                    released.add(ship);
                    wing.clear();
                })), harness.systems, stage);
        harness.step(null);
        manager.start("halcyon-fighter", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 63, 0.5), 0f, Optional.of(PLAYER), OptionalInt.of(3)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());

        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        assertEquals(List.of(PLAYER), sat);
        assertEquals(DimensionGravity.SPACE, stage.dimensionOf(PLAYER));
        assertTrue(wing.arena().isPresent(), "she flies as a fighter");
        assertEquals(FighterStyle.DOGFIGHT, wing.arena().orElseThrow().style(), "the style asked for");
        assertEquals(1, run.context().ships().size());

        ShipKey key = run.context().ships().iterator().next().key();
        ShipHandle hers = harness.systems.directory().resolve(key).value().orElseThrow();
        ShipHandle another = new ShipHandle(new ShipKey(key.value() + 1), hers.epoch());
        TickStamp now = new TickStamp(50_000);
        wing.tick(Optional.empty(), harness.systems.directory(), harness.systems.state(), now);
        assertTrue(wing.impulse(hers, now).isPresent(), "her flight is by impulse");
        assertTrue(wing.impulse(another, now).isEmpty(), "no other ship is ever pushed");
        assertTrue(wing.impulse(hers, new TickStamp(50_001)).isEmpty(), "one tick's impulse acts on that tick only");

        manager.stop();
        assertEquals(List.of(key), released);
        assertTrue(wing.impulse(hers, now).isEmpty(), "she is back on the shared flight model");
        assertEquals(FakeShipWorld.OVERWORLD, stage.dimensionOf(PLAYER));
        assertEquals(1, stage.deleted);
    }
}
