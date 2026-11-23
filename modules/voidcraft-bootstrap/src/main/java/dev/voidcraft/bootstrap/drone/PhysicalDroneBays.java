package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock;
import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlockEntity;
import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.adapter.fabric.drone.RepairDroneRegistrations;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.atmosphere.ExteriorAirPort;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.drone.DroneBayDoorPort;
import dev.voidcraft.domain.drone.DroneBayPower;
import dev.voidcraft.domain.drone.DroneBayTravel;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs the installed lift and hatch banks; every door command must be committed before the drone can cross. */
public final class PhysicalDroneBays implements DroneBayDoorPort {
    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final ComponentRegistry components;
    private final CompartmentTopologySystem topology;
    private final CompartmentAtmosphereSystem atmosphere;
    private final ExteriorAirPort exterior;
    private final DecompressionSystem doors;
    private final DroneBayPower power;
    private final Map<ShipKey, Long> lastStart = new HashMap<>();
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/drone-bay");
    private static final boolean TRACE = Boolean.getBoolean("voidcraft.devCommands");
    private final Map<ShipKey, Map<Long, String>> lastTrace = new HashMap<>();
    private static final AirlockTuning PUMP = AirlockTuning.defaults();

    public PhysicalDroneBays(MinecraftServer server, VsShipAdapter ships, ComponentRegistry components,
            CompartmentTopologySystem topology, CompartmentAtmosphereSystem atmosphere, ExteriorAirPort exterior,
            DecompressionSystem doors, DroneBayPower power) {
        this.server = server;
        this.ships = ships;
        this.components = components;
        this.topology = topology;
        this.atmosphere = atmosphere;
        this.exterior = exterior;
        this.doors = doors;
        this.power = power;
    }

    @Override
    public boolean open(ShipKey ship, DroneBaySite bay) {
        return false;
    }

    @Override
    public void close(ShipKey ship, DroneBaySite bay) {
        // PARK advances from the measured stroke on the following fleet tick.
    }

    public void forget(ShipKey ship) {
        lastStart.remove(ship);
        lastTrace.remove(ship);
    }

    private record Site(ShipHandle ship, ShipFrame frame, ServerLevel level, DroneBaySite bay,
            DroneBayControllerBlockEntity controller, boolean shaft) {
        int width() {
            return shaft ? 4 : 3;
        }

        int upper() {
            return bay.mouth().y() - 2;
        }
    }

