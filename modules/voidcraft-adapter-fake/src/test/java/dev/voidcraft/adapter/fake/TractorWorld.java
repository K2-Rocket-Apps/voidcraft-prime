package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorLineOfFire;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorPowerPort;
import dev.voidcraft.domain.tractor.TractorProtection;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Two ships in a {@link FakeShipWorld} with a real {@link TractorSystem} and {@link PropulsionSystem}
 * composed the way {@code VoidcraftBootstrap} composes them, and one tick driven through the
 * tractor's phases in bootstrap order: P3 demand and bind, P6 solve, P7 resolve, P8 commit, P10
 * publish, then three physics steps per ship at ADR-0011's cadence.
 *
 * <p>Both hulls are unturned. The source {@code A} is a 5×1×5 plate at world (0, 100, 0) with its
 * emitter one cell above its +X edge, pointing +X; the target {@code B} is a 5×2×5 block 30 m away
 * down +X, whose lower two layers the beam's line crosses. The fake's actuator integration is on, so
 * every published wrench moves the hulls.
 */
final class TractorWorld {

    static final BlockTypeId STONE = FakeShipWorld.STONE;
    static final BlockCell EMITTER_CELL = new BlockCell(4, 1, 2);
    static final ModelVector PLUS_X = new ModelVector(1, 0, 0);
    static final double SOURCE_MASS = 20_000.0;
    static final double TARGET_MASS = 50_000.0;

    final FakeShipWorld world = new FakeShipWorld();
    final ComponentRegistry registry;
    final PropulsionSystem propulsion;
    final TractorSystem tractors;
    final ServedPower power = new ServedPower();
    final RecordingPhysicsPort physics;
    final List<TractorLinkHook.Event> events = new ArrayList<>();
    final ShipKey source;
    final ShipKey target;
    ComponentKey emitter;
    /** The view P3 pins; a test may wrap the fake's own to withhold or bend one ship's answer. */
    dev.voidcraft.domain.ship.ShipStatePort pinned;

    TractorWorld() {
        this(ShieldFieldLookup.none());
    }

    TractorWorld(ShieldFieldLookup fields) {
        this(fields, true);
    }

    /**
     * @param fields the shield fields the line of fire consults
     * @param installFixtureEmitter whether to install the fixture emitter at {@link #EMITTER_CELL};
     *     {@code false} leaves {@link #emitter} unset for a test that places the block instead
     */
    TractorWorld(ShieldFieldLookup fields, boolean installFixtureEmitter) {
        source = world.addShip(frameAt(0), new MassProperties(SOURCE_MASS, new ModelPoint(2.5, 0.5, 2.5)),
                box(5, 1, 5));
        target = world.addShip(frameAt(30), new MassProperties(TARGET_MASS, new ModelPoint(2.5, 1.0, 2.5)),
                box(5, 2, 5));
        world.setMomentOfInertia(source, new dev.voidcraft.model.ship.InertiaTensor(
                2e5, 0, 0, 0, 2e5, 0, 0, 0, 2e5));
        world.setMomentOfInertia(target, new dev.voidcraft.model.ship.InertiaTensor(
                5e5, 0, 0, 0, 5e5, 0, 0, 0, 5e5));
        world.integratePublishedWrenches(true);
        physics = new RecordingPhysicsPort(world.physics());
        pinned = world.state();

        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        TractorTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        propulsion = new PropulsionSystem(registry);
        tractors = new TractorSystem(registry, power);
        tractors.useLineOfFire(new TractorLineOfFire(world.blocks(), world.locator(), world.state(), fields));
        tractors.useProtection((from, to, principal) -> Optional.empty());
        tractors.addLinkHook(events::add);
        propulsion.useExternalWrenches(tractors.ledger());
        registry.addListener(propulsion);
        registry.addListener(tractors);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(tractors);
        if (installFixtureEmitter) {
            emitter = installEmitter(source, EMITTER_CELL, PLUS_X);
        }
    }

