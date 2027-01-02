package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.schematic.hologram.HullScan;
import dev.voidcraft.client.schematic.hologram.HullVoxels;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.chunk.EmptyLevelChunk;

/** Reads only occupied cells from the seated ship's completed local scan. Never used for a contact. */
final class TacticalOwnBlocks {
    private final HullVoxels hull;
    private final Set<BlockCell> mounts = new HashSet<>();
    private final double step;
    private int next;

    TacticalOwnBlocks(HullVoxels hull, OwnShipHull.Model model) {
        this.hull = hull;
        step = 2. / model.metres();
        for (var mount : model.mounts()) {
            mounts.add(mount.cell());
        }
    }

    static boolean shield(String namespace, String path) {
        return namespace.equals("voidcraft") && path.startsWith("shield_emitter");
    }

    static boolean defense(String namespace, String path) {
        return namespace.equals("voidcraft") && (path.startsWith("pointdefense") || path.startsWith("flak")
                || path.startsWith("decoy") || path.startsWith("jammer") || path.startsWith("hull_field")
                || path.startsWith("transporter_inhibitor"));
    }

    // One-based holo2.js SYSW slots. Zero is unlit plating, including power cabling.
    static int slot(String namespace, String path) {
        if (!namespace.equals("voidcraft")) {
            return 0;
        }
        if (defense(namespace, path)) {
            return 7;
        }
        if (WeaponFamily.ofBlock(path).isPresent()) {
            return 1;
        }
        if (shield(namespace, path)) {
            return 2;
        }
        if (path.startsWith("main_engine") || path.startsWith("swivel_engine") || path.startsWith("warp_coil")) {
            return 3;
        }
        if (path.startsWith("power_generator") || path.startsWith("reactor_core")
                || path.startsWith("power_storage")) {
            return 4;
        }
        if (path.startsWith("search_array") || path.startsWith("survey_array") || path.startsWith("hull_camera")) {
            return 5;
        }
        if (path.startsWith("thruster") || path.startsWith("lift_engine")) {
            return 6;
        }
        return path.startsWith("life_support") || path.startsWith("cloaking") || path.startsWith("tractor_emitter")
                || path.startsWith("transporter_core") || path.startsWith("gravity_generator")
                || path.startsWith("computer_core") || path.startsWith("pattern_buffer")
                || path.startsWith("drone_bay_controller") || path.startsWith("holo_projector") ? 8 : 0;
    }

    void advance(ClientLevel level, TacticalSurface surface, TacticalBarrels barrels) {
        if (level == null || next >= hull.sectionCount()) {
            return;
        }
        long start = System.nanoTime();
        for (int n = 0; n < 8 && next < hull.sectionCount(); n++) {
            int index = next++;
            if (!hull.sectionEmpty(index)) {
                read(level, index, surface, barrels);
            }
            if (System.nanoTime() - start > 750_000) {
                break;
            }
        }
    }

    private void read(ClientLevel level, int index, TacticalSurface surface, TacticalBarrels barrels) {
        int sx = hull.worldSectionX(index), sy = hull.worldSectionY(index), sz = hull.worldSectionZ(index);
        var chunk = level.getChunk(sx, sz);
        if (chunk == null || chunk instanceof EmptyLevelChunk) {
            return;
        }
        int iy = chunk.getSectionIndexFromSectionY(sy);
        if (iy < 0 || iy >= chunk.getSectionsCount()) {
            return;
        }
        var part = chunk.getSection(iy);
        if (part == null || part.hasOnlyAir()) {
            return;
        }
        var min = hull.extent().min();
        boolean full = Math.abs(surface.unit - step) < .000001;
        for (int i = 0; i < 4096; i++) {
            int x = i & 15, y = i >> 8, z = i >> 4 & 15;
            int u = sx * 16 + x - min.x(), v = sy * 16 + y - min.y(), w = sz * 16 + z - min.z();
            if (!hull.occupied(u, v, w)) {
                continue;
            }
            var state = part.getBlockState(x, y, z);
            if (state.isAir()) {
                continue;
            }
            var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            String ns = id.getNamespace(), path = id.getPath();
            double px = (u + .5 - hull.sizeX() * .5) * step;
            double py = (v + .5 - hull.sizeY() * .5) * step;
            double pz = (w + .5 - hull.sizeZ() * .5) * step;
            // Keep system lights on a sampled mesh even when several blocks share a face.
            int system = slot(ns, path);
            if (full || system != 0) {
                surface.paintOwn(px, py, pz, TacticalPigment.index(ns, path), system);
            }
            if (mounts.size() < HullScan.MAX_AIMS && system == 7
                    && mounts.add(new BlockCell(sx * 16 + x, sy * 16 + y, sz * 16 + z))) {
                // A passive defence gets only a pink mark. Flak can also originate real shot traces.
                barrels.defense(path.startsWith("flak") ? WeaponFamily.FLAK : WeaponFamily.POINT_DEFENSE,
                        px, py, pz);
            }
        }
    }
}
