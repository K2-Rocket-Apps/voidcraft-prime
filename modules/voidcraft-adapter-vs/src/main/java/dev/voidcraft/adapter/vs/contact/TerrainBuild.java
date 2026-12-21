package dev.voidcraft.adapter.vs.contact;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.concurrent.Executor;

/**
 * One in-flight index per survey. The server supplies a bounded worker and
 * a generation covering the world, body and measured geometry. Only the
 * immutable material snapshot crosses to the worker. No level or ship does.
 */
final class TerrainBuild implements AutoCloseable {
    // A survey can span hundreds of server ticks. Allocate pages as
    // measurements arrive and freeze in constant time at submission.
    // No backing array escapes, including through a retained iterator.
    public static final class Stock extends AbstractList<ContactMaterial.Cell> implements RandomAccess {
        private static final int PAGE = 4096;
        private final Thread writer = Thread.currentThread();
        private final List<ContactMaterial.Cell[]> pages = new ArrayList<>();
        private int count;
        private boolean sealed;

        private void writable() {
            if (sealed || writer != Thread.currentThread()) throw new IllegalStateException("closed survey");
        }

        private Stock freeze() {
            writable();
            sealed = true;
            return this;
        }

        @Override
        public boolean add(ContactMaterial.Cell value) {
            writable();
            Objects.requireNonNull(value);
            if (count == Integer.MAX_VALUE) throw new IllegalStateException("survey too large");
            if (count % PAGE == 0) pages.add(new ContactMaterial.Cell[PAGE]);
            pages.get(count / PAGE)[count % PAGE] = value;
            count++;
            modCount++;
            return true;
        }

        @Override
        public ContactMaterial.Cell get(int index) {
            Objects.checkIndex(index, count);
            return pages.get(index / PAGE)[index % PAGE];
        }

        @Override
        public int size() {
            return count;
        }
    }

    private final ContactBuild<ContactSolver> building;

    TerrainBuild(Executor worker, List<ContactMaterial.Cell> cells, boolean excavate, long generation) {
        this(worker, cells, excavate, generation, null);
    }

    // A prior ship contact can leave partial strokes on the falling hull.
    // Reconcile by cell on the worker before publishing any terrain index.
    TerrainBuild(Executor worker, List<ContactMaterial.Cell> cells, boolean excavate, long generation,
            ShipContact.History history) {
        var stock = cells instanceof Stock survey ? survey.freeze() : List.copyOf(cells);
        building = new ContactBuild<>(worker, generation, () -> {
            var solver = ContactSolver.terrain(stock, excavate);
            if (history != null) history.restore(solver.grid.left);
            return solver;
        });
    }

    ContactSolver poll(long current) {
        return building.poll(current);
    }

    RuntimeException failure() {
        return building.failure();
    }

    @Override
    public void close() {
        building.close();
    }
}