    static ShipFrame frameAt(double worldX) {
        return new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(worldX, 100, 0),
                Rotation.IDENTITY, 1.0);
    }

    static Map<BlockCell, BlockTypeId> box(int sizeX, int sizeY, int sizeZ) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    blocks.put(new BlockCell(x, y, z), STONE);
                }
            }
        }
        return blocks;
    }

    ComponentKey installEmitter(ShipKey ship, BlockCell cell, ModelVector forward) {
        return registry.register(ship, TractorTypes.EMITTER, new ComponentPlacement(cell, forward),
                        new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                        Optional.of(TractorEmitterExtension.initial(TractorTypes.EMITTER)), ComponentCause.FIXTURE,
                        world.tick())
                .orElseThrow().key();
    }

    /** Another ship's actuator frames are published and integrated like the first two's. */
    private final List<ShipKey> others = new ArrayList<>();

    /**
     * Adds a third ship to the world, unturned, whose frames the tick integrates too.
     *
     * @param worldX where its model origin sits along world X, at the same height as the others
     * @param blocks its cells
     * @param massKg its mass
     * @return its key
     */
    ShipKey addShip(double worldX, Map<BlockCell, BlockTypeId> blocks, double massKg) {
        ShipKey ship = world.addShip(
                frameAt(worldX), new MassProperties(massKg, new ModelPoint(0.5, 0.5, 0.5)), blocks);
        others.add(ship);
        return ship;
    }

    /**
     * Adds a ship anywhere, unturned, whose frames the tick integrates too.
     *
     * @param at where its model origin sits
     * @param blocks its cells
     * @param massKg its mass
     * @return its key
     */
    ShipKey addShipAt(WorldPoint at, Map<BlockCell, BlockTypeId> blocks, double massKg) {
        ShipKey ship = world.addShip(new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, at,
                Rotation.IDENTITY, 1.0), new MassProperties(massKg, new ModelPoint(0.5, 0.5, 0.5)), blocks);
        others.add(ship);
        return ship;
    }

    ShipHandle handle(ShipKey ship) {
        return world.handleOf(ship);
    }

    TractorCommandResult command(TractorMode mode) {
        return command(mode, TractorAim.BORESIGHT);
    }

    TractorCommandResult command(TractorMode mode, TractorAim aim) {
        return tractors.requestMode(TractorCommandOrigin.SERVER, handle(source), emitter, mode, aim,
                Optional.empty(), Optional.empty(), world.tick());
    }

    /**
     * Presses an engage and waits out tractor v2's start: ticks until the emitter latches or the press is refused
     * by name, at most {@link #START_LIMIT_TICKS}. The cold start is 60 ticks on the standard class.
     *
     * @param mode the engage
     * @return what the press answered
     */
    TractorCommandResult press(TractorMode mode) {
        return press(mode, TractorAim.BORESIGHT);
    }

    TractorCommandResult press(TractorMode mode, TractorAim aim) {
        int heard = events.size();
        TractorCommandResult result = command(mode, aim);
        if (result.isApplied() && mode.engages()) {
            settle(emitter, heard);
        }
        return result;
    }

    /** Ticks until {@code key} latches or is refused after event {@code heard}, at most START_LIMIT_TICKS. */
    void settle(ComponentKey key, int heard) {
        for (int tick = 0; tick < START_LIMIT_TICKS; tick++) {
            tick();
            boolean linked = tractors.emittersOf(source).stream()
                    .anyMatch(e -> e.emitter().equals(key) && e.link().isPresent());
            boolean refused = events.subList(heard, events.size()).stream()
                    .anyMatch(e -> e.emitter().equals(key) && e.kind() == TractorLinkHook.Kind.REFUSED);
            if (linked || refused) {
                return;
            }
        }
    }

    /** The longest {@link #press} waits: a strategic emitter's cold start with room to spare. */
    static final int START_LIMIT_TICKS = 200;

    void useDesignations(TractorDesignations designations) {
        tractors.useDesignations(designations);
    }

    void useProtection(TractorProtection protection) {
        tractors.useProtection(protection);
    }

    /** One tick in bootstrap phase order, then three physics steps per ship. */
    void tick() {
        world.advanceTick();
        var tick = world.tick();
        propulsion.bindActiveShips(world.directory(), world.state());
        tractors.declareDemand(tick);
        tractors.bind(world.directory(), pinned);
        power.allocate();
        tractors.solve(tick);
        propulsion.solve(world.directory(), tick);
        tractors.resolve(world.directory(), tick);
        tractors.commit(tick);
        propulsion.publish(physics, world.directory(), tick);
        stepPhysics();
    }

    /** Three physics steps per ship, as one server tick has. */
    void stepPhysics() {
        for (int step = 0; step < 3; step++) {
            world.simulatePhysicsTick(source);
            world.simulatePhysicsTick(target);
            for (ShipKey other : others) {
                world.simulatePhysicsTick(other);
            }
        }
    }

    void ticks(int count) {
        for (int i = 0; i < count; i++) {
            tick();
        }
    }

    /**
     * A power port that serves every reservation in full, or a fixed fraction of it, as P5 would on a
     * ship with generation to spare: what is reserved in P3 is what P6 reads as served.
     */
    static final class ServedPower implements TractorPowerPort {
        private final Map<ComponentKey, Integer> reserved = new LinkedHashMap<>();
        private final Map<ComponentKey, Integer> served = new LinkedHashMap<>();
        double fraction = 1.0;

        @Override
        public boolean reserve(ShipHandle ship, ComponentKey emitter, int watts) {
            reserved.merge(emitter, watts, Integer::sum);
            return true;
        }

        @Override
        public int servedWatts(ShipKey ship, ComponentKey emitter) {
            return served.getOrDefault(emitter, 0);
        }

        /** P5: serve this tick's reservations and clear them, as the allocator's transients expire. */
        void allocate() {
            served.clear();
            reserved.forEach((key, watts) -> served.put(key, (int) Math.floor(watts * fraction)));
            reserved.clear();
        }
    }
}
