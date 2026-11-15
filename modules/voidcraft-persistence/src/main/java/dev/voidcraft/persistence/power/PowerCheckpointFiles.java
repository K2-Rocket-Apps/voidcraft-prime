package dev.voidcraft.persistence.power;

import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Optional;

/** Selected transfer participant files only. No whole-directory scan, write, or unknown-as-empty fallback. */
final class PowerCheckpointFiles {
    private PowerCheckpointFiles() { }

    static Optional<Bytes> read(Path file) {
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(PlanetTransfer.MAX_BUNDLE_BYTES + 1);
            if (bytes.length > PlanetTransfer.MAX_BUNDLE_BYTES) {
                throw new IllegalArgumentException("power participant file exceeds the transfer bundle cap: " + file);
            }
            return Optional.of(new Bytes(bytes));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        } catch (IOException failure) {
            throw new UncheckedIOException("cannot inspect power participant file " + file, failure);
        }
    }
}
