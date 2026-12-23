package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.bootstrap.space.LabSkiff;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The 29 different ships of the game for the crash lab, built by the builders the game uses. Each is turned so that her
 * bow is toward +z.
 *
 * <p>In the game a ship is built on a plate of 7 x 7 stone blocks, and where a builder puts nothing the stone stays
 * under her. So it does here, and {@link LabHull#withoutPlate()} takes it off. Refits that differ from a ship in this
 * list by a few blocks (Endeavour and Strake for the tow and capture scenarios) are left out.
 */
public final class LabShips {

    /** The six capital ships. Every other ship counts as small. */
    public static final Set<String> CAPITAL = Set.of("bastion", "thessaly", "concordance", "aeternum", "tempest",
            "cosco");

    private static final BlockTypeId STONE = LabTables.block("minecraft:stone");
    private static final BlockCell UNDER_ORIGIN = new BlockCell(0, 0, 0);
    private static final Map<String, Ship> SHIPS = ships();

    private static final ComponentDiscoveryCatalog PARTS = components();

    private final Map<String, LabHull> built = new HashMap<>();
    private final Map<String, Double> lift = new HashMap<>();

    /** How one ship is built, which way her builder puts the bow, and where the middle of the plate is, if any. */
    private record Ship(Consumer<HullSource.Sink> builder, BlockFacing bow, BlockCell plate) {
    }

    /** Which blocks are ship parts, as the game finds them. */
    public static ComponentDiscoveryCatalog components() {
        return OriginalHulls.catalog();
    }

    /** The names of all 29, the smallest ships first. */
    public static List<String> names() {
        return List.copyOf(SHIPS.keySet());
    }

    /** The names of the ships that are no capital ships. */
    public static List<String> small() {
        return names().stream().filter(name -> !CAPITAL.contains(name)).toList();
    }

    /** One ship, with what is left of the plate under her. She is built once and kept. */
    public LabHull get(String name) {
        return built.computeIfAbsent(name, this::build);
    }

    /** What all her engines and thrusters that push up are rated for together, in newtons. */
    public double lift(String name) {
        get(name);
        return lift.get(name);
    }

    /** What a block pushes a ship up with, as the game rates it. */
    private static double lift(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing) {
        BlockSample sample = new BlockSample(new BlockCell(x, y, z), type, true, facing);
        return PARTS.find(type).flatMap(entry -> entry.rule().discover(sample))
                .filter(part -> part.placement().forward().y() > 0.5).flatMap(DiscoveredComponent::extension)
                .filter(ThrusterExtension.class::isInstance)
                .map(engine -> ((ThrusterExtension) engine).maxThrustNewtons()).orElse(0.0);
    }

    private static Map<String, Ship> ships() {
        BlockFacing z = BlockFacing.SOUTH;
        BlockFacing x = BlockFacing.EAST;
        BlockCell from = ScenarioHulls.WARSHIP_FROM_PLATE;
        BlockCell resolute = new BlockCell(-from.x(), -from.y(), -from.z());
        ScenarioHulls.RaiderLayout fleet = new ScenarioHulls.RaiderLayout(3, 0);
        ScenarioHulls.RaiderLayout gunboat = new ScenarioHulls.RaiderLayout(ScenarioHulls.BASTION_STARBOARD_AIM.y(), 1);
        ScenarioHulls.RaiderLayout raider = new ScenarioHulls.RaiderLayout(DogfightScenario.RAIDER_STOCK_LAUNCHER_Y, 0);
        Map<String, Ship> all = new LinkedHashMap<>();
        // Launching a shuttle or a pod takes the plate off.
        all.put("escape_pod", new Ship(of(EscapePodHull::blueprint), z, null));
        all.put("shuttle", new Ship(of(ShuttleHull::blueprint), z, null));
        all.put("tow_drone", new Ship(of(TowScenario::drone), z, UNDER_ORIGIN));
        all.put("tow_corvette", new Ship(of(TowScenario::corvette), z, UNDER_ORIGIN));
        all.put("tow_tug", new Ship(of(TowScenario::tug), z, UNDER_ORIGIN));
        all.put("capture_corvette", new Ship(of(CaptureScenario::corvette), z, UNDER_ORIGIN));
        all.put("survey_skiff", new Ship(LabShips::skiff, z, UNDER_ORIGIN));
        all.put("fleet_corvette", new Ship(of(() -> ScenarioHulls.corvette(fleet)), x, UNDER_ORIGIN));
        all.put("fleet_torpedo_boat", new Ship(of(() -> ScenarioHulls.torpedoBoat(fleet)), x, UNDER_ORIGIN));
        all.put("shield_gunboat", new Ship(of(() -> ScenarioHulls.gunboat(gunboat)), x, UNDER_ORIGIN));
        all.put("halcyon", new Ship(of(HalcyonHull::blueprint), z, UNDER_ORIGIN));
        all.put("target_drone", new Ship(of(EndeavourHull::targetDrone), BlockFacing.NORTH, UNDER_ORIGIN));
        all.put("resolute", new Ship(of(ScenarioHulls::warship), z, resolute));
        all.put("shield_bastion", new Ship(of(ScenarioHulls::bastion), z, UNDER_ORIGIN));
        all.put("tender", new Ship(of(TenderHull::blueprint), z, UNDER_ORIGIN));
        all.put("endeavour", new Ship(of(EndeavourHull::blueprint), z, UNDER_ORIGIN));
        all.put("endeavour2", new Ship(of(EndeavourTwoHull::blueprint), z, UNDER_ORIGIN));
        all.put("endeavour3", new Ship(of(EndeavourThreeHull::blueprint), z, UNDER_ORIGIN));
        all.put("endeavour4", new Ship(of(EndeavourFourHull::blueprint), z, UNDER_ORIGIN));
        all.put("endeavour5", new Ship(of(EndeavourFiveHull::blueprint), z, UNDER_ORIGIN));
        all.put("raider", new Ship(of(() -> ScenarioHulls.raider(raider)), x, UNDER_ORIGIN));
        all.put("strake", new Ship(of(StrakeHull::blueprint), z, UNDER_ORIGIN));
        all.put("horizon", new Ship(of(HorizonHull::blueprint), z, UNDER_ORIGIN));
        all.put("concordance", new Ship(of(ConcordanceHull::blueprint), z, UNDER_ORIGIN));
        all.put("aeternum", new Ship(of(() -> AeternumHull.build().hull().ship), z, UNDER_ORIGIN));
        all.put("bastion", new Ship(of(BastionHull::blueprint), z, UNDER_ORIGIN));
        all.put("thessaly", new Ship(of(ThessalyHull::blueprint), z, UNDER_ORIGIN));
        all.put("tempest", new Ship(sink -> show(new CoscoHull(HullProfile.TEMPEST), sink), z, UNDER_ORIGIN));
        all.put("cosco", new Ship(sink -> show(new CoscoHull(HullProfile.COSCO), sink), z, UNDER_ORIGIN));
        return all;
    }

    private static Consumer<HullSource.Sink> of(Supplier<Blueprint> blueprint) {
        return sink -> blueprint.get().blocks().forEach((cell, placement) -> sink.place(cell.x(), cell.y(), cell.z(),
                placement.type(), placement.facing()));
    }

    private static void show(HullSource hull, HullSource.Sink sink) {
        hull.sections().forEach(section -> hull.fillSection(section, sink));
    }

    private static void skiff(HullSource.Sink sink) {
        LabSkiff.template().blocks().forEach(block -> sink.place(block.cell().x(), block.cell().y(), block.cell().z(),
                block.type(), block.facing()));
    }

    private LabHull build(String name) {
        Ship ship = SHIPS.get(name);
        if (ship == null) {
            throw new IllegalArgumentException("the lab has no ship called " + name + ", only " + names());
        }
        Set<BlockCell> plate = new TreeSet<>(Comparator.comparingInt(BlockCell::z)
                .thenComparingInt(BlockCell::x));
        if (ship.plate() != null) {
            for (int z = -3; z <= 3; z++) {
                for (int x = -3; x <= 3; x++) {
                    plate.add(new BlockCell(ship.plate().x() + x, ship.plate().y(), ship.plate().z() + z));
                }
            }
        }
        LabHull.Builder hull = LabHull.builder(name);
        // A cell that is put twice keeps the last block.
        Map<BlockCell, Double> up = new HashMap<>();
        ship.builder().accept((x, y, z, type, facing) -> {
            up.put(new BlockCell(x, y, z), lift(x, y, z, type, facing));
            // A builder that puts air on the plate digs the stone away there.
            if (ship.plate() != null && y == ship.plate().y()) {
                plate.remove(new BlockCell(x, y, z));
            }
            if (!type.equals(BlockTypeId.AIR)) {
                BlockCell at = turned(x, y, z, ship.bow());
                hull.put(at.x(), at.y(), at.z(), type);
            }
        });
        for (BlockCell cell : plate) {
            BlockCell at = turned(cell.x(), cell.y(), cell.z(), ship.bow());
            hull.plate(at.x(), at.y(), at.z(), STONE);
        }
        lift.put(name, up.values().stream().mapToDouble(Double::doubleValue).sum());
        return hull.build();
    }

    private static BlockCell turned(int x, int y, int z, BlockFacing bow) {
        return switch (bow) {
            case SOUTH -> new BlockCell(x, y, z);
            case EAST -> new BlockCell(-z, y, x);
            case NORTH -> new BlockCell(-x, y, -z);
            default -> throw new IllegalArgumentException("no builder puts the bow " + bow);
        };
    }
}
