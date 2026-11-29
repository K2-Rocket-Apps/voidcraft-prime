package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.ShipworksFit.v;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Physical combat and support installation, using the production Strategic component catalogue. */
final class AeternumOutfit {

    static final Map<BlockTypeId, Integer> COMBAT = Map.of(
            WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, 8,
            WeaponTypes.SPINAL_MOUNT_BLOCK, 2,
            WeaponTypes.BEAM_MOUNT_BLOCK, 16,
            WeaponTypes.PHASER_ARRAY_BLOCK, 48,
            LauncherTypes.LAUNCHER_MOUNT_BLOCK, 12,
            PointDefenseTypes.MOUNT_BLOCK, 64,
            WeaponTypes.FLAK_CANNON_BLOCK, 24,
            ShieldEmitterTypes.EMITTER_BLOCK, 48,
            HullFieldTypes.EMITTER_BLOCK, 32);

    private record Site(BlockCell cell, BlockFacing face) {
    }

    private AeternumOutfit() {
    }

    static void install(ShipworksBuild b) {
        Map<AeternumFrame.Bus, List<Site>> sites = sites(b);
        for (AeternumFrame.Bus bus : AeternumFrame.Bus.values()) {
            List<Site> pool = sites.get(bus);
            mounts(b, pool, WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, 2, "nullstar", false);
            mounts(b, pool, WeaponTypes.BEAM_MOUNT_BLOCK, 4, "beam", false);
            mounts(b, pool, WeaponTypes.PHASER_ARRAY_BLOCK, 12, "phaser", false);
            mounts(b, pool, PointDefenseTypes.MOUNT_BLOCK, 16, "point defense", false);
            mounts(b, pool, WeaponTypes.FLAK_CANNON_BLOCK, 6, "flak", false);
            for (int i = 0; i < 3; i++) {
                Site tube = mount(b, pool, LauncherTypes.LAUNCHER_MOUNT_BLOCK, "torpedo tube",
                        true, i, 3);
                magazine(b, bus, tube.cell());
                magazine(b, bus, tube.cell());
            }
            if (bus == AeternumFrame.Bus.C || bus == AeternumFrame.Bus.D) {
                List<Site> bow = pool.stream().filter(s -> s.face() == BlockFacing.SOUTH).toList();
                mount(b, bow, WeaponTypes.SPINAL_MOUNT_BLOCK, "spinal mount", true, 0, 1);
            }
            internal(b, bus, ShieldEmitterTypes.EMITTER_BLOCK, 12, "shield emitter");
            internal(b, bus, HullFieldTypes.EMITTER_BLOCK, 8, "hull polarization");
            internal(b, bus, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, 9, "life support");
            internal(b, bus, GravityGeneratorTypes.GENERATOR_BLOCK, 4, "gravity generator");
            internal(b, bus, WarpCoilTypes.COIL_BLOCK, 2, "warp coil");
            internal(b, bus, CloakingDeviceTypes.DEVICE_BLOCK, 1, "cloaking device");
            mounts(b, pool, SensorTypes.SEARCH_ARRAY_BLOCK, 2, "search array", false);
            mounts(b, pool, SensorTypes.SURVEY_ARRAY_BLOCK, 2, "survey array", false);
            mounts(b, pool, EwarTypes.JAMMER_ARRAY_BLOCK, 1, "jammer", false);
            mounts(b, pool, EwarTypes.DECOY_LAUNCHER_BLOCK, 1, "decoy", true);
            mounts(b, pool, TractorTypes.EMITTER_BLOCK, 2, "tractor", true);
            for (BlockFacing face : BlockFacing.values()) {
                List<Site> side = pool.stream().filter(s -> s.face() == face).toList();
                if (!side.isEmpty()) {
                    mounts(b, side, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, 4, "thruster", false);
                }
            }
            List<Site> aft = pool.stream().filter(s -> s.face() == BlockFacing.NORTH).toList();
            mounts(b, aft, ThrusterTypes.MAIN_ENGINE_BLOCK, 4, "main engine", false);
        }
        // Mount physical exterior cameras on the same powered surfaces as other sensors.
        for (AeternumFrame.Bus bus : AeternumFrame.Bus.values()) {
            List<Site> candidates = sites.get(bus).stream().filter(s -> b.free(s.cell())).toList();
            for (int i = 0; i < 3; i++) {
                List<Site> remaining = candidates.stream().filter(s -> b.free(s.cell())).toList();
                Site camera = remaining.get(i * remaining.size() / 3);
                b.fit(camera.cell(), dev.voidcraft.domain.viewscreen.HullCameraTypes.HULL_CAMERA_BLOCK,
                        camera.face(), "hull camera", true);
            }
        }
        int liftsPerBus = AeternumMass.liftsPerBus(b);
        // Lift is placed on the underside of both wing buses and the ventral central bus.
        // Dorsal C cannot claim ventral mounts without a separately routed feeder.
        for (AeternumFrame.Bus bus : List.of(AeternumFrame.Bus.A, AeternumFrame.Bus.B, AeternumFrame.Bus.D)) {
            List<Site> bottom = sites.get(bus).stream().filter(s -> s.face() == BlockFacing.DOWN).toList();
            mounts(b, bottom, ThrusterTypes.LIFT_ENGINE_BLOCK, liftsPerBus, "lift engine", false);
        }
    }

