package dev.voidcraft.adapter.vs.contact;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Build an isolated pair before first contact. A pending survey cannot claim a native pair. */
public final class ShipBuild implements AutoCloseable {
    /** Freeze on the survey writer. Only immutable cells and their measured masses cross threads. */
    public static final class Survey {
        private final List<ContactMaterial.Cell> cells;
        private final IdentityHashMap<ContactMaterial.Cell, Double> kilograms;

        public Survey(List<ContactMaterial.Cell> cells, Map<ContactMaterial.Cell, Double> kilograms) {
            this.cells = List.copyOf(cells);
            this.kilograms = new IdentityHashMap<>(kilograms);
        }
    }

    private final ContactBuild<ShipContact> building;

    /** The owner supplies a generation covering both ship identities, geometry, material and history. */
    public ShipBuild(Executor worker, long generation, Survey survey, ShipContact.Sample left,
            ShipContact.Sample right, ShipContact.History first, ShipContact.History second) {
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
        return building.poll(generation);
    }

    @Override
    public void close() {
        building.close();
    }
}
