package dev.voidcraft.application.weapon;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.weapon.NullstarDamagePort;
import dev.voidcraft.domain.weapon.NullstarDetonationSystem;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.TerrainProbe;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The production Nullstar chain against a real {@link DamageEngine} and real shields over the Ship API fake: the
 * detonation system, its terrain wave scheduler and the engine's P7/P8 drain, ticked in the bootstrap's order. The
 * world outside the hull is whatever {@link #terrain} answers (vacuum by default), so a hit in space and a hit beside
 * the ground can both be played.
 */
final class NullstarShipHarness {

    static final DimensionKey SPACE = FakeShipWorld.DEEP_SPACE;
    static final BlockTypeId HULL_PLATE = new BlockTypeId("voidcraft", "hull_plate");
    static final BlockTypeId GRATE = new BlockTypeId("voidcraft", "grate");
    static final BlockTypeId WALL_PANEL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId CAPITAL_HULL_PLATE = new BlockTypeId("voidcraft", "capital_hull_plate");
    static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    static final BlockTypeId DIRT = new BlockTypeId("minecraft", "dirt");

    final FakeShipWorld world = new FakeShipWorld();
    final ComponentRegistry registry;
    final ShieldSystem shields;
    final ShieldPowerSystem shieldPower;
    final DamageEngine engine;
    final NullstarDetonationSystem detonations;
    final NullstarWaveScheduler waves;
    final MaterialCatalog catalog = ProductionMaterialCatalog.create();
    final Map<BlockCell, BlockTypeId> terrain = new HashMap<>();
    final List<BlockCell> brokenTerrain = new ArrayList<>();
    /** World cell to the ship that holds a solid block there, as the production occupancy lookup answers it. */
    Function<BlockCell, Optional<ShipKey>> occupancy = cell -> Optional.empty();
    private final Map<ShipKey, Map<BlockCell, BlockTypeId>> initial = new LinkedHashMap<>();

    NullstarShipHarness() {
        this(false);
    }

    /**
     * @param worldFixed true to withhold the engine's bound frame from the detonation, so it keeps its geometry fixed
     *     in the world as it did before ship-local tracking (the before half of the moving-hull comparison)
     */
    NullstarShipHarness(boolean worldFixed) {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        shields = new ShieldSystem(registry, Optional.of(journal), Optional.of(world.blocks()));
        shieldPower = new ShieldPowerSystem(registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), Optional.empty());
        engine = new DamageEngine(world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                catalog, DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(4096),
                Optional.of(journal));
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(engine);
        NullstarDamagePort port = NullstarDamagePort.of(engine);
        if (worldFixed) {
            NullstarDamagePort live = port;
            port = new NullstarDamagePort() {
                @Override
                public Optional<Long> boundFrameVersion(ShipHandle ship) {
                    return live.boundFrameVersion(ship);
                }

                @Override
                public long mintRequestSequence(ShipHandle ship) {
                    return live.mintRequestSequence(ship);
                }

                @Override
                public dev.voidcraft.model.damage.DamageResult<?> submit(
                        dev.voidcraft.model.damage.DamageRequest request) {
                    return live.submit(request);
                }
            };
        }
        detonations = new NullstarDetonationSystem(port, engine.config());
        engine.addOutcomeObserver(detonations);
        detonations.useShieldFields(shields.fieldLookup());
        waves = new NullstarWaveScheduler(new TerrainWorld(), EntityImpactPort.none(), catalog,
                TickHealthPort.constant(10.0), (key, shipKey, cell, eu) -> {
                    var handle = world.directory().resolve(shipKey);
                    return handle.isAvailable() && detonations.submitSplash(key, handle.orElseThrow(), cell, eu);
                });
        waves.useEndHook(detonations::waveEnded);
        detonations.useWaves(waves);
    }

    /**
     * A capital-style box hull: a hull-plate skin, grate decks every five cells and wall-panel bulkheads every
     * sixteen, the rest open rooms. Ship-local x 0..sizeX-1 and so on; the ship's anchor is its centre.
     */
    ShipKey addBoxHull(int sizeX, int sizeY, int sizeZ, BlockTypeId skin, WorldPoint centre, Rotation rotation) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    boolean shell = x == 0 || y == 0 || z == 0 || x == sizeX - 1 || y == sizeY - 1 || z == sizeZ - 1;
                    if (shell) {
                        blocks.put(new BlockCell(x, y, z), skin);
                    } else if (y % 5 == 0) {
                        blocks.put(new BlockCell(x, y, z), GRATE);
                    } else if (z % 16 == 0) {
                        blocks.put(new BlockCell(x, y, z), WALL_PANEL);
                    }
                }
            }
        }
        return addShip(blocks, new ModelPoint(sizeX / 2.0, sizeY / 2.0, sizeZ / 2.0), centre, rotation);
    }

    ShipKey addShip(Map<BlockCell, BlockTypeId> blocks, ModelPoint anchor, WorldPoint at, Rotation rotation) {
        ShipFrame frame = new ShipFrame(SPACE, anchor, at, rotation, 1.0);
        ShipKey key = world.addShip(frame, new MassProperties(blocks.size() * 1_000.0, anchor), blocks);
        initial.put(key, Map.copyOf(blocks));
        world.suspend(key);
        world.reload(key);
        return key;
    }

    ShipHandle handle(ShipKey ship) {
        return world.handleOf(ship);
    }

    WorldPoint toWorld(ShipKey ship, ModelPoint local) {
        return world.frameOf(ship).toWorld(local);
    }

    WorldVector toWorld(ShipKey ship, ModelVector local) {
        return world.frameOf(ship).toWorld(local);
    }

    /**
     * Where a round flying {@code from -> to} detonates on a ship, as {@code ProjectileSystem} decides it: the strike
     * point half a metre inside an active shield bubble when the path meets one first, else the first hull cell's
     * face along the path (stepped at 1/64 m).
     */
    WorldPoint contact(ShipKey ship, WorldPoint from, WorldPoint to) {
        var field = dev.voidcraft.domain.ship.ShipSegmentSweep.firstField(world.locator(), world.state(),
                shields.fieldLookup(), SPACE, from, to, key -> key.equals(ship));
        if (field.isPresent()) {
            return field.orElseThrow().strikePoint(from, to);
        }
        ShipFrame frame = world.frameOf(ship);
        Map<BlockCell, BlockTypeId> blocks = world.placedBlocks(ship);
        double length = from.distanceTo(to);
        for (double t = 0; t <= length; t += 1.0 / 64) {
            WorldPoint at = new WorldPoint(from.x() + (to.x() - from.x()) * t / length,
                    from.y() + (to.y() - from.y()) * t / length, from.z() + (to.z() - from.z()) * t / length);
            BlockTypeId type = blocks.get(frame.toModel(at).containingCell());
            if (type != null && !type.equals(BlockTypeId.AIR)) {
                return at;
            }
        }
        throw new AssertionError("the path misses the ship");
    }

    /** Opens a tick the way P2/P6 do in production. */
    void beginTick() {
        shields.bindActiveFrames(world.directory(), world.state(), world.tick());
        engine.beginTick(world.tick());
    }

    /** P7 Nullstar step, the engine's resolve and P8 commit, then the next tick. */
    void stepTick() {
        detonations.tick(world.tick());
        engine.resolveQueued();
        engine.commitResolved();
        world.advanceTick();
        beginTick();
    }

    TickStamp now() {
        return world.tick();
    }

    void detonate(ProjectileKey key, ComponentGrade grade, WorldPoint contact, WorldVector velocity,
            Optional<ShipKey> struck) {
        detonations.onContact(key, grade, dev.voidcraft.model.weapon.NullstarTuning.of(grade).budget(), SPACE,
                contact, velocity, struck.map(this::handle), Optional.empty(), world.tick());
    }

    /** Ticks until every detonation has closed its books, failing after {@code maxTicks}. */
    int runUntilClosed(int maxTicks) {
        for (int t = 0; t < maxTicks; t++) {
            if (detonations.activeDetonations() == 0 && waves.activeWaves() == 0) {
                return t;
            }
            stepTick();
        }
        throw new AssertionError("detonation still open after " + maxTicks + " ticks");
    }

    NullstarLedger ledger(ProjectileKey key) {
        return detonations.ledger(key).orElseThrow();
    }

    /** Cells that held a block at the start and hold nothing (or a different block) now. */
    int destroyed(ShipKey ship) {
        Map<BlockCell, BlockTypeId> now = world.placedBlocks(ship);
        int count = 0;
        for (Map.Entry<BlockCell, BlockTypeId> e : initial.get(ship).entrySet()) {
            BlockTypeId current = now.get(e.getKey());
            if (current == null || current.equals(BlockTypeId.AIR)) {
                count++;
            }
        }
        return count;
    }

    /** Every cell that held a block when the ship was added. */
    List<BlockCell> initialCells(ShipKey ship) {
        return List.copyOf(initial.get(ship).keySet());
    }

    /** Destroyed cells farther than {@code radius} from a ship-local point. */
    int destroyedBeyond(ShipKey ship, ModelPoint from, double radius) {
        Map<BlockCell, BlockTypeId> now = world.placedBlocks(ship);
        int count = 0;
        for (BlockCell cell : initial.get(ship).keySet()) {
            BlockTypeId current = now.get(cell);
            if (current == null || current.equals(BlockTypeId.AIR)) {
                double dx = cell.x() + 0.5 - from.x();
                double dy = cell.y() + 0.5 - from.y();
                double dz = cell.z() + 0.5 - from.z();
                if (Math.sqrt(dx * dx + dy * dy + dz * dz) > radius) {
                    count++;
                }
            }
        }
        return count;
    }

    /** A real emitter and full capacity on one face. */
    void raiseShield(ShipKey ship, ShieldRegion region, double capacity, BlockCell emitterCell) {
        var emitter = registry.register(ship, ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(emitterCell, new ModelVector(0, 1, 0)), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), ComponentCause.FIXTURE, world.tick())
                .orElseThrow();
        var bank = shields.snapshot(ship).orElseThrow();
        bank = shields.setEmitters(ship, bank.revision(), region, List.of(emitter.key())).orElseThrow();
        ShieldRegionState face = bank.region(region);
        shields.replaceRegion(ship, bank.revision(), new ShieldRegionState(region, capacity, capacity, true, false,
                face.frequency(), face.emitters(), face.heat(), face.overcharge(), face.overchargeStress(),
                face.tripTicksRemaining(), 0, face.overchargeTargetPermille(), face.targetFrequencyDeciGhz(),
                face.modulationPhaseTicks(), face.reinforcementPermille())).orElseThrow();
    }

    double charge(ShipKey ship, ShieldRegion region) {
        return shields.snapshot(ship).orElseThrow().region(region).charge();
    }

    /** The world outside every hull: {@link #terrain} cells are solid, the rest vacuum. */
    private final class TerrainWorld implements WorldBlockImpactPort {
        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            return Optional.empty();
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit,
                Optional<dev.voidcraft.model.damage.DamageProvenance> provenance) {
            return false;
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<dev.voidcraft.model.damage.DamageProvenance> provenance) {
        }

        @Override
        public TerrainProbe probe(DimensionKey dimension) {
            return cell -> {
                Optional<ShipKey> ship = occupancy.apply(cell);
                if (ship.isPresent()) {
                    return new TerrainProbe.Cell(TerrainProbe.Kind.SHIP, BlockTypeId.AIR, ship);
                }
                BlockTypeId type = terrain.get(cell);
                return type == null
                        ? new TerrainProbe.Cell(TerrainProbe.Kind.AIR, BlockTypeId.AIR, Optional.empty())
                        : new TerrainProbe.Cell(TerrainProbe.Kind.SOLID, type, Optional.empty());
            };
        }

        @Override
        public BreakResult breakCells(DimensionKey dimension, List<BlockCell> cells,
                Optional<dev.voidcraft.model.damage.DamageProvenance> provenance) {
            List<BlockCell> broken = new ArrayList<>();
            for (BlockCell cell : cells) {
                if (terrain.remove(cell) != null) {
                    broken.add(cell);
                    brokenTerrain.add(cell);
                }
            }
            return new BreakResult(broken, List.of(), List.of());
        }
    }
}
