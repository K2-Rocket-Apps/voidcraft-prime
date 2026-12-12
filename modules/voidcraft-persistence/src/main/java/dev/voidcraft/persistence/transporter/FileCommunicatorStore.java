package dev.voidcraft.persistence.transporter;

import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.CommunicatorSeal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The communicator registry on disk (ADR-0152 Amendment 8, plan section 9.1): {@code communicators.dat} beside the
 * transport journal, a version line then one pairing a line, written whole to a temporary file and moved over the
 * last, so a crash mid-save leaves the previous one; and {@code communicator-secret.dat}, the world's seal secret,
 * made once. A file this version cannot read or decode is set aside as {@code .unreadable} and the registry starts
 * empty, so a damaged file never pairs anyone to the wrong ship; a save is forced to disk before it replaces the last.
 */
public final class FileCommunicatorStore {

    /** The file's version. */
    public static final int VERSION = 1;

    private static final String HEADER = "voidcraft-communicators " + VERSION;

    private final Path directory;

    /** @param directory where both files live */
    public FileCommunicatorStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /**
     * @return the pairings saved, empty when there are none
     * @throws IOException when the directory cannot be read
     */
    public List<CommunicatorRegistry.Pairing> load() throws IOException {
        Path file = directory.resolve("communicators.dat");
        if (!Files.exists(file)) {
            return List.of();
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (java.nio.charset.CharacterCodingException undecodable) {
            FileReplace.move(file, directory.resolve("communicators.dat.unreadable"),
                    StandardCopyOption.REPLACE_EXISTING);
            return List.of();
        }
        try {
            if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("not a version " + VERSION + " communicator file");
            }
            List<CommunicatorRegistry.Pairing> pairings = new ArrayList<>();
            for (String line : lines.subList(1, lines.size())) {
                if (line.isBlank()) {
                    continue;
                }
                String[] f = line.split(" ");
                if (f.length != 8) {
                    throw new IllegalArgumentException("a pairing has 8 fields: " + line);
                }
                pairings.add(new CommunicatorRegistry.Pairing(Long.parseLong(f[0]), UUID.fromString(f[1]),
                        new ShipKey(Long.parseLong(f[2])), Long.parseLong(f[3]), bit(f[4]), bit(f[5]), bit(f[6]),
                        bit(f[7])));
            }
            return pairings;
        } catch (RuntimeException unreadable) {
            FileReplace.move(file, directory.resolve("communicators.dat.unreadable"),
                    StandardCopyOption.REPLACE_EXISTING);
            return List.of();
        }
    }

    /**
     * Saves every pairing, whole.
     *
     * @param pairings the registry's entries
     * @throws IOException when it cannot be written
     */
    public void save(Iterable<CommunicatorRegistry.Pairing> pairings) throws IOException {
        Files.createDirectories(directory);
        StringBuilder text = new StringBuilder(HEADER).append('\n');
        for (CommunicatorRegistry.Pairing p : pairings) {
            text.append(p.id()).append(' ').append(p.holder()).append(' ').append(p.home().value()).append(' ')
                    .append(p.epoch()).append(' ').append(p.active() ? 1 : 0).append(' ')
                    .append(p.standingConsent() ? 1 : 0).append(' ').append(p.emergencyConsent() ? 1 : 0).append(' ')
                    .append(p.orphaned() ? 1 : 0).append('\n');
        }
        Path temporary = directory.resolve("communicators.dat.tmp");
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(temporary,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                java.nio.file.StandardOpenOption.WRITE)) {
            channel.write(java.nio.ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        }
        FileReplace.move(temporary, directory.resolve("communicators.dat"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * @return the world's seal secret, made the first time
     * @throws IOException when it cannot be read or written
     */
    public byte[] secret() throws IOException {
        Path file = directory.resolve("communicator-secret.dat");
        if (Files.exists(file)) {
            byte[] secret;
            try {
                secret = HexFormat.of().parseHex(Files.readString(file, StandardCharsets.US_ASCII).trim());
            } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException unreadable) {
                secret = new byte[0];
            }
            if (secret.length == CommunicatorSeal.SECRET_BYTES) {
                return secret;
            }
            FileReplace.move(file, directory.resolve("communicator-secret.dat.unreadable"),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        Files.createDirectories(directory);
        byte[] secret = new byte[CommunicatorSeal.SECRET_BYTES];
        new SecureRandom().nextBytes(secret);
        Path temporary = directory.resolve("communicator-secret.dat.tmp");
        Files.writeString(temporary, HexFormat.of().formatHex(secret), StandardCharsets.US_ASCII);
        FileReplace.atomically(temporary, file);
        return secret;
    }

    private static boolean bit(String field) {
        if (field.equals("1")) {
            return true;
        }
        if (field.equals("0")) {
            return false;
        }
        throw new IllegalArgumentException("not a bit: " + field);
    }
}
