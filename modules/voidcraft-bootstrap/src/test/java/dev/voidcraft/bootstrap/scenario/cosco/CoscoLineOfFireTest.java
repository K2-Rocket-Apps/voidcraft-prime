package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.weapon.OwnHullLine;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * She can fire in every direction, and never into herself: each weapon mount the production rules
 * author from her blocks is traced by the own-hull interlock itself ({@link OwnHullLine}, ADR-0071 D4)
 * against her emitted blocks, first along its own facing to its full reach, then along every one of
 * 2,562 bearings spread evenly over the sphere that falls within its class's arc
 * ({@link WeaponTuning#arcToleranceMilliDegrees}). Every bearing but those within 10° of straight down
 * — where she stands on her keel — must be clear for at least two mounts.
 *
 * <p>The per-bearing counts are written to {@code build/reports/cosco/coverage.csv} for the docs.
 */
class CoscoLineOfFireTest {

    private static final int BEARINGS = 2_562;
    private static final double KEEL_EXCLUSION_DEGREES = 10.0;
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(0xC05C2L), ShipEpoch.INITIAL);
    private static final ShipFrame FRAME = new ShipFrame(new DimensionKey("minecraft", "overworld"),
            ModelPoint.ORIGIN, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1.0);

    private record Mount(ModelPoint muzzle, ModelVector forward, double arcRadians, int range, String what) {
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyMountIsClearAlongItsFacingAndEveryBearingHasTwo(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        ShipBlockPort blocks = new RasterBlocks(raster);
        List<Mount> mounts = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        for (CoscoComponents.Found f : CoscoComponents.discover(raster)) {
            Optional<WeaponKind> kind = WeaponTypes.kindOf(f.component().typeId());
            if (kind.isEmpty()) {
                continue;
            }
            WeaponTuning tuning = WeaponTuning.forKind(kind.orElseThrow(), f.component().grade());
            ModelVector forward = f.component().placement().forward();
            forward = forward.scaled(1.0 / forward.length());
            Mount mount = new Mount(f.component().placement().modelCentre(), forward,
                    Math.toRadians(tuning.arcToleranceMilliDegrees() / 1000.0), tuning.maxRangeCells(),
                    f.component().typeId().path() + " at " + f.cell());
            mounts.add(mount);
            if (!OwnHullLine.trace(blocks, SHIP, FRAME, mount.muzzle(), forward, mount.range()).clear()) {
                blocked.add(mount.what());
            }
        }
        assertTrue(mounts.size() >= HullExpectations.of(profile).minWeaponMounts(),
                "she carries " + mounts.size() + " weapon mounts");
        assertTrue(blocked.isEmpty(), "mounts that would fire into her along their own facing: " + blocked);

        StringBuilder csv = new StringBuilder("x,y,z,clear_mounts\n");
        List<String> thin = new ArrayList<>();
        int counted = 0;
        for (ModelVector bearing : sphere(BEARINGS)) {
            double fromKeel = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, -bearing.y()))));
            int clear = 0;
            for (Mount mount : mounts) {
                double angle = Math.acos(Math.max(-1.0, Math.min(1.0, mount.forward().dot(bearing))));
                if (angle <= mount.arcRadians() + 1e-9
                        && OwnHullLine.trace(blocks, SHIP, FRAME, mount.muzzle(), bearing, mount.range()).clear()) {
                    clear++;
                }
            }
            csv.append(String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%d%n", bearing.x(), bearing.y(), bearing.z(), clear));
            if (fromKeel <= KEEL_EXCLUSION_DEGREES) {
                continue;
            }
            counted++;
            if (clear < 2 && thin.size() < 12) {
                thin.add(String.format(Locale.ROOT, "(%.2f, %.2f, %.2f): %d", bearing.x(), bearing.y(), bearing.z(),
                        clear));
            }
        }
        write(profile, csv.toString());
        assertTrue(counted > 2_000, counted + " bearings counted");
        assertTrue(thin.isEmpty(), "bearings fewer than two mounts can fire along: " + thin);
    }

    /** Evenly spread unit vectors: a Fibonacci sphere. */
    private static List<ModelVector> sphere(int n) {
        List<ModelVector> points = new ArrayList<>(n);
        double golden = Math.PI * (3.0 - Math.sqrt(5.0));
        for (int i = 0; i < n; i++) {
            double y = 1.0 - 2.0 * (i + 0.5) / n;
            double r = Math.sqrt(1.0 - y * y);
            double theta = golden * i;
            points.add(new ModelVector(r * Math.cos(theta), y, r * Math.sin(theta)));
        }
        return points;
    }

    private static void write(HullProfile profile, String csv) {
        try {
            Path out = Path.of("build", "reports", "cosco");
            Files.createDirectories(out);
            Files.writeString(out.resolve(
                    profile == HullProfile.COSCO ? "coverage.csv" : profile.id() + "-coverage.csv"), csv);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** Her emitted blocks, read the way the Ship API reads a ship's: resident inside her raster, open beyond. */
    private static final class RasterBlocks implements ShipBlockPort {
        private final CoscoRaster raster;
        private final BlockRegion extent;

        RasterBlocks(CoscoRaster raster) {
            this.raster = raster;
            this.extent = BlockRegion.between(new BlockCell(raster.minX, raster.minY, raster.minZ),
                    new BlockCell(raster.maxX(), raster.maxY(), raster.maxZ()));
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            return ShipResult.of(extent);
        }

        @Override
        public long maxSampleRegionCells() {
            return 0;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            if (!extent.contains(cell)) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, ship));
            }
            CoscoBlocks.Block block = raster.at(cell);
            return ShipResult.of(block == null ? BlockSample.empty(cell)
                    : new BlockSample(cell, block.id(), true, Optional.ofNullable(raster.facingAt(cell.x(), cell.y(),
                            cell.z()))));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("the line-of-fire trace reads cells");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("her blocks are read, never written");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("her blocks are read, never written");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            throw new UnsupportedOperationException("her blocks never change");
        }
    }
}
