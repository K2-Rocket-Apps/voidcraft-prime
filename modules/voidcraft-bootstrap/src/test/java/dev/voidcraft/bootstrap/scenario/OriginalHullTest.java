package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.HullFieldTuning;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.shield.ShieldEmitterSupport;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.CapitalHullBound;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ADR-0174's two original hulls, the USS Thessaly (supercapital) and the USS Concordance (strategic): built whole,
 * every graded system in her class, a real plant, no single point of failure in it, and the lift to fly.
 */
class OriginalHullTest {

    record Ship(String name, ShipworksBuild build, ComponentGrade grade, ShipworksBuild.Report power) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Ship> ships() {
        ShipworksBuild thessaly = ThessalyHull.build();
        ShipworksBuild concordance = ConcordanceHull.build();
        return Stream.of(new Ship(ThessalyHull.SHIP_NAME, thessaly, ThessalyHull.GRADE, ThessalyHull.power),
                new Ship(ConcordanceHull.SHIP_NAME, concordance, ConcordanceHull.GRADE, ConcordanceHull.power));
    }

    @ParameterizedTest
    @MethodSource("ships")
    void sheIsBuiltWholeAndHerGridReachesEveryFitting(Ship ship) {
        ShipworksBuild b = ship.build();
        System.out.printf("ORIGINALHULL %s blocks=%,d fittings=%d powered=%d conduits=%d rooms=%d plants=%s%n",
                ship, b.ship.size(), b.fitted.size(), b.powered.size(), ship.power().conduits(), b.rooms.size(),
                b.plants.keySet());
        assertTrue(ship.power().unreached().isEmpty(), ship + " has fittings her grid never reached: "
                + ship.power().unreached());
        assertTrue(b.ship.size() > 20_000, ship + " is a warship, not a sketch");
        long bound = (long) b.nx * b.ny * b.nz;
        // Both are capital hulls (ADR-0082): by bound or by workload, a quarter clear of the cut so battle damage or a
        // trimmed plate cannot drop either into Valkyrien Skies' unbounded drag-map rebuild.
        boolean byBound = bound >= CapitalHullBound.CELLS + CapitalHullBound.CELLS / 4;
        boolean byWorkload = b.ship.size() >= CapitalHullBound.WORKLOAD_BLOCKS + CapitalHullBound.WORKLOAD_BLOCKS / 4;
        assertTrue(byBound || byWorkload, ship + " is capital with room: bound " + bound + ", workload "
                + b.ship.size());
    }

