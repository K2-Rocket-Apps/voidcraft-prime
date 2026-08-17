package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.adapter.vs.VsTestShipSpawn;
import dev.voidcraft.adapter.vs.VsTestShipSpawnException;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;

/**
 * A {@link DevShipSpawner} that records what it was asked for and answers with whatever the test set.
 *
 * <p>The one collaborator in {@link DevCommandContext} that cannot be a real system in a unit test:
 * the live implementation places world blocks and drives a Valkyrien Skies item, which needs a
 * running server. What is worth testing on this side of that seam is the plumbing — that the command
 * passes the caller's position and facing through unchanged, that a success is formatted honestly,
 * and that a refusal from the engine reaches the developer as a refusal rather than as a stack
 * trace — and this class is what makes those assertable.
 */
final class RecordingShipSpawner implements DevShipSpawner {

    record Request(DimensionKey dimension, WorldPoint origin, float yawDegrees) {
    }

    private final List<Request> requests = new ArrayList<>();
    private VsTestShipSpawn nextResult = new VsTestShipSpawn(7L, 106, 64, 100, 49);
    private String nextRefusal;

    @Override
    public VsTestShipSpawn spawn(DimensionKey dimension, WorldPoint origin, float yawDegrees) {
        requests.add(new Request(dimension, origin, yawDegrees));
        if (nextRefusal != null) {
            throw new VsTestShipSpawnException(nextRefusal);
        }
        return nextResult;
    }

    List<Request> requests() {
        return List.copyOf(requests);
    }

    void willReturn(VsTestShipSpawn result) {
        nextResult = result;
        nextRefusal = null;
    }

    void willRefuse(String message) {
        nextRefusal = message;
    }
}
