package dev.voidcraft.client.lumen;

import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * One player's conversation kept between sessions (ADR-0136 D12), on their own machine: only the words, theirs and
 * Lumen's. Tool calls and answers are not kept: they describe a ship as it was, and a provider's own call fields mean
 * nothing to the next session's provider. Bounded to the last {@value #MAX_MESSAGES} messages.
 *
 * <p>Kept per server ({@link #fileFor}): what a player said aboard one server's ships is never in the conversation on
 * another's, where a hostile server's tool descriptions could ask the model to repeat it into a tool's arguments.
 */
public final class HistoryStore {

    /** The most messages kept between sessions. */
    public static final int MAX_MESSAGES = 40;

    private static final JsonParser.Limits LIMITS = new JsonParser.Limits(262_144, 4, 4, MAX_MESSAGES + 8, 8_192, 16);

    private final Path file;

    /**
     * @param file where the history lives
     */
    public HistoryStore(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    /**
     * Loads the kept words into a conversation; a missing or unreadable file adds nothing.
     *
     * @param into the conversation
     */
    public void load(Conversation into) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonValue root = JsonParser.parse(Files.readString(file, StandardCharsets.UTF_8), LIMITS);
            if (!(root instanceof JsonValue.Arr array)) {
                return;
            }
            for (JsonValue entry : array.values()) {
                if (entry instanceof JsonValue.Obj obj) {
                    String text = obj.string("text").orElse("");
                    if (text.isBlank()) {
                        continue;
                    }
                    if (obj.string("role").filter("user"::equals).isPresent()) {
                        into.append(new ChatMessage.User(text));
                    } else if (obj.string("role").filter("assistant"::equals).isPresent()) {
                        into.append(new ChatMessage.Assistant(text, List.of()));
                    }
                }
            }
        } catch (IOException | JsonParser.JsonFormatException | RuntimeException unreadable) {
            // A history that cannot be read is a history not kept, never a game that will not start.
        }
    }

    /**
     * Saves the words of a conversation.
     *
     * @param from the conversation
     * @throws IOException when it cannot be written
     */
    public void save(Conversation from) throws IOException {
        List<JsonValue> kept = new ArrayList<>();
        for (ChatMessage message : from.messages()) {
            if (message instanceof ChatMessage.User user) {
                kept.add(JsonValue.object().put("role", "user").put("text", user.text()).build());
            } else if (message instanceof ChatMessage.Assistant assistant && assistant.toolCalls().isEmpty()
                    && !assistant.text().isBlank()) {
                kept.add(JsonValue.object().put("role", "assistant").put("text", assistant.text()).build());
            }
        }
        List<JsonValue> last = kept.size() > MAX_MESSAGES ? kept.subList(kept.size() - MAX_MESSAGES, kept.size())
                : kept;
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, JsonValue.array(last).toJson(), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException notAtomic) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Where one player's history with one server lives: {@code <directory>/<player>/<server>.json}, the server named by
     * the first 16 hex digits of the SHA-256 of its identity, so the file names no address.
     *
     * @param directory the history directory
     * @param player the player's UUID
     * @param server the server's identity, such as its address, or a single-player world's folder
     * @return the file
     */
    public static Path fileFor(Path directory, UUID player, String server) {
        return directory.resolve(player.toString()).resolve(serverName(server) + ".json");
    }

    /**
     * Where one player's history with one ship's computer on one server lives (ADR-0140 D4):
     * {@code <directory>/<player>/<server>/<computer>.json}. Each ship's computer keeps its own conversation; two ships
     * of the same name are two files, because the computer's number comes from the ship, never her name. A history kept
     * per server before ships had their own is not read here: what it said cannot be told apart by ship.
     *
     * @param directory the history directory
     * @param player the player's UUID
     * @param server the server's identity, such as its address, or a single-player world's folder
     * @param computer the ship's computer, as the server numbers it
     * @return the file
     */
    public static Path fileFor(Path directory, UUID player, String server, long computer) {
        if (computer <= 0) {
            throw new IllegalArgumentException("a ship's computer is numbered from one");
        }
        return directory.resolve(player.toString()).resolve(serverName(server))
                .resolve(Long.toHexString(computer) + ".json");
    }

    private static String serverName(String server) {
        Objects.requireNonNull(server, "server");
        byte[] digest;
        try {
            digest = MessageDigest.getInstance("SHA-256").digest(server.strip().toLowerCase(Locale.ROOT)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every JVM has SHA-256", impossible);
        }
        return HexFormat.of().formatHex(digest, 0, 8);
    }

    /**
     * Deletes the kept history.
     *
     * @throws IOException when it cannot be deleted
     */
    public void delete() throws IOException {
        Files.deleteIfExists(file);
    }

    /**
     * Deletes every conversation one player kept on this machine, on every server and with every ship's computer: the
     * files kept per ship ({@code <player>/<server>/<computer>.json}), the ones kept per server before ships had their
     * own ({@code <player>/<server>.json}), and a half-written {@code .json.tmp} beside either; then the folders that
     * leaves empty. Nothing else is touched, and a link is never followed.
     *
     * @param directory the history directory
     * @param player the player's UUID
     * @return how many files were deleted
     * @throws IOException when a file could not be deleted; every other one is still tried first
     */
    public static int deleteAll(Path directory, UUID player) throws IOException {
        Path root = directory.resolve(player.toString());
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        int[] deleted = {0};
        IOException[] first = {null};
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), 2, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                String name = file.getFileName().toString();
                if (attributes.isRegularFile() && (name.endsWith(".json") || name.endsWith(".json.tmp"))) {
                    try {
                        Files.delete(file);
                        deleted[0]++;
                    } catch (IOException undeletable) {
                        first[0] = first[0] == null ? undeletable : first[0];
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException unreadable) {
                first[0] = first[0] == null ? unreadable : first[0];
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path folder, IOException unreadable) {
                try (DirectoryStream<Path> left = Files.newDirectoryStream(folder)) {
                    if (!left.iterator().hasNext()) {
                        Files.delete(folder);
                    }
                } catch (IOException kept) {
                    // A folder that still holds something else, or cannot be read, is left where it is.
                }
                return FileVisitResult.CONTINUE;
            }
        });
        if (first[0] != null) {
            throw first[0];
        }
        return deleted[0];
    }
}
