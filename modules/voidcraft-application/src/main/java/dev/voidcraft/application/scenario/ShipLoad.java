package dev.voidcraft.application.scenario;

import java.util.Objects;
import java.util.function.Supplier;

/** Keeps a rectangle of a particular ship's blocks resident until its owner releases it. */
public interface ShipLoad extends AutoCloseable {

    /** @return whether the entire rectangle is available after one tick's work */
    boolean advance();

    /** @return whether the last advance acquired a strip or loaded more of the rectangle */
    boolean progressed();

    /** @return host chunks newly forced by this request */
    int chunks();

    /** Releases even a partially loaded rectangle. Repeated calls are harmless. */
    @Override
    void close();

    /**
     * Inclusive ship coordinates. Only a chunk-backed engine asks the stage for host tickets.
     *
     * @param minX first x
     * @param minZ first z
     * @param maxX last x
     * @param maxZ last z
     * @param hostChunks acquires the stage's host tickets on demand
     */
    record Box(int minX, int minZ, int maxX, int maxZ, Supplier<ShipLoad> hostChunks) {
        public Box {
            Objects.requireNonNull(hostChunks, "hostChunks");
            if (minX > maxX || minZ > maxZ) {
                throw new IllegalArgumentException("empty ship load");
            }
        }
    }

    /** @return a lease for a ship whose own level keeps all of its blocks resident */
    static ShipLoad resident() {
        return new ShipLoad() {
            private boolean closed;

            @Override
            public boolean advance() {
                if (closed) {
                    throw new IllegalStateException("released ship load");
                }
                return true;
            }

            @Override
            public boolean progressed() {
                return false;
            }

            @Override
            public int chunks() {
                return 0;
            }

            @Override
            public void close() {
                closed = true;
            }
        };
    }
}