    @ParameterizedTest
    @MethodSource("ships")
    void everyGradedBlockAboardIsInHerClass(Ship ship) {
        ComponentDiscoveryCatalog catalog = OriginalHulls.catalog();
        List<String> wrong = new ArrayList<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : ship.build().ship.blocks().entrySet()) {
            BlockTypeId type = block.getValue().type();
            ComponentGrade named = ComponentGrade.ofVariantPath(type.path());
            BlockTypeId standard = named == ComponentGrade.STANDARD ? type : new BlockTypeId(type.namespace(),
                    type.path().substring(0, type.path().length() - named.id().length() - 1));
            BlockTypeId inClass = GradedBlocks.variant(standard, ship.grade());
            if (catalog.find(inClass).isPresent() && !type.equals(inClass)) {
                wrong.add(block.getKey() + " " + type);
            }
        }
        assertTrue(wrong.isEmpty(), ship + " carries graded blocks outside her class: " + wrong);
    }

    @ParameterizedTest
    @MethodSource("ships")
    void sheCarriesEveryShipSystem(Ship ship) {
        Map<BlockTypeId, Long> counts = counts(ship);
        ComponentGrade g = ship.grade();
        for (BlockTypeId family : List.of(WeaponTypes.SPINAL_MOUNT_BLOCK, WeaponTypes.NULLSTAR_LAUNCHER_BLOCK,
                WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.PHASER_ARRAY_BLOCK, WeaponTypes.FLAK_CANNON_BLOCK,
                LauncherTypes.LAUNCHER_MOUNT_BLOCK, LauncherTypes.MAGAZINE_BLOCK, PointDefenseTypes.MOUNT_BLOCK,
                ShieldEmitterTypes.EMITTER_BLOCK, HullFieldTypes.EMITTER_BLOCK, CloakingDeviceTypes.DEVICE_BLOCK,
                ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.LIFT_ENGINE_BLOCK,
                ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.STORAGE_BLOCK,
                SensorTypes.SEARCH_ARRAY_BLOCK, SensorTypes.SURVEY_ARRAY_BLOCK, EwarTypes.JAMMER_ARRAY_BLOCK,
                EwarTypes.DECOY_LAUNCHER_BLOCK, TractorTypes.EMITTER_BLOCK, GravityGeneratorTypes.GENERATOR_BLOCK,
                AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK,
                dev.voidcraft.domain.transporter.TransporterTypes.CORE_BLOCK)) {
            assertTrue(count(counts, family, g) > 0, ship + " carries no " + family.path());
        }
        for (BlockTypeId console : List.of(ScenarioHulls.HELM_CONSOLE, ScenarioHulls.TACTICAL_CONSOLE,
                ScenarioHulls.ENGINEERING_CONSOLE, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, ScenarioHulls.COMPUTER_STATION,
                ScenarioHulls.AUTOMATION_CONSOLE, ScenarioHulls.DEFENSE_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE,
                ShipworksFit.CAPTAIN_CONSOLE, ShipworksFit.SCIENCE_CONSOLE, ShipworksFit.VIEWSCREEN_CONSOLE,
                ShipworksFit.OPERATIONS_CONSOLE)) {
            assertTrue(counts.getOrDefault(console, 0L) > 0, ship + " has no " + console.path());
        }
        assertTrue(counts.getOrDefault(ShipworksFit.VIEWSCREEN, 0L) >= 4, ship + "'s main viewscreen");
        assertTrue(ship.build().plants.size() >= 3, ship + " has separate reactor plants");
        for (String room : List.of("transporter room", "medbay")) {
            assertTrue(ship.build().rooms.containsValue(room), ship + " has a " + room);
        }
        assertTrue(ship.build().rooms.values().stream().anyMatch(r -> r.contains("bridge")), ship + "'s bridge");
        assertTrue(ship.build().rooms.values().stream().anyMatch(r -> r.contains("quarters")), ship + "'s quarters");
        assertTrue(ship.build().rooms.values().stream().anyMatch(r -> r.contains("hangar")), ship + "'s hangar");
    }

    /** Every mount, engine, thruster and array faces open space: the cell its facing points into is outside her. */
    @ParameterizedTest
    @MethodSource("ships")
    void everyMountFacesOpenSpace(Ship ship) {
        ShipworksBuild b = ship.build();
        List<String> blind = new ArrayList<>();
        int mounts = 0;
        for (Map.Entry<BlockCell, String> fitting : b.fitted.entrySet()) {
            String what = fitting.getValue();
            boolean outward = what.contains("mount") || what.contains("launcher") || what.contains("array")
                    || what.contains("engine") || what.contains("thruster") || what.contains("turret")
                    || what.contains("tube") || what.contains("cannon") || what.contains("defense")
                    || what.contains("jammer") || what.contains("tractor") || what.contains("camera");
            if (!outward) {
                continue;
            }
            mounts++;
            BlockCell cell = fitting.getKey();
            BlockFacing facing = b.ship.blocks().get(cell).facing().orElseThrow();
            int x = cell.x() + facing.stepX();
            int y = cell.y() + facing.stepY();
            int z = cell.z() + facing.stepZ();
            if (b.depth(x, y, z) != 0) {
                blind.add(what + " at " + cell + " facing " + facing);
            }
        }
        assertTrue(mounts > 60, ship + " mounts " + mounts);
        assertTrue(blind.isEmpty(), ship + " has mounts facing into her own hull: " + blind);
    }

    /**
     * Her plant carries her whole combat load at its coolable line, and losing any one plant leaves enough to carry
     * her essential load (shields recharging, hull fields holding and restoring, every engine and thruster at full,
     * life support, gravity, sensors): no single point of failure in generation.
     */
    @ParameterizedTest
    @MethodSource("ships")
    void herPlantIsRealAndNoPlantIsASinglePointOfFailure(Ship ship) {
        Map<BlockTypeId, Long> counts = counts(ship);
        ComponentGrade g = ship.grade();
        ReactorTuning reactors = ReactorTuning.defaults();
        int perCore = reactors.profileFor(PowerBlockRatings.reactorCoreWatts(g), g).coolableWatts();
        long cores = count(counts, PowerTypes.REACTOR_CORE_BLOCK, g);
        long coolable = cores * perCore;

        long essential = 0;
        ShieldTuning shields = ShieldTuning.defaults();
        essential += count(counts, ShieldEmitterTypes.EMITTER_BLOCK, g) * (long) shields.perEmitterRechargeWatts()
                * ShieldEmitterSupport.rechargeWeightPermille(g) / 1000L;
        HullFieldTuning fields = HullFieldTuning.forGrade(g);
        essential += count(counts, HullFieldTypes.EMITTER_BLOCK, g) * (long) (fields.holdWatts() + fields.regenWatts());
        essential += count(counts, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, g)
                * ThrusterRatings.demandWatts(ThrusterRatings.Family.MANEUVERING_THRUSTER, g);
        essential += (count(counts, ThrusterTypes.MAIN_ENGINE_BLOCK, g) + count(counts, ThrusterTypes.LIFT_ENGINE_BLOCK,
                g)) * ThrusterRatings.demandWatts(ThrusterRatings.Family.MAIN_ENGINE, g);
        essential += count(counts, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, g)
                * dev.voidcraft.model.atmosphere.LifeSupportMath.wattsFor(
                        dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults(), g);
        essential += count(counts, GravityGeneratorTypes.GENERATOR_BLOCK, g)
                * dev.voidcraft.model.gravity.GravityFieldRatings.powerDrawWatts(g);
        essential += count(counts, SensorTypes.SEARCH_ARRAY_BLOCK, g)
                * SensorTypes.SEARCH_TUNING.inClass(g).powerDrawWatts();
        essential += count(counts, SensorTypes.SURVEY_ARRAY_BLOCK, g)
                * SensorTypes.SURVEY_TUNING.inClass(g).powerDrawWatts();

        long combat = essential;
        for (WeaponKind kind : WeaponKind.values()) {
            BlockTypeId block = switch (kind) {
                case BEAM -> WeaponTypes.BEAM_MOUNT_BLOCK;
                case SPINAL -> WeaponTypes.SPINAL_MOUNT_BLOCK;
                case PHASER_ARRAY -> WeaponTypes.PHASER_ARRAY_BLOCK;
                case NULLSTAR -> WeaponTypes.NULLSTAR_LAUNCHER_BLOCK;
                case FLAK -> WeaponTypes.FLAK_CANNON_BLOCK;
            };
            combat += count(counts, block, g) * WeaponTuning.forKind(kind, g).chargeRateWattsPerTick();
        }
        combat += count(counts, LauncherTypes.LAUNCHER_MOUNT_BLOCK, g)
                * LauncherTuning.forKind(MunitionKind.TORPEDO, g).launchPowerWatts();
        combat += count(counts, PointDefenseTypes.MOUNT_BLOCK, g) * PointDefenseTuning.forGrade(g)
                .engagementPowerWatts() / PointDefenseTuning.forGrade(g).cooldownTicks();
        combat += count(counts, EwarTypes.JAMMER_ARRAY_BLOCK, g)
                * EwarTypes.JAMMER_TUNING.inClass(g).powerDrawWatts();
        combat += count(counts, CloakingDeviceTypes.DEVICE_BLOCK, g)
                * (long) dev.voidcraft.model.hullfield.CloakTuning.forGrade(g).camouflageWatts();

        System.out.printf("ORIGINALPOWER %s cores=%d coolable=%,d W essential=%,d W combat=%,d W%n", ship, cores,
                coolable, essential, combat);
        assertTrue(combat <= coolable, ship + " full combat load " + combat + " W over a coolable plant of "
                + coolable + " W");
        for (Map.Entry<String, List<BlockCell>> plant : ship.build().plants.entrySet()) {
            long remaining = coolable - (long) plant.getValue().size() * perCore;
            assertTrue(remaining >= essential, "losing " + plant.getKey() + " leaves " + remaining
                    + " W against an essential load of " + essential + " W");
        }
        long trunk = count(counts, PowerTypes.CONDUIT_BLOCK, g);
        long rating = trunk * (reactors.conduitRatingWatts() + PowerBlockRatings.conduitRatingBonusWatts(g));
        assertTrue(rating >= coolable, ship + " trunk rated " + rating + " W carries her plant's " + coolable + " W");
    }

    /** Her lift engines carry her weight with margin, from the masses the engine gives her blocks. */
    @ParameterizedTest
    @MethodSource("ships")
    void herLiftCarriesHerWeight(Ship ship) throws IOException {
        Map<String, Double> masses = masses();
        double kg = 0;
        for (Blueprint.Placement placement : ship.build().ship.blocks().values()) {
            kg += masses.getOrDefault(placement.type().toString(), 1000.0);
        }
        Map<BlockTypeId, Long> counts = counts(ship);
        double lift = count(counts, ThrusterTypes.LIFT_ENGINE_BLOCK, ship.grade())
                * ThrusterRatings.maxThrustNewtons(ThrusterRatings.Family.LIFT_ENGINE, ship.grade());
        double mains = count(counts, ThrusterTypes.MAIN_ENGINE_BLOCK, ship.grade())
                * ThrusterRatings.maxThrustNewtons(ThrusterRatings.Family.MAIN_ENGINE, ship.grade());
        double weight = kg * 9.81;
        System.out.printf("ORIGINALMASS %s mass=%,.0f t lift/weight=%.2f mains accel=%.1f m/s2%n", ship, kg / 1000,
                lift / weight, mains / kg);
        assertTrue(lift >= 1.5 * weight, ship + " lift " + lift + " N against a weight of " + weight + " N");
        assertTrue(mains / kg >= 5.0, ship + " accelerates at " + mains / kg + " m/s^2");
    }

    private static Map<String, Double> masses() throws IOException {
        Map<String, Double> masses = new HashMap<>();
        try (InputStream in = OriginalHullTest.class.getResourceAsStream(
                "/data/valkyrienskies/vs_mass/voidcraft_five_class.json")) {
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("\"block\": \"([^\"]+)\",\\s*\"mass\": ([0-9.]+)").matcher(json);
            while (m.find()) {
                masses.put(m.group(1), Double.parseDouble(m.group(2)));
            }
        }
        assertTrue(masses.size() > 50, "the five-class mass table was read");
        return masses;
    }

    private static Map<BlockTypeId, Long> counts(Ship ship) {
        Map<BlockTypeId, Long> counts = new HashMap<>();
        ship.build().ship.blocks().values().forEach(p -> counts.merge(p.type(), 1L, Long::sum));
        return counts;
    }

    private static long count(Map<BlockTypeId, Long> counts, BlockTypeId standard, ComponentGrade grade) {
        return counts.getOrDefault(GradedBlocks.variant(standard, grade), 0L);
    }

    @ParameterizedTest
    @MethodSource("ships")
    void herFittedCheckNamesEveryStationAndComponent(Ship ship) {
        ScenarioBuild.Fitted fitted = OriginalHulls.fitted(ship.build(), ship.grade());
        assertEquals(12, fitted.stations().size());
        assertTrue(fitted.components().get(WeaponTypes.NULLSTAR_MOUNT) > 0);
        assertTrue(fitted.components().get(ShieldEmitterTypes.EMITTER) > 0);
        assertTrue(!OriginalHulls.withoutMagazines(ship.build(), ship.grade()).components()
                .containsKey(LauncherTypes.MAGAZINE), "the stream lays no magazines");
    }

    /**
     * Her grid is one power network as the engine joins it: face-adjacent trunk cells, reactor cores and storage banks
     * are nodes of one network, and every powered fitting has such a node beside it, so nothing aboard is fed by a
     * fragment with no plant on it. The in-process spawn found the router's first grids in hundreds of fragments with
     * nearly every load shed; {@code SpawnOriginalCapitalTest} reads the engine's own allocation for the same thing.
     */
    @ParameterizedTest
    @MethodSource("ships")
    void herGridIsOneNetworkAndFeedsEveryFitting(Ship ship) {
        ShipworksBuild b = ship.build();
        BlockTypeId trunk = GradedBlocks.variant(PowerTypes.CONDUIT_BLOCK, ship.grade());
        java.util.Set<BlockCell> nodes = new java.util.HashSet<>();
        b.ship.blocks().forEach((cell, placement) -> {
            if (placement.type().equals(trunk)) {
                nodes.add(cell);
            }
        });
        b.plants.values().forEach(nodes::addAll);
        b.fitted.forEach((cell, what) -> {
            if (what.startsWith("storage")) {
                nodes.add(cell);
            }
        });
        BlockCell start = b.plants.values().iterator().next().get(0);
        java.util.Set<BlockCell> reached = new java.util.HashSet<>();
        java.util.ArrayDeque<BlockCell> queue = new java.util.ArrayDeque<>(List.of(start));
        reached.add(start);
        while (!queue.isEmpty()) {
            BlockCell c = queue.poll();
            for (int[] f : ShipworksBuild.FACES) {
                BlockCell next = new BlockCell(c.x() + f[0], c.y() + f[1], c.z() + f[2]);
                if (nodes.contains(next) && reached.add(next)) {
                    queue.add(next);
                }
            }
        }
        System.out.printf("ORIGINALNETWORK %s nodes=%d reached=%d%n", ship, nodes.size(), reached.size());
        List<BlockCell> stray = nodes.stream().filter(c -> !reached.contains(c)).limit(10).toList();
        assertTrue(stray.isEmpty(), ship + "'s grid is in more than one network; e.g. " + stray);
        List<String> unfed = new ArrayList<>();
        for (BlockCell fitting : b.powered) {
            boolean fed = nodes.contains(fitting);
            for (int[] f : ShipworksBuild.FACES) {
                fed |= reached.contains(new BlockCell(fitting.x() + f[0], fitting.y() + f[1], fitting.z() + f[2]));
            }
            if (!fed) {
                unfed.add(b.fitted.get(fitting) + " at " + fitting);
            }
        }
        assertTrue(unfed.isEmpty(), ship + " has fittings beside no node of her network: " + unfed);
    }

    /**
     * Her component manifest, family by family (each family named by its standard block), as her doc in
     * {@code docs/uss-thessaly.md} or {@code docs/uss-concordance.md} records it, so the doc and the generator
     * cannot drift apart.
     */
    @ParameterizedTest
    @MethodSource("ships")
    void herManifestIsTheOneHerDocRecords(Ship ship) {
        Map<String, Long> manifest = manifest(ship);
        System.out.println("MANIFEST " + ship + " " + manifest);
        assertEquals(MANIFESTS.get(ship.name()), manifest, ship + "'s manifest changed: update her doc too");
    }

    static Map<String, Long> manifest(Ship ship) {
        ComponentDiscoveryCatalog catalog = OriginalHulls.catalog();
        Map<String, Long> manifest = new TreeMap<>();
        for (Blueprint.Placement placement : ship.build().ship.blocks().values()) {
            BlockTypeId type = placement.type();
            if (catalog.find(type).isEmpty()) {
                continue;
            }
            ComponentGrade named = ComponentGrade.ofVariantPath(type.path());
            String standard = named == ComponentGrade.STANDARD ? type.path()
                    : type.path().substring(0, type.path().length() - named.id().length() - 1);
            manifest.merge(standard, 1L, Long::sum);
        }
        return manifest;
    }

    private static final Map<String, Map<String, Long>> MANIFESTS = Map.of(
            ThessalyHull.SHIP_NAME, Map.ofEntries(
                    Map.entry("airlock_controller", 2L), Map.entry("beam_mount", 8L), Map.entry("cloaking_device", 1L),
                    Map.entry("computer_core", 1L), Map.entry("decoy_launcher", 2L), Map.entry("flak_cannon", 8L),
                    Map.entry("gravity_generator", 4L), Map.entry("holo_projector", 1L), Map.entry("hull_camera", 4L),
                    Map.entry("hull_field_emitter", 10L), Map.entry("jammer_array", 2L),
                    Map.entry("launcher_magazine", 12L), Map.entry("launcher_mount", 6L),
                    Map.entry("life_support_unit", 8L), Map.entry("lift_engine", 64L), Map.entry("main_engine", 21L),
                    Map.entry("nullstar_launcher", 4L), Map.entry("pattern_buffer", 2L), Map.entry("phaser_array", 18L),
                    Map.entry("pointdefense_mount", 12L), Map.entry("power_conduit", 6736L),
                    Map.entry("power_storage", 9L), Map.entry("pressure_door", 8L), Map.entry("reactor_core", 9L),
                    Map.entry("search_array", 2L), Map.entry("shield_emitter", 18L), Map.entry("spinal_mount", 2L),
                    Map.entry("survey_array", 2L), Map.entry("thruster", 40L), Map.entry("tractor_emitter", 2L),
                    Map.entry("transporter_core", 1L), Map.entry("transporter_emitter", 4L),
                    Map.entry("transporter_inhibitor", 1L), Map.entry("transporter_pad", 4L),
                    Map.entry("warp_coil", 4L)),
            ConcordanceHull.SHIP_NAME, Map.ofEntries(
                    Map.entry("airlock_controller", 2L), Map.entry("beam_mount", 12L), Map.entry("cloaking_device", 2L),
                    Map.entry("computer_core", 2L), Map.entry("decoy_launcher", 2L), Map.entry("flak_cannon", 12L),
                    Map.entry("gravity_generator", 8L), Map.entry("holo_projector", 2L), Map.entry("hull_camera", 6L),
                    Map.entry("hull_field_emitter", 16L), Map.entry("jammer_array", 2L),
                    Map.entry("launcher_magazine", 12L), Map.entry("launcher_mount", 6L),
                    Map.entry("life_support_unit", 12L), Map.entry("lift_engine", 12L), Map.entry("main_engine", 18L),
                    Map.entry("nullstar_launcher", 6L), Map.entry("pattern_buffer", 4L), Map.entry("phaser_array", 24L),
                    Map.entry("pointdefense_mount", 24L), Map.entry("power_conduit", 9263L),
                    Map.entry("power_storage", 12L), Map.entry("pressure_door", 8L), Map.entry("reactor_core", 12L),
                    Map.entry("search_array", 4L), Map.entry("shield_emitter", 30L), Map.entry("spinal_mount", 1L),
                    Map.entry("survey_array", 3L), Map.entry("thruster", 68L), Map.entry("tractor_emitter", 4L),
                    Map.entry("transporter_core", 2L), Map.entry("transporter_emitter", 8L),
                    Map.entry("transporter_inhibitor", 2L), Map.entry("transporter_pad", 8L),
                    Map.entry("warp_coil", 6L)));
}
