package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.fixture.ProbeTypes;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ComponentTypeCatalogSnapshotTest {
    @Test
    void workerCatalogCannotObserveSubsequentRegistrationOrAcceptMutation() {
        var live = new ComponentTypeCatalog();
        live.register(ProbeTypes.markerDescriptor());
        var owned = live.frozenCopy();
        live.register(ProbeTypes.probeDescriptor());
        CompletableFuture.runAsync(() -> {
            assertEquals(Optional.of(ProbeTypes.markerDescriptor()), owned.find(ProbeTypes.MARKER));
            assertTrue(owned.find(ProbeTypes.PROBE).isEmpty());
            assertThrows(UnsupportedOperationException.class, () -> owned.register(ProbeTypes.probeDescriptor()));
        }).join();
        assertTrue(live.contains(ProbeTypes.PROBE));
    }
}