    private static Map<AeternumFrame.Bus, List<Site>> sites(ShipworksBuild b) {
        Map<AeternumFrame.Bus, List<Site>> byBus = new EnumMap<>(AeternumFrame.Bus.class);
        for (AeternumFrame.Bus bus : AeternumFrame.Bus.values()) {
            byBus.put(bus, new ArrayList<>());
        }
        for (BlockFacing face : BlockFacing.values()) {
            int aMin = face.stepX() != 0 ? 0 : -82;
            int aMax = face.stepX() != 0 ? 64 : 82;
            int bMin = face.stepZ() != 0 ? 0 : -120;
            int bMax = face.stepZ() != 0 ? 64 : 119;
            for (int a = aMin; a <= aMax; a += 3) {
                for (int q = bMin; q <= bMax; q += 3) {
                    b.surface(face, a, q).ifPresent(cell -> {
                        BlockCell back = new BlockCell(cell.x() - face.stepX(), cell.y() - face.stepY(),
                                cell.z() - face.stepZ());
                        AeternumFrame.Bus bus = AeternumPowerGrid.owner(cell);
                        if (bus != null && !b.clearAt(cell.x(), cell.y(), cell.z())
                                && b.at(cell.x(), cell.y(), cell.z()) != null
                                && !b.clearAt(back.x(), back.y(), back.z())
                                && bus == AeternumPowerGrid.owner(back)
                                && b.depth(back.x(), back.y(), back.z()) >= 2 && b.free(back)) {
                            byBus.get(bus).add(new Site(cell, face));
                        }
                    });
                }
            }
        }
        return byBus;
    }

    private static void mounts(ShipworksBuild b, List<Site> pool, BlockTypeId type, int count,
            String name, boolean horizontal) {
        for (int i = 0; i < count; i++) {
            mount(b, pool, type, name, horizontal, i, count);
        }
    }

    private static Site mount(ShipworksBuild b, List<Site> pool, BlockTypeId type, String name,
            boolean horizontal, int index, int count) {
        List<Site> candidates = pool.stream().filter(s -> b.free(s.cell()))
                .filter(s -> !horizontal || s.face().stepY() == 0).toList();
        if (candidates.isEmpty()) {
            throw new IllegalStateException("No remaining powered exterior site for " + name);
        }
        int slot = Math.min(candidates.size() - 1, (int) ((index + 0.5) * candidates.size() / count));
        Site site = candidates.get(slot);
        b.fit(site.cell(), v(type, AeternumFrame.GRADE), site.face(), name, true);
        return site;
    }

    private static void internal(ShipworksBuild b, AeternumFrame.Bus bus, BlockTypeId type, int count,
            String name) {
        List<AeternumFrame.Plant> plants = AeternumFrame.PLANTS.stream().filter(p -> p.bus() == bus).toList();
        for (int i = 0; i < count; i++) {
            AeternumFrame.Plant p = plants.get(i % plants.size());
            int targetZ = p.z() + (i / plants.size() % 2 == 0 ? 8 : -8);
            BlockCell cell = findInterior(b, bus, new BlockCell(p.x(), p.floor() + 1, targetZ));
            b.fit(cell, v(type, AeternumFrame.GRADE), null, name, true);
        }
    }

    private static void magazine(ShipworksBuild b, AeternumFrame.Bus bus, BlockCell tube) {
        BlockCell cell = findInterior(b, bus, tube);
        b.fit(cell, v(LauncherTypes.MAGAZINE_BLOCK, AeternumFrame.GRADE), null, "torpedo magazine", true);
    }

    private static BlockCell findInterior(ShipworksBuild b, AeternumFrame.Bus bus, BlockCell target) {
        for (int radius = 0; radius <= 24; radius++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (Math.max(Math.abs(dy), Math.max(Math.abs(dx), Math.abs(dz))) != radius) {
                            continue;
                        }
                        BlockCell cell = new BlockCell(target.x() + dx, target.y() + dy, target.z() + dz);
                        if (AeternumPowerGrid.owner(cell) == bus && b.interior(cell.x(), cell.y(), cell.z())
                                && b.free(cell) && !b.clearAt(cell.x(), cell.y(), cell.z())
                                && b.at(cell.x(), cell.y(), cell.z()) == null
                                && b.at(cell.x(), cell.y() - 1, cell.z()) != null) {
                            return cell;
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("No interior equipment site near " + target + " on " + bus);
    }
}
