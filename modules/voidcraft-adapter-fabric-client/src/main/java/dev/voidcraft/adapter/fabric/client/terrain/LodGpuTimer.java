package dev.voidcraft.adapter.fabric.client.terrain;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

/** A bounded timestamp ring. Availability is checked before reading either result. */
final class LodGpuTimer {
    private static final int SLOTS = 3;
    private static final long MAX_AGE_NS = 1_000_000_000L;

    private final int[] query = new int[SLOTS * 2];
    private final long[] submitted = new long[SLOTS];
    private int head;
    private int pending;
    private int active = -1;
    private boolean unsupported;
    private volatile long discardBefore;

    void reset() {
        discardBefore = System.nanoTime();
    }

    void begin() {
        active = -1;
        if (unsupported || pending == SLOTS) {
            return;
        }
        if (query[0] == 0) {
            if (!GL.getCapabilities().OpenGL33) {
                unsupported = true;
                return;
            }
            for (int i = 0; i < query.length; i++) {
                query[i] = GL15.glGenQueries();
            }
        }
        active = (head + pending) % SLOTS;
        GL33.glQueryCounter(query[2 * active], GL33.GL_TIMESTAMP);
    }

    long end(long now) {
        if (active >= 0) {
            GL33.glQueryCounter(query[2 * active + 1], GL33.GL_TIMESTAMP);
            submitted[active] = now;
            pending++;
            active = -1;
        }
        if (pending == 0 || GL15.glGetQueryObjecti(query[2 * head + 1], GL15.GL_QUERY_RESULT_AVAILABLE) == 0) {
            return -1;
        }
        int slot = head;
        head = (head + 1) % SLOTS;
        pending--;
        long end = GL33.glGetQueryObjectui64(query[2 * slot + 1], GL15.GL_QUERY_RESULT);
        long start = GL33.glGetQueryObjectui64(query[2 * slot], GL15.GL_QUERY_RESULT);
        long duration = end - start;
        return submitted[slot] - discardBefore >= 0 && now - submitted[slot] <= MAX_AGE_NS
                && duration > 0 ? duration : -1;
    }

    void close() {
        for (int id : query) {
            if (id != 0) {
                GL15.glDeleteQueries(id);
            }
        }
    }
}
