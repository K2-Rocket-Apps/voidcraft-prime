package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Build an isolated pair before first contact. A pending survey cannot claim a native pair. */
public final class ShipBuild implements AutoCloseable {
    public record Voxel(ContactMaterial.Cell cell, double kilograms) {
        public Voxel {
            Objects.requireNonNull(cell);
            if (!(kilograms > 0 && Double.isFinite(kilograms)))
                throw new IllegalArgumentException("invalid measured voxel mass");
        }

        /** Replacements may have become empty, protected or multi-box since the original survey. */
        public boolean matchesSample(String state, Sample sample, double mass) {
            if (mass != kilograms || sample.shape().size() != 1 || state == null
                    || !state.startsWith("Block{" + sample.type() + "}")) return false;
            try {
                return sameMaterial(new Voxel(ContactMaterial.Cell.sampled(
                        cell.side(), cell.x(), cell.y(), cell.z(), state, sample), mass));
            } catch (IllegalArgumentException unsupported) {
                return false;
            }
        }

        /** Structural comparison only. The server must still bind the ship and authorize the edit. */
        boolean sameMaterial(Voxel fresh) {
            if (fresh == null || kilograms != fresh.kilograms) return false;
            var other = fresh.cell;
            return cell.side() == other.side() && cell.x() == other.x() && cell.y() == other.y()
                    && cell.z() == other.z() && !cell.protectedTerrain() && !other.protectedTerrain()
                    && cell.resistance().equals(other.resistance()) && cell.shape().equals(other.shape())
                    && cell.sameStructure(other.state());
        }
    }

    @FunctionalInterface
    public interface Source {
        /** Null denotes verified air. Throw if the position cannot be measured. */
        Voxel read(int side, int x, int y, int z);
    }

    /** Server thread only. The generation covers both ship epochs, extents, shapes and materials. */
    public static final class Capture {
        private final Thread owner = Thread.currentThread();
        private final BlockRegion[] regions;
        private final long generation;
        private final List<ContactMaterial.Cell> cells = new ArrayList<>();
        private final IdentityHashMap<ContactMaterial.Cell, Double> weights = new IdentityHashMap<>();
        private final double[] mass = new double[2];
        private int side, x, y, z;
        private boolean active, closed;

        public Capture(BlockRegion left, BlockRegion right, long generation) {
            regions = new BlockRegion[]{Objects.requireNonNull(left), Objects.requireNonNull(right)};
            this.generation = generation;
            startRegion();
        }

        private void startRegion() {
            var min = regions[side].min();
            x = min.x();
            y = min.y();
            z = min.z();
        }

        /** Every cell, including air, uses a permit. No source survives a tick boundary. */
        public Survey advance(long current, Source source, BooleanSupplier permits) {
            if (Thread.currentThread() != owner || closed || active)
                throw new IllegalStateException("inactive hull capture");
            active = true;
            try {
                if (current != generation) throw new IllegalStateException("stale hull capture");
                while (permits.getAsBoolean()) {
                    var voxel = source.read(side, x, y, z);
                    if (voxel != null) {
                        var cell = voxel.cell();
                        if (cell.side() != side || x != cell.x() || y != cell.y() || z != cell.z())
                            throw new IllegalStateException("wrong surveyed cell");
                        cells.add(cell);
                        weights.put(cell, voxel.kilograms());
                        mass[side] += voxel.kilograms();
                    }
                    var max = regions[side].max();
                    if (z < max.z()) { z++; continue; }
                    z = regions[side].min().z();
                    if (y < max.y()) { y++; continue; }
                    y = regions[side].min().y();
                    if (x < max.x()) { x++; continue; }
                    if (!(mass[side] > 0 && Double.isFinite(mass[side])))
                        throw new IllegalStateException("empty or invalid hull");
                    if (++side == regions.length) {
                        closed = true;
                        return new Survey(this);
                    }
                    startRegion();
                }
                return null;
            } catch (RuntimeException | Error invalid) {
                closed = true;
                throw invalid;
            } finally {
                active = false;
            }
        }
    }

    /** Freeze on the survey writer. Only immutable cells and their measured masses cross threads. */
    public static final class Survey {
        private final List<ContactMaterial.Cell> cells;
        private final double[] mass = new double[2];
        private final IdentityHashMap<ContactMaterial.Cell, Double> kilograms;

        // Capture is sealed before transfer. Avoid copying an entire capital
        // ship on the server tick that happened to read the final voxel.
        private Survey(Capture capture) {
            cells = capture.cells;
            kilograms = capture.weights;
            System.arraycopy(capture.mass, 0, mass, 0, mass.length);
        }

        public Survey(List<ContactMaterial.Cell> cells, Map<ContactMaterial.Cell, Double> kilograms) {
            this.cells = List.copyOf(cells);
            this.kilograms = new IdentityHashMap<>(kilograms);
            for (var cell : this.cells) {
                var kg = this.kilograms.get(cell);
                if (kg == null || !(kg > 0 && Double.isFinite(kg)))
                    throw new IllegalArgumentException("invalid measured voxel mass");
                mass[cell.side()] += kg;
            }
        }

        /** Classic may publish the first few chunks before the rest of an assembly. */
        public boolean matchesMass(double left, double right) {
            return left > 0 && right > 0 && Double.isFinite(left) && Double.isFinite(right)
                    && left == mass[0] && right == mass[1];
        }
    }

    private final ContactBuild<ShipContact> building;
    private final IllegalArgumentException incomplete;

    /** The owner supplies a generation covering both ship identities, geometry, material and history. */
    public ShipBuild(Executor worker, long generation, Survey survey, ShipContact.Sample left,
            ShipContact.Sample right, ShipContact.History first, ShipContact.History second) {
        if (!survey.matchesMass(left.mass(), right.mass())) {
            incomplete = new IllegalArgumentException("incomplete measured pair");
            building = null;
            return;
        }
        incomplete = null;
        var a = snapshot(left);
        var b = snapshot(right);
        building = new ContactBuild<>(worker, generation, () -> ShipContact.resume(
                survey.cells, survey.kilograms, a, b, first, second));
    }

    // Host accessors can return read-only views backed by mutable engine state.
    private static ShipContact.Sample snapshot(ShipContact.Sample body) {
        return new ShipContact.Sample(new Vector3d(body.center()), new Vector3d(body.origin()),
                new Quaterniond(body.rotation()), new Vector3d(body.velocity()), new Vector3d(body.spin()),
                body.mass(), new Matrix3d(body.inertia()));
    }

    /** Poll on the submitting thread. Check entryGap against the current samples before acquisition. */
    public ShipContact poll(long generation) {
        return building == null ? null : building.poll(generation);
    }

    /** A failed preparation is terminal. Leave native handling intact and retire the job. */
    public RuntimeException failure() {
        return building == null ? incomplete : building.failure();
    }

    @Override
    public void close() {
        if (building != null) building.close();
    }
}
