package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;

/** Host tickets for ships stored in world chunks. The engine decides whether to acquire them. */
final class ShipyardLoad implements ShipLoad {

    enum Mode {
        NOW, BACKGROUND, STREAM, LOADED_EXTENT
    }

    private final ScenarioStage stage;
    private final DimensionKey dimension;
    private final ScenarioBuild.ChunkLoad strips;
    private final ScenarioStage.ForcedChunks forced;
    private final Mode mode;
    private final int minX;
    private final int minZ;
    private final int maxX;
    private final int maxZ;
    private boolean closed;

    static ShipLoad open(ScenarioStage stage, DimensionKey dimension, ShipKey ship, Mode mode,
            int minX, int minZ, int maxX, int maxZ) {
        return stage.keepLoaded(ship, new Box(minX, minZ, maxX, maxZ,
                () -> new ShipyardLoad(stage, dimension, mode, minX, minZ, maxX, maxZ)));
    }

    private ShipyardLoad(ScenarioStage stage, DimensionKey dimension, Mode mode,
            int minX, int minZ, int maxX, int maxZ) {
        this.stage = stage;
        this.dimension = dimension;
        this.mode = mode;
        this.minX = minX;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxZ = maxZ;
        strips = switch (mode) {
            case STREAM, LOADED_EXTENT -> new ScenarioBuild.ChunkLoad(minX, minZ, maxX, maxZ);
            default -> null;
        };
        if (mode == Mode.LOADED_EXTENT) {
            // Already loaded, but a capital can exceed the stage's limit on one force request.
            strips.narrowTo(stage, dimension, minX, minZ, maxX, maxZ);
        }
        forced = switch (mode) {
            case NOW -> stage.forceLoad(dimension, minX, minZ, maxX, maxZ);
            case BACKGROUND -> stage.forceLoadInBackground(dimension, minX, minZ, maxX, maxZ);
            case STREAM, LOADED_EXTENT -> null;
        };
    }

    @Override
    public boolean advance() {
        if (closed) {
            throw new IllegalStateException("released ship load");
        }
        return switch (mode) {
            case NOW, LOADED_EXTENT -> true;
            case BACKGROUND -> stage.finishLoading(dimension, minX, minZ, maxX, maxZ);
            case STREAM -> strips.advance(stage, dimension);
        };
    }

    @Override
    public boolean progressed() {
        return strips != null && strips.progressed();
    }

    @Override
    public int chunks() {
        return strips == null ? forced.chunks().size() : strips.chunks();
    }

    @Override
    public void close() {
        if (!closed) {
            if (strips == null) {
                stage.release(forced);
            } else {
                strips.release(stage);
            }
            closed = true;
        }
    }

    @Override
    public String toString() {
        return strips == null ? chunks() + " chunks forced" : strips.toString();
    }
}
