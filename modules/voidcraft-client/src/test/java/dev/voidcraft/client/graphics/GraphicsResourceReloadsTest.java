package dev.voidcraft.client.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GraphicsResourceReloadsTest {
    @Test
    void reportsPendingFailureAndRecoveryForActiveResources() {
        GraphicsResourceReloads reloads = new GraphicsResourceReloads();
        assertEquals(GraphicsResourceReloads.Status.IDLE, reloads.status());
        reloads.applied(0);
        reloads.applied(1);
        reloads.changed();
        assertEquals(GraphicsResourceReloads.Status.PENDING, reloads.status());
        reloads.applied(0);
        assertEquals(GraphicsResourceReloads.Status.PENDING, reloads.status());
        reloads.failed(1);
        assertEquals(GraphicsResourceReloads.Status.FAILED, reloads.status());
        reloads.changed();
        reloads.changed();
        assertEquals(GraphicsResourceReloads.Status.PENDING, reloads.status());
        reloads.failed(1); // A previously failed request can still be suppressed after A → B → A.
        assertEquals(GraphicsResourceReloads.Status.FAILED, reloads.status());
        reloads.applied(0);
        reloads.applied(1);
        assertEquals(GraphicsResourceReloads.Status.READY, reloads.status());
        reloads.removed(0);
        reloads.removed(1);
        assertEquals(GraphicsResourceReloads.Status.IDLE, reloads.status());
    }
}
