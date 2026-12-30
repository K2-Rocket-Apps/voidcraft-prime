package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.hologram.HullScan;
import dev.voidcraft.client.schematic.hologram.HullVoxels;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;

/**
 * The seat's own ship as the Tactical holo console draws her (ADR-0135 Amendment 3): a coarse blocky hull for the
 * holotank and the Defense page, her footprint from above for the fire control board, and where her weapon mounts
 * sit on it.
 *
 * <p>All of it is read from the blocks this client already holds of the ship it is standing in, through the same
 * bounded scan the Master Systems Display keeps ({@link ShipHologram}, ADR-0084): nothing is asked of the server and
 * nothing here is about any other ship. The hull is sampled, not copied: at most {@link #LONGEST} cells along her
 * longest side, each solid when any of a few points inside it is, so the Cosco costs what the Halcyon does. It is
 * made again when the scan finds the hull changed.
 */
final class OwnShipHull {

    /** The most cells the coarse hull keeps along the ship's longest side. */
    static final int LONGEST = 26;

    /** The most columns the footprint keeps along the ship's longer horizontal side. */
    static final int DECK_LONGEST = 56;

    /** The hull camera block's registry path. */
    private static final String HULL_CAMERA = "hull_camera";

    /**
     * One weapon mount.
     *
     * @param x where it sits, in the hull mesh's units (the longest side is two, the middle is the origin)
     * @param y where it sits
     * @param z where it sits
     * @param facing the way the block faces
     * @param cell the full-resolution block for the bridge table
     * @param family its weapon family
     */
    record Mount(double x, double y, double z, BlockFacing facing, WeaponFamily family, BlockCell cell) {
    }

    /**
     * One hull camera: a block the ship looks out through.
     *
     * @param cell where it is, ship-local
     * @param facing the way it looks
     */
    record Camera(BlockCell cell, BlockFacing facing) {
    }

    /**
     * The ship.
     *
     * @param mesh her coarse hull
     * @param deck her footprint from above, {@code deckX} by {@code deckZ} columns, x outermost
     * @param deckX the footprint's columns across
     * @param deckZ the footprint's columns along
     * @param halfX half her width in the mesh's units
     * @param halfY half her height
     * @param halfZ half her length
     * @param metres her longest side, blocks
     * @param mounts her weapon mounts
     * @param cameras her hull cameras
     */
    record Model(BoxMesh mesh, boolean[] deck, int deckX, int deckZ, double halfX, double halfY, double halfZ,
            double metres, List<Mount> mounts, List<Camera> cameras) {
    }

    private static long shipHeld = Long.MIN_VALUE;
    private static long versionHeld = Long.MIN_VALUE;
    private static Model held;
    private static double progress;

    private OwnShipHull() {
    }

    /**
     * Moves the scan on by a frame and answers with the ship as last read.
     *
     * @param level the client level
     * @param shipId the ship the seat is in
     * @return her model, empty until the first read of her hull has finished or when she is too large to read
     */
    static Optional<Model> of(ClientLevel level, long shipId) {
        ShipHologram hologram = ShipHologram.of(shipId);
        hologram.update(level);
        progress = hologram.scanProgress();
        HullVoxels voxels = hologram.voxels();
        if (voxels == null) {
            return shipHeld == shipId ? Optional.ofNullable(held) : Optional.empty();
        }
        if (shipHeld != shipId || versionHeld != hologram.hullVersion() || held == null) {
            held = build(level, voxels, hologram.aims());
            shipHeld = shipId;
            versionHeld = hologram.hullVersion();
        }
        return Optional.ofNullable(held);
    }

    /** Leaving the world: the last ship's model is let go. */
    static void release() {
        held = null;
        shipHeld = Long.MIN_VALUE;
        versionHeld = Long.MIN_VALUE;
        progress = 0.0;
    }

    /** @return how far the first read of the hull has got, 0 to 1 */
    static double progress() {
        return progress;
    }

    private static Model build(ClientLevel level, HullVoxels voxels, List<HullScan.Aim> aims) {
        int sx = voxels.sizeX();
        int sy = voxels.sizeY();
        int sz = voxels.sizeZ();
        int longest = Math.max(sx, Math.max(sy, sz));
        int step = Math.max(1, (int) Math.ceil(longest / (double) LONGEST));
        int nx = (sx + step - 1) / step;
        int ny = (sy + step - 1) / step;
        int nz = (sz + step - 1) / step;
        boolean[] solid = new boolean[nx * ny * nz];
        int[] probe = step == 1 ? new int[] {0} : step == 2 ? new int[] {0, 1} : new int[] {0, step / 2, step - 1};
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    solid[(x * ny + y) * nz + z] = any(voxels, x * step, y * step, z * step, probe, probe, probe);
                }
            }
        }
        BoxMesh mesh = BoxMesh.ofGrid(nx, ny, nz, (x, y, z) -> solid[(x * ny + y) * nz + z], Integer.MAX_VALUE);
        int most = Math.max(nx, Math.max(ny, nz));
        double unit = 2.0 / most;
        int deckStep = Math.max(1, (int) Math.ceil(Math.max(sx, sz) / (double) DECK_LONGEST));
        int dx = (sx + deckStep - 1) / deckStep;
        int dz = (sz + deckStep - 1) / deckStep;
        boolean[] deck = new boolean[dx * dz];
        int[] flat = deckStep == 1 ? new int[] {0} : new int[] {0, deckStep / 2};
        int levels = Math.min(sy, 16);
        int[] heights = new int[levels];
        for (int i = 0; i < levels; i++) {
            heights[i] = (int) ((i + 0.5) * sy / levels);
        }
        for (int x = 0; x < dx; x++) {
            for (int z = 0; z < dz; z++) {
                deck[x * dz + z] = any(voxels, x * deckStep, 0, z * deckStep, flat, heights, flat);
            }
        }
        List<Mount> mounts = new ArrayList<>();
        BlockRegion extent = voxels.extent();
        List<Camera> cameras = new ArrayList<>();
        for (HullScan.Aim aim : aims) {
            BlockPos at = new BlockPos(aim.cell().x(), aim.cell().y(), aim.cell().z());
            String path = BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).getPath();
            if (aim.family() == SchematicPalette.Family.SENSORS && path.equals(HULL_CAMERA)) {
                cameras.add(new Camera(aim.cell(), aim.facing()));
            }
            // A phaser array is drawn among the sensors by its name, but it is a weapon mount all the same.
            Optional<WeaponFamily> family = WeaponFamily.ofBlock(path);
            if (family.isEmpty()) {
                continue;
            }
            double gx = (aim.cell().x() - extent.min().x() + 0.5) / step;
            double gy = (aim.cell().y() - extent.min().y() + 0.5) / step;
            double gz = (aim.cell().z() - extent.min().z() + 0.5) / step;
            mounts.add(new Mount((gx - nx / 2.0) * unit, (gy - ny / 2.0) * unit, (gz - nz / 2.0) * unit,
                    aim.facing(), family.get(), aim.cell()));
        }
        return new Model(mesh, deck, dx, dz, nx * unit / 2.0, ny * unit / 2.0, nz * unit / 2.0, longest,
                List.copyOf(mounts), List.copyOf(cameras));
    }

    private static boolean any(HullVoxels voxels, int x, int y, int z, int[] xs, int[] ys, int[] zs) {
        for (int ox : xs) {
            for (int oy : ys) {
                for (int oz : zs) {
                    if (voxels.occupied(x + ox, y + oy, z + oz)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
