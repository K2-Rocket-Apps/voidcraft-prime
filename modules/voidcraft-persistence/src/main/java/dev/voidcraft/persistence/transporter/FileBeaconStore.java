package dev.voidcraft.persistence.transporter;

import dev.voidcraft.domain.transporter.TransportBeacons;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The transport beacons on disk (plan section 5.9, ADR-0152 Amendment 23): {@code beacons.dat} beside the transport
 * journal. A version line, then one {@code W} line for each world beacon (identity, dimension, cell, owner ship or
 * {@code -}, placer, cell energy) and one {@code S} line for each ship beacon's cell (identity, energy). The file is
 * written whole to a temporary file, forced to disk and moved over the last, so a crash mid-save leaves the previous
 * one. A file this version cannot read is set aside as {@code .unreadable} and the beacons start empty.
 */
public final class FileBeaconStore {

    /** The file's version. */
    public static final int VERSION = 1;

    private static final String HEADER = "voidcraft-beacons " + VERSION;

    /**
     * What was saved.
     *
     * @param world the world beacons
     * @param shipCells the ship beacons' cells
     */
    public record Saved(List<TransportBeacons.SavedWorldBeacon> world, Map<UUID, Long> shipCells) {

        public Saved {
            world = List.copyOf(world);
            shipCells = Map.copyOf(shipCells);
        }
    }

    private final Path directory;

    /** @param directory where the file lives */
    public FileBeaconStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /**
     * @return what was saved, empty when nothing was
     * @throws IOException when the directory cannot be read
     */
    public Saved load() throws IOException {
        Path file = directory.resolve("beacons.dat");
        if (!Files.exists(file)) {
            return new Saved(List.of(), Map.of());
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("not a version " + VERSION + " beacon file");
            }
            List<TransportBeacons.SavedWorldBeacon> world = new ArrayList<>();
            Map<UUID, Long> cells = new LinkedHashMap<>();
            for (String line : lines.subList(1, lines.size())) {
                if (line.isBlank()) {
                    continue;
                }
                String[] f = line.split(" ");
                if (f[0].equals("W") && f.length == 9) {
                    world.add(new TransportBeacons.SavedWorldBeacon(UUID.fromString(f[1]), dimension(f[2]),
                            new BlockCell(Integer.parseInt(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5])),
                            f[6].equals("-") ? Optional.empty() : Optional.of(new ShipKey(Long.parseLong(f[6]))),
                            UUID.fromString(f[7]), Long.parseLong(f[8])));
                } else if (f[0].equals("S") && f.length == 3) {
                    cells.put(UUID.fromString(f[1]), Long.parseLong(f[2]));
                } else {
                    throw new IllegalArgumentException("not a beacon line: " + line);
                }
            }
            return new Saved(world, cells);
        } catch (RuntimeException | java.nio.charset.CharacterCodingException unreadable) {
            FileReplace.move(file, directory.resolve("beacons.dat.unreadable"), StandardCopyOption.REPLACE_EXISTING);
            return new Saved(List.of(), Map.of());
        }
    }

    /**
     * Saves every beacon, whole.
     *
     * @param world the world beacons
     * @param shipCells the ship beacons' cells
     * @throws IOException when it cannot be written
     */
    public void save(List<TransportBeacons.SavedWorldBeacon> world, Map<UUID, Long> shipCells) throws IOException {
        Files.createDirectories(directory);
        StringBuilder text = new StringBuilder(HEADER).append('\n');
        for (TransportBeacons.SavedWorldBeacon b : world) {
            text.append("W ").append(b.id()).append(' ').append(b.dimension().namespace()).append(':')
                    .append(b.dimension().path()).append(' ').append(b.cell().x()).append(' ').append(b.cell().y())
                    .append(' ').append(b.cell().z()).append(' ')
                    .append(b.owner().map(owner -> Long.toString(owner.value())).orElse("-")).append(' ')
                    .append(b.placer()).append(' ').append(b.milli()).append('\n');
        }
        for (Map.Entry<UUID, Long> cell : shipCells.entrySet()) {
            text.append("S ").append(cell.getKey()).append(' ').append(cell.getValue()).append('\n');
        }
        Path temporary = directory.resolve("beacons.dat.tmp");
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(temporary,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                java.nio.file.StandardOpenOption.WRITE)) {
            channel.write(java.nio.ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        }
        FileReplace.move(temporary, directory.resolve("beacons.dat"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private static DimensionKey dimension(String text) {
        int colon = text.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("not a dimension: " + text);
        }
        return new DimensionKey(text.substring(0, colon), text.substring(colon + 1));
    }
}
