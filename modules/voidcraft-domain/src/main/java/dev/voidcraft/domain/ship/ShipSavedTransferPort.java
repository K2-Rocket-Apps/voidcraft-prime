package dev.voidcraft.domain.ship;

import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/** Read-only, bounded cold inspection. No engine, physics pipeline, chunk loader or world writer is started. */
@CalledOn(ThreadRole.WORKER)
public interface ShipSavedTransferPort {
    enum State { FOUND, ABSENT, UNKNOWN }

    /** Saved native facts only: neither a journal stage nor proof of terrain, inventory or passenger ownership. */
    record SavedShip(Motion motion, BlockRegion extent) {
        public SavedShip {
            Objects.requireNonNull(motion, "motion"); Objects.requireNonNull(extent, "extent");
        }
    }

    record Inspection(State state, Optional<SavedShip> ship, String fileFingerprint, Fault fault, String diagnostic) {
        public Inspection {
            Objects.requireNonNull(state, "state"); Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(fileFingerprint, "fileFingerprint"); Objects.requireNonNull(fault, "fault");
            Objects.requireNonNull(diagnostic, "diagnostic");
            if ((state == State.FOUND) != ship.isPresent()) {
                throw new IllegalArgumentException("only a found saved identity may carry a ship");
            }
        }
    }

    /** Selected save root and opaque adapter identity from the manifest; missing files remain UNKNOWN. */
    Inspection inspect(Path selectedWorld, String adapterBinding);
}
