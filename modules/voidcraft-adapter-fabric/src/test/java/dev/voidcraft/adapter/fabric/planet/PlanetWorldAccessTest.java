package dev.voidcraft.adapter.fabric.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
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

    /** Every world screen of the game goes on after an IOException. Anything else ends the game. */
    @Test
    void aGameWithAWorldListIsToldWhyAndGoesOn() {
        var bridge = new PlanetWorldAccess();
        var refusal = new PlanetWorldAccess.Closed(PlanetWorldAccess.Why.QUARANTINED, "unresolved ownership");
        bridge.install(path -> { throw refusal; });
        assertSame(refusal, assertThrows(PlanetWorldAccess.Closed.class,
                () -> bridge.beforeAccess(Path.of("saves/blocked"))), "a dedicated server ends as it always has");
        var shown = new AtomicReference<PlanetWorldAccess.Closed>();
        bridge.showRefusalsTo(shown::set);
        var told = assertThrows(Exception.class, () -> bridge.beforeAccess(Path.of("saves/blocked")));
        assertEquals(IOException.class, told.getClass());
        assertSame(refusal, told.getCause());
        assertSame(refusal, shown.get());
    }

    @Test
    void whatIsWrongWithTheGuardItselfIsNoWorldToShow() {
        var bridge = new PlanetWorldAccess();
        bridge.showRefusalsTo(closed -> { throw new AssertionError("shown"); });
        assertThrows(IllegalStateException.class, () -> bridge.beforeAccess(Path.of("world")));
    }
}
