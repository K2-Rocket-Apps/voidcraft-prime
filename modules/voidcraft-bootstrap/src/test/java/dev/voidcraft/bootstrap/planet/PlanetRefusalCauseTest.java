package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.AccessDeniedException;
import org.junit.jupiter.api.Test;

/** ADR-0170 A6: an autobind refusal names what the file system refused, not only that durability was unavailable. */
class PlanetRefusalCauseTest {
    @Test
    void theOwnersWindowsRefusalNamesTheDirectory() {
        IllegalStateException refused = new IllegalStateException(
                "planet binding durability unavailable; admission disabled",
                new AccessDeniedException("C:\\saves\\New World\\voidcraft"));
        assertEquals("planet binding durability unavailable; admission disabled (caused by AccessDeniedException: "
                + "C:\\saves\\New World\\voidcraft)", PlanetRuntime.withCause(refused));
    }

    @Test
    void aRefusalWithNoCauseIsItsMessage() {
        assertEquals("planet binding durability is unresolved",
                PlanetRuntime.withCause(new IllegalStateException("planet binding durability is unresolved")));
    }
}
