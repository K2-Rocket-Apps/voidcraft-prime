package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.gravity.GravityPowerPort;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * ADR-0079's server half: where a ship's artificial gravity reaches, and who it holds.
 *
 * <p>Driven through the fake ship world's real frame and block ports and a real component registry,
 * with the ship rolled so that "below the feet along the ship's down" and "below along the world's
 * down" are different cells. A rule that confused them would pass on a level ship and fail here.
 */
class CrewGravityTest {

    private static final double EYE = 1.62;
    private static final BlockCell GENERATOR = new BlockCell(8, 11, 8);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private final Set<ComponentKey> unpowered = new HashSet<>();
    private ArtificialGravity gravity;
    private CrewGravityService service;

    @BeforeEach
    void buildShip() {
        world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> deck = new LinkedHashMap<>();
        for (int x = 0; x < 64; x++) {
            for (int z = 0; z < 16; z++) {
                deck.put(new BlockCell(x, 10, z), FakeShipWorld.STONE);
            }
        }
        ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(32, 10, 8),
                        new WorldPoint(0, 120, 0), Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(70)), 1.0),
                new MassProperties(1_024_000.0, new ModelPoint(32, 10, 8)), deck);
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        GravityGeneratorTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        gravity = new ArtificialGravity(registry, (owner, generator) -> !unpowered.contains(generator));
        service = new CrewGravityService(world.state(), world.blocks(), gravity);
    }

    private ComponentRecord generatorAt(BlockCell cell) {
        return registry.register(ship, GravityGeneratorTypes.GENERATOR,
                new ComponentPlacement(cell, GravityGeneratorDiscoveryRules.UP),
                GravityGeneratorDiscoveryRules.DEFAULT_HEALTH, ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
    }

    /** The world eye of someone standing upright on the deck at a ship-local cell. */
    private WorldPoint eyeStandingOn(int x, int z) {
        return world.frameOf(ship).toWorld(new ModelPoint(x + 0.5, 11.0 + EYE, z + 0.5));
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    @Test
    void aPlayerStandingOnTheDeckInsideAPoweredFieldIsHeld() {
        generatorAt(GENERATOR);

        assertTrue(service.held(handle(), eyeStandingOn(10, 8), EYE));
        assertTrue(gravity.sourceAt(ship, new ModelPoint(10.5, 11, 8.5)).isPresent());
    }

    @Test
    void theFieldEndsAtItsRadius() {
        generatorAt(GENERATOR);
        int radius = GravityGeneratorTypes.TUNING.radiusBlocks();

        assertTrue(service.held(handle(), eyeStandingOn(8 + radius - 2, 8), EYE));
        assertFalse(service.held(handle(), eyeStandingOn(8 + radius + 2, 8), EYE));
    }

    @Test
    void noGeneratorMeansNoFieldAndAnUnpoweredOneProjectsNothing() {
        assertFalse(service.held(handle(), eyeStandingOn(10, 8), EYE));

        ComponentRecord generator = generatorAt(GENERATOR);
        unpowered.add(generator.key());
        assertFalse(service.held(handle(), eyeStandingOn(10, 8), EYE));

        unpowered.clear();
        assertTrue(service.held(handle(), eyeStandingOn(10, 8), EYE));
    }

    @Test
    void aFieldWhosePowerIsNotWorkedOutYetIsNotKnownToBeGone() {
        unpowered.add(generatorAt(GENERATOR).key());
        boolean[] known = {false};
        service = new CrewGravityService(world.state(), world.blocks(),
                new ArtificialGravity(registry, new GravityPowerPort() {
                    @Override
                    public boolean powered(ShipKey owner, ComponentKey generator) {
                        return !unpowered.contains(generator);
                    }

                    @Override
                    public boolean known(ShipKey owner) {
                        return known[0];
                    }
                }));
        ModelPoint feet = new ModelPoint(10.5, 11, 8.5);

        CrewGravityService.Verdict moved = service.judgeAt(handle(), feet);
        assertTrue(moved.transientUnknown(), "a warp has just moved her: " + moved);
        known[0] = true;
        assertEquals(CrewGravityService.Verdict.NO_FIELD, service.judgeAt(handle(), feet), "her power really is off");
        unpowered.clear();
        assertTrue(service.judgeAt(handle(), feet).held());
    }

    @Test
    void aDestroyedGeneratorIsCoveredByARedundantOne() {
        ComponentRecord forward = generatorAt(GENERATOR);
        generatorAt(new BlockCell(40, 11, 8));
        registry.update(forward.key(), ship, forward.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, Optional.empty(), ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(2L)).orElseThrow();

        assertTrue(service.held(handle(), eyeStandingOn(10, 8), EYE), "the aft generator still reaches");
        assertEquals(40, gravity.sourceAt(ship, new ModelPoint(10.5, 11, 8.5)).map(key ->
                registry.get(key).orElseThrow().placement().cell().x()).orElseThrow());
    }

    @Test
    void aPlayerInsideTheRadiusButOverNothingIsNotHeld() {
        generatorAt(GENERATOR);
        // Beside the hull, inside the field's reach, with no deck under the feet: claim is not
        // occupancy (ADR-0006), and reach is not being aboard.
        WorldPoint besideTheHull = world.frameOf(ship).toWorld(new ModelPoint(10.5, 11.0 + EYE, 30.5));

        assertFalse(service.held(handle(), besideTheHull, EYE));
    }

    @Test
    void theBodyStillOverlappingADeckEdgeIsHeldUntilItsWholeFootprintLeaves() {
        generatorAt(GENERATOR);

        assertTrue(service.heldAt(handle(), new ModelPoint(10.5, 11, 16.2)),
                "the player's centre is beyond the deck but their collision footprint still overlaps it");
        assertFalse(service.heldAt(handle(), new ModelPoint(10.5, 11, 16.31)),
                "the entire footprint has left the deck");
    }

    @Test
    void aBottomSlabHoldsAtItsActualTopButNoncollidingOccupancyDoesNot() {
        generatorAt(GENERATOR);
        BlockCell cell = new BlockCell(10, 10, 8);
        service = new CrewGravityService(world.state(), new ShapePort(world.blocks(),
                Map.of(cell, List.of(new BlockCollisionBox(0, 0, 0, 1, 0.5, 1)))), gravity);
        assertTrue(service.heldAt(handle(), new ModelPoint(10.5, 10.5, 8.5)));
        assertFalse(service.heldAt(handle(), new ModelPoint(10.5, 10.4, 8.5)),
                "being inside a collision shape is not standing over its top");

        service = new CrewGravityService(world.state(), new ShapePort(world.blocks(), Map.of()), gravity);
        assertFalse(service.heldAt(handle(), new ModelPoint(10.5, 11, 8.5)),
                "occupied noncolliding blocks are not a floor");
    }

    @Test
    void aPartialShapeOnlySupportsThePartOfTheFootprintThatActuallyOverlapsIt() {
        generatorAt(GENERATOR);
        BlockCell cell = new BlockCell(10, 10, 8);
        service = new CrewGravityService(world.state(), new ShapePort(world.blocks(),
                Map.of(cell, List.of(new BlockCollisionBox(0.4, 0, 0.4, 0.6, 1, 0.6)))), gravity);
        assertTrue(service.heldAt(handle(), new ModelPoint(10.85, 11, 8.5)));
        assertFalse(service.heldAt(handle(), new ModelPoint(11.0, 11, 8.5)),
                "the empty part of the occupied cell cannot hold a walker");
    }

    /** Real fake-world lifecycle/occupancy, with an explicit collision shape rather than a full cube. */
    private record ShapePort(ShipBlockPort delegate, Map<BlockCell, List<BlockCollisionBox>> shapes)
            implements ShipBlockPort {

        @Override
        public ShipResult<List<BlockCollisionBox>> collisionShape(ShipHandle owner, BlockCell cell) {
            return delegate.sample(owner, cell).map(sample -> shapes.getOrDefault(cell, List.of()));
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle owner) {
            return delegate.extentOf(owner);
        }

        @Override
        public long maxSampleRegionCells() {
            return delegate.maxSampleRegionCells();
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle owner, BlockCell cell) {
            return delegate.sample(owner, cell);
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle owner, BlockRegion region) {
            return delegate.sampleRegion(owner, region);
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            return delegate.commit(plan);
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            return delegate.commitWithoutStructureNotification(plan);
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            delegate.addStructureListener(listener);
        }
    }

    @Test
    void theFeetAreFoundAlongTheShipsDownNotTheWorlds() {
        generatorAt(GENERATOR);
        WorldPoint eye = eyeStandingOn(10, 8);
        // At seventy degrees of roll the world point 1.62 below the eye is well off the deck; the
        // service must walk down the ship's own axis to find the feet on it.
        WorldPoint worldBelow = new WorldPoint(eye.x(), eye.y() - EYE, eye.z());
        ModelPoint naive = world.frameOf(ship).toModel(worldBelow);
        assertTrue(Math.abs(naive.x() - 10.5) > 1.0, "the test only means something when the roll is steep");

        assertTrue(service.held(handle(), eye, EYE));
    }

    @Test
    void aPlayerTheServerPutOnTheDeckIsHeldThereByTheSameRule() {
        generatorAt(GENERATOR);

        // A turbolift names the arrival in her own frame; the rule is the same one walking uses.
        assertTrue(service.heldAt(handle(), new ModelPoint(10.5, 11.05, 8.5)));
        assertFalse(service.heldAt(handle(), new ModelPoint(10.5, 11.05, 30.5)), "off her deck");
        assertFalse(service.heldAt(handle(), new ModelPoint(10.5 + 200, 11.05, 8.5)), "out of the field");
    }

    @Test
    void aCapitalGeneratorReachesTwiceAsFarForFourTimesTheWatts() {
        // The block a capital hull places, discovered by the production rule.
        ComponentDiscoveryCatalog discovery = new ComponentDiscoveryCatalog();
        GravityGeneratorDiscoveryRules.registerInto(discovery);
        BlockTypeId block = GradedBlocks.variant(GravityGeneratorTypes.GENERATOR_BLOCK, ComponentGrade.CAPITAL);
        BlockCell off = new BlockCell(-40, 11, 8);
        DiscoveredComponent found = discovery.find(block).orElseThrow().rule()
                .discover(new BlockSample(off, block, true)).orElseThrow();
        assertEquals(ComponentGrade.CAPITAL, found.grade());
        assertEquals(ComponentGrade.CAPITAL.freshHealth(), found.health());
        ComponentRecord capital = registry.registerGraded(ship, GravityGeneratorTypes.GENERATOR, found.grade(),
                found.placement(), found.health(), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
        assertEquals(96, GravityGeneratorTypes.tuningOf(capital).orElseThrow().radiusBlocks());
        assertEquals(40, GravityGeneratorTypes.tuningOf(capital).orElseThrow().powerDrawWatts());

        // Eighty-eight blocks out: inside the capital field, twice past a standard one's reach.
        assertTrue(service.held(handle(), eyeStandingOn(48, 8), EYE));
        unpowered.add(capital.key());
        generatorAt(off);
        assertFalse(service.held(handle(), eyeStandingOn(48, 8), EYE), "a standard generator there does not reach");
    }

    @Test
    void aFixtureWithNoPowerSimulationTreatsEveryGeneratorAsServed() {
        assertTrue(GravityPowerPort.ALWAYS_POWERED.powered(ship, new ComponentKey(1L)));
    }
}
