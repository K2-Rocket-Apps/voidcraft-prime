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
import dev.voidcraft.model.atmosphere.InterlockVerdict;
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
import java.util.OptionalInt;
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
    private final Map<ShipKey, Map<BlockCell, Site>> access = new HashMap<>();
    private final Map<ShipKey, Long> lastStart = new HashMap<>();
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/drone-bay");
    private static final boolean TRACE = Boolean.getBoolean("voidcraft.devCommands");
    private final Map<ShipKey, Map<Long, String>> lastTrace = new HashMap<>();
    private final Map<ShipKey, DroneBayTiming> timings = new HashMap<>();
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

    @Override
    public OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay) {
        var view = topology.published(ship).orElse(null);
        ShipHandle handle = ships.directory().resolve(ship).value().orElse(null);
        if (handle == null || view == null || view.dirty() || !view.ownershipValid()) {
            return OptionalInt.empty();
        }
        var chamber = view.lookup().compartmentAt(chamberCell(bay))
                .flatMap(id -> atmosphere.status(ship, id)).orElse(null);
        var cabin = view.lookup().compartmentAt(cabinCell(bay))
                .flatMap(id -> atmosphere.status(ship, id)).orElse(null);
        if (chamber == null || cabin == null || chamber.id().equals(cabin.id())) {
            return OptionalInt.empty();
        }
        var estimate = DroneBayPump.recoveryTicks(chamber.pressurePascals(), chamber.volumeCells(),
                cabin.pressurePascals(), cabin.volumeCells(), exterior.pressurePascals(handle),
                bay.design() == DroneBayDesign.BASTION, PUMP,
                atmosphere.tuning().molarPressurePerCubicMetre(), doors.tuning().pressureInterlockThresholdPascals());
        // A depressurized ship already matching the exterior needs no pump. Actual seal and hardware gates
        // still decide movement; only a positive pumping forecast needs the same intact rooms as equalise().
        return estimate.orElse(0) > 0 && (chamber.breached() || cabin.breached())
                ? OptionalInt.empty() : estimate;
    }

    public void forget(ShipKey ship) {
        access.remove(ship);
        lastStart.remove(ship);
        lastTrace.remove(ship);
        timings.remove(ship);
    }

    public boolean permitsCrewAccess(ShipKey ship, BlockCell cell) {
        var site = access.getOrDefault(ship, Map.of()).get(cell);
        if (site == null) {
            return true;
        }
        int stroke = site.controller.travelTick();
        if (site.controller.isRemoved() || stroke != 0 && stroke != DroneBayTravel.end(site.bay)) {
            return false;
        }
        var outer = leaves(site, site.upper());
        return outer != null && sealed(site, outer);
    }

    public java.util.Optional<String> driveReport(ShipKey ship) {
        return java.util.Optional.ofNullable(timings.get(ship)).map(DroneBayTiming::report);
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
        if (!TRACE) {
            return advance(ship, bay, intent, position, tick);
        }
        long started = System.nanoTime();
        Step step = advance(ship, bay, intent, position, tick);
        boolean moving = intent == Intent.LAUNCH || intent == Intent.RECOVER || !step.done() && step.fault() == null;
        timings.computeIfAbsent(ship, ignored -> new DroneBayTiming()).record(tick.tick(), bay.id().value(),
                moving, System.nanoTime() - started);
        return step;
    }

    private Step advance(ShipKey ship, DroneBaySite bay, Intent intent, ModelPoint position, TickStamp tick) {
        if (bay.design() == DroneBayDesign.LEGACY) {
            return new Step(position, false, DroneFaultCode.BAY_DAMAGED);
        }
        ShipHandle handle = ships.directory().resolve(ship).value().orElse(null);
        ShipFrame frame = handle == null ? null : ships.state().frameOf(handle).value().orElse(null);
        if (frame == null || !frame.isUnitScale()) {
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
        if (!site.shaft) {
            var indices = access.computeIfAbsent(ship, ignored -> new HashMap<>());
            var crew = crewHatch(site);
            indices.put(crew, site);
            indices.put(crew.offset(0, 1, 0), site);
        }
        int end = DroneBayTravel.end(bay);
        int current = Math.min(end, control.travelTick());
        if (intent == Intent.HOLD) {
            present(site, current, true);
            return new Step(position, false, DroneFaultCode.ADRIFT);
        }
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
            boolean powered = power.draw(ship, bay, DroneBayPower.STANDBY_WATTS, tick);
            if (powered && !waiting && !site.shaft && (intent == Intent.PARK || intent == Intent.EMPTY)) {
                equalise(site, true, true, tick);
            }
            present(site, current, !powered || waiting);
            DroneFaultCode fault = !powered ? DroneFaultCode.NO_POWER : waiting ? DroneFaultCode.BAY_OBSTRUCTED : null;
            return new Step(position, fault == null, fault);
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
            return new Step(position, false, failure.fault, failure.progressed);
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

    private record Failure(DroneFaultCode fault, String detail, boolean progressed) {
        Failure(DroneFaultCode fault, String detail) {
            this(fault, detail, false);
        }
    }

    private Failure drive(Site site, int current, DroneBayTravel.Pose pose, TickStamp tick) {
        if (!power.draw(site.ship.ship(), site.bay, doors.tuning().bulkheadMotorWatts(), tick)) {
            return new Failure(DroneFaultCode.NO_POWER, TRACE ? "drive feed " + site.bay.powerConsumer()
                    + " serves " + power.servedWatts(site.ship.ship(), site.bay) + "W of "
                    + doors.tuning().bulkheadMotorWatts() + "W" : "drive feed");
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
            return gateFailure(site, outer, upper, "outer hatch");
        }
        var inner = lower.isEmpty() ? null : gate(site, lower, before.inner(), pose.inner(), true, tick);
        return inner == null ? null : gateFailure(site, inner, lower, "inner hatch");
    }

    private Failure gateFailure(Site site, Failure failure, List<ComponentRecord> leaves, String bank) {
        String detail = bank + " " + failure.detail;
        if (TRACE && failure.fault == DroneFaultCode.BAY_INTERLOCK) {
            var pressure = doors.interlockOf(site.ship.ship(), leaves.get(0).key());
            // Round into 5 kPa bands to show equalisation without logging each tick of a pump stroke.
            detail += " " + pressure.verdict() + " differential~"
                    + 5 * Math.round(pressure.differentialPascals() / 5000) + "kPa";
        }
        return new Failure(failure.fault, detail, failure.progressed);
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
            if (!site.level.hasChunkAt(cell)
                    || !site.level.getBlockState(cell).is(RepairDroneRegistrations.BAY_LEAF_BLOCK)
                    || leaf.operatingState() != ComponentOperatingState.OPERATIONAL
                    || leaf.health().current() < leaf.health().maximum()) {
                return null;
            }
            bank.add(leaf);
        }
        return bank.size() == site.width() * site.width() ? bank : null;
    }

    private static BlockCell crewHatch(Site site) {
        int dx = switch (site.bay.design()) {
            case STRAKE_PORT -> -4;
            case STRAKE_STARBOARD -> 4;
            default -> -2;
        };
        return site.bay.dock().offset(dx, 0, 0);
    }

    private boolean crewSeal(Site site) {
        BlockCell bottom = crewHatch(site);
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

    private Failure gate(Site site, List<ComponentRecord> bank, int before, int next, boolean inner,
            TickStamp tick) {
        if (next > before && before == 0 || next == 100 && before < 100) {
            var view = topology.published(site.ship.ship()).orElse(null);
            if (view == null || view.dirty() || !view.ownershipValid()) {
                return new Failure(DroneFaultCode.BAY_INTERLOCK, "topology unavailable or dirty");
            }
            var pressure = doors.interlockOf(site.ship.ship(), bank.get(0).key());
            if (pressure.verdict() == InterlockVerdict.NOT_EVALUATED) {
                return new Failure(DroneFaultCode.BAY_INTERLOCK, "pressure not evaluated");
            }
            if (pressure.refused()) {
                return equalise(site, inner, false, tick);
            }
        }
        boolean open = next == 100;
        boolean pending = false;
        for (var leaf : bank) {
            if (!matches(site, leaf, open)) {
                var drive = site.bay.powerConsumer().orElse(null);
                if (drive == null) {
                    return new Failure(DroneFaultCode.NO_POWER, "no drive feed");
                }
                doors.requestBayLeaf(site.ship, leaf.key(), open ? DoorControlCommand.OPEN : DoorControlCommand.CLOSE,
                        drive, tick);
                pending = true;
            }
        }
        return pending ? new Failure(DroneFaultCode.BAY_BUSY, "awaiting door commit") : null;
    }

    private Failure equalise(Site site, boolean inner, boolean parked, TickStamp tick) {
        var view = topology.published(site.ship.ship()).orElse(null);
        if (view == null || view.dirty() || !view.ownershipValid()) {
            return new Failure(DroneFaultCode.BAY_INTERLOCK, "topology unavailable or dirty");
        }
        var chamber = view.lookup().compartmentAt(chamberCell(site.bay))
                .flatMap(id -> atmosphere.status(site.ship.ship(), id)).orElse(null);
        var cabin = view.lookup().compartmentAt(cabinCell(site.bay))
                .flatMap(id -> atmosphere.status(site.ship.ship(), id)).orElse(null);
        if (chamber == null || cabin == null || chamber.id().equals(cabin.id())
                || cabin.breached() || chamber.breached()) {
            return new Failure(DroneFaultCode.BAY_INTERLOCK, "chamber or cabin missing, shared or breached");
        }
        double target = inner ? cabin.pressurePascals() : exterior.pressurePascals(site.ship);
        double flow = DroneBayPump.towardCabin(chamber.pressurePascals(), chamber.volumeCells(),
                cabin.pressurePascals(), cabin.volumeCells(), target, inner, parked, PUMP,
                atmosphere.tuning().molarPressurePerCubicMetre());
        if (flow == 0) {
            return parked ? null : new Failure(DroneFaultCode.BAY_INTERLOCK, "no usable pressure reserve");
        }
        // Both ends of a small-bay stroke have closed exterior leaves. Restore its sealed chamber
        // from the crew compartment, even while its drone is away. A breached chamber or a missing
        // roof leaf must never give the vacuum a powered connection to the cabin.
        if (parked) {
            var outer = leaves(site, site.upper());
            if (outer == null || !sealed(site, outer)) {
                return new Failure(DroneFaultCode.BAY_INTERLOCK, "outer hatch not sealed");
            }
        }
        if (!power.draw(site.ship.ship(), site.bay, PUMP.pumpWatts(), tick)) {
            return new Failure(DroneFaultCode.NO_POWER, "pump power unavailable");
        }
        double moved;
        if (flow > 0) {
            moved = atmosphere.transfer(site.ship, chamber.id(), cabin.id(), flow);
        } else {
            moved = atmosphere.transfer(site.ship, cabin.id(), chamber.id(), -flow);
        }
        return new Failure(DroneFaultCode.BAY_INTERLOCK, moved > 0 ? "equalising" : "no gas transferred", moved > 0);
    }

    private static BlockCell chamberCell(DroneBaySite bay) {
        return bay.dock().offset(0, bay.design() == DroneBayDesign.BASTION ? 6 : 1, 0);
    }

    private static BlockCell cabinCell(DroneBaySite bay) {
        return switch (bay.design()) {
            case BASTION -> bay.dock();
            case STRAKE_PORT -> bay.dock().offset(-5, 0, 0);
            case STRAKE_STARBOARD -> bay.dock().offset(5, 0, 0);
            default -> bay.dock().offset(-3, 0, 0);
        };
    }

    private String obstruction(Site site) {
        var dock = site.bay.dock();
        int width = site.width();
        int top = site.upper() + (site.shaft ? 12 : 10);
        int innerGate = site.shaft ? dock.y() + 4 : Integer.MIN_VALUE;
        var pockets = DroneBayTravel.roofPockets(site.bay.design(), dock, site.upper() + 1);
        for (int y = dock.y(); y <= top; y++) {
            if (y == innerGate || y == site.upper()) {
                continue;
            }
            boolean roof = y == pockets.min().y();
            int left = roof ? pockets.min().x() : dock.x() - 1;
            int right = roof ? pockets.max().x() : dock.x() + width - 2;
            int aft = roof ? pockets.min().z() : dock.z() - 1;
            int fore = roof ? pockets.max().z() : dock.z() + width - 2;
            for (int x = left; x <= right; x++) {
                for (int z = aft; z <= fore; z++) {
                    BlockPos cell = new BlockPos(x, y, z);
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
        for (BlockRegion region : DroneBayTravel.clearanceRegions(site.bay)) {
            String obstacle = worldObstruction(site, region);
            if (obstacle != null) {
                return obstacle;
            }
        }
        return null;
    }

    private String worldObstruction(Site site, BlockRegion region) {
        var swept = new BayClearanceVolume(site.frame, region, null);
        AABB world = swept.bounds();
        var boundary = new WorldAabb(site.frame.dimension(), new WorldPoint(world.minX, world.minY, world.minZ),
                new WorldPoint(world.maxX, world.maxY, world.maxZ));
        var intersecting = ships.locator().shipsIntersecting(boundary).value();
        if (intersecting.isEmpty() || intersecting.get().size() > 16) {
            return "unavailable neighbouring hull state";
        }
        for (var handle : intersecting.get()) {
            if (handle.equals(site.ship)) {
                continue;
            }
            var other = ships.state().frameOf(handle).value().orElse(null);
            if (other == null || !other.isUnitScale()) {
                return "unavailable frame for " + handle.ship();
            }
            String contact = blockInVolume(site.level, new BayClearanceVolume(site.frame, region, other));
            if (contact != null) {
                return "intersecting " + handle.ship() + " " + contact;
            }
        }
        List<Entity> blocking = new ArrayList<>(1);
        long engineId = ships.engineIdFor(site.ship.ship()).orElse(-1L);
        var cradle = pos(site.bay.dock());
        site.level.getEntities(EntityTypeTest.forClass(Entity.class), world, e -> e.isAlive() && !e.isSpectator()
                && !(e instanceof RepairDroneEntity drone && drone.belongsTo(engineId, cradle))
                && swept.intersects(e.getBoundingBox()), blocking, 1);
        if (!blocking.isEmpty()) {
            return "entity " + blocking.get(0).getStringUUID();
        }
        return blockInVolume(site.level, swept);
    }

    private static String blockInVolume(ServerLevel level, BayClearanceVolume volume) {
        var box = volume.bounds();
        var lo = BlockPos.containing(box.minX, box.minY, box.minZ);
        var hi = BlockPos.containing(box.maxX, box.maxY, box.maxZ);
        if (!level.hasChunksAt(lo, hi)) {
            return "unloaded approach chunks";
        }
        for (BlockPos p : BlockPos.betweenClosed(lo, hi)) {
            var state = level.getBlockState(p);
            if (state.isAir()) {
                continue;
            }
            var shape = state.getCollisionShape(level, p);
            for (var part : shape.toAabbs()) {
                if (volume.intersects(part.move(p.getX(), p.getY(), p.getZ()))) {
                    return "block at " + p + " " + state;
                }
            }
        }
        return null;
    }

    private static BlockPos pos(BlockCell c) {
        return new BlockPos(c.x(), c.y(), c.z());
    }
}
