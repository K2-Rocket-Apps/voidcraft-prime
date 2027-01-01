package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.hull.ShipNumberBlock;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Inspection is read-only. Only the holder of the selected save's lock may initialize it. */
public final class EngineWorld {

    private static final int MAX_MARKER = 4096;
    private static final int BLOCK_LIMIT = ShipNumberBlock.COUNT;
    private static final int FORMAT = 1;

    public enum Engine {
        OLD,
        OWN
    }

    public record Identity(String world, int block, long time) {
        public Identity {
            if (!world.matches("[0-9a-f]{32}") || block < 0 || block >= BLOCK_LIMIT || time < 0) {
                throw new IllegalArgumentException("invalid world identity");
            }
        }
    }

    public record Check(boolean allowed, String reason) {
    }

    private final Path root;
    private final DurablePlanetFile marker;
    private final FilePlanetJournal journal;
    private boolean initializing;
    private boolean journalMissing;

    private EngineWorld(Path world) {
        root = world.toAbsolutePath().normalize();
        marker = new DurablePlanetFile(root.resolve("voidcraft/engine.properties"),
                new DurablePlanetFile.NioOperations());
        journal = new FilePlanetJournal(root.resolve("voidcraft/planets/journal.dat"));
    }

    public static Check inspect(Path world, Engine requested) {
        try {
            new EngineWorld(world).read(Objects.requireNonNull(requested));
            return new Check(true, "");
        } catch (Refusal refusal) {
            return new Check(false, refusal.getMessage());
        } catch (IOException | IllegalArgumentException invalid) {
            return new Check(false, "Cannot read this world's ship engine or transfer journal. No files were changed.");
        }
    }

    /** Only a pending marker made here can authorize completing interrupted first-time creation. */
    public static Identity openOwn(Path world) throws IOException {
        try {
            EngineWorld files = new EngineWorld(world);
            Optional<Identity> found = files.read(Engine.OWN);
            if (found.isPresent() && !files.initializing) {
                return found.orElseThrow();
            }
            Identity identity = found.orElseGet(EngineWorld::newIdentity);
            Bytes pending = marker(identity, true);
            if (found.isEmpty()) {
                files.marker.compareAndWrite(Optional.empty(), pending, MAX_MARKER);
            }
            if (files.journalMissing) {
                files.journal.write(MoveJournal.empty(identity));
            }
            files.marker.compareAndWrite(Optional.of(pending), marker(identity, false), MAX_MARKER);
            return identity;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid ship engine marker or transfer journal", invalid);
        }
    }

    private static Identity newIdentity() {
        SecureRandom random = new SecureRandom();
        byte[] id = new byte[16];
        random.nextBytes(id);
        return new Identity(HexFormat.of().formatHex(id), 1 + random.nextInt(BLOCK_LIMIT - 1), 0);
    }

    private static Bytes marker(Identity identity, boolean pending) {
        String text = "version=" + FORMAT + "\nengine=own\nworld=" + identity.world()
                + "\nblock=" + identity.block() + "\ntime=" + identity.time() + "\n";
        return new Bytes((pending ? text + "initializing=1\n" : text).getBytes(StandardCharsets.US_ASCII));
    }

    private void requireNewWorld() throws IOException {
        if (exists("voidcraft/ship-identity.bin") || exists("data/vs_ship_data.dat")) {
            throw new Refusal("This world needs conversion before it can use this ship engine.");
        }
    }

    private Optional<Identity> read(Engine requested) throws IOException {
        Optional<Bytes> bytes = marker.read(MAX_MARKER);
        if (bytes.isEmpty()) {
            if (requested == Engine.OWN) {
                requireNewWorld();
                journalMissing = journal.read().isEmpty();
                if (!journalMissing) {
                    throw new Refusal("This world has a transfer journal but no ship engine identity.");
                }
            }
            return Optional.empty();
        }
        Map<String, String> values = fields(bytes.orElseThrow());
        if (!Integer.toString(FORMAT).equals(values.get("version"))) {
            throw new Refusal("This world uses an unsupported ship engine file version.");
        }
        String engine = values.get("engine");
        if ("converting".equals(engine)) {
            throw new Refusal("Conversion is unfinished. Open the original world.");
        }
        if (!requested.name().toLowerCase(Locale.ROOT).equals(engine)) {
            throw new Refusal("This world requires a different ship engine.");
        }
        var identity = new Identity(required(values, "world"), Integer.parseInt(required(values, "block")),
                Long.parseLong(required(values, "time")));
        if (requested == Engine.OWN) {
            boolean converted = identity.block() == 0;
            if (converted != values.containsKey("converter") || converted != values.containsKey("source")
                    || converted && !values.get("source").matches("[0-9a-f]{64}")) {
                throw new Refusal("This world has incomplete conversion information.");
            }
            var file = journal.read();
            if (values.containsKey("initializing")) {
                requireNewWorld();
                if (converted || identity.time() != 0 || !marker(identity, true).equals(bytes.orElseThrow())) {
                    throw new Refusal("Invalid ship engine initialization record.");
                }
                initializing = true;
                journalMissing = file.isEmpty();
                if (journalMissing) {
                    return Optional.of(identity);
                }
            }
            MoveJournal.requireEmpty(file.orElseThrow(() ->
                    new Refusal("This world's transfer journal is missing.")), identity);
        }
        return Optional.of(identity);
    }

    private boolean exists(String name) throws IOException {
        try {
            Files.readAttributes(root.resolve(name), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return true;
        } catch (NoSuchFileException absent) {
            return false;
        }
    }

    private static String required(Map<String, String> values, String name) throws IOException {
        if (!values.containsKey(name)) {
            throw new Refusal("Incomplete ship engine information.");
        }
        return values.get(name);
    }

    private static Map<String, String> fields(Bytes bytes) throws IOException {
        var values = new HashMap<String, String>();
        for (String line : new String(bytes.copy(), StandardCharsets.US_ASCII).lines().toList()) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            int at = line.indexOf('=');
            if (at <= 0 || line.substring(at + 1).isBlank()
                    || values.putIfAbsent(line.substring(0, at), line.substring(at + 1)) != null) {
                throw new Refusal("Invalid or duplicate ship engine information.");
            }
        }
        return values;
    }

    private static final class Refusal extends IOException {
        private static final long serialVersionUID = 1L;

        Refusal(String message) {
            super(message);
        }
    }
}
