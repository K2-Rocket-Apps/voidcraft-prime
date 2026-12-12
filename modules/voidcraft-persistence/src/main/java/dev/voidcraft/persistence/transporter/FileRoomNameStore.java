package dev.voidcraft.persistence.transporter;

import dev.voidcraft.domain.transporter.ShipRoomNames;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The rooms the generators named, on disk (plan section 7.3, step 4): {@code room-names.dat} beside the transport
 * journal, a version line then one room a line (ship, cell, name), written whole to a temporary file forced to disk and
 * moved over the last, so a crash mid-save leaves the previous one. A file this version cannot read is set aside as
 * {@code .unreadable} and the rooms start unnamed, so a damaged file never misnames a room.
 */
public final class FileRoomNameStore {

    /** The file's version. */
    public static final int VERSION = 1;

    private static final String HEADER = "voidcraft-room-names " + VERSION;
    private static final String FILE = "room-names.dat";

    private final Path directory;

    /** @param directory where the file lives */
    public FileRoomNameStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /**
     * @return the rooms saved, empty when there are none
     * @throws IOException when the directory cannot be read
     */
    public List<ShipRoomNames.Entry> load() throws IOException {
        Path file = directory.resolve(FILE);
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("not a version " + VERSION + " room-name file");
            }
            List<ShipRoomNames.Entry> entries = new ArrayList<>();
            for (String line : lines.subList(1, lines.size())) {
                if (line.isBlank()) {
                    continue;
                }
                String[] f = line.split(" ", 5);
                if (f.length != 5) {
                    throw new IllegalArgumentException("a room has 5 fields: " + line);
                }
                entries.add(new ShipRoomNames.Entry(new ShipKey(Long.parseLong(f[0])),
                        new BlockCell(Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])), f[4]));
            }
            return entries;
        } catch (RuntimeException | java.nio.charset.CharacterCodingException unreadable) {
            FileReplace.move(file, directory.resolve(FILE + ".unreadable"), StandardCopyOption.REPLACE_EXISTING);
            return List.of();
        }
    }

    /**
     * Saves every named room, whole.
     *
     * @param entries the registry's entries
     * @throws IOException when it cannot be written
     */
    public void save(Iterable<ShipRoomNames.Entry> entries) throws IOException {
        Files.createDirectories(directory);
        StringBuilder text = new StringBuilder(HEADER).append('\n');
        for (ShipRoomNames.Entry e : entries) {
            text.append(e.ship().value()).append(' ').append(e.cell().x()).append(' ').append(e.cell().y())
                    .append(' ').append(e.cell().z()).append(' ').append(e.name()).append('\n');
        }
        Path temporary = directory.resolve(FILE + ".tmp");
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(temporary,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                java.nio.file.StandardOpenOption.WRITE)) {
            channel.write(java.nio.ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        }
        FileReplace.move(temporary, directory.resolve(FILE), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }
}