    @Override
    public Step move(ShipKey ship, DroneBaySite bay, Intent intent, ModelPoint position, TickStamp tick) {
        if (bay.design() == DroneBayDesign.LEGACY) {
            return new Step(position, false, DroneFaultCode.BAY_DAMAGED);
        }
        ShipHandle handle = ships.directory().resolve(ship).value().orElse(null);
        ShipFrame frame = handle == null ? null : ships.state().frameOf(handle).value().orElse(null);
        if (frame == null) {
            return new Step(position, false, DroneFaultCode.BAY_DAMAGED);
        }
        var dim = frame.dimension();
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dim.namespace(), dim.path())));
        var anchor = pos(bay.dock().offset(0, -1, 0));
        if (level == null || !level.hasChunkAt(anchor)
                || !(level.getBlockEntity(anchor) instanceof DroneBayControllerBlockEntity control)) {
            return new Step(position, false, DroneFaultCode.BAY_DAMAGED);
        }
        var site = new Site(handle, frame, level, bay, control, bay.design() == DroneBayDesign.BASTION);
        int end = DroneBayTravel.end(bay);
        int current = Math.min(end, control.travelTick());
        int goal = intent == Intent.LAUNCH || intent == Intent.EMPTY ? end : 0;
        // An idle, empty bay may be at either sealed end (e.g. a drone destroyed in the cradle).
        if (intent == Intent.EMPTY && current == 0) {
            goal = 0;
        }
        // A reload may have persisted the carrier's block entities and fleet on different ticks.
        // Reposition an empty cradle to a waiting returnee before carrying them down.
        boolean waiting = intent == Intent.RECOVER
                && position.minus(DroneBayTravel.at(bay, current).drone()).length() > 0.65;
        if (waiting) {
            goal = end;
        }
        if (current == goal) {
            present(site, current, false);
            return new Step(position, !waiting, waiting ? DroneFaultCode.BAY_OBSTRUCTED : null);
        }
        // Launches and arrivals in the six adjoining shafts reserve their first stroke twenty ticks apart.
        if (site.shaft && (current == 0 || current == end)) {
            Long started = lastStart.get(ship);
            if (started != null && tick.tick() - started < 20) {
                return new Step(position, false, DroneFaultCode.BAY_BUSY);
            }
        }
        int next = current + Integer.signum(goal - current);
        var pose = DroneBayTravel.at(bay, next);
        Failure failure = drive(site, current, pose, tick);
        if (failure != null) {
            present(site, current, failure.fault != DroneFaultCode.BAY_BUSY);
            if (TRACE) {
                trace(site, intent, current, failure.fault + " " + failure.detail);
            }
            return new Step(position, false, failure.fault);
        }
        if (site.shaft && (current == 0 || current == end)) {
            lastStart.put(ship, tick.tick());
        }
        if (TRACE && (current == 0 || current == end || next % 20 == 0 || next == goal)) {
            trace(site, intent, next, "moving " + next);
        }
        control.setTravelTick(next);
        present(site, next, false);
        boolean riding = intent == Intent.LAUNCH || intent == Intent.RECOVER && !waiting;
        return new Step(riding ? pose.drone() : position, next == goal && !waiting, null);
    }

    private static void present(Site site, int travel, boolean fault) {
        var p = DroneBayTravel.at(site.bay, travel);
        String variant = switch (site.bay.design()) {
            case BASTION -> "bastion";
            case STRAKE_PORT, STRAKE_STARBOARD -> "strake";
            case ENDEAVOUR_CAPITAL -> "endeavour_capital";
            default -> "endeavour";
        };
        site.controller.setMotion(variant, site.bay.design() == DroneBayDesign.STRAKE_STARBOARD,
                p.outer(), p.inner(), p.lift(), p.released(), fault);
    }

    private void trace(Site site, Intent intent, int stroke, String detail) {
        var previous = lastTrace.computeIfAbsent(site.ship.ship(), ignored -> new HashMap<>());
        if (!detail.equals(previous.put(site.bay.id().value(), detail))) {
            LOG.info("{} {} {} stroke={}/{} {}", site.ship.ship(), site.bay.id(), intent, stroke,
                    DroneBayTravel.end(site.bay), detail);
        }
    }

    private record Failure(DroneFaultCode fault, String detail) {
    }

    private Failure drive(Site site, int current, DroneBayTravel.Pose pose, TickStamp tick) {
        if (!power.draw(site.ship.ship(), site.bay, doors.tuning().bulkheadMotorWatts(), tick)) {
            return new Failure(DroneFaultCode.NO_POWER, "drive feed " + site.bay.powerConsumer());
        }
        String obstruction = obstruction(site);
        if (obstruction != null) {
            return new Failure(DroneFaultCode.BAY_OBSTRUCTED, obstruction);
        }
        var before = DroneBayTravel.at(site.bay, current);
        List<ComponentRecord> upper = leaves(site, site.upper());
        List<ComponentRecord> lower = site.shaft ? leaves(site, site.bay.dock().y() + 4) : List.of();
        if (upper == null || lower == null) {
            return new Failure(DroneFaultCode.BAY_DAMAGED, upper == null ? "outer hatch bank" : "inner hatch bank");
        }
        // Validate the opposite bank first, including observed collision. A missing or stuck leaf never counts
        // as a seal. DecompressionSystem applies the pressure rating and checks bodies again at commit.
        if (pose.outer() > 0 && !(site.shaft ? sealed(site, lower) : crewSeal(site))
                || pose.inner() > 0 && !sealed(site, upper)) {
            return new Failure(DroneFaultCode.BAY_INTERLOCK, "opposite hatch or cabin access unsealed");
        }
        var outer = gate(site, upper, before.outer(), pose.outer(), false, tick);
        if (outer != null) {
            return new Failure(outer, "outer hatch");
        }
        var inner = lower.isEmpty() ? null : gate(site, lower, before.inner(), pose.inner(), true, tick);
        return inner == null ? null : new Failure(inner, "inner hatch");
    }

    private List<ComponentRecord> leaves(Site site, int y) {
        BlockCell a = site.bay.dock().offset(-1, y - site.bay.dock().y(), -1);
        var region = BlockRegion.between(a, a.offset(site.width() - 1, 0, site.width() - 1));
        var result = components.inRegion(site.ship.ship(), region).value().orElse(List.of());
        List<ComponentRecord> bank = new ArrayList<>();
        for (var leaf : result) {
            if (!leaf.typeId().equals(AtmosphereTypes.BAY_LEAF)) {
                continue;
            }
            var cell = pos(leaf.placement().cell());
            if (!site.level.hasChunkAt(cell) || !site.level.getBlockState(cell).is(RepairDroneRegistrations.BAY_LEAF)
                    || leaf.operatingState() != ComponentOperatingState.OPERATIONAL
                    || leaf.health().current() < leaf.health().maximum()) {
                return null;
            }
            bank.add(leaf);
        }
        return bank.size() == site.width() * site.width() ? bank : null;
    }

    private boolean crewSeal(Site site) {
        int dx = switch (site.bay.design()) {
            case STRAKE_PORT -> -4;
            case STRAKE_STARBOARD -> 4;
            default -> -2;
        };
        BlockCell bottom = site.bay.dock().offset(dx, 0, 0);
        var crew = components.inRegion(site.ship.ship(), BlockRegion.between(bottom, bottom.offset(0, 1, 0)))
                .value().orElse(List.of());
        return crew.size() == 2 && crew.stream().allMatch(leaf -> leaf.typeId().equals(AtmosphereTypes.DOOR)
                && leaf.health().isIntact()) && sealed(site, crew);
    }

    private boolean sealed(Site site, List<ComponentRecord> bank) {
        return bank.stream().allMatch(leaf -> matches(site, leaf, false));
    }

    private static boolean matches(Site site, ComponentRecord leaf, boolean open) {
        var cell = pos(leaf.placement().cell());
        if (!site.level.hasChunkAt(cell)) {
            return false;
        }
        var state = site.level.getBlockState(cell);
        return leaf.extension().orElse(null) instanceof DoorExtension extension && extension.open() == open
                && state.hasProperty(AtmosphereDoorBlock.OPEN) && state.getValue(AtmosphereDoorBlock.OPEN) == open;
    }

    private DroneFaultCode gate(Site site, List<ComponentRecord> bank, int before, int next, boolean inner,
            TickStamp tick) {
        if (next > before && before == 0 || next == 100 && before < 100) {
            var view = topology.published(site.ship.ship()).orElse(null);
            if (view == null || view.dirty() || !view.ownershipValid()) {
                return DroneFaultCode.BAY_INTERLOCK;
            }
            if (doors.interlockOf(site.ship.ship(), bank.get(0).key()).refused()) {
                return equalise(site, inner, tick);
            }
        }
        boolean open = next == 100;
        boolean pending = false;
        for (var leaf : bank) {
            if (!matches(site, leaf, open)) {
                var drive = site.bay.powerConsumer().orElse(null);
                if (drive == null) {
                    return DroneFaultCode.NO_POWER;
                }
                doors.requestBayLeaf(site.ship, leaf.key(), open ? DoorControlCommand.OPEN : DoorControlCommand.CLOSE,
                        drive, tick);
                pending = true;
            }
        }
        return pending ? DroneFaultCode.BAY_BUSY : null;
    }

    private DroneFaultCode equalise(Site site, boolean inner, TickStamp tick) {
        if (!power.draw(site.ship.ship(), site.bay, PUMP.pumpWatts(), tick)) {
            return DroneFaultCode.NO_POWER;
        }
        var view = topology.published(site.ship.ship()).orElseThrow();
        var dock = site.bay.dock();
        var chamberCell = site.shaft ? dock.offset(0, 6, 0) : dock.offset(0, 1, 0);
        var cabinCell = switch (site.bay.design()) {
            case BASTION -> dock;
            case STRAKE_PORT -> dock.offset(-5, 0, 0);
            case STRAKE_STARBOARD -> dock.offset(5, 0, 0);
            default -> dock.offset(-3, 0, 0);
        };
        var chamber = view.lookup().compartmentAt(chamberCell)
                .flatMap(id -> atmosphere.status(site.ship.ship(), id)).orElse(null);
        var cabin = view.lookup().compartmentAt(cabinCell)
                .flatMap(id -> atmosphere.status(site.ship.ship(), id)).orElse(null);
        if (chamber == null || cabin == null || chamber.id().equals(cabin.id()) || cabin.breached()) {
            return DroneFaultCode.BAY_INTERLOCK;
        }
        double target = inner ? cabin.pressurePascals() : exterior.pressurePascals(site.ship);
        double pressureGap = chamber.pressurePascals() - target;
        double molarPressure = atmosphere.tuning().molarPressurePerCubicMetre();
        double volume = inner ? 1 / (1.0 / chamber.volumeCells() + 1.0 / cabin.volumeCells()) : chamber.volumeCells();
        double moles = Math.min(PUMP.pumpMolesPerTick(), Math.abs(pressureGap) * volume / molarPressure);
        if (pressureGap > 0) {
            atmosphere.transfer(site.ship, chamber.id(), cabin.id(), moles);
        } else {
            double spare = Math.max(0, cabin.pressurePascals() - PUMP.minimumInteriorPressurePascals())
                    * cabin.volumeCells() / molarPressure;
            atmosphere.transfer(site.ship, cabin.id(), chamber.id(), Math.min(moles, spare));
        }
        return DroneFaultCode.BAY_INTERLOCK;
    }

    private String obstruction(Site site) {
        var dock = site.bay.dock();
        int width = site.width();
        int top = site.upper() + (site.shaft ? 12 : 10);
        int innerGate = site.shaft ? dock.y() + 4 : Integer.MIN_VALUE;
        for (int y = dock.y(); y <= top; y++) {
            if (y == innerGate || y == site.upper()) {
                continue;
            }
            int left = -1;
            int right = width - 2;
            int aft = -1;
            int fore = width - 2;
            if (y == site.upper() + 1) {
                switch (site.bay.design()) {
                    case STRAKE_PORT -> right += 2;
                    case STRAKE_STARBOARD -> left -= 2;
                    case BASTION -> {
                        left -= 2;
                        right += 2;
                    }
                    default -> {
                        aft -= 2;
                        fore += 2;
                    }
                }
            }
            for (int dx = left; dx <= right; dx++) {
                for (int dz = aft; dz <= fore; dz++) {
                    BlockPos cell = new BlockPos(dock.x() + dx, y, dock.z() + dz);
                    if (!site.level.hasChunkAt(cell)) {
                        return "unloaded shipyard " + cell;
                    }
                    var block = site.level.getBlockState(cell);
                    if (!block.getCollisionShape(site.level, cell).isEmpty()) {
                        return "shaft or door pocket at " + cell + " " + block;
                    }
                }
            }
        }
        AABB world = null;
        for (int x : new int[] {dock.x() - 1, dock.x() - 1 + width}) {
            for (int y : new int[] {dock.y(), top + 1}) {
                for (int z : new int[] {dock.z() - 1, dock.z() - 1 + width}) {
                    var p = site.frame.toWorld(new ModelPoint(x, y, z));
                    var corner = new AABB(p.x(), p.y(), p.z(), p.x(), p.y(), p.z());
                    world = world == null ? corner : world.minmax(corner);
                }
            }
        }
        // Local block data are in shipyard cells; stationary world obstacles and bodies are in world space.
        // The AABB enclosing a rotated shaft is conservative. Never fetch a chunk to advance a lift.
        if (!site.level.hasChunksAt(BlockPos.containing(world.minX, world.minY, world.minZ),
                BlockPos.containing(world.maxX, world.maxY, world.maxZ))) {
            return "unloaded approach chunks";
        }
        var boundary = new WorldAabb(site.frame.dimension(), new WorldPoint(world.minX, world.minY, world.minZ),
                new WorldPoint(world.maxX, world.maxY, world.maxZ));
        var intersecting = ships.locator().shipsIntersecting(boundary).value();
        if (intersecting.isEmpty() || intersecting.get().stream().anyMatch(handle -> !handle.equals(site.ship))) {
            return "intersecting ship " + intersecting;
        }
        List<Entity> blocking = new ArrayList<>(1);
        long engineId = ships.engineIdFor(site.ship.ship()).orElse(-1L);
        var cradle = pos(site.bay.dock());
        site.level.getEntities(EntityTypeTest.forClass(Entity.class), world, e -> e.isAlive() && !e.isSpectator()
                && !(e instanceof RepairDroneEntity drone && drone.belongsTo(engineId, cradle)), blocking, 1);
        if (!blocking.isEmpty()) {
            return "entity " + blocking.get(0).getStringUUID();
        }
        for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(world.minX, world.minY, world.minZ),
                BlockPos.containing(Math.nextDown(world.maxX), Math.nextDown(world.maxY), Math.nextDown(world.maxZ)))) {
            if (!site.level.getBlockState(p).getCollisionShape(site.level, p).isEmpty()) {
                return "world block at " + p + " " + site.level.getBlockState(p);
            }
        }
        return null;
    }

    private static BlockPos pos(BlockCell c) {
        return new BlockPos(c.x(), c.y(), c.z());
    }
}
