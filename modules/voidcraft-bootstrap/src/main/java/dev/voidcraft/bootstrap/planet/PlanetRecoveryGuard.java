package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.persistence.planet.FilePlanetJournal;
import dev.voidcraft.persistence.planet.PlanetJournalCodec;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only journal classification before the selected world is opened. RECOVERY_REQUIRED is not startup permission:
 * named native identity, region storage, checkpoint and entity evidence must still be qualified and fenced first.
 */
public final class PlanetRecoveryGuard {
    public enum Startup { NORMAL, RECOVERY_REQUIRED, REFUSED }

    public record Inspection(Startup startup, Optional<JournalState> state, Fault fault, String diagnostic) {
        public Inspection {
            Objects.requireNonNull(startup, "startup"); Objects.requireNonNull(state, "state");
            Objects.requireNonNull(fault, "fault"); Objects.requireNonNull(diagnostic, "diagnostic");
        }
    }

    private PlanetRecoveryGuard() { }

    /** An unresolved save stays unopened until independent cold recovery evidence can establish a safe owner. */
    public static void requireSafeStartup(Path selectedWorld) {
        Inspection inspection = inspectSelectedWorld(selectedWorld);
        // RECOVERY_REQUIRED opens the world: PlanetRuntime fences the named ship before it can activate and proves
        // its owner from the live world. Only a quarantine or an unreadable/newer journal keeps the save closed.
        if (inspection.startup() == Startup.REFUSED) {
            PlanetWorldAccess.Why why = switch (inspection.fault()) {
                case UNSUPPORTED_SCHEMA -> PlanetWorldAccess.Why.NEWER;
                case UNREADABLE -> PlanetWorldAccess.Why.UNREADABLE;
                default -> PlanetWorldAccess.Why.QUARANTINED;
            };
            throw new PlanetWorldAccess.Closed(why, "VOIDCRAFT_PLANET_STARTUP_REFUSED " + inspection.fault()
                    + ": " + inspection.diagnostic());
        }
    }

    /** Uses the selected save's root, never the process working directory or a different integrated-server world. */
    public static Inspection inspectSelectedWorld(Path selectedWorld) {
        Path file = Objects.requireNonNull(selectedWorld, "selectedWorld").toAbsolutePath().normalize()
                .resolve("voidcraft/planets/journal.dat");
        try {
            var bytes = new FilePlanetJournal(file).read();
            if (bytes.isEmpty()) {
                return new Inspection(Startup.NORMAL, Optional.empty(), Fault.NONE, "no planet journal");
            }
            return allowWorldStart(new PlanetJournalCodec().decode(bytes.orElseThrow()));
        } catch (PlanetJournalCodec.UnsupportedSchema newer) {
            return new Inspection(Startup.REFUSED, Optional.empty(), Fault.UNSUPPORTED_SCHEMA,
                    "planet journal schema is unsupported; preserved " + file);
        } catch (IOException | RuntimeException unreadable) {
            return new Inspection(Startup.REFUSED, Optional.empty(), Fault.UNREADABLE,
                    "planet journal is unreadable; preserved " + file);
        }
    }

    /** No saved stage or storagePending flag alone is evidence that an active transfer has resolved ownership. */
    public static Inspection allowWorldStart(JournalState state) {
        Objects.requireNonNull(state, "state");
        boolean quarantined = state.active().filter(record -> record.stage() == Stage.QUARANTINED).isPresent()
                || state.receipts().stream().anyMatch(receipt -> receipt.outcome() == Outcome.QUARANTINED);
        if (quarantined) {
            return new Inspection(Startup.REFUSED, Optional.of(state), Fault.UNRESOLVED,
                    "planet ownership is quarantined; startup cannot silently release it");
        }
        if (state.active().isPresent()) {
            return new Inspection(Startup.RECOVERY_REQUIRED, Optional.of(state), Fault.UNRESOLVED,
                    "planet transfer requires independent storage and entity inspection before startup");
        }
        return new Inspection(Startup.NORMAL, Optional.of(state), Fault.NONE, "no unresolved planet transfer");
    }
}
