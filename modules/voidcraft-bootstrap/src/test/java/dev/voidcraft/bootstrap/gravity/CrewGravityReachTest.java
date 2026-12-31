package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Who her field catches and who it keeps, by who they are to it (2026-12-28).
 *
 * <p>The owner, flying near her outside, was caught three blocks off her hull ("pretty close to hull" was asked); a
 * player she held who jumped on her roof, where the field's edge is close above, was let go in mid-air. Her deck here
 * is 64 long and 16 wide at {@code y = 10} (its top at 11), with one standard generator (radius 48) at
 * {@code (8, 11, 8)}, and a short roof at {@code y = 14} over {@code x} 20 to 23, the size of an airlock.
 */
class CrewGravityReachTest {

    private static final double DECK_TOP = 11.0;

    private FakeShipWorld world;
    private ShipKey ship;
    private CrewGravityService service;

    @BeforeEach
    void buildDeck() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < 64; x++) {
            for (int z = 0; z < 16; z++) {
                blocks.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
            }
        }
        for (int x = 20; x < 24; x++) {
            for (int z = 6; z < 10; z++) {
                blocks.put(new BlockCell(x, 14, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(32, 10, 8),
                new WorldPoint(1000, 120, 1000), Rotation.IDENTITY, 1.0),
                new MassProperties(1_000_000.0, new ModelPoint(32, 10, 8)), blocks);
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        GravityGeneratorTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        registry.register(ship, GravityGeneratorTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(8, 11, 8), GravityGeneratorDiscoveryRules.UP),
                GravityGeneratorDiscoveryRules.DEFAULT_HEALTH, ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
        service = new CrewGravityService(world.state(), world.blocks(),
                new ArtificialGravity(registry, (owner, generator) -> true));
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    @Test
    void flyingInOverHerHullTheyAreCaughtOnlyCloseToIt() {
        ModelPoint near = new ModelPoint(12.5, DECK_TOP + 0.8, 8.5);
        ModelPoint off = new ModelPoint(12.5, DECK_TOP + 1.5, 8.5);
        ModelPoint further = new ModelPoint(12.5, DECK_TOP + 2.8, 8.5);
        assertEquals(Verdict.HELD, service.judge(handle(), near, false, true));
        assertEquals(Verdict.NO_DECK, service.judge(handle(), off, false, true),
                "a block and a half off her outside, a passer-by is not caught");
        assertEquals(Verdict.NO_DECK, service.judge(handle(), further, false, false));
        assertEquals(Verdict.HELD, service.judgeAt(handle(), further),
                "the old reach, still used where nobody's standing to her is known, catches three blocks off");
    }

    @Test
    void floatingInUnderHerOwnCeilingTheyAreCaughtAsBefore() {
        // In the airlock: the roof at y = 14 is over the head, so she is inside her.
        ModelPoint inLock = new ModelPoint(21.5, DECK_TOP + 1.5, 7.5);
        assertEquals(Verdict.HELD, service.judge(handle(), inLock, false, true));
        assertEquals(Verdict.HELD, service.judge(handle(), new ModelPoint(21.5, DECK_TOP + 2.0, 7.5), false, false));
        // Beside the roof, as high off the deck, she is outside her.
        assertEquals(Verdict.NO_DECK, service.judge(handle(), new ModelPoint(26.5, DECK_TOP + 1.5, 7.5), false, true));
    }

    @Test
    void heldAndNotFlyingAStepDownOrAJumpLandsThemOnHer() {
        ModelPoint high = new ModelPoint(12.5, DECK_TOP + 10, 8.5);
        assertEquals(Verdict.HELD, service.judge(handle(), high, true, false),
                "a drop of ten blocks onto her own deck is still hers");
        assertEquals(Verdict.NO_DECK, service.judge(handle(), new ModelPoint(12.5, DECK_TOP + 17, 8.5), true, false));
    }

    @Test
    void heldButFlyingAwayOnPurposeTheyAreLetGo() {
        assertEquals(Verdict.NO_DECK, service.judge(handle(), new ModelPoint(12.5, DECK_TOP + 4, 8.5), true, true));
        assertEquals(Verdict.HELD, service.judge(handle(), new ModelPoint(12.5, DECK_TOP + 2.5, 8.5), true, true));
    }

    @Test
    void aJumpThatCarriesTheFeetOutOfTheFieldIsHeldWhereTheyWillLandInIt() {
        // 47.5 m from the generator along her deck the landing is in the field; 8.5 m above it the feet are not.
        ModelPoint jumped = new ModelPoint(56.0, DECK_TOP + 8.5, 8.5);
        assertEquals(Verdict.NO_FIELD, service.judgeAt(handle(), jumped), "the feet are out of the field");
        assertEquals(Verdict.HELD, service.judge(handle(), jumped, true, false));
        assertEquals(Verdict.NO_FIELD, service.judge(handle(), jumped, true, true),
                "flying out of the field is leaving it");
        assertEquals(Verdict.NO_FIELD, service.judge(handle(), jumped, false, false),
                "nobody is caught from outside the field");
        // Past the field's edge on her deck the landing is out of it too, so the jump leaves it.
        assertEquals(Verdict.NO_FIELD, service.judge(handle(), new ModelPoint(60.0, DECK_TOP + 8.5, 8.5), true, false));
    }
}
