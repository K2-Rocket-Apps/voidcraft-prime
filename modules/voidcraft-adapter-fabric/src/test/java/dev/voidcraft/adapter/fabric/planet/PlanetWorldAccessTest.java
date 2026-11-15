package dev.voidcraft.adapter.fabric.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PlanetWorldAccessTest {
    @Test
    void missingEarlyInstallationCannotSilentlyOpenAWorld() {
        assertThrows(IllegalStateException.class, () -> new PlanetWorldAccess().beforeOpen(Path.of("world")));
    }

    @Test
    void everyAttemptChecksTheActualSelectedWorldAndPropagatesRefusal() {
        var bridge = new PlanetWorldAccess();
        var seen = new AtomicReference<Path>();
        var refusal = new IllegalStateException("unresolved ownership");
        bridge.install(path -> {
            seen.set(path);
            if (path.endsWith("blocked")) { throw refusal; }
        });
        Path selected = Path.of("saves/other/../selected").toAbsolutePath().normalize();
        bridge.beforeOpen(selected);
        assertEquals(selected, seen.get());
        assertSame(refusal, assertThrows(IllegalStateException.class,
                () -> bridge.beforeOpen(Path.of("saves/blocked"))));
        assertEquals(Path.of("saves/blocked").toAbsolutePath().normalize(), seen.get());
        bridge.beforeOpen(selected);
        assertEquals(selected, seen.get());
    }

    @Test
    void laterRegistrationCannotReplaceTheRecoveryGuard() {
        var bridge = new PlanetWorldAccess();
        bridge.install(path -> { throw new IllegalStateException("held"); });
        assertThrows(IllegalStateException.class, () -> bridge.install(path -> { }));
        assertThrows(IllegalStateException.class, () -> bridge.beforeOpen(Path.of("world")));
    }
}
