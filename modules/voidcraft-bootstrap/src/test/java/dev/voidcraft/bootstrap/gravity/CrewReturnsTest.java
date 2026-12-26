package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.application.gravity.CrewGravityService.Verdict;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Somebody logs in aboard a ship under way. Their client takes a second and a half to be ready to hear that her field
 * holds them, and as long again to have her deck. Her deck here is 21 wide and 16 long, and she flies along her own
 * +z.
 */
class CrewReturnsTest {

    private static final double EYE = 1.62;
    private static final long ENGINE = 6;
    private static final UUID PLAYER = new UUID(0, 1);
    private static final WorldPoint START = new WorldPoint(-8000, 120, -9000);
    /** Mid-bridge, three metres from her stern. */
    private static final ModelPoint FEET = new ModelPoint(10.5, 11, 3);

    private FakeShipWorld world;
    private ShipKey ship;
    private boolean loaded;
    private boolean powered;
    private CrewGravityService service;
    private CrewReturns returns;

    @BeforeEach
    void buildBridge() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> deck = new LinkedHashMap<>();
        for (int x = 0; x < 21; x++) {
            for (int z = 0; z < 16; z++) {
                deck.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(10, 10, 8), START,
                Rotation.IDENTITY, 1.0), new MassProperties(2_492_800.0, new ModelPoint(10, 10, 8)), deck);
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        GravityGeneratorTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        registry.register(ship, GravityGeneratorTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(10, 11, 8), GravityGeneratorDiscoveryRules.UP),
                GravityGeneratorDiscoveryRules.DEFAULT_HEALTH, ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
        loaded = true;
        powered = true;
        service = new CrewGravityService(world.state(), world.blocks(),
                new ArtificialGravity(registry, (owner, generator) -> powered));
        returns = new CrewReturns(service,
                engine -> loaded && engine == ENGINE ? Optional.of(world.handleOf(ship)) : Optional.empty());
    }

    private void flyTo(double metresPerSecond, int ticks) {
        world.reposition(ship, new WorldPoint(START.x(), START.y(), START.z() + metresPerSecond * ticks / 20.0),
                Rotation.IDENTITY);
        world.setVelocities(ship, new WorldVector(0, 0, metresPerSecond), WorldVector.ZERO);
    }

    @ParameterizedTest(name = "{0} m/s")
    @ValueSource(ints = {3, 10, 30, 250})
    void theyAreStillWhereTheyStoodWhenTheirClientIsReady(int speed) {
        returns.returned(PLAYER, ENGINE, FEET, 0);
        // Where Valkyrien Skies and VsHeldCrew put them as they were loaded.
        WorldPoint player = service.positionAt(world.handleOf(ship), FEET, EYE).orElseThrow();
        for (int tick = 1; tick <= 60; tick++) {
            flyTo(speed, tick);
            player = returns.at(PLAYER, EYE).orElse(player);
            ModelPoint feet = service.feetFromEye(world.handleOf(ship),
                    new WorldPoint(player.x(), player.y() + EYE, player.z()), EYE).orElseThrow();
            assertEquals(FEET.z(), feet.z(), 1e-6, "left behind along her deck, tick " + tick);
            assertEquals(Optional.of(CrewHoldDecision.Evaluation.judged(ENGINE, Verdict.HELD)),
                    returns.judge(PLAYER, tick), "tick " + tick);
        }
        returns.ended(PLAYER);
        assertEquals(Optional.empty(), returns.at(PLAYER, EYE), "their client says where they stand from here on");
    }

    @Test
    void sheMayStillBeLoadingOrPoweringUp() {
        returns.returned(PLAYER, ENGINE, FEET, 0);
        loaded = false;
        Optional<CrewHoldDecision.Evaluation> unknown =
                Optional.of(CrewHoldDecision.Evaluation.judged(ENGINE, Verdict.FRAME_UNAVAILABLE));
        assertEquals(unknown, returns.judge(PLAYER, 20), "not loaded yet");
        assertEquals(Optional.empty(), returns.at(PLAYER, EYE));
        loaded = true;
        powered = false;
        assertEquals(unknown, returns.judge(PLAYER, 40), "her generator has no power yet");
        assertTrue(returns.at(PLAYER, EYE).isPresent(), "they fly with her all the same");
        powered = true;
        assertEquals(Verdict.HELD, returns.judge(PLAYER, 60).orElseThrow().verdict().orElseThrow());
    }

    @Test
    void theyAreNotKeptForNothing() {
        returns.returned(PLAYER, ENGINE, FEET, 0);
        powered = false;
        assertTrue(returns.judge(PLAYER, CrewReturns.POWER_TICKS).isPresent());
        assertEquals(Optional.empty(), returns.judge(PLAYER, CrewReturns.POWER_TICKS + 1), "her field is dead");
        assertEquals(Optional.empty(), returns.of(PLAYER));

        powered = true;
        returns.returned(PLAYER, ENGINE, FEET, 0);
        assertTrue(returns.judge(PLAYER, CrewReturns.WAIT_TICKS).isPresent());
        assertEquals(Optional.empty(), returns.judge(PLAYER, CrewReturns.WAIT_TICKS + 1), "their client is silent");

        returns.returned(PLAYER, ENGINE, FEET, 0);
        returns.retain(Set.of());
        assertEquals(Optional.empty(), returns.of(PLAYER), "they left again");
    }

    @Test
    void theServerMayPutThemElsewhereAboardMeanwhile() {
        ModelPoint lift = new ModelPoint(4.5, 11, 12);
        returns.moved(PLAYER, ENGINE, lift);
        assertEquals(Optional.empty(), returns.of(PLAYER), "somebody who is not returning");
        returns.returned(PLAYER, ENGINE, FEET, 5);
        returns.moved(PLAYER, ENGINE, lift);
        assertEquals(Optional.of(new CrewReturns.Place(ENGINE, lift, 5)), returns.of(PLAYER));
    }

    /**
     * A warp moves her and them in one tick, and nothing can be read of her power until the next (ADR-0171 Amendment
     * 8). Their client has not been told that she holds them, for it cannot listen yet.
     */
    @Test
    void theirShipMayWarpBeforeTheirClientIsReady() {
        returns.returned(PLAYER, ENGINE, FEET, 0);
        assertTrue(returns.placed(PLAYER, Optional.empty(), ENGINE, FEET, Verdict.FIELD_UNKNOWN), "she holds them");
        assertEquals(Optional.of(new CrewReturns.Place(ENGINE, FEET, 0)), returns.of(PLAYER));
    }

    @Test
    void whoIsPutWhereNothingHoldsThemIsNoLongerReturning() {
        returns.returned(PLAYER, ENGINE, FEET, 0);
        assertFalse(returns.placed(PLAYER, Optional.empty(), ENGINE, FEET, Verdict.NO_DECK));
        assertEquals(Optional.empty(), returns.of(PLAYER));

        returns.returned(PLAYER, ENGINE, FEET, 0);
        assertFalse(returns.placed(PLAYER, Optional.empty(), ENGINE + 1, FEET, Verdict.FIELD_UNKNOWN), "another ship");
        assertEquals(Optional.empty(), returns.of(PLAYER));

        assertFalse(returns.placed(PLAYER, Optional.empty(), ENGINE, FEET, Verdict.FIELD_UNKNOWN),
                "nobody she held or was to hold");
    }
}
